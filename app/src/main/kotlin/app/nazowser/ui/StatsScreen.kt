package app.nazowser.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.nazowser.core.Stats
import app.nazowser.web.Blocker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDate

val typeNames = mapOf(
    "script" to "Skrip iklan & penjejak", "image" to "Gambar & piksel penjejak", "sub_frame" to "Kotak iklan", "xhr" to "Penghantaran data",
    "media" to "Video & audio iklan", "popup" to "Tetingkap timbul", "document" to "Laman berbahaya",
)

@Composable
fun StatsScreen(onBack: () -> Unit) {
    var days by rememberSaveable { mutableIntStateOf(7) }
    var all by rememberSaveable { mutableStateOf(false) }
    var wiped by remember { mutableIntStateOf(0) }
    var asking by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<Stats.Report?>(null) }
    LaunchedEffect(days, wiped) {
        while (true) { report = withContext(Dispatchers.IO) { Stats.report(days) }; delay(3000) }
    }
    val teal = if (MaterialTheme.colorScheme.surface.luminance() < .5f) Color(0xFF4DB6AC) else Color(0xFF00796B)
    Scaffold(topBar = { Bar("Statistik", onBack) { Action(Icons.Delete, "Kosongkan statistik") { asking = true } } }) { inner ->
        val r = report ?: return@Scaffold
        LazyColumn(Modifier.padding(inner).fillMaxSize(), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(7, 30, 90).forEach { n -> FilterChip(days == n, { days = n }, { Text("$n hari") }) }
                }
            }
            item {
                Panel {
                    Daily("disekat", r.days.map { it.day to it.blocked }, MaterialTheme.colorScheme.primary, ::number)
                }
            }
            if (r.types.isNotEmpty()) item {
                Panel { Ranking("Apa yang disekat", r.types.map { (typeNames[it.first] ?: "Lain-lain") to it.second }.groupBy({ it.first }, { it.second }).map { it.key to it.value.sum() }.sortedByDescending { it.second }, MaterialTheme.colorScheme.primary, ::number) }
            }
            if (r.hosts.isNotEmpty()) item {
                Panel {
                    Ranking("Laman iklan & penjejak", if (all) r.hosts else r.hosts.take(6), MaterialTheme.colorScheme.primary, ::number)
                    if (r.hosts.size > 6) TextButton({ all = !all }) { Text(if (all) "Tunjuk sikit" else "Tunjuk semua ${r.hosts.size}") }
                }
            }
            item {
                Panel {
                    Daily("data gambar dijimatkan", r.days.map { it.day to it.saved }, teal, ::size)
                    Text(
                        "Anggaran: saiz asal sebahagian gambar disemak dengan pelayannya. Iklan yang disekat dan video tidak dikira, jadi jumlah sebenar mungkin lebih tinggi.",
                        Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (r.skips.isNotEmpty()) item {
                Panel { Ranking("Masa video dilangkau · ${duration(r.skipped)}", r.skips.map { (skipNames.toMap()[it.first] ?: it.first) to it.second }, MaterialTheme.colorScheme.primary, ::duration) }
            }
        }
    }
    if (asking) AskDialog("Semua kiraan dan graf akan dipadam.", "Kosongkan statistik?", "Kosongkan", "Batal") { yes -> asking = false; if (yes) { Stats.clear(); Blocker.resetTotal(); wiped++ } }
}

@Composable
private fun Panel(content: @Composable () -> Unit) =
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(24.dp), MaterialTheme.colorScheme.surfaceContainer) { Column(Modifier.padding(18.dp)) { content() } }

private val weekdays = listOf("Isn", "Sel", "Rab", "Kha", "Jum", "Sab", "Ahd")
private val months = listOf("Jan", "Feb", "Mac", "Apr", "Mei", "Jun", "Jul", "Ogo", "Sep", "Okt", "Nov", "Dis")
private fun short(d: LocalDate) = "${d.dayOfMonth} ${months[d.monthValue - 1]}"

