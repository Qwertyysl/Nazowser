package app.nazowser.web

import android.content.Context
import android.content.MutableContextWrapper
import android.net.Uri
import android.os.SystemClock
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import app.nazowser.App
import app.nazowser.core.Db
import app.nazowser.core.Login
import app.nazowser.core.Logins
import app.nazowser.core.Settings
import app.nazowser.core.Stats
import app.nazowser.core.tr
import org.json.JSONObject

/**
 * What is kept for the site whose sign-in form is on the page. The page is not
 * told that there is anything; it gets a name and password only when the user
 * taps one, and only the page that came from exactly that site.
 */
class SignIn(val id: String, val logins: List<Login>, private val reply: JavaScriptReplyProxy?) {
    fun pick(l: Login) {
        // Filled in, it is not seen being typed; pictures of the site are private from here on.
        Blocker.signedIn(hostOf(l.site))
        runCatching { reply?.postMessage(message(l)) }
        Logins.save(l.copy(at = System.currentTimeMillis()))
    }

    /** `enter`: also press the button that signs in. */
    internal fun message(l: Login) =
        JSONObject().put("t", "login").put("id", id).put("user", l.user).put("word", l.word).put("enter", Settings.now.enterLogins).toString()

    /** Asked once the user is in. `old`: what it would replace. */
    class Keep(val login: Login, val old: Login?)
    /** Typed into a form, and not known yet whether it was right. */
    class Typed(val login: Login, val at: Long = SystemClock.elapsedRealtime())

    companion object {
        /** From `keyboard.js`. `origin` is the engine's word; nothing else is trusted. */
        fun heard(tab: Tab, view: NazoWebView, m: JSONObject, origin: Uri, reply: JavaScriptReplyProxy?) {
            if (!Settings.now.logins) return
            val site = origin.toString()
            when (m.optString("t")) {
                "login-at" -> {
                    val id = m.optString("id").take(60)
                    tab.signIn = null
                    tab.signingIn = id
                    Logins.load { k ->
                        if (tab.signingIn != id || tab.view != view) return@load
                        tab.signIn = k.all.filter { it.site == site }.sortedByDescending { it.at }.takeIf { it.isNotEmpty() }?.let { SignIn(id, it, reply) }
                    }
                }
                "login-gone" -> if (tab.signingIn == m.optString("id")) { tab.signingIn = ""; tab.signIn = null }
                "login" -> {
                    val word = m.optString("word")
                    val user = m.optString("user").trim()
                    if (word.isNotEmpty() && word.length <= 500 && user.length <= 300) tab.typed = Typed(Login(site, user, word))
                }
                "login-in" -> ask(tab)
            }
        }

        /** A page is there. One that asks for the password again did not take it. */
        fun settle(tab: Tab) {
            if (tab.typed == null && tab.keep == null) return
            val view = tab.view ?: return
            if (tab.status >= 400) { tab.typed = null; return }
            view.evaluateJavascript("[ ...document.querySelectorAll('input[type=password]') ].some(e => e.getClientRects().length)") {
                if (it == "true") { tab.typed = null; tab.keep = null } else ask(tab)
            }
        }

        private fun ask(tab: Tab) {
            val t = tab.typed ?: return
            tab.typed = null
            if (SystemClock.elapsedRealtime() - t.at > 180_000) return
            // Somewhere else by now: nobody can tell whether that sign-in was taken.
            if (Stats.site(hostOf(tab.url)) != Stats.site(hostOf(t.login.site))) return
            Logins.load { k -> tab.keep = question(k, t.login) }
        }

        /** Null when there is nothing to ask. */
        fun question(k: Logins.Kept, new: Login): Keep? {
            if (new.site in k.never || k.broken) return null
            val here = k.all.filter { it.site == new.site }
            // Some sites ask for the name on a page before.
            val old = here.find { it.user == new.user } ?: here.singleOrNull().takeIf { new.user.isEmpty() }
            if (old?.word == new.word || new.user.isEmpty() && here.any { it.word == new.word }) return null
            return Keep(if (old != null) new.copy(user = old.user) else new, old)
        }

        fun answer(tab: Tab, keep: Keep, yes: Boolean) {
            tab.keep = null
            if (!yes) return
            Logins.save(keep.login) { ok ->
                Prompts.message.value = if (ok) tr("Password saved, in this app only", "Kata laluan disimpan, dalam app ini sahaja") else tr("The password could not be saved", "Kata laluan tak dapat disimpan")
            }
            // It may have been learnt as something usually typed, and those are in the phone's backup.
            Db.forgetInput(keep.login.site, keep.login.user)
        }
    }
}

/**
 * What a page view lives in. While the app keeps the passwords, the phone's own
 * autofill, often one that sends them to an account, hears nothing of the forms.
 */
class Around(base: Context) : MutableContextWrapper(base) {
    override fun getSystemService(name: String): Any? = if (name == "autofill" && Settings.now.logins && spared) null else super.getSystemService(name)

    companion object {
        /** False on engines from before 2020, which crash without it. `NazoWebView` then tells it nothing. */
        private val spared by lazy { (WebViewCompat.getCurrentWebViewPackage(App.it)?.versionName?.substringBefore('.')?.toIntOrNull() ?: 999) >= 83 }
    }
}
