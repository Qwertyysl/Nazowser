package app.nazowser.web

import android.content.Context
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import app.nazowser.BuildConfig
import app.nazowser.core.Native
import app.nazowser.core.Net
import app.nazowser.core.Saver
import app.nazowser.core.Settings
import app.nazowser.core.Stats
import app.nazowser.core.tr
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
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
            Native.loadHabits("$dir/habits.json")
            val version = BuildConfig.VERSION_CODE.toLong()
            // After an update the old rules serve until the new ones are ready,
            // which can take a phone seconds.
            val old = Native.loadFilters(dir)
            if (old) ready.complete(Unit)
            if (!old || Settings.mark("filtersVersion") != version) {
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
        tab?.count(Stats.site(host).ifEmpty { tr("Pop-ups", "Tetingkap timbul") })
        Stats.blocked(type, host)
        total.value += 1
        if (unsaved.incrementAndGet() >= 50) flush()
    }
    /** Forgets which sites need which, see `rust/src/habits.rs`. */
    fun forget() { Native.forgetHabits(); saveHabits() }
    private fun saveHabits() { scope.launch { Native.saveHabits("$dir/habits.json") } }
    fun resetTotal() { total.value = 0; unsaved.set(0); Settings.update { copy(blockedTotal = 0) } }
    fun flush() {
        Stats.flush()
        saveHabits()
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
                return when {
                    // A frame would show the engine's error page.
                    kind == "sub_frame" -> if (verdict.isEmpty()) blocked() else replacement(verdict)
                    // Asking for the head alone is asking whether the host is there.
                    verdict.isEmpty() || r.method == "HEAD" -> failed()
                    else -> replacement(verdict)
                }
            }
        }
        val saver = saverFor(page)
        if (saver != Saver.OFF && r.method == "GET" && kindOf(r) == "image") {
            val (picture, saved) = lighter(url, headers, page, saver) ?: return null
            tab?.lighten(saved)
            Stats.lightened(hostOf(page), saved)
            return picture
        }
        return null
    }

    fun saverFor(page: String?): Saver = Settings.now.run { if (hostOf(page) in heavy) Saver.OFF else saver }

    /** Sites of private pictures, whose addresses may be all it takes to see them. */
    private val personal = Regex("^(web)?mail\\.|(^|\\.)((mail|photos|drive|docs|chat|calendar|keep|contacts|accounts|messages|meet|classroom)\\.google|facebook|messenger|instagram|threads|whatsapp|telegram|discord|slack|outlook|live|office|sharepoint|onedrive|icloud|dropbox|tiktok|linkedin|snapchat)\\.\\w+$")
    /** What the service must not hear of: a page the user is signed in to. */
    fun privatePage(host: String) = personal.containsMatchIn(host) || Settings.now.run { Stats.site(host) in signedIn && Stats.site(host) !in trusted }
    fun signedIn(host: String) {
        val site = Stats.site(host).ifEmpty { return }
        if (site !in Settings.now.signedIn) Settings.update { copy(signedIn = signedIn + site) }
    }

    /** Cookies that only count visits. With any other, the picture may be for this user alone. */
    private val counting = Regex("^(_ga|_gid|_gat|_gcl|_fbp|_fbc|_dc_gtm|__cf_bm|_cfuvid|__gads|__gpi|__eoi|_clck|_clsk|_hj|_scor|_cb|_chartbeat|_ttp|_tt_|_twpid|_twsid|__utm|_pk_|cto_|_pin_unauth|_uet|panoramaId|OptanonConsent|OptanonAlertBoxClosed|FCCDCF|FCNEC|_scid|optimizely)")
    private fun personalised(url: String) =
        CookieManager.getInstance().getCookie(url).orEmpty().split(';').map { it.substringBefore('=').trim() }.any { it.isNotEmpty() && !counting.containsMatchIn(it) }

    /** The picture made smaller, and the bytes that saved where known. `null`: as it is. */
    private fun lighter(url: String, headers: Map<String, String>, page: String, saver: Saver): Pair<WebResourceResponse, Long>? {
        if (Settings.now.compress && !privatePage(hostOf(page)) && !personalised(url))
            Native.lightImage(url, saver.imageWidth, images)?.let(::picture)?.let { return it }
        return smaller(url, headers, saver)
    }

    private fun document(tab: Tab?, url: String): WebResourceResponse? {
        if (!active(url)) return null
        val opener = tab?.popupOf
        val bad = Native.check(url, url, "document") != null ||
            // A pop-up is judged like a frame of the page that opened it.
            (opener != null && active(opener) && Native.check(url, opener, "popup") != null)
        if (!bad) return null
        count(tab, if (opener != null) "popup" else "document", url)
        if (opener != null) { tab.closePopup(); return blocked() }
        val html = BLOCKED_PAGE.replace("%s", hostOf(url).replace("<", ""))
        return WebResourceResponse("text/html", "utf-8", ByteArrayInputStream(html.toByteArray()))
    }

    private val BLOCKED_PAGE get() = "<!doctype html><meta name=viewport content='width=device-width'><meta name=color-scheme content='light dark'>" +
        "<body style='font:17px sans-serif;max-width:32em;margin:20vh auto;padding:0 24px'><h2>" + tr("This page is blocked", "Laman ini disekat") + "</h2>" +
        tr(
            "<p><b>%s</b> is on a list of dangerous or advertising sites.<p>If you are sure it is safe, tap the shield and turn blocking off for this site.",
            "<p><b>%s</b> ada dalam senarai laman berbahaya atau pengiklanan.<p>Kalau kau pasti ia selamat, tekan ikon perisai dan matikan sekatan untuk laman ini.",
        )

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

    /**
     * No answer at all, as from a host that is not there: a stream that cannot
     * even say how long it is makes the engine give up before the headers.
     */
    private fun failed() = WebResourceResponse("text/plain", "utf-8", object : InputStream() {
        override fun available(): Int = throw IOException("blocked")
        override fun read(): Int = throw IOException("blocked")
    })

    /** An empty page. */
    private fun blocked() = WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    private fun replacement(data: String): WebResourceResponse {
        val mime = data.substringAfter("data:").substringBefore(';').substringBefore(',')
        val body = data.substringAfter(',')
        val bytes = if (data.substringBefore(',').endsWith("base64")) Base64.decode(body, Base64.DEFAULT) else body.toByteArray()
        return WebResourceResponse(mime, "utf-8", 200, "OK", mapOf("Access-Control-Allow-Origin" to "*"), ByteArrayInputStream(bytes))
    }

    /** Asks the image host for a version that fits a phone. */
    private fun smaller(url: String, headers: Map<String, String>, saver: Saver): Pair<WebResourceResponse, Long>? {
        val small = Native.shrinkImage(url, saver.imageWidth) ?: return null
        val wanted = headers.entries.filter { it.key.lowercase() in setOf("accept", "referer", "origin", "user-agent") }
        val answer = Native.fetchImage(small, url, JSONArray(wanted.map { JSONArray(listOf(it.key, it.value)) }).toString(), images) ?: return null
        return picture(answer)
    }

    private fun picture(answer: ByteArray): Pair<WebResourceResponse, Long>? {
        if (answer.size < 4) return null
        val head = ByteBuffer.wrap(answer).order(ByteOrder.LITTLE_ENDIAN).int
        val json = JSONObject(String(answer, 4, head))
        val out = HashMap<String, String>()
        val list = json.getJSONArray("headers")
        for (i in 0 until list.length()) list.getJSONArray(i).let { out[it.getString(0)] = it.getString(1) }
        val size = answer.size - 4 - head
        return WebResourceResponse(json.getString("mime"), null, 200, "OK", out, ByteArrayInputStream(answer, 4 + head, size)) to (json.optLong("was") - size).coerceAtLeast(0)
    }

    // What the content script asks for.

    /** What has to run before the page does. Called on the main thread, so without the rest of [cosmetics]. */
    fun scriptlets(url: String): String = if (active(url)) Native.scriptlets(url).orEmpty() else ""
    fun cosmetics(url: String): JSONObject? = if (active(url)) Native.cosmetics(url)?.let(::JSONObject) else null

    fun segments(id: String): String? {
        val skip = Settings.now.skipCategories
        return if (skip.isEmpty()) null else Native.sponsorSegments(id, skip.joinToString(","))
    }
}
