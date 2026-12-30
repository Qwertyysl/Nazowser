package app.nazowser.download

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import app.nazowser.App
import app.nazowser.core.Db
import app.nazowser.core.Native
import app.nazowser.core.Net
import app.nazowser.core.Settings
import app.nazowser.core.tr
import app.nazowser.web.Bridge
import app.nazowser.web.Prompts
import app.nazowser.web.Tab
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.net.URLDecoder
import java.util.UUID

/** `WAITING`: failed for lack of a connection and will retry by itself. */
enum class State { QUEUED, RUNNING, PAUSED, WAITING, DONE, FAILED }

data class Download(
    val id: Long, val url: String, val name: String, val mime: String, val file: String, val headers: String, val connections: Int,
    val total: Long, val done: Long, val normal: Long, val boosted: Long, val state: State, val error: String?, val time: Long,
    /** Milliseconds it has been loading, without the pauses. */
    val took: Long = 0,
    // Live only
    val speed: Long = 0,
    /** The part of `speed` one connection would give alone; the booster adds the rest. */
    val base: Long = 0, val active: Int = 0, val retries: Int = 0, val resumable: Boolean = true,
    /** `[start, position, end]` of each part. */
    val segments: List<LongArray> = emptyList(),
) {
    /** What the booster adds; differences too small to mean anything count as none. */
    val extra get() = (speed - base).takeIf { it * 20 > speed } ?: 0
    val busy get() = state == State.RUNNING || state == State.QUEUED || state == State.WAITING
    val fraction get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
    val secondsLeft get() = if (speed > 0 && total > 0) (total - done) / speed else null
}

/** A file a page offers, before the user has agreed. */
data class Offer(val url: String, val name: String, val mime: String, val size: Long, val headers: Map<String, String>, val tab: Tab?)

