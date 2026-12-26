package app.nazowser.core

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

class CalcError(message: String) : Exception(message)

/**
 * Exact decimal arithmetic for the calculator and saved formulas.
 *
 * A formula is one or more lines such as `untung = jual - kos`. Names it does
 * not work out itself are what the user has to fill in; they may have spaces,
 * and a usual value: `pcs / pcs sebundle[50]`. A result called "baki" is what
 * is left over, so anything but 0 there is a warning.
 */
object Calc {
    private val precision = MathContext(24, RoundingMode.HALF_UP)
    private val hundred = BigDecimal(100)

    private val functions = mapOf<String, (List<BigDecimal>) -> BigDecimal>(
        "bundar" to { a -> a[0].setScale(a.getOrNull(1)?.toInt()?.coerceIn(-12, 12) ?: 0, RoundingMode.HALF_UP) },
        "atas" to { a -> step(a, RoundingMode.CEILING) }, "bawah" to { a -> step(a, RoundingMode.FLOOR) },
        "sen5" to { a -> a[0].divide(BigDecimal("0.05"), 0, RoundingMode.HALF_UP) * BigDecimal("0.05") },
        "min" to { a -> a.min() }, "max" to { a -> a.max() }, "abs" to { a -> a[0].abs() },
        "baki" to { a -> if (a.size != 2 || a[1].signum() == 0) throw CalcError(tr("Cannot divide by 0", "Tak boleh bahagi dengan 0")) else a[0] - a[0].divide(a[1], 0, RoundingMode.FLOOR) * a[1] },
        "punca" to { a -> if (a[0].signum() < 0) throw CalcError(tr("Root of a negative number", "Punca nombor negatif")) else BigDecimal(Math.sqrt(a[0].toDouble()), precision) },
        "jika" to { a -> if (a.size != 3) throw CalcError(tr("if(test, when true, when false)", "jika(syarat, kalau ya, kalau tidak)")) else if (a[0].signum() != 0) a[1] else a[2] },
    ).let { it + mapOf("round" to it.getValue("bundar"), "ceil" to it.getValue("atas"), "floor" to it.getValue("bawah"), "sqrt" to it.getValue("punca"), "if" to it.getValue("jika")) }

    /** `atas(x)` to a whole number, `atas(x, 0.5)` to a multiple of 0.5. */
    private fun step(a: List<BigDecimal>, mode: RoundingMode): BigDecimal {
        val s = a.getOrNull(1) ?: BigDecimal.ONE
        if (s.signum() <= 0) throw CalcError(tr("The multiple must be more than 0", "Gandaan mesti lebih daripada 0"))
        return a[0].divide(s, 0, mode) * s
    }

    class Line(val name: String, val body: String)

    fun lines(text: String): List<Line> = text.lines().filter { it.isNotBlank() }.map {
        // Not the "=" of <=, >=, == or !=.
        val m = Regex("^([^=<>!]+)=(?!=)(.*)$").find(it.trim())
        if (m != null) Line(tidy(m.groupValues[1]), m.groupValues[2]) else Line(tr("Answer", "Jawapan"), it)
    }

    class Input(val name: String, val usual: String)

    /** Whether a result with this name warns when it is not 0. */
    fun leftover(name: String) = key(name).substringBefore(' ') == "baki"

    /** Whether `name` is what is left over from the result called `of`. */
    fun leftoverOf(name: String, of: String) = leftover(name) && key(name) == "baki " + key(of)

    /** The results that `name` counts towards, directly or through another result. */
    fun resultsOf(text: String, name: String): List<Int> {
        val reached = hashSetOf(key(name))
        return lines(text).mapIndexedNotNull { i, l ->
            if (runCatching { inputs(l.body) }.getOrNull().orEmpty().none { key(it.name) in reached }) null else { reached += key(l.name); i }
        }
    }

