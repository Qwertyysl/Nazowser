package app.nazowser.web

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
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
import app.nazowser.core.Start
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

    /** Pages kept in memory behind the one on screen, by how much the device has. */
    private var idleLimit = 3
    private lateinit var system: ActivityManager
    /** Android is about to stop apps to get memory. */
    private val short get() = ActivityManager.MemoryInfo().also(system::getMemoryInfo).run { lowMemory || availMem < threshold * 5 / 4 }
    /** Set up with the first page, as it starts the engine. */
    private val workers by lazy { watchServiceWorkers() }
    private var nextId = 1L
    /** The activity on screen, if any. */
    var activity: Context? = null; private set
    var visible = false; private set
    /** The process has just begun, whatever Android remembers of the activity. */
    var fresh = true

    /** What can be seen: the current tab and, behind a window, the pages it came from. */
    val front get() = generateSequence(current) { it.under }.take(8).toList()

    val playing: Tab? get() = list.find { it.media?.playing == true }

    fun init(app: App) {
        this.app = app
        system = app.getSystemService(ActivityManager::class.java)
        // Android counts less than what is sold: a phone "with 4 GB" has some 3.6.
        idleLimit = when ((ActivityManager.MemoryInfo().also(system::getMemoryInfo).totalMem shr 30).toInt()) { in 0..1 -> 2; 2 -> 3; in 3..4 -> 5; in 5..7 -> 8; else -> 12 }
        val saved = Db.tabs()
        list += saved.map { Tab(it.id, it.url, it.title) }
        nextId = (saved.maxOfOrNull { it.id } ?: 0) + 1
        val last = Settings.mark("tab")
        val left = list.find { it.id == last }
        // Someone who left from the home screen comes back to it.
        select(if (Settings.mark("home") == 1L) left?.also { it.home = true } ?: add(Tab(nextId++)) else left ?: list.lastOrNull() ?: add(Tab(nextId++)))
        // Scripts are fixed when a page view is made, so settings that change
        // them need new ones.
        scope.launch {
            Settings.flow.map { p -> listOf(p.blocking, p.allowed, p.skipCategories.isEmpty(), p.background, p.hardwareVideo, p.saver, p.darkPages, p.smartKeyboard, p.usual, p.logins) }
                .distinctUntilChanged().drop(1).collect {
                    list.filter { it != current && it.media?.playing != true }.forEach(::sleep)
                    current.view?.refresh()
                }
        }
        scope.launch { Settings.flow.map { p -> p.accent to p.dynamicColor }.distinctUntilChanged().drop(1).collect { list.forEach { it.view?.recolour() } } }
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

    /** What the user wants to see when the app is started again. The other tabs stay. */
    fun start() {
        val p = Settings.now
        if (p.start == Start.CONTINUE || playing != null) return
        if (p.start == Start.HOME || p.startPage.isEmpty()) { open(); return }
        // The same tab each time, or they would pile up.
        val old = list.find { it.id == Settings.mark("startTab") }
        if (old != null) { select(old); old.load(p.startPage) } else Settings.mark("startTab", open(p.startPage).id)
    }

    /** A tab whose page view exists right away, for a window a page opens. */
    fun popup(opener: Tab, floating: Boolean): Tab {
        val tab = add(Tab(nextId++), list.indexOf(opener) + 1)
        tab.popupOf = opener.url
        tab.opener = opener
        tab.floating = floating
        tab.home = false
        // Current first, so that making room does not take its page away.
        select(tab)
        wake(tab, restore = false)
        // The opener may write into it without ever loading a page.
        tab.painted = true
        sync()
        return tab
    }

    fun select(tab: Tab) {
        val old = current
        if (old != tab && old.fullscreen != null) old.leaveFullscreen()
        current = tab
        Prompts.dialog.value?.let { if (it.tab !in front) Prompts.dropDialog(it.tab) }
        tab.lastUsed = System.nanoTime()
        Settings.mark("tab", tab.id)
        sync()
        limit()
    }

    /**
     * Runs the page on screen and the one that plays, and rests all others.
     * The one place that decides this: a page left resting, or gone because
     * Android took its process, would be a blank screen.
     */
    fun sync() {
        fun missing(it: Tab) = visible && it in front && !it.home && it.view == null && it.error == null && it.url.isNotEmpty()
        // The current page last, so that it is not the one to make room.
        front.asReversed().filter(::missing).forEach { whenReady { if (missing(it)) { wake(it); sync() } } }
        // What is behind a window goes on too: pages wait for the windows they open.
        val seen = front
        list.forEach {
            val view = it.view ?: return@forEach
            val plays = it.media?.playing == true && (visible || Settings.now.background)
            if (plays || visible && it in seen && !it.home) view.onResume() else view.onPause()
        }
    }

    /** The network is back: load the page that failed without it. */
    fun reconnected() { current.run { if (!home && offline && error != null) reload() } }

    fun close(tab: Tab, undo: Boolean = true) {
        val at = list.indexOf(tab)
        if (at < 0) return
        sleep(tab)
        list.removeAt(at)
        list.forEach { if (it.opener == tab) it.opener = null }
        closed = if (undo && tab.url.isNotEmpty()) at to tab else null
        if (tab == current) select(tab.opener?.takeIf { it in list } ?: list.getOrNull(at) ?: list.lastOrNull() ?: add(Tab(nextId++)))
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

    fun save() {
        Settings.mark("home", if (current.home) 1 else 0)
        Db.saveTabs(list.filter { it.url.isNotEmpty() }.map { SavedTab(it.id, it.url, it.title) })
    }

    // ---- Memory ---------------------------------------------------------

    /** Makes sure the tab has a page view, restoring what it had. */
    fun wake(tab: Tab, restore: Boolean = true): NazoWebView {
        tab.view?.let { return it }
        workers
        val view = NazoWebView(Around(activity ?: app), tab)
        tab.view = view
        val state = tab.saved
        tab.saved = null
        tab.painted = false
        view.installScripts(tab.url)
        if (state != null && view.restoreState(state) != null) Unit
        else if (restore) { tab.loading = true; view.go(tab.url) }
        limit()
        return view
    }

    /** Frees a tab's page but remembers where it was. */
    private fun sleep(tab: Tab) {
        Prompts.dropDialog(tab)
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

    private fun limit(keep: Int = if (short) 1 else idleLimit) {
        // A page that opened a window still talks to it, and gives a new one
        // its contents: without that it would stay blank.
        val openers = list.mapNotNull { t -> t.opener.takeIf { t.view != null || t == current } }
        val idle = list.filter { it.view != null && it.media?.playing != true && it !in openers && it !in front && !it.written }.sortedByDescending { it.lastUsed }
        idle.drop(keep).forEach(::sleep)
    }

    fun trim(level: Int) {
        // Leaving the screen is no reason to drop pages: people switch apps all day.
        when {
            level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> limit()
            level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> limit(0)
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> limit(if (short) 0 else idleLimit / 2)
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> limit(1)
        }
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
        sync()
        PlaybackService.sync()
    }

    /** The browser left the screen: stop everything that is not playing. */
    fun hidden() {
        visible = false
        sync()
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
