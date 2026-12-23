package app.nazowser.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import app.nazowser.App
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** One entry of `assets/dns.json`, or one the user typed in. */
data class DnsServer(val id: String, val name: String, val kind: String, val host: String, val tags: List<String>, val region: String, val json: String) {
    companion object {
        fun of(o: JSONObject) = DnsServer(
            o.getString("id"), o.getString("name"), o.getString("kind"), o.optString("host"),
            o.optJSONArray("tags").orEmpty(), o.optString("region"), o.toString(),
        )
    }
}

fun JSONArray?.orEmpty(): List<String> = if (this == null) emptyList() else List(length()) { getString(it) }

/** Applies the chosen DNS server and reacts to network changes. */
object Net {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var cm: ConnectivityManager

    /** Completes once the DNS choice is in force; pages must not load before. */
    val ready = CompletableDeferred<Unit>()

    /** Why the chosen server is not in use, or `null`. */
    val dnsError = MutableStateFlow<String?>(null)
    val online = MutableStateFlow(true)
    val metered = MutableStateFlow(false)
    val dnsSupported get() = WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)

    val servers: List<DnsServer> by lazy {
        val a = JSONArray(App.it.assets.open("dns.json").use { it.readBytes().decodeToString() })
        List(a.length()) { DnsServer.of(a.getJSONObject(it)) }
    }
    fun custom(p: Prefs) = p.customDns.mapNotNull { runCatching { DnsServer.of(JSONObject(it)) }.getOrNull() }.sortedBy { it.name }
    fun find(p: Prefs) = p.dns.takeIf { it.isNotEmpty() }?.let { id -> (servers + custom(p)).find { it.id == id } }

    fun init(context: Context, onReconnect: () -> Unit) {
        cm = context.getSystemService(ConnectivityManager::class.java)
        scope.launch { Settings.flow.map { find(it) }.distinctUntilChanged().collect(::apply) }
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            private var last: Network? = null
            override fun onAvailable(network: Network) {
                online.value = true
                if (last != null && last != network) scope.launch {
                    val e = Native.resetDns()
                    if (Settings.now.dns.isNotEmpty()) dnsError.value = e
                    Native.nudgeDownloads()
                }
                last = network
                onReconnect()
            }
            override fun onLost(network: Network) { online.value = false }
            override fun onCapabilitiesChanged(network: Network, c: NetworkCapabilities) {
                metered.value = !c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                onReconnect()
            }
        })
    }

    private suspend fun apply(server: DnsServer?) {
        if (server == null || !dnsSupported) {
            if (dnsSupported && ready.isCompleted) withContext(Dispatchers.Main) {
                ProxyController.getInstance().clearProxyOverride(Runnable::run) { Native.stopProxy() }
            }
            Native.setDns(null)
            dnsError.value = null
            ready.complete(Unit)
            return
        }
        val port = Native.startProxy()
        withContext(Dispatchers.Main) {
            // No direct fallback: that would leak lookups to the network's DNS.
            // An unusable port makes pages fail visibly instead.
            val config = ProxyConfig.Builder().addProxyRule("http://127.0.0.1:${port.coerceAtLeast(1)}").build()
            val set = CompletableDeferred<Unit>()
            ProxyController.getInstance().setProxyOverride(config, Runnable::run) { set.complete(Unit) }
            set.await()
        }
        val pending = scope.launch { delay(3000); ready.complete(Unit) }
        dnsError.value = Native.setDns(server.json)
        pending.cancel()
        ready.complete(Unit)
    }
}
