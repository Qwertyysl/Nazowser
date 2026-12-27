package app.nazowser.core

import kotlinx.coroutines.flow.MutableStateFlow
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

/** What was kept away from the user, by day. Stays on this device. */
object Stats {
    /** `name`: what sort of request. */
    const val TYPE = "type"
    /** `name`: the site it was for. */
    const val HOST = "host"
    /** Bytes the smaller images saved. */
    const val SAVED = "saved"
    /** Pictures that came smaller; `name` of this and, where known, of [SAVED]: the site of the page. */
    const val LIGHT = "light"
    /** Seconds of video; `name`: the SponsorBlock category. */
    const val SKIP = "skip"

    private data class Key(val day: Long, val kind: String, val name: String)
    private val fresh = ConcurrentHashMap<Key, Long>()

    data class Day(val day: LocalDate, val blocked: Long, val saved: Long)
    class Report(val days: List<Day>, val types: List<Pair<String, Long>>, val hosts: List<Pair<String, Long>>, val skips: List<Pair<String, Long>>, val light: Long, val lightSites: List<Pair<String, Long>>) {
        val blocked = days.sumOf { it.blocked }
        val saved = days.sumOf { it.saved }
        val skipped = skips.sumOf { it.second }
    }

    private fun today() = LocalDate.now().toEpochDay()

    fun add(kind: String, name: String, n: Long = 1) { if (n > 0) fresh.merge(Key(today(), kind, name), n, Long::plus) }
    fun blocked(type: String, host: String) { add(TYPE, type); if (host.isNotEmpty()) add(HOST, site(host)) }

    /** Bytes saved in all the days kept. */
    val savedTotal = MutableStateFlow(0L)
    fun countSaved() = Db.io.execute { write(); savedTotal.value = Db.query("SELECT SUM(n) FROM stats WHERE kind='$SAVED'") { it.getLong(0) }.firstOrNull() ?: 0 }

    fun lightened(page: String, saved: Long) { val s = site(page); add(LIGHT, s); add(SAVED, s, saved) }

    fun flush() = Db.io.execute(::write)

    private fun write() {
        add(SAVED, "", Native.takeSaved())
        val all = fresh.keys.mapNotNull { k -> fresh.remove(k)?.let { k to it } }
        if (all.isEmpty()) return
        Db.transaction {
            all.forEach { (k, n) ->
                Db.db.execSQL("INSERT OR REPLACE INTO stats VALUES(?1,?2,?3,?4+IFNULL((SELECT n FROM stats WHERE day=?1 AND kind=?2 AND name=?3),0))", arrayOf<Any>(k.day, k.kind, k.name, n))
            }
            Db.db.execSQL("DELETE FROM stats WHERE day<?", arrayOf<Any>(today() - KEEP))
        }
    }

    /** Runs on the database thread; what is counted so far is included. */
    fun report(days: Int): Report = Db.io.submit<Report> {
        write()
        val last = today()
        val from = last - days + 1
        val daily = Db.query("SELECT day,kind,SUM(n) FROM stats WHERE day>=? AND kind IN('$TYPE','$SAVED') GROUP BY day,kind", "$from") { (it.getLong(0) to it.getString(1)) to it.getLong(2) }.toMap()
        fun by(kind: String) = Db.query("SELECT name,SUM(n) AS s FROM stats WHERE day>=? AND kind=? GROUP BY name ORDER BY s DESC LIMIT 100", "$from", kind) { it.getString(0) to it.getLong(1) }
        Report((from..last).map { d -> Day(LocalDate.ofEpochDay(d), daily[d to TYPE] ?: 0, daily[d to SAVED] ?: 0) }, by(TYPE), by(HOST), by(SKIP), by(LIGHT).sumOf { it.second }, by(SAVED).filter { it.first.isNotEmpty() })
    }.get()

    fun clear() { fresh.clear(); Db.io.execute { Db.db.delete("stats", null, null) } }

    private const val KEEP = 90L

    /** `a.b.doubleclick.net` -> `doubleclick.net`, `x.ads.com.my` -> `ads.com.my` */
    fun site(host: String): String {
        val p = host.split('.')
        if (p.size < 3 || p.last().all(Char::isDigit)) return host
        val n = if (p.last().length == 2 && p[p.size - 2] in setOf("com", "co", "net", "org", "gov", "edu", "ac", "or", "ne")) 3 else 2
        return p.takeLast(n).joinToString(".")
    }
}
