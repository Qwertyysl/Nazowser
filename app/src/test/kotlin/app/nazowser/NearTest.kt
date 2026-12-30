package app.nazowser

import app.nazowser.web.Near
import org.junit.Assert.assertEquals
import org.junit.Test

class NearTest {
    /** Somebody who types for long gets a new connection once the first has gone. */
    @Test fun againOnceTheConnectionIsGone() {
        val made = (0L..20_000L step 500).filter { Near.due("https://cari.example", it) }
        assertEquals(listOf(0L, 9_500L, 19_000L), made)
        assertEquals(true, Near.due("https://lain.example", 20_000))
    }
}
