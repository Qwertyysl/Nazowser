package app.nazowser.web

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.nazowser.App
import org.json.JSONObject

/** What stands more than once in the list of a page, found by `twice.js`. */
class Twice(private val tab: Tab) {
    /** `at`: numbers of the rows, from 1. */
    class Group(val name: String, val at: List<Int>, val color: Int)
    class Found(val rows: Int, val by: String, val columns: List<String>, val groups: List<Group>)

    /** Null while looking. */
    var found by mutableStateOf<Found?>(null); private set
    /** The group last gone to, and which of its rows. */
    var group by mutableIntStateOf(-1); private set
    var which by mutableIntStateOf(0); private set

    fun find(column: String = "") = run("find", JSONObject.quote(column)) { show(parse(it)) }

    fun show(f: Found) { found = f; group = -1; which = 0 }

    /** To the first row of a group, and with every further tap to its next. */
    fun go(at: Int) {
        val next = if (at == group) which + 1 else 0
        run("go", "$at,$next") { answer ->
            // The page drew its list again, so what was found is of the old one.
            if (answer == "null") find(found?.by.orEmpty()) else { group = at; which = answer.toIntOrNull() ?: 0 }
        }
    }

    fun close() { if (tab.twice === this) tab.twice = null; run("clear", "0") {} }

    private fun run(what: String, args: String, done: (String) -> Unit) {
        tab.view?.evaluateJavascript("$script(\"$what\",$args)") { if (tab.twice === this) done(it ?: "null") }
    }

    companion object {
        private val script by lazy { App.it.assets.open("js/twice.js").use { it.readBytes().decodeToString() }.trimEnd() }
        private val ITEMS = Regex("view(ing)?[^a-z0-9]{0,3}(all[^a-z0-9]{0,3})?items?(?![a-z])|items?[^a-z0-9]{0,3}view(?![a-z])", RegexOption.IGNORE_CASE)

        fun open(tab: Tab) { Twice(tab).also { tab.twice = it }.find() }

        /** Pages that list items by their address offer the search by themselves. */
        fun likely(url: String) = url.startsWith("http") && ITEMS.containsMatchIn(Uri.decode(url.substringAfter("://").substringAfter('/', "")))

        // Counts of the stock list what was scanned too.
        private const val STOCK = "st(?:oc)?k[^a-z0-9]{0,3}(?:takes?|taking|counts?)(?![a-z])"
        // Pages of a receiving note list what was scanned; those of the record it belongs to have the same address, but nothing to look for.
        private const val NOTE = "receiv(?:ing|ed)?[^a-z0-9]{0,3}notes?(?![a-z])"
        private const val RECORD = "receiv(?:ing|ed)?[^a-z0-9]{0,3}records?(?![a-z])"
        private val NAMES = Regex("$NOTE|$STOCK") to Regex(RECORD)
        private val SHORT = Regex("$NOTE|$STOCK|(?<![a-z])grn(?![a-z])") to Regex("$RECORD|(?<![a-z])grr(?![a-z])")

        /**
         * Whether to offer the search on a page: a receiving note or a stock take, not a record. A note often has the number of its record on it, so
         * each place is asked by itself, the surest first, and one that names both tells nothing.
         * `said`: what [ask] brought, or null while it is not there.
         */
        fun offered(url: String, title: String, said: Said?): Boolean {
            if (!likely(url)) return false
            val u = runCatching { Uri.decode(url) }.getOrDefault(url).substringAfter("://").substringAfter('/', "")
            fun of(text: String, by: Pair<Regex, Regex> = SHORT): Boolean? {
                val t = text.lowercase()
                val note = by.first.containsMatchIn(t)
                return if (note == by.second.containsMatchIn(t)) null else note
            }
            (of(u.substringBefore('?')) ?: of(u.substringAfter('?', "")) ?: of(title))?.let { return it }
            // Not known yet; a button that goes away again would be worse than one that comes a moment later.
            if (said == null) return false
            return said.headings.firstNotNullOfOrNull { of(it) } ?: of(said.start, NAMES) ?: of(runCatching { Uri.decode(said.from) }.getOrDefault("").substringAfter("://").substringAfter('/', "")) ?: true
        }

        /** What a page tells of itself: its headings, how its text starts, and the page that led to it. */
        class Said(val headings: List<String>, val start: String, val from: String)

        fun ask(tab: Tab, url: String) {
            if (!likely(url)) return
            tab.view?.evaluateJavascript(
                """(() => ({ h: [ ...document.querySelectorAll('h1,h2,h3,h4,h5,legend,caption') ].filter(e => e.getClientRects().length).slice(0, 6).map(e => e.innerText.slice(0, 120)),
                    s: (document.body?.innerText ?? '').slice(0, 300), r: document.referrer }))()""",
            ) { if (tab.url.substringBefore('#') == url.substringBefore('#')) tab.said = said(it) }
        }

        fun said(json: String?): Said {
            val o = runCatching { JSONObject(json.orEmpty()) }.getOrNull() ?: return Said(emptyList(), "", "")
            val h = o.optJSONArray("h")
            return Said(List(h?.length() ?: 0) { h!!.optString(it) }, o.optString("s"), o.optString("r"))
        }

        fun parse(json: String): Found {
            val o = runCatching { JSONObject(json) }.getOrNull() ?: return Found(0, "", emptyList(), emptyList())
            val columns = o.getJSONArray("columns")
            val groups = o.getJSONArray("groups")
            return Found(o.getInt("rows"), o.getString("by"), List(columns.length(), columns::getString), List(groups.length()) { i ->
                val g = groups.getJSONObject(i)
                val at = g.getJSONArray("at")
                Group(g.getString("name"), List(at.length(), at::getInt), android.graphics.Color.parseColor(g.getString("color")))
            })
        }
    }
}
