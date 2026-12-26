package app.nazowser.web

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs

/**
 * Pulling a page down to load it again. The engine tells when a pull goes past
 * the top: only it knows whether the page, or a box in it, still had something
 * to scroll. From then on the finger moves the mark instead of the page.
 */
class Pull(private val near: Float, private val reach: Float, private val allowed: () -> Boolean, private val refresh: () -> Unit) {
    /** How far the mark is out; at 1 letting go loads the page. */
    var drawn by mutableFloatStateOf(0f); private set
    var held by mutableStateOf(false); private set
    /** Loading, until the screen says it is done. */
    var busy by mutableStateOf(false)

    enum class Touch { PAGE, TAKEN, OURS }
    private var able = false
    private var x0 = 0f
    private var y0 = 0f
    private var x = 0f
    private var y = 0f
    private var from = 0f
    private var over = 0f

    fun down(x: Float, y: Float) {
        able = !busy && allowed()
        held = false
        drawn = 0f
        over = 0f
        x0 = x; y0 = y; this.x = x; this.y = y
    }

    /** The page moved, or another finger came: this is no pull. */
    fun no() { if (!held) able = false }

    /** The engine had `by` left over that nothing could scroll. */
    fun past(by: Float) {
        if (!able || held) return
        over += by
        val down = y - y0
        // Where much less was left over than the finger went, something did
        // scroll. The engine's word comes a little after the finger.
        if (down <= 0 || down > over + near || abs(x - x0) > down) return
        held = true
        from = y
    }

    /** Whose is this move? `TAKEN` just once, for the page to be told that it lost the finger. */
    fun move(x: Float, y: Float): Touch {
        val was = drawn
        this.x = x; this.y = y
        if (!held) return Touch.PAGE
        val first = able
        able = false
        drawn = ((y - from) / reach).coerceIn(0f, 1.6f)
        ready = drawn >= 1f
        crossed = ready && was < 1f
        return if (first) Touch.TAKEN else Touch.OURS
    }
    private var ready = false
    /** The last move brought it far enough. */
    var crossed = false; private set

    /** `true` when the page must not see the finger go. */
    fun up(cancelled: Boolean = false): Boolean {
        val ours = held && !able
        val go = ours && ready && !cancelled
        held = false; able = false; ready = false; crossed = false
        if (go) { busy = true; refresh() }
        drawn = 0f
        return ours
    }
}