/** The download list. State changes run in order on the database thread. */
object Downloads {
    private const val AT_ONCE = 3
    /** Connections for one file with the booster on. */
    const val BOOSTED = 16
    private val worker = Db.io.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + worker)
    private lateinit var app: Context
    private val state = MutableStateFlow<List<Download>>(emptyList())
    val list: StateFlow<List<Download>> get() = state
    private var poll: Job? = null
    /** Automatic retries made since data last arrived, by download. */
    private val attempts = HashMap<Long, Int>()
    /** When those running began to, or went on. */
    private val since = HashMap<Long, Long>()

    fun init(context: Context) {
        app = context
        scope.launch {
            state.value = Db.query("SELECT id,url,name,mime,file,headers,connections,total,done,normal,boosted,state,error,time,took FROM downloads ORDER BY id DESC") { c ->
                Download(
                    c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5), c.getInt(6), c.getLong(7), c.getLong(8),
                    c.getLong(9), c.getLong(10), State.valueOf(c.getString(11)), c.getString(12), c.getLong(13), c.getLong(14),
                ).let { if (it.state == State.RUNNING) it.copy(state = State.PAUSED) else it }
            }
        }
    }

    // ---- New downloads --------------------------------------------------

    /** What waits for the user to let the app save files at all. */
    private val held = ArrayList<() -> Unit>()
    private fun whenAllowed(then: () -> Unit) {
        val permission = Shelf.permission ?: return then()
        held += then
        if (held.size == 1) Prompts.storage(permission) { yes ->
            val all = held.toList()
            held.clear()
            if (yes) all.forEach { it() }
            else Prompts.message.value = tr("Nothing can be saved without that. It can also be allowed in the phone's settings for Nazowser", "Tanpa kebenaran itu, tiada apa dapat disimpan. Ia juga boleh dibenarkan dalam tetapan telefon untuk Nazowser")
        }
    }

    fun request(url: String, agent: String?, disposition: String?, mime: String?, length: Long, tab: Tab?) = whenAllowed { fetch(url, agent, disposition, mime, length, tab) }

    private fun fetch(url: String, agent: String?, disposition: String?, mime: String?, length: Long, tab: Tab?) {
        val type = mime?.substringBefore(';')?.trim().orEmpty()
        if (url.startsWith("blob:")) { startBlob(url, type, tab); return }
        if (url.startsWith("data:")) { saveData(url); return }
        val headers = buildMap {
            agent?.let { put("User-Agent", it) }
            CookieManager.getInstance().getCookie(url)?.let { put("Cookie", it) }
            tab?.page?.takeIf { it.startsWith("http") && !(it.startsWith("https") && url.startsWith("http:")) }?.let { put("Referer", it) }
        }
        val offer = Offer(url, fileName(url, disposition, type), type, length, headers, tab)
        if (Settings.now.askDownload) Prompts.download.value = offer
        else start(offer, offer.name, BOOSTED)
    }

    /** What a file is by its name. Servers often send the type of "any file", or a wrong one. */
    private fun typeOf(name: String) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
        ?: "application/vnd.android.package-archive".takeIf { name.endsWith(".apk", true) }
    /** Endings of the program that made the file, not of the file. */
    private val programs = setOf("php", "asp", "aspx", "jsp", "do", "cgi", "html", "htm")

    fun fileName(url: String, disposition: String?, mime: String): String {
        // RFC 5987 names, which URLUtil ignores.
        val extended = disposition?.let { Regex("filename\\*\\s*=\\s*([\\w-]+)'[^']*'([^;]+)", RegexOption.IGNORE_CASE).find(it) }
            ?.let { m -> runCatching { URLDecoder.decode(m.groupValues[2].trim().replace("+", "%2B"), m.groupValues[1]) }.getOrNull() }
        if (extended != null) return clean(extended)
        // Given the type, Android makes "app.apk" into "app.bin". Its own ending is better.
        val own = URLUtil.guessFileName(url, disposition, null)
        val ending = own.substringAfterLast('.', "").lowercase()
        if (ending !in programs && ending != "bin" && typeOf(own) != null) return clean(own)
        // "report.php" that is a PDF.
        val right = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime).takeIf { ending in programs && mime != "text/html" }
        return clean(if (right != null) own.substringBeforeLast('.') + "." + right else URLUtil.guessFileName(url, disposition, mime.ifEmpty { null }))
    }
    fun clean(name: String) = name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trimStart('.').take(150).ifEmpty { "download" }

    fun start(offer: Offer, name: String, connections: Int) = whenAllowed {
        Prompts.notice.value = Prompts.Notice(clean(name))
        scope.launch {
            val v = ContentValues().apply {
                put("url", offer.url); put("name", clean(name)); put("mime", offer.mime); put("file", ""); put("headers", JSONObject(offer.headers).toString())
                put("connections", connections); put("total", offer.size.coerceAtLeast(0)); put("done", 0); put("normal", 0); put("boosted", 0)
                put("state", State.QUEUED.name); put("time", System.currentTimeMillis())
            }
            val id = Db.db.insert("downloads", null, v)
            state.update {
                listOf(Download(id, offer.url, clean(name), offer.mime, "", v.getAsString("headers"), connections, offer.size.coerceAtLeast(0), 0, 0, 0, State.QUEUED, null, v.getAsLong("time"))) + it
            }
            pump()
        }
        DownloadService.start()
    }

    // ---- Running --------------------------------------------------------

    private fun get(id: Long) = state.value.find { it.id == id }
    private fun change(id: Long, store: Boolean = true, f: Download.() -> Download) {
        val old = get(id) ?: return
        var d = old.f()
        val now = SystemClock.elapsedRealtime()
        if (old.state != State.RUNNING && d.state == State.RUNNING) since[id] = now
        if (old.state == State.RUNNING && d.state != State.RUNNING) d = d.copy(took = d.took + now - (since.remove(id) ?: now))
        state.update { l -> l.map { if (it.id == id) d else it } }
        if (store) Db.db.update("downloads", ContentValues().apply {
            put("name", d.name); put("mime", d.mime); put("file", d.file); put("total", d.total); put("done", d.done); put("normal", d.normal)
            put("boosted", d.boosted); put("state", d.state.name); put("error", d.error); put("took", d.took)
        }, "id=?", arrayOf("$id"))
    }
    private fun progress(id: Long) = File(app.filesDir, "parts/$id.json").apply { parentFile?.mkdirs() }
    private fun allowed() = Net.online.value && !(Settings.now.wifiOnly && Net.metered.value)

    /** Starts whatever may run now. */
    private fun pump() {
        while (state.value.count { it.state == State.RUNNING } < AT_ONCE) {
            // Oldest first.
            val next = state.value.lastOrNull { it.state == State.QUEUED } ?: break
            if (!allowed()) { change(next.id) { copy(state = State.WAITING, error = null) }; continue }
            launchNative(next)
        }
        if (state.value.any { it.state == State.RUNNING }) watch()
    }

    private fun launchNative(d: Download) {
        try {
            var file = d.file
            var fd = if (file.isEmpty() || Shelf.gone(Uri.parse(file))) null else runCatching { app.contentResolver.openFileDescriptor(Uri.parse(file), "rw") }.getOrNull()
            if (fd == null) {
                // New, or the file was deleted behind our back: start over.
                progress(d.id).delete()
                file = create(d.name, d.mime).toString()
                fd = app.contentResolver.openFileDescriptor(Uri.parse(file), "rw") ?: error("cannot open file")
            }
            val params = JSONObject().put("url", d.url).put("headers", JSONObject(d.headers)).put("connections", d.connections).put("state", progress(d.id).path)
            val error = Native.startDownload(d.id, fd.detachFd(), params.toString())
                ?: if (Native.downloadStatus(d.id) == null) tr("The download could not start", "Muat turun tak dapat dimulakan") else null
            change(d.id) { copy(file = file, state = if (error == null) State.RUNNING else State.FAILED, error = error) }
        } catch (e: Exception) {
            change(d.id) { copy(state = State.FAILED, error = tr("Cannot save the file: ${e.message}", "Tak boleh simpan fail: ${e.message}")) }
        }
    }

    private fun create(name: String, mime: String): Uri {
        // Android adds an ending of its own to a name that does not fit the type.
        val type = typeOf(name) ?: mime.takeIf { it.contains('/') && '.' !in name } ?: "application/octet-stream"
        return Shelf.create(app, name, type)
    }

    private fun watch() {
        if (poll?.isActive == true) return
        poll = scope.launch {
            while (true) {
                val running = state.value.filter { it.state == State.RUNNING }
                if (running.isEmpty()) break
                running.forEach { read(it) }
                pump()
                DownloadService.refresh()
                delay(500)
            }
            DownloadService.refresh()
        }
    }

    private fun read(d: Download) {
        val s = Native.downloadStatus(d.id)?.let(::JSONObject) ?: return
        val segments = s.getJSONArray("segments")
        val done = s.getLong("done")
        if (done > d.done) attempts.remove(d.id)
        val live = d.copy(
            total = s.optLong("total", 0), done = done, speed = s.getLong("speed"), base = s.getLong("base"),
            normal = s.getLong("normal").takeIf { it > 0 } ?: d.normal, boosted = maxOf(d.boosted, s.getLong("boosted")),
            active = s.getInt("connections"), retries = s.getInt("retries"), resumable = s.getBoolean("resumable"),
            segments = List(segments.length()) { i -> segments.getJSONArray(i).let { longArrayOf(it.getLong(0), it.getLong(1), it.getLong(2)) } },
        )
        val error = if (s.isNull("error")) null else s.getString("error")
        when (s.getString("phase")) {
            "done" -> {
                Shelf.publish(app, Uri.parse(d.file))
                Native.removeDownload(d.id)
                change(d.id) { live.copy(state = State.DONE, speed = 0, active = 0, error = null, total = done, segments = emptyList()) }
                get(d.id)?.let { announce(it); DownloadService.finished(it) }
            }
            "paused" -> { change(d.id) { live.copy(state = State.PAUSED, speed = 0, active = 0) } }
            "failed" -> {
                val n = attempts.merge(d.id, 1, Int::plus)!!
                val again = s.getBoolean("transient") && n <= 5
                change(d.id) { live.copy(state = if (again) State.WAITING else State.FAILED, speed = 0, active = 0, error = error) }
                // The core has already retried for two minutes; wait longer now.
                if (again) scope.launch { delay(15_000L * n); wakeWaiting(d.id) }
            }
            else -> change(d.id, store = false) { live }
        }
    }

    private fun announce(d: Download) {
        val before = Prompts.notice.value?.takeIf { it.file != null }
        Prompts.notice.value = Prompts.Notice(d.name, d, if (before != null) before.more + 1 else 0)
    }

    private fun wakeWaiting(id: Long? = null) {
        if (!allowed()) return
        state.value.filter { it.state == State.WAITING && (id == null || it.id == id) }.forEach { change(it.id) { copy(state = State.QUEUED) } }
        pump()
    }

    /** The connection came back or changed kind. */
    fun onNetwork() {
        scope.launch {
            if (!allowed()) state.value.filter { it.state == State.RUNNING }.forEach { d ->
                Native.pauseDownload(d.id)
                change(d.id) { copy(state = State.WAITING, speed = 0, active = 0) }
            } else wakeWaiting()
        }
    }

    // ---- What the user can do --------------------------------------------

    fun pause(ids: Collection<Long>) = scope.launch {
        ids.mapNotNull(::get).filter { it.busy }.forEach { d ->
            if (d.state == State.RUNNING) { Native.pauseDownload(d.id); settle(d.id) }
            // It may have finished before it could stop.
            change(d.id) { if (busy) copy(state = State.PAUSED, speed = 0, active = 0, done = maxOf(done, savedBytes(d.id))) else this }
        }
        pump()
        DownloadService.refresh()
    }

    /** Resumes paused downloads and retries failed ones. */
    fun resume(ids: Collection<Long>) = whenAllowed { goOn(ids) }

    private fun goOn(ids: Collection<Long>) {
        scope.launch {
            ids.mapNotNull(::get).filter { it.state == State.PAUSED || it.state == State.FAILED || it.state == State.WAITING }.forEach { d ->
                attempts.remove(d.id)
                change(d.id) { copy(state = State.QUEUED, error = null) }
            }
            pump()
        }
        DownloadService.start()
    }

    fun again(d: Download) = start(Offer(d.url, d.name, d.mime, d.total, JSONObject(d.headers).let { o -> o.keys().asSequence().associateWith(o::getString) }, null), d.name, d.connections)

    /** Takes entries off the list, and their files too when asked. Unfinished files always go. */
    fun remove(ids: Collection<Long>, files: Boolean) = scope.launch {
        ids.mapNotNull(::get).forEach { d ->
            Native.removeDownload(d.id)
            progress(d.id).delete()
            if (d.file.isNotEmpty() && (files || d.state != State.DONE)) runCatching { Shelf.delete(app, Uri.parse(d.file)) }
            Db.db.delete("downloads", "id=?", arrayOf("${d.id}"))
            attempts.remove(d.id)
            since.remove(d.id)
        }
        state.update { l -> l.filter { it.id !in ids } }
        pump()
        DownloadService.refresh()
    }

    /** Removal that can still be undone; hidden from the list meanwhile. */
    data class Trash(val ids: Set<Long>, val files: Boolean)
    val trash = MutableStateFlow<Trash?>(null)
    private var emptying: Job? = null
    /** Those in the trash that were loading, and the work of stopping them. */
    private var stopped = emptyList<Long>()
    private var stopping: Job? = null
    fun removeLater(ids: Set<Long>, files: Boolean) {
        trash.value?.let { remove(it.ids, it.files) }
        emptying?.cancel()
        // Nothing that was cancelled goes on loading until "undo" is gone.
        stopped = state.value.filter { it.id in ids && it.busy }.map { it.id }
        stopping = if (stopped.isEmpty()) null else pause(stopped)
        val t = Trash(ids, files)
        trash.value = t
        emptying = scope.launch {
            delay(6000)
            remove(t.ids, t.files).join()
            trash.compareAndSet(t, null)
        }
    }
    fun undoRemove() {
        emptying?.cancel()
        trash.value = null
        val (ids, stop) = stopped to stopping
        stopped = emptyList()
        if (ids.isNotEmpty()) scope.launch { stop?.join(); goOn(ids) }
    }

    private fun opening(d: Download): Intent {
        val uri = Uri.parse(d.file)
        // Files kept before as ".bin" still have their address to tell what they are.
        val type = typeOf(d.name)?.takeIf { it != "application/octet-stream" } ?: typeOf(d.url.substringBefore('?').substringAfterLast('/'))
            ?: runCatching { app.contentResolver.getType(uri) }.getOrNull() ?: d.mime
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    /** There is an app for it. */
    fun canOpen(d: Download) = d.state == State.DONE && d.file.isNotEmpty() && opening(d).resolveActivity(app.packageManager) != null
    fun open(d: Download) { if (!view(opening(d))) Prompts.message.value = tr("No app can open this file", "Tiada app untuk buka fail ini") }
    fun openLater(d: Download): PendingIntent = PendingIntent.getActivity(app, 1000 + d.id.toInt(), opening(d), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    fun share(items: List<Download>): Boolean {
        val uris = ArrayList(items.filter { it.state == State.DONE }.map { Uri.parse(it.file) })
        if (uris.isEmpty()) return false
        val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0]).setType(app.contentResolver.getType(uris[0]) ?: "*/*")
            else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris).setType("*/*")
        return view(Intent.createChooser(i, null))
    }
    private fun view(i: Intent) = try {
        app.startActivity(i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (_: ActivityNotFoundException) { false } catch (_: SecurityException) { false }

    private suspend fun settle(id: Long) {
        repeat(20) {
            val phase = Native.downloadStatus(id)?.let { JSONObject(it).getString("phase") }
            if (phase == null || phase == "paused" || phase == "failed" || phase == "done") return
            delay(50)
        }
    }
    private fun savedBytes(id: Long) = Native.downloadStatus(id)?.let { JSONObject(it).getLong("done") } ?: 0

    // ---- Files a page made itself ----------------------------------------

    private class Blob(val uri: Uri, val name: String, val mime: String, var size: Long = 0, val start: Long = SystemClock.elapsedRealtime())
    private val blobs = HashMap<String, Blob>()

    private fun startBlob(url: String, mime: String, tab: Tab?) {
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "bin"
        fromPage("nazowser-${System.currentTimeMillis()}.$ext", mime) { token ->
            tab?.view?.bridge?.sendTop(JSONObject().put("t", "blob").put("url", url).put("token", token).toString())
        }
    }

    /** A file a server made from a form: the page sends the form again and hands over the answer. */
    fun fromForm(bridge: Bridge, url: String, disposition: String?, mime: String?) = whenAllowed {
        val type = mime?.substringBefore(';')?.trim().orEmpty()
        val name = fileName(url, disposition, type)
        Prompts.notice.value = Prompts.Notice(name)
        fromPage(name, type) { token -> bridge.resend(JSONObject().put("t", "resend").put("token", token).toString()) }
    }

    private fun fromPage(name: String, mime: String, ask: (token: String) -> Unit) {
        val token = UUID.randomUUID().toString()
        scope.launch {
            blobs[token] = Blob(create(name, mime), name, mime)
            launch(kotlinx.coroutines.Dispatchers.Main) { ask(token) }
        }
    }

    /** Part of a `blob:` download. Only accepted for a token we handed out. */
    fun blobPart(m: JSONObject) {
        scope.launch {
            val token = m.optString("token")
            val b = blobs[token] ?: return@launch
            val data = runCatching { Base64.decode(m.optString("data"), Base64.DEFAULT) }.getOrDefault(ByteArray(0))
            runCatching { app.contentResolver.openOutputStream(b.uri, "wa")?.use { it.write(data) } }
            b.size += data.size
            if (m.optBoolean("failed")) {
                blobs.remove(token)
                Shelf.delete(app, b.uri)
                Prompts.message.value = tr("That file could not be saved", "Fail itu tak dapat disimpan")
            } else if (m.optBoolean("last")) { blobs.remove(token); keep(b.uri, b.name, b.mime, b.size, SystemClock.elapsedRealtime() - b.start) }
        }
    }

    private fun saveData(url: String) {
        scope.launch {
            val head = url.substringAfter("data:").substringBefore(',')
            val mime = head.substringBefore(';').ifEmpty { "text/plain" }
            val body = url.substringAfter(',')
            val bytes = runCatching { if (head.endsWith("base64")) Base64.decode(URLDecoder.decode(body.replace("+", "%2B"), "utf-8"), Base64.DEFAULT) else URLDecoder.decode(body.replace("+", "%2B"), "utf-8").toByteArray() }.getOrNull() ?: return@launch
            val name = "nazowser-${System.currentTimeMillis()}." + (MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "bin")
            val uri = create(name, mime)
            app.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            keep(uri, name, mime, bytes.size.toLong())
        }
    }

    private fun keep(uri: Uri, name: String, mime: String, size: Long, took: Long = 0) {
        Shelf.publish(app, uri)
        val v = ContentValues().apply {
            put("url", ""); put("name", name); put("mime", mime); put("file", uri.toString()); put("headers", "{}"); put("connections", 1)
            put("total", size); put("done", size); put("normal", 0); put("boosted", 0); put("state", State.DONE.name); put("time", System.currentTimeMillis()); put("took", took)
        }
        val id = Db.db.insert("downloads", null, v)
        val d = Download(id, "", name, mime, uri.toString(), "{}", 1, size, size, 0, 0, State.DONE, null, v.getAsLong("time"), took)
        state.update { listOf(d) + it }
        announce(d)
    }
}
