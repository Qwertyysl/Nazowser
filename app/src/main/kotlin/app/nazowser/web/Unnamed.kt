package app.nazowser.web

import android.os.LocaleList
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import app.nazowser.App
import app.nazowser.core.Net
import app.nazowser.core.Settings
import app.nazowser.core.Stats
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * WebView names the app in an `X-Requested-With` header on every request, and
 * no longer lets the app stop it. Some servers take any such header for a
 * script asking, and answer with bare words where a browser gets a page: the
 * words of a dialog, say, without the dialog. Sites caught at that have their
 * pages fetched here instead, without the header.
 */
object Unnamed {
    /** What was asked about in vain, so that a page that is just short is not asked about twice. */
    private val asked = ConcurrentHashMap.newKeySet<String>()

    private fun origin(url: String) = Regex("^\\w+://[^/?#]+").find(url)?.value.orEmpty()
    private fun known(url: String) = origin(url).let { o -> Settings.now.unnamed.filter { it.startsWith("$o ") }.map { it.substringAfter(' ') } }

    // ---- Finding such a site --------------------------------------------

    /** The page has loaded: is it, or a frame in it, nothing but a few words? */
    fun look(tab: Tab, view: WebView) = view.evaluateJavascript("(() => { const out = []; ${each("out.push([ url, text ]);")} return out; })()") { answer ->
        val found = runCatching { JSONArray(answer) }.getOrNull() ?: return@evaluateJavascript
        val agent = view.settings.userAgentString
        for (i in 0 until found.length()) {
            val url = found.getJSONArray(i).getString(0)
            val text = found.getJSONArray(i).getString(1)
            // What was fetched here is what the site has to say.
            if (!url.startsWith("http") || url in tab.unnamed) continue
            Tabs.work({ learn(url, text, agent) }) { yes -> if (yes && tab.view == view) again(tab, view, url, text) }
        }
    }

    /** Runs `then` with the `url` and `text` of every document that has nothing but a few words. */
    private fun each(then: String) = """const look = w => { try {
        const d = w.document, url = d.URL.split('#')[0], text = d.body ? d.body.textContent.trim() : '';
        if (text && text.length <= 200 && d.contentType === 'text/html' && !d.body.childElementCount && !d.scripts.length) { $then }
        for (let i = 0; i < w.frames.length; i++) look(w.frames[i]);
    } catch {} }; look(window);"""

    /**
     * Do the words depend on the header alone? Asks for the bare address, with
     * the header and without: what follows the `?` might do something twice.
     */
    @Synchronized
    fun learn(url: String, text: String, agent: String): Boolean {
        // Two tabs may find it at once.
        if (text in known(url)) return true
        val bare = url.substringBefore('?')
        if (asked.size > 500) asked.clear()
        if (!asked.add("$bare $text")) return false
        return runCatching {
            val named = open(bare, mapOf("User-Agent" to agent, "Accept" to "text/html", "X-Requested-With" to App.it.packageName))
            if (words(named) != text) return false
            val unnamed = open(bare, mapOf("User-Agent" to agent, "Accept" to "text/html"))
            val differs = unnamed.responseCode in 300..399 || unnamed.responseCode == 200 && '<' in words(unnamed)
            if (differs) {
                Settings.update { copy(unnamed = this.unnamed + "${origin(url)} $text") }
                // To be learnt again should the user clear it.
                asked.remove("$bare $text")
            }
            differs
        }.getOrElse { asked.remove("$bare $text"); false }
    }

    private fun words(c: HttpURLConnection) = (if (c.responseCode >= 400) c.errorStream else c.inputStream)?.use { s ->
        val some = ByteArray(4096)
        var n = 0
        while (n < some.size) { val k = s.read(some, n, some.size - n); if (k < 0) break; n += k }
        String(some, 0, n, runCatching { charset(charsetOf(c.contentType)!!) }.getOrDefault(Charsets.UTF_8))
    }.orEmpty().trim()

    /** Loads it in place, so that "back" does not lead to the bare words. */
    private fun again(tab: Tab, view: WebView, url: String, text: String) {
        // A form is not sent again: it was not heard the first time.
        val to = if (tab.sent == url) url.substringBefore('?') else url
        view.evaluateJavascript("(() => { ${each("if (url === ${JSONObject.quote(url)} && text === ${JSONObject.quote(text)}) w.location.replace(${JSONObject.quote(to)});")} })()", null)
    }

