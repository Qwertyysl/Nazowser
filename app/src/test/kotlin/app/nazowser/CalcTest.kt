package app.nazowser

import app.nazowser.core.Calc
import app.nazowser.core.CalcError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CalcTest {
    private fun of(s: String) = Calc.show(Calc.eval(s)!!)

    @Test fun sums() {
        assertEquals("14", of("2+3×4"))
        assertEquals("0.3", of("0.1+0.2"))
        assertEquals("33.33333333", of("100÷3"))
        assertEquals("100", of("100÷3×3"))
        assertEquals("1,234,567.89", of("1234567.89"))
        assertEquals("-1,500", of("0-1500"))
        assertEquals("-9", of("-3^2"))
        assertEquals("20", of("2(3+7)"))
        assertEquals("12", of("(2+4)*2"))
        assertEquals("12", of("2*(2+4"))
    }

    @Test fun percent() {
        assertEquals("220", of("200+10%"))
        assertEquals("180", of("200-10%"))
        assertEquals("20", of("200×10%"))
        assertEquals("106.2", of("100+6.2%"))
        assertEquals("0.1", of("10%"))
    }

    @Test fun functions() {
        assertEquals("2.35", of("bundar(2.345, 2)"))
        assertEquals("12.35", of("sen5(12.33)"))
        assertEquals("12.3", of("sen5(12.32)"))
        assertEquals("3", of("atas(2.01)"))
        assertEquals("2.5", of("bawah(2.9; 0.5)"))
        assertEquals("7", of("jika(5 >= 3, 7, 8)"))
        assertEquals("3", of("sqrt(9)"))
    }

    @Test fun mistakes() {
        for (s in listOf("", "2+", "5/0", "3..4", "2 $ 3", "2)", "harga*2")) assertThrows(s, CalcError::class.java) { Calc.eval(s) }
    }

    @Test fun formulas() {
        val f = "harga jual = kos / (1 - margin%)\nuntung = Harga Jual - kos"
        assertEquals(listOf("kos", "margin"), Calc.inputs(f).map { it.name })
        val r = Calc.run(f, mapOf("kos" to "8".toBigDecimal(), "margin" to "20".toBigDecimal()))
        assertEquals(listOf("harga jual" to "10", "untung" to "2"), r.map { it.first to Calc.show(it.second.getOrThrow()!!) })
        // Missing numbers give no answer rather than a wrong one.
        assertTrue(Calc.run(f, mapOf("kos" to "8".toBigDecimal())).all { it.second.getOrThrow() == null })
        assertTrue(Calc.run(f, mapOf("kos" to "8".toBigDecimal(), "margin" to "100".toBigDecimal())).first().second.isFailure)
        assertThrows(CalcError::class.java) { Calc.inputs("a = ") }
        assertThrows(CalcError::class.java) { Calc.inputs("2x = 5") }
        assertEquals(listOf("a", "b"), Calc.inputs("a / (b - b)").map { it.name })
    }

    @Test fun packs() {
        val f = "key in = pcs vendor / pcs sebundle[50] * kiraan sebundle[10]\nbaki pcs = baki(pcs vendor, pcs sebundle / kiraan sebundle)"
        assertEquals(listOf("pcs vendor=", "pcs sebundle=50", "kiraan sebundle=10"), Calc.inputs(f).map { "${it.name}=${it.usual}" })
        fun of(pcs: Int, per: Int = 50, count: Int = 10) =
            Calc.run(f, mapOf("pcs vendor" to pcs.toBigDecimal(), "pcs sebundle" to per.toBigDecimal(), "kiraan sebundle" to count.toBigDecimal())).map { Calc.show(it.second.getOrThrow()!!) }
        assertEquals(listOf("10", "0"), of(50))
        assertEquals(listOf("30", "0"), of(150))
        assertEquals(listOf("30.4", "2"), of(152))
        assertEquals(listOf("7", "0"), of(21, 3, 1))
        assertTrue(Calc.leftover("Baki pcs") && !Calc.leftover("key in"))
        assertTrue(Calc.leftoverOf("Baki  Kotak", "kotak") && !Calc.leftoverOf("baki kotak", "kotak besar"))
        assertEquals("1", this.of("baki(7, 2)"))
        val both = "a = x / 5\nb = y / 10\nc = a + y"
        assertEquals(listOf(listOf(0, 2), listOf(1, 2)), listOf("x", "Y").map { Calc.resultsOf(both, it) })
    }
}
