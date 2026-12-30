package app.nazowser.web

import android.os.Bundle
import android.view.View
import android.webkit.WebChromeClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.nazowser.core.tr
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.concurrent.atomic.AtomicLong

/** What the page is playing. Times are in milliseconds. */
data class Media(
    val playing: Boolean, val title: String, val artist: String, val art: String,
    val position: Long, val duration: Long, val rate: Float, val video: Boolean,
    /** `SystemClock.elapsedRealtime` when `position` was true. */
    val at: Long,
    /** Neither muted nor turned down to nothing. */
    val loud: Boolean = true,
)

/**
 * A tab. Its page lives in a WebView only while it is in use; otherwise just
 * the address, title and WebView's own back/forward state are kept.
 */
class Tab(val id: Long, url: String = "", title: String = "") {
    /** Address to show; empty on the home screen. */
    var url by mutableStateOf(url)
    var title by mutableStateOf(title)
    /** The home screen covers the page. */
    var home by mutableStateOf(url.isEmpty())
    var progress by mutableFloatStateOf(1f)
    var loading by mutableStateOf(false)
    var canBack by mutableStateOf(false)
    var canForward by mutableStateOf(false)
    var blocked by mutableIntStateOf(0); private set
    /** Pictures that came smaller on this page, and the bytes that is known to have saved. */
    var light by mutableIntStateOf(0); private set
    var spared by mutableLongStateOf(0L); private set
    /** Pictures the saver could have made smaller but did not, and mostly why. */
    var full by mutableIntStateOf(0); private set
    var why by mutableIntStateOf(0); private set
    var media by mutableStateOf<Media?>(null)
    var desktop by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    /** The page did not load because of the connection, so try when it is back. */
    var offline = false
    /** Something of the page can be seen. */
    var painted by mutableStateOf(false)
    /** Address already tried again by itself after a failure. */
    var retried: String? = null
    /** Address of the page now loading when a form was posted to it. */
    @Volatile var sent: String? = null
    /** Documents of this page that [Unnamed] fetched. */
    val unnamed: MutableSet<String> = ConcurrentHashMap.newKeySet()
    /** Address that only led on to another, and how many did so in a row. */
    @Volatile var passing: String? = null
    val hops = AtomicInteger()
    /** HTTP status of the page now loading, when it is an error. */
    var status = 0
    var fullscreen by mutableStateOf<View?>(null)
    var fullscreenDone: WebChromeClient.CustomViewCallback? = null
    var lastUsed = 0L

    var view: NazoWebView? by mutableStateOf(null)
    /** For the field the user is in, when they have typed the same there before. */
    var usual by mutableStateOf<Usual?>(null)
    /** For the sign-in form on the page, when something is kept for its site. */
    var signIn by mutableStateOf<SignIn?>(null)
    /** That form, also while what is kept is being looked up. */
    var signingIn = ""
    var typed: SignIn.Typed? = null
    var keep by mutableStateOf<SignIn.Keep?>(null)
    /** What was found more than once in the list on the page. */
    var twice by mutableStateOf<Twice?>(null)
    /** Asked of pages that list items, once they are loaded. */
    var said by mutableStateOf<Twice.Companion.Said?>(null)
    /** The colour the page wants around it. */
    var tint by mutableStateOf<Tint?>(null)
    var saved: Bundle? = null

    /** Same as [url], readable from WebView's background threads. */
    @Volatile var page: String? = url.ifEmpty { null }
    /** Address of the page that opened this tab, until its first page is through. */
    @Volatile var popupOf: String? = null
    /** The tab whose page opened this one; "back" returns to it. */
    var opener: Tab? by mutableStateOf(null)
    /** Shown as a window over its opener, as a desktop browser would, instead of in its place. */
    var floating by mutableStateOf(false)
    /** Its page was written by another and has no address to be loaded from again. */
    val written get() = opener != null && !home && (url.isEmpty() || url.startsWith("about:"))
    /** The tab seen behind this window; `null` for one that fills the screen. */
    val under get() = if (floating) opener else null

    private val counter = AtomicInteger()
    /** What was blocked on this page, and how often. */
    val sites = ConcurrentHashMap<String, Int>()
    private val lighter = AtomicInteger()
    private val bytes = AtomicLong()
    private val left = AtomicIntegerArray(5)
    private val post = Runnable {
        blocked = counter.get(); light = lighter.get(); spared = bytes.get()
        full = (1 until left.length()).sumOf(left::get)
        why = if (full == 0) 0 else (1 until left.length()).maxBy(left::get)
    }

    /** Counts a blocked request; callable from any thread. */
    fun count(site: String) {
        counter.incrementAndGet()
        sites.merge(site, 1, Int::plus)
        show()
    }
    /** Counts a picture that came smaller; callable from any thread. */
    fun lighten(saved: Long) {
        lighter.incrementAndGet()
        bytes.addAndGet(saved)
        show()
    }
    /** Counts a picture that came in full, and why, as in `Kept` of `rust/src/saver.rs`; callable from any thread. */
    fun leave(reason: Int) {
        if (reason !in 1 until left.length()) return
        left.incrementAndGet(reason)
        show()
    }
    private fun show() {
        Tabs.main.removeCallbacks(post)
        Tabs.main.postDelayed(post, 100)
    }
    fun resetCount() { counter.set(0); sites.clear(); lighter.set(0); bytes.set(0); repeat(left.length()) { left.set(it, 0) }; post.run() }

    fun closePopup() = Tabs.main.post { Tabs.close(this, undo = false) }

    val shownTitle get() = if (home) tr("Home", "Laman utama") else title.ifBlank { hostOf(url).ifEmpty { url } }

    fun load(input: String) {
        // Do not show the page from before as if it were the new one.
        if (home) painted = false
        home = false
        url = input
        page = input
        error = null
        loading = true
        progress = 0f
        Tabs.whenReady { Tabs.wake(this, restore = false).go(input); Tabs.sync() }
    }
    fun reload() {
        error = null
        loading = true
        val v = view
        if (v == null || v.url?.startsWith("chrome-error:") == true) load(url) else v.reload()
    }
    fun stop() { view?.stopLoading(); loading = false }

    /** Back in the page's history, or to the home screen from the first page. */
    fun back(): Boolean {
        if (fullscreen != null) { leaveFullscreen(); return true }
        if (home) return false
        if (canBack) view?.goBack()
        else if (opener != null) Tabs.close(this)
        else goHome()
        return true
    }
    fun forward() { if (home && url.isNotEmpty()) { home = false; Tabs.sync() } else view?.goForward() }
    fun goHome() { home = true; Tabs.sync() }

    fun leaveFullscreen() {
        fullscreen = null
        fullscreenDone?.onCustomViewHidden()
        fullscreenDone = null
    }

    fun toggleDesktop() {
        desktop = !desktop
        view?.applyIdentity()
        view?.reload()
    }

    /** `cmd`: play, pause, seek (`to`), skip (`by`). */
    fun control(cmd: String, extra: String = "") {
        if (cmd == "play") view?.rouse()
        view?.bridge?.send("""{"t":"control","cmd":"$cmd"$extra}""")
    }
}
