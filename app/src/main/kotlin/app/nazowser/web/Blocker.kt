package app.nazowser.web

import android.content.Context
import android.util.Base64
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import app.nazowser.BuildConfig
import app.nazowser.core.Native
import app.nazowser.core.Net
import app.nazowser.core.Saver
import app.nazowser.core.Settings
import app.nazowser.core.Stats
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

data class FilterList(val id: String, val name: String, val url: String)

fun hostOf(url: String?): String = url?.let { runCatching { URI(it).host }.getOrNull() ?: Regex("^\\w+://([^/?#:]+)").find(it)?.groupValues?.get(1) }.orEmpty()

/** Decides what happens to each request a page makes. */
object Blocker {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var dir: String
    private lateinit var images: String
    val ready = CompletableDeferred<Unit>()

    /** Everything ever blocked on this device. */
    val total = MutableStateFlow(0L)
    private val unsaved = AtomicLong()

    enum class Update { IDLE, RUNNING, FAILED }
    val updating = MutableStateFlow(Update.IDLE)
    val updated = MutableStateFlow(0L)

    lateinit var lists: List<FilterList> private set

    fun init(context: Context) {
        dir = File(context.filesDir, "filters").apply { mkdirs() }.path
        images = File(context.cacheDir, "images").apply { mkdirs() }.path
        total.value = Settings.now.blockedTotal
        updated.value = Settings.mark("filtersUpdated")
        val a = JSONArray(context.assets.open("filters.json").use { it.readBytes().decodeToString() })
        lists = List(a.length()) { a.getJSONObject(it).run { FilterList(getString("id"), getString("name"), getString("url")) } }
        scope.launch {
            val version = BuildConfig.VERSION_CODE.toLong()
            if (Settings.mark("filtersVersion") != version || !Native.loadFilters(dir)) {
                val bundle = context.assets.open("filters.br").use { it.readBytes() }
                if (Native.unpackFilters(dir, bundle, enabled().joinToString(",") { it.id }) == null) Settings.mark("filtersVersion", version)
            }
            ready.complete(Unit)
            Native.trimCache(images)
            launch { Settings.flow.map { it.disabledLists }.distinctUntilChanged().drop(1).collect { update() } }
            // Refresh every three days, on Wi-Fi, once start-up is over.
            delay(20_000)
            combine(Net.online, Net.metered) { online, metered -> online && !metered }.collect { ok ->
                if (ok && System.currentTimeMillis() - updated.value > 3 * 86_400_000L) update()
            }
        }
    }

    private fun enabled() = lists.filter { it.id !in Settings.now.disabledLists }

    @Synchronized
    fun update() {
        val list = enabled()
        if (list.isEmpty()) return
        updating.value = Update.RUNNING
        val error = Native.updateFilters(dir, JSONArray(list.map { JSONArray(listOf(it.id, it.url)) }).toString())
        updating.value = if (error == null) Update.IDLE else Update.FAILED
        if (error == null) {
            updated.value = System.currentTimeMillis()
            Settings.mark("filtersUpdated", updated.value)
        }
    }
    fun updateNow() = scope.launch { update() }

    /** Is blocking on for this page? */
    fun active(page: String?) = Settings.now.run { blocking && hostOf(page) !in allowed }

    /** `type` as in [Stats.TYPE]. */
    fun count(tab: Tab?, type: String, url: String) {
        val host = hostOf(url)
        tab?.count(Stats.site(host).ifEmpty { "Tetingkap timbul" })
        Stats.blocked(type, host)
        total.value += 1
        if (unsaved.incrementAndGet() >= 50) flush()
    }
    fun resetTotal() { total.value = 0; unsaved.set(0); Settings.update { copy(blockedTotal = 0) } }
    fun flush() {
        Stats.flush()
        if (unsaved.getAndSet(0) > 0) Settings.update { copy(blockedTotal = total.value) }
    }

    /** Called by WebView on a background thread. `null` lets it load normally. */
    fun intercept(tab: Tab?, r: WebResourceRequest): WebResourceResponse? {
        val url = r.url.toString()
        if (!url.startsWith("http")) return null
        if (!ready.isCompleted) runBlocking { withTimeoutOrNull(10_000) { ready.await() } }
        val headers = r.requestHeaders
        val page = tab?.page ?: headers.find("Referer") ?: return null

        if (r.isForMainFrame) return document(tab, url)
        if (active(page)) {
            val source = headers.find("Referer") ?: page
            val kind = kindOf(r)
            val verdict = Native.check(url, source, kind ?: "script") ?: if (kind == null) Native.check(url, source, "xhr") else null
            if (verdict != null) {
                count(tab, kind ?: "other", url)
                return if (verdict.isEmpty()) blocked() else replacement(verdict)
            }
        }
        val saver = Settings.now.saver
        if (saver != Saver.OFF && r.method == "GET" && kindOf(r) == "image") return smaller(url, headers, saver)
        return null
    }

