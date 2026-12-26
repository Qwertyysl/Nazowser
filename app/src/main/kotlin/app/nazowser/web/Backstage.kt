package app.nazowser.web

import android.app.Activity
import android.app.Presentation
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import app.nazowser.App
import app.nazowser.core.Settings

/**
 * Where a page that plays waits while something else is on the screen.
 *
 * Chromium takes a page for hidden as soon as its view is in no window, and
 * pauses the video then. So the view goes from one window straight into
 * another: behind the app's own screen, or, once that is swiped away, on a
 * display of its own that nobody sees and nothing is drawn for.
 */
object Backstage {
    private var home: Activity? = null
    private var behind: FrameLayout? = null
    private var display: VirtualDisplay? = null
    private var window: Presentation? = null
    private var alone: FrameLayout? = null

    /** To be called once the activity has its content, which would replace this. */
    fun open(activity: Activity) {
        home = activity
        behind = FrameLayout(activity).also {
            // Neither drawn nor touched, and yet in the window.
            it.visibility = View.INVISIBLE
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            activity.addContentView(it, ViewGroup.LayoutParams(-1, -1))
        }
        alone?.pages()?.forEach { move(it, behind!!) }
        strike()
    }

    /** The activity is about to go, and its window with it. */
    fun close(activity: Activity) {
        if (home != activity) return
        val left = behind?.pages().orEmpty()
        home = null
        behind = null
        left.filter { it.playing && Settings.now.background }.forEach(::keep)
    }

    /** Takes a page off the screen. One that plays must not be without a window in between. */
    fun leave(view: View) {
        if (view is NazoWebView && view.playing) keep(view) else (view.parent as? ViewGroup)?.removeView(view)
    }

    /** Sees to it that the page is in some window. */
    fun keep(view: NazoWebView) {
        val to = behind ?: build() ?: return
        if (view.parent !== to) move(view, to)
    }

    private fun move(view: View, to: FrameLayout) {
        // At the size it had, or the page would be laid out anew twice.
        val size = FrameLayout.LayoutParams(view.width.takeIf { it > 0 } ?: -1, view.height.takeIf { it > 0 } ?: -1)
        (view.parent as? ViewGroup)?.removeView(view)
        to.addView(view, size)
    }

    private fun build(): FrameLayout? = alone ?: runCatching {
        val m = App.it.resources.displayMetrics
        // Without a surface it is switched off: no picture is made.
        val d = App.it.getSystemService(DisplayManager::class.java)
            .createVirtualDisplay("Nazowser", m.widthPixels, m.heightPixels, m.densityDpi, null, DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY)
        display = d
        val frame = FrameLayout(App.it)
        window = Presentation(App.it, d.display).apply { setContentView(frame); show() }
        frame.also { alone = it }
    }.onFailure { Log.w("Nazowser", "no place to play on", it); strike() }.getOrNull()

    private fun strike() {
        runCatching { window?.dismiss() }
        display?.release()
        window = null
        display = null
        alone = null
    }

    private fun FrameLayout.pages() = (0 until childCount).map(::getChildAt).filterIsInstance<NazoWebView>()
}
