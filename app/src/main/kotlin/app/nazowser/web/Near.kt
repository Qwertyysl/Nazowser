package app.nazowser.web

import android.net.Uri
import android.os.SystemClock
import app.nazowser.core.Native
import org.json.JSONArray

/**
 * Connects to sites that are about to be opened: finding the address and
 * shaking hands takes longer than a finger rests on a link.
 */
object Near {
    /** Just longer than the Rust core keeps a connection that nobody uses. */
    private const val AGAIN = 9_000L
    private val lately = HashMap<String, Long>()

    /**
     * The finger is on something that leads to [url], or it is the best guess
     * at what is being typed. [page] is where the link stands, if on a page.
     */
    fun to(url: String?, page: String? = null) {
        val u = Uri.parse(url ?: return)
        val host = u.host?.ifEmpty { null } ?: return
        if (u.scheme != "https" && u.scheme != "http") return
        val origin = "${u.scheme}://$host" + if (u.port > 0) ":${u.port}" else ""
        if (!due(origin, SystemClock.elapsedRealtime()) || bare) return
        val view = Tabs.list.firstNotNullOfOrNull { it.view }
        Tabs.work({
            // Not to the host of an ad that a finger only scrolls past.
            if (page != null && Blocker.active(page) && Native.check("$origin/", page, "other") != null) null
            else JSONArray(listOf(origin)).toString().also { if (view?.connects != true) Native.warm(it) }
        }) { if (it != null) view?.connect(it) }
    }

    /** Is there no connection from a moment ago? Counts from when it was made, not from the last letter typed. */
    internal fun due(origin: String, now: Long): Boolean {
        lately.values.removeAll { now - it > AGAIN }
        return lately.putIfAbsent(origin, now) == null
    }
}
