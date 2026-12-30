package app.nazowser.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.DnsResolver
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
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
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Proxy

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
    /** The way pages take while a DNS server is chosen. */
    @Volatile var proxy: Proxy? = null; private set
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

    /** How long the system's own DNS takes to answer, in ms, or -1. */
    suspend fun probeSystem(): Double {
        val network = cm.activeNetwork ?: return -1.0
        // Android 9 only gives answers it may have kept, so its server is asked directly.
        if (Build.VERSION.SDK_INT < 29) {
            val ip = cm.getLinkProperties(network)?.dnsServers?.mapNotNull { it.hostAddress }?.firstOrNull { '%' !in it } ?: return -1.0
            return Native.probeDns(JSONObject().put("kind", "udp").put("host", ip).put("ips", JSONArray(listOf(ip))).toString())
        }
        val start = SystemClock.elapsedRealtimeNanos()
        val done = CompletableDeferred<Double>()
        DnsResolver.getInstance().rawQuery(
            network, "example.com", DnsResolver.CLASS_IN, DnsResolver.TYPE_A, DnsResolver.FLAG_NO_CACHE_LOOKUP or DnsResolver.FLAG_NO_CACHE_STORE, Runnable::run, null,
            object : DnsResolver.Callback<ByteArray> {
                override fun onAnswer(answer: ByteArray, code: Int) { done.complete((SystemClock.elapsedRealtimeNanos() - start) / 1e6) }
                override fun onError(error: DnsResolver.DnsException) { done.complete(-1.0) }
            },
        )
        return withTimeoutOrNull(5000) { done.await() } ?: -1.0
    }

    private suspend fun apply(server: DnsServer?) {
        if (server == null || !dnsSupported) {
            if (dnsSupported && ready.isCompleted) withContext(Dispatchers.Main) {
                ProxyController.getInstance().clearProxyOverride(Runnable::run) { Native.stopProxy() }
            }
            proxy = null
            Native.setDns(null)
            dnsError.value = null
            ready.complete(Unit)
            return
        }
        val port = Native.startProxy()
        proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port.coerceAtLeast(1)))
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
