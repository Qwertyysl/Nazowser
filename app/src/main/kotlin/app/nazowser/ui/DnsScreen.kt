@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package app.nazowser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.nazowser.core.DnsServer
import app.nazowser.core.Native
import app.nazowser.core.Net
import app.nazowser.core.Prefs
import app.nazowser.core.Settings
import app.nazowser.core.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

private enum class Kind(val tag: String?) { ALL(null), ADS("ads"), MALWARE("malware"), FAMILY("family");
    val label get() = when (this) { ALL -> tr("All", "Semua"); ADS -> tr("Blocks ads", "Sekat iklan"); MALWARE -> tr("Blocks malware", "Sekat malware"); FAMILY -> tr("Family", "Keluarga") }
}
private val tagNames get() = mapOf("ads" to tr("ads", "iklan"), "malware" to "malware", "family" to tr("adult content", "kandungan dewasa"))

/** The last few measurements of a server; -1 marks one without an answer. */
private data class Samples(val last: List<Double> = emptyList()) {
    operator fun plus(ms: Double) = Samples((last + ms).takeLast(5))
    /** Median, so one hiccup does not reorder the list. */
    val ms: Double? get() = last.filter { it >= 0 }.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }
    val dead get() = last.isNotEmpty() && last.last() < 0 && last.count { it < 0 } * 2 >= last.size
}