/** The total, and a bar for each day (each week when there are many). Touch a bar to read it. */
@Composable
private fun Daily(what: String, days: List<Pair<LocalDate, Long>>, color: Color, format: (Long) -> String) {
    val weekly = days.size > 31
    val bars = if (weekly) days.reversed().chunked(7).map { w -> w.last().first to w.sumOf { it.second } }.reversed() else days
    var at by remember(days.size) { mutableIntStateOf(-1) }
    val c = MaterialTheme.colorScheme
    val chosen = bars.getOrNull(at)
    Text(format(chosen?.second ?: days.sumOf { it.second }), style = MaterialTheme.typography.displaySmall, maxLines = 1)
    Text(
        what + " · " + when {
            chosen == null -> "${days.size} hari lepas"
            weekly -> "minggu mula ${short(chosen.first)}"
            chosen.first == LocalDate.now() -> "hari ini"
            else -> "${weekdays[chosen.first.dayOfWeek.value - 1]}, ${short(chosen.first)}"
        },
        style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant,
    )
    val most = bars.maxOf { it.second }
    val line = c.outlineVariant
    fun pick(x: Float, width: Int) { at = (x / width * bars.size).toInt().coerceIn(bars.indices) }
    Canvas(
        Modifier.fillMaxWidth().padding(top = 16.dp).height(128.dp)
            .semantics { contentDescription = bars.joinToString { "${short(it.first)}: ${format(it.second)}" } }
            .pointerInput(bars.size) { detectTapGestures { p -> val old = at; pick(p.x, size.width); if (old == at) at = -1 } }
            .pointerInput(bars.size) { detectHorizontalDragGestures { p, _ -> pick(p.position.x, size.width) } },
    ) {
        for (i in 0..2) drawLine(line.copy(alpha = if (i == 2) 1f else .5f), Offset(0f, size.height * i / 2), Offset(size.width, size.height * i / 2), 1f)
        if (most == 0L) return@Canvas
        val slot = size.width / bars.size
        val wide = minOf(slot - 2.dp.toPx(), 24.dp.toPx()).coerceAtLeast(2f)
        val round = CornerRadius(minOf(4.dp.toPx(), wide / 2))
        bars.forEachIndexed { i, (_, n) ->
            if (n == 0L) return@forEachIndexed
            val h = (size.height * (n.toFloat() / most)).coerceAtLeast(2.dp.toPx())
            val x = slot * i + (slot - wide) / 2
            drawPath(Path().apply { addRoundRect(RoundRect(Rect(Offset(x, size.height - h), Size(wide, h)), topLeft = round, topRight = round)) }, if (at < 0 || at == i) color else color.copy(alpha = .35f))
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        val style = MaterialTheme.typography.labelSmall
        if (bars.size == 7) bars.forEach { (d, _) -> Box(Modifier.weight(1f), Alignment.Center) { Text(weekdays[d.dayOfWeek.value - 1], style = style, color = c.onSurfaceVariant) } }
        else {
            Text(short(bars.first().first), Modifier.weight(1f), style = style, color = c.onSurfaceVariant)
            Text(if (weekly) "Minggu ini" else "Hari ini", style = style, color = c.onSurfaceVariant)
        }
    }
}

/** Names with their amount, longest first. */
@Composable
private fun Ranking(title: String, rows: List<Pair<String, Long>>, color: Color, format: (Long) -> String) {
    val c = MaterialTheme.colorScheme
    val most = rows.maxOf { it.second }.coerceAtLeast(1)
    Text(title, Modifier.padding(bottom = 6.dp), style = MaterialTheme.typography.titleMedium)
    rows.forEach { (name, n) ->
        Column(Modifier.padding(vertical = 5.dp).semantics(mergeDescendants = true) {}) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f).padding(end = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                Text(format(n), style = MaterialTheme.typography.labelLarge)
            }
            Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(6.dp).clip(CircleShape).background(c.surfaceContainerHighest)) {
                Box(Modifier.fillMaxWidth((n.toFloat() / most).coerceIn(.015f, 1f)).height(6.dp).clip(CircleShape).background(color))
            }
        }
    }
}