    // ---- Loading its pages ----------------------------------------------

    /** Called by WebView on a background thread. `null` lets it load normally. */
    fun fetch(tab: Tab, r: WebResourceRequest): WebResourceResponse? {
        val url = r.url.toString()
        if (r.method != "GET" || !url.startsWith("http") || known(url).isEmpty()) return null
        val headers = r.requestHeaders.entries.associate { it.key.lowercase() to it.value }
        // A script of the page is asking, says so itself, and wants the answer as it is.
        if ("x-requested-with" in headers || headers["sec-fetch-dest"] == "empty") return null
        // Which cookies may go along from another site is for the engine to say.
        val from = if (r.isForMainFrame) headers["referer"] else tab.page
        if (headers["sec-fetch-site"] == "cross-site" || from != null && Stats.site(hostOf(from)) != Stats.site(hostOf(url))) return null
        val c = try { open(url, headers) } catch (_: Exception) { return null }
        return try { answer(tab, url, c) } catch (_: Exception) {
            c.disconnect()
            // It may have been heard, so do not ask again.
            WebResourceResponse("text/html", "utf-8", 504, "Gateway Timeout", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }
    }

    private fun answer(tab: Tab, url: String, c: HttpURLConnection): WebResourceResponse? {
        val code = c.responseCode
        keepCookies(url, c)
        // The engine asks for the password, and has it after that.
        if (code == 401) { c.disconnect(); return null }
        if (code in 300..399) {
            // The engine takes no redirect from us, so a page does it.
            val to = c.getHeaderField("Location")?.let { runCatching { URL(URL(url), it.trim()).toString() }.getOrNull() }
            c.disconnect()
            if (to == null || !to.startsWith("http") || tab.hops.incrementAndGet() > 20) { tab.hops.set(0); return null }
            tab.passing = url
            val page = "<!doctype html><script>location.replace(${JSONObject.quote(to)})</script>"
            return WebResourceResponse("text/html", "utf-8", 200, "OK", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(page.toByteArray()))
        }
        tab.hops.set(0)
        if (tab.passing == url) tab.passing = null
        tab.unnamed += url
        val body = (if (code >= 400) c.errorStream else c.inputStream) ?: ByteArrayInputStream(ByteArray(0))
        val headers = c.headerFields.filterKeys { it != null && it.lowercase() !in own }.mapValues { it.value.joinToString(", ") }
        val mime = c.contentType?.substringBefore(';')?.trim()?.ifEmpty { null } ?: "text/html"
        return WebResourceResponse(mime, charsetOf(c.contentType), code, c.responseMessage.orEmpty().ifBlank { "OK" }, headers, body)
    }
    /** Said in another way, or no longer true of what we pass on. */
    private val own = setOf("content-type", "content-length", "content-encoding", "transfer-encoding", "connection", "keep-alive", "set-cookie")

    private fun charsetOf(type: String?) = type?.let { Regex("charset=\"?([\\w.:-]+)", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1) }

    /** Connected, but nothing asked yet. */
    private fun open(url: String, headers: Map<String, String>): HttpURLConnection {
        val c = (Net.proxy?.let { URL(url).openConnection(it) } ?: URL(url).openConnection()) as HttpURLConnection
        c.instanceFollowRedirects = false
        c.connectTimeout = 15_000
        c.readTimeout = 120_000
        c.useCaches = false
        headers.forEach { (k, v) -> if (k.lowercase() !in setOf("cookie", "accept-encoding", "host")) c.setRequestProperty(k, v) }
        if (headers.keys.none { it.equals("Accept-Language", true) }) c.setRequestProperty("Accept-Language", LocaleList.getDefault().toLanguageTags())
        CookieManager.getInstance().getCookie(url)?.let { c.setRequestProperty("Cookie", it) }
        c.connect()
        return c
    }

    private fun keepCookies(url: String, c: HttpURLConnection) = c.headerFields.entries.filter { it.key.equals("Set-Cookie", true) }
        .flatMap { it.value }.forEach { CookieManager.getInstance().setCookie(url, it) }
}