@Composable
fun DnsScreen(p: Prefs, onBack: () -> Unit) {
    val samples = remember { mutableStateMapOf<String, Samples>() }
    var kind by remember { mutableStateOf(Kind.ALL) }
    var adding by remember { mutableStateOf(false) }
    val custom = remember(p.customDns) { Net.custom(p) }
    val all = Net.servers + custom
    val error by Net.dnsError.collectAsState()
    val lifecycle = LocalLifecycleOwner.current

    // Measures every server over and over while this screen is showing. The
    // connections stay open, so the number is one lookup's round trip.
    LaunchedEffect(all.size) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            withContext(Dispatchers.Default) {
                try {
                    val eight = Dispatchers.IO.limitedParallelism(8)
                    // Each server is only written by its own coroutine.
                    fun note(id: String, ms: Double) { samples[id] = (samples[id] ?: Samples()) + ms }
                    while (true) {
                        coroutineScope {
                            launch { note("", runCatching { Net.probeSystem() }.getOrDefault(-1.0)) }
                            all.forEach { s -> launch(eight) { note(s.id, Native.probeDns(s.json)) } }
                        }
                        delay(2000)
                    }
                } finally { Native.endProbes() }
            }
        }
    }

    val shown = all.filter { kind.tag == null || kind.tag in it.tags }
    val sorted = shown.sortedWith(compareBy({ samples[it.id]?.let { s -> if (s.dead) 2 else if (s.ms == null) 1 else 0 } ?: 1 }, { samples[it.id]?.ms ?: 0.0 }))
    // Worth recommending only once it has answered a few times.
    val best = sorted.firstOrNull()?.takeIf { s -> samples[s.id]?.let { !it.dead && it.last.count { ms -> ms >= 0 } >= 3 } == true }

    Scaffold(bottomBar = { Foot() }, topBar = { Bar("DNS", onBack) { Action(Icons.Add, tr("Add your own DNS", "Tambah DNS sendiri")) { adding = true } } }) { inner ->
        LazyColumn(Modifier.padding(inner).fillMaxSize(), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 48.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!Net.dnsSupported) item { Note(tr("This phone's WebView is too old for a DNS of your own. Update Android System WebView.", "WebView telefon ini terlalu lama untuk DNS sendiri. Kemas kini Android System WebView.")) }
            else if (error != null && p.dns.isNotEmpty()) item { Note(tr("The chosen DNS cannot be reached now. Pages are never opened through another DNS behind your back; pick another server below, or the system's DNS.", "DNS dipilih tak dapat disambung sekarang. Laman tidak akan dibuka guna DNS lain secara senyap; pilih pelayan lain di bawah atau DNS sistem.")) }
            item("filter") {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Kind.entries.forEach { k -> FilterChip(kind == k, { kind = k }, { Text(k.label) }) }
                }
            }
            item("system") {
                Entry(tr("System DNS", "DNS sistem"), tr("Follows the network or the phone's Private DNS. HTTP/3 stays on.", "Ikut rangkaian atau Private DNS telefon. HTTP/3 kekal aktif."), p.dns.isEmpty(), false, { Latency(samples[""]) }, {}) { Settings.update { copy(dns = "") } }
            }
            if (best != null) item("best") {
                Button({ Settings.update { copy(dns = best.id) } }, Modifier.fillMaxWidth(), enabled = p.dns != best.id && Net.dnsSupported) {
                    Icon(Icons.Bolt, null)
                    Text(if (p.dns == best.id) tr("You are on the fastest one", "Kau dah guna yang paling laju") else tr("Use the fastest: ${best.name}", "Guna yang paling laju: ${best.name}"), Modifier.padding(start = 8.dp))
                }
            }
            items(sorted, key = { it.id }) { s ->
                Column(Modifier.animateItem()) {
                    val how = when (s.kind) { "doh" -> "DoH"; "dot" -> "DoT"; else -> tr("Not encrypted", "Tidak disulitkan") }
                    val blocks = s.tags.mapNotNull { tagNames[it] }
                    Entry(
                        s.name, listOfNotNull(how, s.region.ifEmpty { null }, if (blocks.isEmpty()) null else tr("blocks ", "sekat ") + blocks.joinToString(", ")).joinToString(" · "),
                        p.dns == s.id, s == best, { Latency(samples[s.id]) },
                        onLongClick = { if (s in custom) Settings.update { copy(customDns = customDns - s.json, dns = if (dns == s.id) "" else dns) } },
                    ) { if (Net.dnsSupported) Settings.update { copy(dns = s.id) } }
                }
            }
            item("note") {
                Text(
                    tr("Times are measured from your phone to each server, the median of the last 5. Hold your own DNS to remove it.", "Masa diukur terus dari telefon kau ke setiap pelayan, median 5 bacaan terakhir. Tekan lama pada DNS sendiri untuk buang."),
                    Modifier.padding(8.dp, 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    if (adding) CustomDialog { adding = false }
}

@Composable
private fun Note(text: String) = Surface(Modifier.fillMaxWidth(), RoundedCornerShape(20.dp), MaterialTheme.colorScheme.errorContainer) { Text(text, Modifier.padding(16.dp)) }

@Composable
private fun Entry(
    name: String, about: String, selected: Boolean, best: Boolean, trailing: (@Composable () -> Unit)?, onLongClick: () -> Unit, onClick: () -> Unit,
) = Surface(Modifier.fillMaxWidth(), RoundedCornerShape(20.dp), if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer) {
    Row(Modifier.combinedClickable(onLongClick = onLongClick, onClick = onClick).padding(4.dp, 8.dp, 16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = MaterialTheme.typography.titleMedium)
                if (best) Text(
                    tr("Recommended", "Disyorkan"), Modifier.padding(start = 8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary).padding(8.dp, 2.dp),
                    color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelSmall,
                )
            }
            Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing?.invoke()
    }
}

@Composable
private fun Latency(s: Samples?) {
    val ms = s?.ms
    when {
        s == null || (ms == null && !s.dead) -> Text(tr("measuring…", "mengukur…"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        s.dead -> Text(tr("no answer", "tiada jawapan"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
        else -> Row(verticalAlignment = Alignment.CenterVertically) {
            val color = when { ms!! < 40 -> Color(0xFF2E9E4F); ms < 100 -> Color(0xFFD99A00); else -> Color(0xFFD9534F) }
            Text("●", color = color)
            Spacer(Modifier.width(6.dp))
            Text(if (ms < 10) "%.1f ms".format(ms) else "${ms.toInt()} ms", fontWeight = FontWeight.SemiBold)
        }
    }
}

/** `https://…`, `tls://…` or a plain address. */
private fun parse(input: String, name: String): DnsServer? {
    val s = input.trim()
    val o = JSONObject()
    val ip = Regex("^[0-9.]+$|^[0-9a-fA-F:]+:[0-9a-fA-F:]*$")
    runCatching {
        when {
            s.startsWith("https://") -> URI(s).let { o.put("kind", "doh").put("host", it.host!!).put("path", it.path.ifEmpty { "/dns-query" }); if (it.port > 0) o.put("port", it.port) }
            s.startsWith("tls://") -> URI(s).let { o.put("kind", "dot").put("host", it.host!!); if (it.port > 0) o.put("port", it.port) }
            ip.matches(s) -> o.put("kind", "udp").put("host", s).put("ips", JSONArray(listOf(s)))
            Regex("^[\\w-]+(\\.[\\w-]+)+$").matches(s) -> o.put("kind", "dot").put("host", s)
            else -> return null
        }
    }.getOrElse { return null }
    return DnsServer.of(o.put("id", "own:$s").put("name", name.trim().ifEmpty { o.getString("host") }))
}

@Composable
private fun CustomDialog(onClose: () -> Unit) {
    var address by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    val server = parse(address, name)
    AlertDialog(
        onClose, title = { Text(tr("Your own DNS", "DNS sendiri")) },
        confirmButton = { Button({ Settings.update { copy(customDns = customDns + server!!.json, dns = server.id) }; onClose() }, enabled = server != null) { Text(tr("Use", "Guna")) } },
        dismissButton = { TextButton(onClose) { Text(tr("Cancel", "Batal")) } },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(address, { address = it }, label = { Text(tr("Address", "Alamat")) }, singleLine = true, isError = address.isNotBlank() && server == null)
                Text(tr("https://example.com/dns-query (DoH), tls://example.com (DoT), or 1.1.1.1", "https://contoh.com/dns-query (DoH), tls://contoh.com (DoT), atau 1.1.1.1"), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(name, { name = it }, label = { Text(tr("Name", "Nama")) }, singleLine = true)
            }
        },
    )
}