    /** What the user has to fill in, in order. Throws when the formula is wrong. */
    fun inputs(text: String): List<Input> {
        val all = lines(text)
        if (all.isEmpty()) throw CalcError(tr("The formula is empty", "Formula kosong"))
        val known = HashSet<String>()
        val wanted = LinkedHashMap<String, Input>()
        for (l in all) {
            if (!Regex("\\p{L}[\\p{L}\\d_ ]*").matches(l.name)) throw CalcError(tr("The name \"${l.name}\" cannot be used", "Nama \"${l.name}\" tak boleh dipakai"))
            Parser(l.body, { name, usual ->
                if (key(name) !in known && (key(name) !in wanted || usual.isNotEmpty())) wanted[key(name)] = Input(wanted[key(name)]?.name ?: tidy(name), usual)
            }) { null }.all()
            known += key(l.name)
        }
        return wanted.values.toList()
    }

    /** Each line's name and result; `null` where something is still missing. */
    fun run(text: String, values: Map<String, BigDecimal>): List<Pair<String, Result<BigDecimal?>>> {
        val known = values.mapKeys { key(it.key) }.toMutableMap()
        return lines(text).map { l ->
            val r = runCatching { eval(l.body) { known[key(it)] } }
            r.getOrNull()?.let { known[key(l.name)] = it } ?: known.remove(key(l.name))
            l.name to r
        }
    }

    /** `null` when a name has no value yet. */
    fun eval(text: String, names: (String) -> BigDecimal? = { throw CalcError(tr("\"$it\" is not known", "\"$it\" tak dikenali")) }): BigDecimal? {
        val p = Parser(text, { _, _ -> }, names)
        val v = p.all()
        return if (p.missing) null else v
    }

    /** For reading: 1,234.5 */
    fun show(v: BigDecimal): String {
        val s = plain(v)
        val whole = s.substringBefore('.').removePrefix("-")
        val grouped = whole.reversed().chunked(3).joinToString(",").reversed()
        return (if (s.startsWith("-")) "-" else "") + grouped + if ('.' in s) "." + s.substringAfter('.') else ""
    }
    /** For pages and further sums: 1234.5 */
    fun plain(v: BigDecimal): String = v.setScale(8, RoundingMode.HALF_UP).stripTrailingZeros().let { if (it.signum() == 0) "0" else it.toPlainString() }

    private fun tidy(name: String) = name.trim().replace(Regex("\\s+"), " ")
    private fun key(name: String) = tidy(name).lowercase()

    private class Value(val n: BigDecimal, val percent: Boolean = false)

    private class Parser(text: String, val seen: (name: String, usual: String) -> Unit, val names: (String) -> BigDecimal?) {
        private val s = text.replace('×', '*').replace('÷', '/').replace('−', '-').replace(':', '/')
        private var at = 0
        private var depth = 0
        /** A name had no value; results are then only good for checking. */
        var missing = false

        private fun peek(): Char { while (at < s.length && s[at].isWhitespace()) at++; return s.getOrElse(at) { '\u0000' } }
        private fun take(c: Char) = (peek() == c).also { if (it) at++ }

        fun all(): BigDecimal {
            if (peek() == '\u0000') throw CalcError(tr("Not complete yet", "Belum lengkap"))
            val v = compare()
            if (peek() != '\u0000') throw CalcError(tr("\"${s[at]}\" was not expected", "\"${s[at]}\" tak dijangka"))
            return v
        }

        private fun compare(): BigDecimal {
            if (++depth > 60) throw CalcError(tr("Too many brackets", "Terlalu banyak kurungan"))
            val a = sum()
            peek()
            val op = listOf("<=", ">=", "==", "!=", "<", ">").find { s.startsWith(it, at) }
            val v = if (op == null) a else {
                at += op.length
                val c = a.compareTo(sum())
                val yes = when (op) { "<=" -> c <= 0; ">=" -> c >= 0; "==" -> c == 0; "!=" -> c != 0; "<" -> c < 0; else -> c > 0 }
                if (yes) BigDecimal.ONE else BigDecimal.ZERO
            }
            depth--
            return v
        }

