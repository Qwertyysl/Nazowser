package app.nazowser

import app.nazowser.web.Pull
import app.nazowser.web.Pull.Touch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PullTest {
    private var loads = 0
    private var allowed = true
    private val pull = Pull(48f, 130f, { allowed }) { loads++ }

    @Test fun farEnoughLoads() {
        pull.down(100f, 10f)
        assertEquals(Touch.PAGE, pull.move(100f, 30f))
        pull.past(10f)
        assertEquals(Touch.TAKEN, pull.move(100f, 60f))
        assertEquals(Touch.OURS, pull.move(100f, 150f)); assertFalse(pull.crossed)
        assertEquals(Touch.OURS, pull.move(100f, 161f)); assertTrue(pull.crossed)
        pull.move(100f, 170f); assertFalse(pull.crossed)
        assertTrue(pull.up()); assertEquals(1, loads); assertTrue(pull.busy)
        // Not again while that one is on its way.
        pull.down(100f, 10f); pull.move(100f, 30f); pull.past(10f)
        assertEquals(Touch.PAGE, pull.move(100f, 300f)); assertFalse(pull.up()); assertEquals(1, loads)
    }

    @Test fun takingItBackDoesNot() {
        pull.down(0f, 0f); pull.move(0f, 20f); pull.past(10f); pull.move(0f, 200f); pull.move(0f, 60f)
        assertTrue(pull.up()); assertEquals(0, loads)
        pull.down(0f, 0f); pull.move(0f, 20f); pull.past(10f); pull.move(0f, 200f)
        assertTrue(pull.up(cancelled = true)); assertEquals(0, loads); assertEquals(0f, pull.drawn)
    }

    private fun page(what: Pull.() -> Unit) { pull.what(); assertEquals(Touch.PAGE, pull.move(0f, 400f)); assertFalse(pull.up()); assertEquals(0, loads) }

    @Test fun theRestIsThePages() {
        page { down(0f, 0f); move(0f, 30f) } // the page never came to its end
        page { down(0f, 0f); move(0f, 90f); past(5f) } // it scrolled first
        page { down(0f, 0f); move(40f, 20f); past(10f) } // sideways
        page { down(0f, 0f); move(0f, -20f); past(10f) } // up
        page { down(0f, 0f); move(0f, 20f); no(); past(10f) } // two fingers
        allowed = false
        page { down(0f, 0f); move(0f, 20f); past(10f) }
    }

    @Test fun aSlowEngineIsWaitedFor() {
        pull.down(0f, 0f); pull.move(0f, 90f); pull.past(20f)
        assertEquals(Touch.PAGE, pull.move(0f, 120f)); pull.past(60f)
        assertEquals(Touch.TAKEN, pull.move(0f, 130f)); pull.move(0f, 270f)
        assertTrue(pull.up()); assertEquals(1, loads)
    }

    @Test fun aLiftBeforeThePageWasToldIsThePages() {
        pull.down(0f, 0f); pull.move(0f, 20f); pull.past(10f)
        assertFalse(pull.up()); assertEquals(0, loads)
    }
}
