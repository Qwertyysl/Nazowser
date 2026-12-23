package app.nazowser.web

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.nazowser.App
import app.nazowser.core.Db
import app.nazowser.core.Net
import app.nazowser.core.SavedTab
import app.nazowser.core.Settings
import app.nazowser.media.PlaybackService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * All open tabs. Belongs to the process, not to the activity, so that audio
 * can go on after the browser is swiped away.
 */
object Tabs {
    val main = Handler(Looper.getMainLooper())
    private val scope: CoroutineScope = MainScope()
    private lateinit var app: App

    val list = mutableStateListOf<Tab>()
    var current by mutableStateOf(Tab(0)); private set
    /** The tab closed last, for "undo". */
    var closed by mutableStateOf<Pair<Int, Tab>?>(null)

    /** Pages kept in memory at once, by how much the device has. */
    private var liveLimit = 3
    /** Set up with the first page, as it starts the engine. */
    private val workers by lazy { watchServiceWorkers() }
    private var nextId = 1L
    /** The activity on screen, if any. */
    private var activity: Context? = null
    var visible = false; private set

    val playing: Tab? get() = list.find { it.media?.playing == true }

    fun init(app: App) {
        this.app = app
        val memory = ActivityManager.MemoryInfo().also { app.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        liveLimit = when (memory.totalMem shr 30) { in 0..2 -> 1; in 3..4 -> 2; in 5..7 -> 3; else -> 5 }
        val saved = if (Settings.now.restoreTabs) Db.tabs() else emptyList()
        list += saved.map { Tab(it.id, it.url, it.title) }
        nextId = (saved.maxOfOrNull { it.id } ?: 0) + 1
        val last = Settings.mark("tab")
        select(list.find { it.id == last } ?: list.lastOrNull() ?: add(Tab(nextId++)))
        // Scripts are fixed when a page view is made, so settings that change
        // them need new ones.
        scope.launch {
            Settings.flow.map { p -> listOf(p.blocking, p.allowed, p.skipCategories.isEmpty(), p.background, p.hardwareVideo, p.saver, p.darkPages) }
                .distinctUntilChanged().drop(1).collect {
                    list.filter { it != current && it.media?.playing != true }.forEach(::sleep)
                    current.view?.refresh()
                }
        }
    }

    private fun add(tab: Tab, at: Int = list.size): Tab { list.add(at.coerceIn(0, list.size), tab); return tab }

    fun whenReady(block: () -> Unit) {
        if (Blocker.ready.isCompleted && Net.ready.isCompleted) return block()
        scope.launch { Blocker.ready.await(); Net.ready.await(); block() }
    }

    /** Opens a tab: the home screen, or `url`. */
    fun open(url: String = "", background: Boolean = false): Tab {
        // One empty tab is enough.
        val spare = if (url.isEmpty() || !background) list.find { it.home && it.url.isEmpty() } else null
        val tab = spare ?: add(Tab(nextId++), list.indexOf(current) + 1)
        if (!background) select(tab)
        if (url.isNotEmpty()) tab.load(url)
        save()
        return tab
    }

    /** A tab whose page view exists right away, for a window a page opens. */
    fun popup(opener: String): Tab {
        val tab = add(Tab(nextId++), list.indexOf(current) + 1)
        tab.popupOf = opener
        tab.home = false
        wake(tab, restore = false)
        select(tab)
        return tab
    }

    fun select(tab: Tab) {
        val old = current
        if (old != tab) {
            capture(old)
            if (old.media?.playing != true) old.view?.onPause()
            if (old.fullscreen != null) old.leaveFullscreen()
        }
        current = tab
        tab.lastUsed = System.nanoTime()
        Settings.mark("tab", tab.id)
        if (tab.url.isNotEmpty() && !tab.home) whenReady { if (tab == current) wake(tab).onResume() }
        limit()
    }

    fun close(tab: Tab, undo: Boolean = true) {
        val at = list.indexOf(tab)
        if (at < 0) return
        sleep(tab)
        list.removeAt(at)
        closed = if (undo && tab.url.isNotEmpty()) at to tab else null
        if (tab == current) select(list.getOrNull(at) ?: list.lastOrNull() ?: add(Tab(nextId++)))
        save()
    }
    fun undoClose() {
        val (at, tab) = closed ?: return
        closed = null
        select(add(tab, at))
        save()
    }
    fun closeAll() {
        list.toList().forEach(::sleep)
        list.clear()
        closed = null
        select(add(Tab(nextId++)))
        save()
    }
    fun move(from: Int, to: Int) {
        if (from in list.indices && to in list.indices) list.add(to, list.removeAt(from))
    }

    fun save() = Db.saveTabs(list.filter { it.url.isNotEmpty() }.map { SavedTab(it.id, it.url, it.title) })

    // ---- Memory ---------------------------------------------------------

    /** Makes sure the tab has a page view, restoring what it had. */
    fun wake(tab: Tab, restore: Boolean = true): NazoWebView {
        tab.view?.let { return it }
        workers
        val view = NazoWebView(MutableContextWrapper(activity ?: app), tab)
        tab.view = view
        val state = tab.saved
        tab.saved = null
        view.installScripts(tab.url)
        if (state != null && view.restoreState(state) != null) Unit
        else if (restore) view.go(tab.url)
        limit()
        return view
    }

    /** Frees a tab's page but remembers where it was. */
    private fun sleep(tab: Tab) {
        val view = tab.view ?: return
        val state = Bundle()
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SAVE_STATE)) WebViewCompat.saveState(view, state, 256 * 1024, true)
        else view.saveState(state)
        tab.saved = state.takeUnless { it.isEmpty }
        tab.view = null
        tab.media = null
        tab.loading = false
        tab.fullscreen = null
        view.dispose()
        if (playing == null) PlaybackService.sync()
    }

    private fun limit(keep: Int = liveLimit) {
        val idle = list.filter { it.view != null && it != current && it.media?.playing != true }.sortedByDescending { it.lastUsed }
        idle.drop((keep - 1).coerceAtLeast(0)).forEach(::sleep)
    }

    fun trim(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) limit(1)
        else if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) limit(2)
    }

    /** Keeps a small picture of the page for the tab overview. */
    fun capture(tab: Tab) {
        val v = tab.view ?: return
        if (tab.home || v.width == 0 || v.height == 0) return
        val w = 320
        val scale = w / v.width.toFloat()
        val bitmap = Bitmap.createBitmap(w, (minOf(v.height, v.width * 5 / 4) * scale).toInt().coerceAtLeast(1), Bitmap.Config.RGB_565)
        Canvas(bitmap).run { scale(scale, scale); translate(-v.scrollX.toFloat(), -v.scrollY.toFloat()); v.draw(this) }
        tab.preview = bitmap
    }

    // ---- Activity -------------------------------------------------------

    fun attach(context: Context) {
        activity = context
        list.forEach { it.view?.base(context) }
    }
    fun detach(context: Context) {
        if (activity != context) return
        activity = null
        list.forEach { it.view?.base(app) }
    }

    fun shown() {
        visible = true
        if (!current.home) current.view?.onResume()
        PlaybackService.sync()
    }

    /** The browser left the screen: stop everything that is not playing. */
    fun hidden() {
        visible = false
        val keep = if (Settings.now.background) playing else null
        list.forEach { if (it != keep) it.view?.onPause() }
        save()
        Blocker.flush()
        CookieManager.getInstance().flush()
        PlaybackService.sync()
    }

    fun onMedia(tab: Tab, media: Media?) {
        if (tab.view == null) return
        // Only one tab plays at a time.
        if (media?.playing == true) list.filter { it != tab && it.media?.playing == true }.forEach { it.control("pause") }
        tab.media = media
        PlaybackService.sync()
    }

    /** Runs in the background, then replies on the main thread. */
    fun <T> work(job: () -> T, done: (T) -> Unit) { scope.launch { done(withContext(Dispatchers.IO) { job() }) } }
}