    private fun document(tab: Tab?, url: String): WebResourceResponse? {
        if (!active(url)) return null
        val opener = tab?.popupOf
        val bad = Native.check(url, url, "document") != null ||
            // A pop-up is judged like a frame of the page that opened it.
            (opener != null && active(opener) && Native.check(url, opener, "sub_frame") != null)
        if (!bad) return null
        count(tab, if (opener != null) "popup" else "document", url)
        if (opener != null) { tab.closePopup(); return blocked() }
        val html = BLOCKED_PAGE.replace("%s", hostOf(url).replace("<", ""))
        return WebResourceResponse("text/html", "utf-8", ByteArrayInputStream(html.toByteArray()))
    }

    private const val BLOCKED_PAGE = "<!doctype html><meta name=viewport content='width=device-width'><meta name=color-scheme content='light dark'>" +
        "<body style='font:17px sans-serif;max-width:32em;margin:20vh auto;padding:0 24px'><h2>Laman ini disekat</h2>" +
        "<p><b>%s</b> ada dalam senarai laman berbahaya atau pengiklanan.<p>Kalau kau pasti ia selamat, tekan ikon perisai dan matikan sekatan untuk laman ini."

    /** WebView does not say what a request is for, so work it out. `null`: unsure. */
    private fun kindOf(r: WebResourceRequest): String? {
        val h = r.requestHeaders
        when (h.find("Sec-Fetch-Dest")) {
            "script", "worker", "sharedworker", "serviceworker" -> return "script"
            "style" -> return "stylesheet"
            "image" -> return "image"
            "font" -> return "font"
            "iframe", "frame" -> return "sub_frame"
            "audio", "video", "track" -> return "media"
            "empty" -> return "xhr"
        }
        val accept = h.find("Accept").orEmpty()
        if (accept.startsWith("text/css")) return "stylesheet"
        if (accept.startsWith("image/")) return "image"
        if (accept.startsWith("text/html")) return "sub_frame"
        if (r.method != "GET" || h.find("X-Requested-With") == "XMLHttpRequest" || h.find("Content-Type") != null) return "xhr"
        if (h.find("Range") != null) return "media"
        return when (r.url.lastPathSegment?.substringAfterLast('.', "")?.lowercase()) {
            "js", "mjs" -> "script"
            "css" -> "stylesheet"
            "png", "jpg", "jpeg", "gif", "webp", "avif", "svg", "ico" -> "image"
            "woff", "woff2", "ttf", "otf" -> "font"
            "mp4", "webm", "m4a", "mp3", "ogg", "m4s", "ts" -> "media"
            "json", "m3u8", "mpd" -> "xhr"
            "html", "htm" -> "sub_frame"
            else -> null
        }
    }

    private fun Map<String, String>.find(name: String): String? = this[name] ?: entries.find { it.key.equals(name, true) }?.value

    /** Looks like a refused connection, so pages take their error path. */
    private fun blocked() = WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    private fun replacement(data: String): WebResourceResponse {
        val mime = data.substringAfter("data:").substringBefore(';').substringBefore(',')
        val body = data.substringAfter(',')
        val bytes = if (data.substringBefore(',').endsWith("base64")) Base64.decode(body, Base64.DEFAULT) else body.toByteArray()
        return WebResourceResponse(mime, "utf-8", 200, "OK", mapOf("Access-Control-Allow-Origin" to "*"), ByteArrayInputStream(bytes))
    }

    /** Asks the image host for a version that fits a phone. */
    private fun smaller(url: String, headers: Map<String, String>, saver: Saver): WebResourceResponse? {
        val small = Native.shrinkImage(url, saver.imageWidth) ?: return null
        val wanted = headers.entries.filter { it.key.lowercase() in setOf("accept", "referer", "origin", "user-agent") }
        val answer = Native.fetchImage(small, url, JSONArray(wanted.map { JSONArray(listOf(it.key, it.value)) }).toString(), images) ?: return null
        if (answer.size < 4) return null
        val head = ByteBuffer.wrap(answer).order(ByteOrder.LITTLE_ENDIAN).int
        val json = JSONObject(String(answer, 4, head))
        val out = HashMap<String, String>()
        val list = json.getJSONArray("headers")
        for (i in 0 until list.length()) list.getJSONArray(i).let { out[it.getString(0)] = it.getString(1) }
        return WebResourceResponse(json.getString("mime"), null, 200, "OK", out, ByteArrayInputStream(answer, 4 + head, answer.size - 4 - head))
    }

    // What the content script asks for.

    fun cosmetics(url: String): JSONObject? = if (active(url)) Native.cosmetics(url)?.let(::JSONObject) else null

    fun segments(id: String): String? {
        val skip = Settings.now.skipCategories
        return if (skip.isEmpty()) null else Native.sponsorSegments(id, skip.joinToString(","))
    }
}
