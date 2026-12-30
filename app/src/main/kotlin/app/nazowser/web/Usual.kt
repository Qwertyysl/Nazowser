package app.nazowser.web

import android.net.Uri
import android.webkit.WebView
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import app.nazowser.core.Db
import app.nazowser.core.Settings
import app.nazowser.core.tr
import org.json.JSONObject
import java.util.concurrent.Callable

/**
 * What the user usually types in the field they are in. Talks to
 * `assets/js/keyboard.js`; nothing it says is trusted. The page is told that
 * there is something, never what, until the user picks it.
 */
class Usual(private val site: String, private val key: String, private val id: String, private val reply: JavaScriptReplyProxy?, all: List<String>) {
    private var all by mutableStateOf(all)
    private var text by mutableStateOf<String?>(null)
    private var typed by mutableStateOf(false)

    val shown: List<String> get() = matching(all, text ?: return emptyList(), typed)

    fun pick(value: String) = send(JSONObject().put("t", "fill").put("text", value))
    fun forget(value: String) {
        all = all - value
        Db.forgetInput(site, key, value)
        Prompts.message.value = tr("\u201c$value\u201d will not be suggested here again", "\u201c$value\u201d takkan dicadangkan lagi di sini")
    }
    fun typed(text: String, typed: Boolean) { this.text = text; this.typed = typed }
    private fun send(m: JSONObject) { runCatching { reply?.postMessage(m.put("id", id).toString()) } }

    class Listener(private val view: NazoWebView, private val tab: Tab) : WebViewCompat.WebMessageListener {
        /** The field the user is in now, also while its words are being looked up. */
        private var at = ""

        override fun onPostMessage(web: WebView, message: WebMessageCompat, origin: Uri, isMainFrame: Boolean, reply: JavaScriptReplyProxy) {
            val text = message.data?.takeIf { it.length < 4000 } ?: return
            val m = runCatching { JSONObject(text) }.getOrNull() ?: return
            if (origin.scheme != "http" && origin.scheme != "https" || tab.view != view) return
            // Only that one was typed, never what.
            if (m.optString("t") == "secret") { Blocker.signedIn(origin.host.orEmpty()); Blocker.signedIn(hostOf(tab.url)); return }
            if (isMainFrame && m.optString("t").startsWith("login")) return SignIn.heard(tab, view, m, origin, reply)
            if (m.optString("t") == "zoom") return view.grow(m.optDouble("to"))
            if (!Settings.now.usual) return
            val site = origin.toString()
            val id = m.optString("id").take(60)
            val key = m.optString("key").take(80)
            when (m.optString("t")) {
                "at" -> {
                    at = id
                    tab.usual = null
                    // In turn after what was just learnt one row up.
                    Tabs.work({ Db.io.submit(Callable { Db.inputs(site, key) }).get() }) { all ->
                        if (all.isNullOrEmpty() || at != id || tab.view != view) return@work
                        tab.usual = Usual(site, key, id, reply, all).also { it.send(JSONObject().put("t", "known")) }
                    }
                }
                "text" -> if (at == id) tab.usual?.typed(m.optString("text"), m.optBoolean("typed"))
                "gone" -> if (at == id) { at = ""; tab.usual = null }
                "learn" -> m.optString("value").trim().takeIf { it.length in 1..100 && key.isNotEmpty() }?.let { Db.learnInput(site, key, it) }
            }
        }
    }

    companion object {
        /** Those that could still be meant: all of them until the user starts to type. */
        fun matching(all: List<String>, text: String, typed: Boolean) =
            all.filter { it != text.trim() && (!typed || it.startsWith(text.trimStart(), ignoreCase = true)) }.take(8)
    }
}
