package app.nazowser.web

import androidx.compose.ui.graphics.Color

/** The colour a site asks for around its pages (`<meta name="theme-color">`). */
class Tint(private val host: String, private val color: Color) {
    /** From one page to the next of a site it stays, so the bars do not flicker. */
    fun of(url: String) = color.takeIf { hostOf(url) == host }

    companion object {
        /** Only what names a colour without gaps comes back, and only from the page itself, not from frames. */
        private const val LOOK = """(() => {
            const m = [ ...document.querySelectorAll('meta[name="theme-color" i]') ].find(m => !m.media || matchMedia(m.media).matches);
            if (!m || !CSS.supports('color', m.content)) return '';
            const c = document.createElement('canvas').getContext('2d');
            c.fillStyle = m.content;
            return c.fillStyle; })()"""

        fun ask(tab: Tab) {
            val url = tab.url
            if (tab.home || !url.startsWith("http")) return
            tab.view?.evaluateJavascript(LOOK) {
                if (tab.url != url) return@evaluateJavascript
                val color = parse(it)
                // While it loads there may be nothing yet; that is no answer.
                if (color != null) tab.tint = Tint(hostOf(url), color) else if (!tab.loading) tab.tint = null
            }
        }

        fun parse(json: String?): Color? = Regex("\"#([0-9a-f]{6})\"").matchEntire(json.orEmpty())?.let { Color(0xFF000000 or it.groupValues[1].toLong(16)) }
    }
}
