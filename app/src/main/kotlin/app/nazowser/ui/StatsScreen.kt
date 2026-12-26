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
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.nazowser.core.Stats
import app.nazowser.core.tr
import app.nazowser.web.Blocker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDate

val typeNames get() = mapOf(
    "script" to tr("Ad & tracker scripts", "Skrip iklan & penjejak"), "image" to tr("Tracking pictures & pixels", "Gambar & piksel penjejak"), "sub_frame" to tr("Ad frames", "Kotak iklan"), "xhr" to tr("Data sent out", "Penghantaran data"),
    "media" to tr("Video & audio ads", "Video & audio iklan"), "popup" to tr("Pop-ups", "Tetingkap timbul"), "document" to tr("Dangerous pages", "Laman berbahaya"),
)

object StatsPart {
    /** Data saving is being looked at, not blocking. */
    var data by mutableStateOf(false)
}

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
    val c = MaterialTheme.colorScheme
    Scaffold(bottomBar = { Foot() }, topBar = { Bar(tr("Statistics", "Statistik"), onBack) { Action(Icons.Delete, tr("Clear statistics", "Kosongkan statistik")) { asking = true } } }) { inner ->
        val r = report ?: return@Scaffold
        LazyColumn(Modifier.padding(inner).fillMaxSize(), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Side(Icons.Shield, tr("Blocking", "Sekatan"), !StatsPart.data, c.primary) { StatsPart.data = false }
                    Side(Icons.Leaf, tr("Data saving", "Jimat data"), StatsPart.data, c.eco) { StatsPart.data = true }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(7, 30, 90).forEach { n -> FilterChip(days == n, { days = n }, { Text(tr("$n days", "$n hari")) }) }
                }
            }
            if (StatsPart.data) {
                item { Panel { Daily(tr("saved on pictures", "dijimatkan pada gambar"), r.days.map { it.day to it.saved }, c.eco, ::size) } }
                item {
                    Panel {
                        Text(number(r.light), style = MaterialTheme.typography.headlineMedium, color = c.eco)
                        Text(tr("pictures made lighter", "gambar diringankan"), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                    }
                }
                if (r.lightSites.isNotEmpty()) item { Panel { Ranking(tr("Where it saved most", "Laman paling banyak jimat"), r.lightSites.take(12), c.eco, ::size) } }
                item {
                    Text(
                        tr(
                            "Compressed pictures are counted exactly. For those the site itself sends smaller, the original size is asked for one in six and the rest estimated. Blocked ads and video are not counted.",
                            "Gambar yang dimampat dikira tepat. Untuk gambar yang laman itu sendiri hantar lebih kecil, saiz asal disemak satu dalam enam dan selebihnya dianggar. Iklan yang disekat dan video tidak dikira.",
                        ),
                        Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant,
                    )
                }
            } else {
                item { Panel { Daily(tr("blocked", "disekat"), r.days.map { it.day to it.blocked }, c.primary, ::number) } }
                if (r.types.isNotEmpty()) item {
                    Panel { Ranking(tr("What was blocked", "Apa yang disekat"), r.types.map { (typeNames[it.first] ?: tr("Other", "Lain-lain")) to it.second }.groupBy({ it.first }, { it.second }).map { it.key to it.value.sum() }.sortedByDescending { it.second }, c.primary, ::number) }
                }
                if (r.hosts.isNotEmpty()) item {
                    Panel {
                        Ranking(tr("Ad and tracker sites", "Laman iklan & penjejak"), if (all) r.hosts else r.hosts.take(6), c.primary, ::number)
                        if (r.hosts.size > 6) TextButton({ all = !all }) { Text(if (all) tr("Show fewer", "Tunjuk sikit") else tr("Show all ${r.hosts.size}", "Tunjuk semua ${r.hosts.size}")) }
                    }
                }
                if (r.skips.isNotEmpty()) item {
                    Panel { Ranking(tr("Skipped in videos", "Dilangkau dalam video") + " · ${duration(r.skipped)}", r.skips.map { (skipNames.toMap()[it.first] ?: it.first) to it.second }, c.primary, ::duration) }
                }
            }
        }
    }
    if (asking) AskDialog(tr("All counts and graphs will be erased.", "Semua kiraan dan graf akan dipadam."), tr("Clear statistics?", "Kosongkan statistik?"), tr("Clear", "Kosongkan"), tr("Cancel", "Batal")) { yes -> asking = false; if (yes) { Stats.clear(); Blocker.resetTotal(); wiped++ } }
}

/** One of the two halves of the screen, each in its own colour. */
@Composable
private fun RowScope.Side(icon: ImageVector, label: String, on: Boolean, color: Color, onClick: () -> Unit) =
    Surface(onClick, Modifier.weight(1f).semantics { selected = on }, shape = RoundedCornerShape(20.dp), color = if (on) color.copy(alpha = .18f) else MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.padding(vertical = 12.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            Icon(icon, null, tint = if (on) color else MaterialTheme.colorScheme.outline)
            Text(label, style = MaterialTheme.typography.titleSmall)
        }
    }

@Composable
private fun Panel(content: @Composable () -> Unit) =
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(24.dp), MaterialTheme.colorScheme.surfaceContainer) { Column(Modifier.padding(18.dp)) { content() } }

private val weekdays get() = tr("Mon Tue Wed Thu Fri Sat Sun", "Isn Sel Rab Kha Jum Sab Ahd").split(' ')
private val months get() = tr("Jan Feb Mar Apr May Jun Jul Aug Sep Oct Nov Dec", "Jan Feb Mac Apr Mei Jun Jul Ogo Sep Okt Nov Dis").split(' ')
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
            chosen == null -> tr("last ${days.size} days", "${days.size} hari lepas")
            weekly -> tr("week from ${short(chosen.first)}", "minggu mula ${short(chosen.first)}")
            chosen.first == LocalDate.now() -> tr("today", "hari ini")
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
            Text(if (weekly) tr("This week", "Minggu ini") else tr("Today", "Hari ini"), style = style, color = c.onSurfaceVariant)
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
