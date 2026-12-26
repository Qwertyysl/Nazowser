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
    private const val AGAIN = 8_000L
    private val lately = HashMap<String, Long>()

    /** The finger is on something that leads to [url], or it is the best guess at what is being typed. */
    fun to(url: String?) {
        val u = Uri.parse(url ?: return)
        val host = u.host?.ifEmpty { null } ?: return
        if (u.scheme != "https" && u.scheme != "http") return
        val origin = "${u.scheme}://$host" + if (u.port > 0) ":${u.port}" else ""
        val now = SystemClock.elapsedRealtime()
        lately.values.removeAll { now - it > AGAIN }
        if (lately.put(origin, now) != null || bare) return
        val view = Tabs.list.firstNotNullOfOrNull { it.view }
        Tabs.work({
            // An ad's host will not be asked for anything.
            if (Blocker.active(origin) && Native.check("$origin/", "$origin/", "document") != null) null
            else JSONArray(listOf(origin)).toString().also { if (view?.connects != true) Native.warm(it) }
        }) { if (it != null) view?.connect(it) }
    }
}
