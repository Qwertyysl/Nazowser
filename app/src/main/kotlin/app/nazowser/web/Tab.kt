package app.nazowser.web

import android.os.Bundle
import android.view.View
import android.webkit.WebChromeClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** What the page is playing. Times are in milliseconds. */
data class Media(
    val playing: Boolean, val title: String, val artist: String, val art: String,
    val position: Long, val duration: Long, val rate: Float, val video: Boolean,
    /** `SystemClock.elapsedRealtime` when `position` was true. */
    val at: Long,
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
    var media by mutableStateOf<Media?>(null)
    var desktop by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var fullscreen by mutableStateOf<View?>(null)
    var fullscreenDone: WebChromeClient.CustomViewCallback? = null
    var lastUsed = 0L

    var view: NazoWebView? by mutableStateOf(null)
    var saved: Bundle? = null

    /** Same as [url], readable from WebView's background threads. */
    @Volatile var page: String? = url.ifEmpty { null }
    /** Address of the page that opened this tab, until its first page is through. */
    @Volatile var popupOf: String? = null

    private val counter = AtomicInteger()
    /** What was blocked on this page, and how often. */
    val sites = ConcurrentHashMap<String, Int>()
    private val post = Runnable { blocked = counter.get() }

    /** Counts a blocked request; callable from any thread. */
    fun count(site: String) {
        counter.incrementAndGet()
        sites.merge(site, 1, Int::plus)
        Tabs.main.removeCallbacks(post)
        Tabs.main.postDelayed(post, 100)
    }
    fun resetCount() { counter.set(0); sites.clear(); post.run() }

    fun closePopup() = Tabs.main.post { Tabs.close(this, undo = false) }

    val shownTitle get() = if (home) "Laman utama" else title.ifBlank { hostOf(url).ifEmpty { url } }

    fun load(input: String) {
        home = false
        url = input
        page = input
        error = null
        Tabs.whenReady { Tabs.wake(this, restore = false).go(input) }
    }
    fun reload() { error = null; view?.reload() ?: load(url) }
    fun stop() = view?.stopLoading()

    /** Back in the page's history, or to the home screen from the first page. */
    fun back(): Boolean {
        if (fullscreen != null) { leaveFullscreen(); return true }
        if (home) return false
        if (canBack) view?.goBack() else { home = true; view?.onPause() }
        return true
    }
    fun forward() { if (home && url.isNotEmpty()) { home = false; if (error == null) Tabs.whenReady { Tabs.wake(this).onResume() } } else view?.goForward() }
    fun goHome() { home = true }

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
    fun control(cmd: String, extra: String = "") { view?.bridge?.send("""{"t":"control","cmd":"$cmd"$extra}""") }
}