        private fun sum(): BigDecimal {
            var a = product().n
            while (true) {
                val minus = when { take('+') -> false; take('-') -> true; else -> return a }
                val b = product()
                // As on any shop calculator, 200 + 10% is 220.
                val by = if (b.percent) a.multiply(b.n, precision) else b.n
                a = if (minus) a.subtract(by, precision) else a.add(by, precision)
            }
        }

        private fun product(): Value {
            var a = sign()
            while (true) {
                a = when {
                    take('*') -> Value(a.n.multiply(sign().n, precision))
                    take('/') -> {
                        val b = sign().n
                        // While checking a formula the names stand for nothing yet.
                        if (b.signum() == 0) { if (missing) Value(BigDecimal.ONE) else throw CalcError(tr("Cannot divide by 0", "Tak boleh bahagi dengan 0")) } else Value(a.n.divide(b, precision))
                    }
                    peek() == '(' -> Value(a.n.multiply(sign().n, precision))
                    else -> return a
                }
            }
        }

        private fun sign(): Value = when {
            take('-') -> sign().let { Value(it.n.negate(), it.percent) }
            take('+') -> sign()
            else -> power()
        }

        private fun power(): Value {
            var a = Value(atom())
            while (take('%')) a = Value(a.n.divide(hundred, precision), true)
            if (!take('^')) return a
            val b = sign().n
            val whole = runCatching { b.intValueExact() }.getOrNull()
            return Value(when {
                missing -> BigDecimal.ONE
                whole != null && whole in 0..999 -> a.n.pow(whole, precision)
                else -> Math.pow(a.n.toDouble(), b.toDouble()).let { if (it.isFinite()) BigDecimal(it, precision) else throw CalcError(tr("Cannot be worked out", "Tak dapat dikira")) }
            })
        }

        private fun atom(): BigDecimal {
            val c = peek()
            if (take('(')) { val v = compare(); if (!take(')') && peek() != '\u0000') throw CalcError(tr("Missing )", "Kurang )")); return v }
            if (c.isDigit() || c == '.') {
                val from = at
                while (at < s.length && (s[at].isDigit() || s[at] == '.')) at++
                return s.substring(from, at).toBigDecimalOrNull() ?: if (s.substring(from, at) == ".") BigDecimal.ZERO else throw CalcError(tr("\"${s.substring(from, at)}\" is not a number", "\"${s.substring(from, at)}\" bukan nombor"))
            }
            if (c.isLetter()) {
                val name = Regex("\\p{L}[\\p{L}\\d_]*(?: +\\p{L}[\\p{L}\\d_]*)*").matchAt(s, at)!!.value
                at += name.length
                val f = functions[name.lowercase()]
                if (f != null && take('(')) {
                    val args = arrayListOf(compare())
                    while (take(',') || take(';')) args += compare()
                    if (!take(')') && peek() != '\u0000') throw CalcError(tr("Missing )", "Kurang )"))
                    return if (missing) BigDecimal.ONE else f(args)
                }
                var usual = ""
                if (take('[')) {
                    val to = s.indexOf(']', at)
                    if (to < 0) throw CalcError(tr("Missing ]", "Kurang ]"))
                    usual = s.substring(at, to).trim()
                    if (usual.toBigDecimalOrNull() == null) throw CalcError(tr("Only a number goes in [ ]", "Dalam [ ] mesti nombor"))
                    at = to + 1
                }
                seen(name, usual)
                return names(name) ?: BigDecimal.ONE.also { missing = true }
            }
            throw CalcError(if (c == '\u0000') tr("Not complete yet", "Belum lengkap") else tr("\"$c\" was not expected", "\"$c\" tak dijangka"))
        }
    }
}
