@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package app.nazowser.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import app.nazowser.core.Settings
import app.nazowser.core.tr
import app.nazowser.download.Download
import app.nazowser.download.Downloads
import app.nazowser.download.Offer
import app.nazowser.download.State
import java.util.Locale

private enum class Show { ALL, BUSY, DONE, STOPPED;
    val label get() = when (this) { ALL -> tr("All", "Semua"); BUSY -> tr("Running", "Berjalan"); DONE -> tr("Done", "Siap"); STOPPED -> tr("Stopped", "Terhenti") }
}

@Composable
fun DownloadsScreen(onBack: () -> Unit) {
    val all by Downloads.list.collectAsState()
    val trash by Downloads.trash.collectAsState()
    var show by remember { mutableStateOf(Show.ALL) }
    var selected by remember { mutableStateOf(emptySet<Long>()) }
    var asking by remember { mutableStateOf<Pair<String, Set<Long>>?>(null) }
    var menu by remember { mutableStateOf(false) }

    val present = all.filter { it.id !in trash?.ids.orEmpty() }
    val list = present.filter {
        when (show) {
            Show.ALL -> true
            Show.BUSY -> it.busy
            Show.DONE -> it.state == State.DONE
            Show.STOPPED -> it.state == State.PAUSED || it.state == State.FAILED
        }
    }
    LaunchedEffect(present.size) { selected = selected intersect present.map { it.id }.toSet() }
    val chosen = present.filter { it.id in selected }
    BackHandler(selected.isNotEmpty()) { selected = emptySet() }

    Scaffold(
        bottomBar = { Foot() },
        topBar = {
            if (selected.isEmpty()) Bar(tr("Downloads", "Muat turun"), onBack) {
                if (present.any { it.busy }) Action(Icons.Pause, tr("Pause all", "Jeda semua")) { Downloads.pause(present.map { it.id }) }
                else if (present.any { it.state == State.PAUSED || it.state == State.FAILED }) Action(Icons.Play, tr("Resume all", "Sambung semua")) { Downloads.resume(present.map { it.id }) }
                Box {
                    Action(Icons.More, tr("More", "Lagi")) { menu = true }
                    Plain { DropdownMenu(menu, { menu = false }) {
                        @Composable
                        fun item(icon: ImageVector, text: String, enabled: Boolean, run: () -> Unit) =
                            DropdownMenuItem({ Text(text) }, { menu = false; run() }, leadingIcon = { Icon(icon, null) }, enabled = enabled)
                        item(Icons.SelectAll, tr("Select files", "Pilih fail"), list.isNotEmpty()) { selected = setOf(list.first().id) }
                        item(Icons.Check, tr("Clear finished", "Kosongkan yang siap"), present.any { it.state == State.DONE }) {
                            Downloads.removeLater(present.filter { it.state == State.DONE }.map { it.id }.toSet(), files = false)
                        }
                        item(Icons.Refresh, tr("Retry failed", "Cuba semula yang gagal"), present.any { it.state == State.FAILED }) {
                            Downloads.resume(present.filter { it.state == State.FAILED }.map { it.id })
                        }
                        item(Icons.Delete, tr("Clear all", "Kosongkan semua"), present.isNotEmpty()) { asking = tr("Clear all ${present.size} downloads?", "Kosongkan semua ${present.size} muat turun?") to present.map { it.id }.toSet() }
                    } }
                }
            } else Bar(tr("${selected.size} selected", "${selected.size} dipilih"), { selected = emptySet() }, Icons.Close) {
                Action(Icons.SelectAll, tr("Select all", "Pilih semua")) { selected = if (selected.size == list.size) emptySet() else list.map { it.id }.toSet() }
                if (chosen.any { it.busy }) Action(Icons.Pause, tr("Pause", "Jeda")) { Downloads.pause(selected) }
                if (chosen.any { it.state == State.PAUSED || it.state == State.FAILED }) Action(Icons.Play, tr("Resume", "Sambung")) { Downloads.resume(selected) }
                if (chosen.any { it.state == State.DONE }) Action(Icons.Share, tr("Share", "Kongsi")) { Downloads.share(chosen) }
                Action(Icons.Delete, tr("Remove", "Buang")) { asking = tr("Remove ${selected.size} downloads?", "Buang ${selected.size} muat turun?") to selected }
            }
        },
        snackbarHost = {
            trash?.let { t ->
                Snackbar(Modifier.padding(16.dp), action = { TextButton({ Downloads.undoRemove() }) { Text(tr("Undo", "Batal"), color = MaterialTheme.colorScheme.inversePrimary) } }) {
                    Text(if (t.files) tr("${t.ids.size} deleted", "${t.ids.size} fail dipadam") else tr("${t.ids.size} removed from the list", "${t.ids.size} dibuang dari senarai"))
                }
            }
        },
    ) { inner ->
        LazyColumn(Modifier.padding(inner).fillMaxSize(), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item("speed") { SpeedCard(present) }
            item("filter") {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Show.entries.forEach { s -> FilterChip(show == s, { show = s }, { Text(s.label) }) }
                }
            }
            if (list.isEmpty()) item("none") {
                Column(Modifier.fillMaxWidth().padding(top = 72.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Download, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.outline)
                    Text(tr("No downloads here", "Tiada muat turun di sini"), Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(list, key = { it.id }) { d ->
                Row(Modifier.animateItem()) {
                    Swipe(d, enabled = selected.isEmpty()) {
                        Item(d, d.id in selected, onClick = {
                            when {
                                selected.isNotEmpty() -> selected = if (d.id in selected) selected - d.id else selected + d.id
                                d.state == State.DONE -> Downloads.open(d)
                                d.busy -> Downloads.pause(listOf(d.id))
                                else -> Downloads.resume(listOf(d.id))
                            }
                        }, onLongClick = { selected = selected + d.id })
                    }
                }
            }
        }
    }
    asking?.let { (question, ids) ->
        RemoveDialog(question, onClose = { asking = null }) { files -> selected = emptySet(); Downloads.removeLater(ids, files) }
    }
}

@Composable
private fun RemoveDialog(question: String, onClose: () -> Unit, onRemove: (files: Boolean) -> Unit) {
    var files by remember { mutableStateOf(false) }
    AlertDialog(
        onClose, confirmButton = { Button({ onRemove(files); onClose() }) { Text(if (files) tr("Delete file", "Padam fail") else tr("Remove from list", "Buang dari senarai")) } },
        dismissButton = { TextButton(onClose) { Text(tr("Cancel", "Batal")) } }, title = { Text(question) },
        text = {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).combinedClickable { files = !files }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(files, { files = it })
                Column { Text(tr("Delete the files too", "Padam sekali dengan fail")); Text(tr("Unfinished files are always deleted.", "Fail yang belum siap sentiasa dipadam."), style = MaterialTheme.typography.bodySmall) }
            }
        },
    )
}

/** Swipe right: off the list. Swipe left: delete the file as well. */
@Composable
private fun Swipe(d: Download, enabled: Boolean, content: @Composable () -> Unit) {
    // Not saved with the list: an entry brought back by "undo" starts afresh.
    val state = remember { SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled) { it * .4f } }
    LaunchedEffect(state.currentValue) {
        when (state.currentValue) {
            SwipeToDismissBoxValue.StartToEnd -> Downloads.removeLater(setOf(d.id), files = false)
            SwipeToDismissBoxValue.EndToStart -> Downloads.removeLater(setOf(d.id), files = true)
            SwipeToDismissBoxValue.Settled -> Unit
        }
    }
    SwipeToDismissBox(state, gesturesEnabled = enabled, backgroundContent = {
        val direction = state.dismissDirection
        val file = direction == SwipeToDismissBoxValue.EndToStart
        if (direction != SwipeToDismissBoxValue.Settled) Row(
            Modifier.fillMaxSize().clip(RoundedCornerShape(24.dp)).background(if (file) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer).padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = if (file) Arrangement.End else Arrangement.Start,
        ) {
            val tint = if (file) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer
            Icon(if (file) Icons.DeleteFile else Icons.Close, null, tint = tint)
            Spacer(Modifier.width(10.dp))
            Text(if (file) tr("Delete file", "Padam fail") else tr("Remove from list", "Buang dari senarai"), color = tint)
        }
    }) { content() }
}

/** Normal against boosted, both measured on this device's own downloads. */
@Composable
private fun SpeedCard(all: List<Download>) {
    val running = all.filter { it.state == State.RUNNING }
    val last = all.firstOrNull { it.boosted > 0 }
    if (running.isEmpty() && last == null) return
    val total = if (running.isEmpty()) maxOf(last!!.normal, last.boosted) else running.sumOf { it.speed }
    val base = if (running.isEmpty()) last!!.normal else running.sumOf { it.speed - it.extra }
    val c = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(24.dp), c.primaryContainer) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (running.isEmpty()) tr("Last download", "Muat turun terakhir") else tr("Speed", "Kelajuan"), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                Text("= ${speed(total)}", style = MaterialTheme.typography.labelLarge)
            }
            Speeds(base, total - base, MaterialTheme.typography.headlineMediumEmphasized, 26.dp, Modifier.padding(top = 4.dp, bottom = 10.dp))
            val share by animateFloatAsState(if (total > 0) base.toFloat() / total else 1f, label = "share")
            Canvas(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape)) {
                drawRect(if (total > 0) c.boost else c.onPrimaryContainer.copy(alpha = .15f))
                if (total > 0) drawRect(c.primary, size = Size(size.width * share, size.height))
            }
        }
    }
}

/** The number large and its unit small, so that both speeds always fit on the line. */
private fun rate(perSecond: Long): AnnotatedString {
    if (perSecond <= 0) return AnnotatedString("–")
    var n = perSecond / 1000.0
    var unit = "kB/s"
    for (u in listOf("MB/s", "GB/s")) if (n >= 999.5) { n /= 1000; unit = u }
    val digits = if (n >= 99.95) 0 else if (n >= 9.995) 1 else 2
    return buildAnnotatedString {
        append(String.format(Locale.getDefault(), "%.${digits}f", n))
        withStyle(SpanStyle(fontSize = .55.em, letterSpacing = 0.em)) { append("\u00a0$unit") }
    }
}

/** "3 MB/s + ⚡ 9 MB/s": the connection's own speed, and what the booster adds. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun Speeds(base: Long, more: Long, style: TextStyle, bolt: Dp, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    // With large letters the booster takes a line of its own, rather than losing its unit.
    FlowRow(modifier.semantics(mergeDescendants = true) { contentDescription = tr("Own speed ${speed(base)}, booster adds ${speed(more)}", "Kelajuan asal ${speed(base)}, booster tambah ${speed(more)}") }) {
        Text(rate(base), style = style, maxLines = 1, softWrap = false)
        if (more > 0) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(" + ", style = style, color = c.boost)
            Icon(Icons.Bolt, null, Modifier.size(bolt), tint = c.boost)
            Text(rate(more), style = style, color = c.boost, maxLines = 1, softWrap = false)
        }
    }
}

@Composable
private fun Item(d: Download, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val c = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(24.dp), if (selected) c.secondaryContainer else c.surfaceContainer) {
        Column(Modifier.combinedClickable(onLongClick = onLongClick, onClick = onClick).padding(start = 16.dp, top = 12.dp, bottom = 14.dp, end = 4.dp).animateContentSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(CircleShape).background(if (selected) c.primary else c.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                    Icon(if (selected) Icons.Check else if (d.mime.startsWith("image/")) Icons.Image else Icons.File, null, tint = if (selected) c.onPrimary else c.onSurfaceVariant)
                }
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Text(d.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                    Text(status(d), style = MaterialTheme.typography.bodySmall, color = if (d.state == State.FAILED) c.error else c.onSurfaceVariant)
                }
                when (d.state) {
                    State.RUNNING, State.QUEUED, State.WAITING -> FilledTonalIconButton({ Downloads.pause(listOf(d.id)) }) { Icon(Icons.Pause, tr("Pause", "Jeda")) }
                    State.PAUSED -> FilledTonalIconButton({ Downloads.resume(listOf(d.id)) }) { Icon(Icons.Play, tr("Resume", "Sambung")) }
                    State.FAILED -> FilledTonalIconButton({ Downloads.resume(listOf(d.id)) }) { Icon(Icons.Refresh, tr("Retry", "Cuba semula")) }
                    State.DONE -> if (remember(d.file) { Downloads.canOpen(d) }) FilledTonalButton({ Downloads.open(d) }, contentPadding = PaddingValues(horizontal = 16.dp)) { Text(tr("Open", "Buka")) }
                }
                Box {
                    Action(Icons.More, tr("More", "Lagi")) { menu = true }
                    DropdownMenu(menu, { menu = false }) {
                        @Composable
                        fun item(icon: ImageVector, text: String, run: () -> Unit) = DropdownMenuItem({ Text(text) }, { menu = false; run() }, leadingIcon = { Icon(icon, null) })
                        if (d.state == State.DONE) {
                            item(Icons.File, tr("Open", "Buka")) { Downloads.open(d) }
                            item(Icons.Share, tr("Share", "Kongsi")) { Downloads.share(listOf(d)) }
                        }
                        if (d.url.isNotEmpty()) {
                            item(Icons.Copy, tr("Copy link", "Salin pautan")) { context.copy(d.url) }
                            item(Icons.Download, tr("Download again", "Muat turun semula")) { Downloads.again(d) }
                        }
                        item(Icons.Check, tr("Select", "Pilih"), onLongClick)
                        item(Icons.Close, tr("Remove from list", "Buang dari senarai")) { Downloads.removeLater(setOf(d.id), files = false) }
                        item(Icons.DeleteFile, tr("Delete with file", "Padam fail sekali")) { Downloads.removeLater(setOf(d.id), files = true) }
                    }
                }
            }
            if (d.state != State.DONE) {
                Spacer(Modifier.height(10.dp))
                if (d.segments.size > 1) Segments(d, Modifier.fillMaxWidth().padding(end = 12.dp).height(12.dp))
                else if (d.state == State.RUNNING && d.total <= 0) LinearWavyProgressIndicator(Modifier.fillMaxWidth().padding(end = 12.dp))
                else LinearWavyProgressIndicator({ d.fraction }, Modifier.fillMaxWidth().padding(end = 12.dp), amplitude = { if (d.state == State.RUNNING) 1f else 0f })
                if (d.state == State.RUNNING) Row(Modifier.fillMaxWidth().padding(top = 8.dp, end = 12.dp)) {
                    Speeds(d.speed - d.extra, d.extra, MaterialTheme.typography.labelLarge, 16.dp, Modifier.weight(1f))
                    if (d.retries > 0) Text(tr("${d.retries}× retried", "${d.retries}× cuba semula"), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

private fun status(d: Download): String {
    val amount = if (d.total > 0) "${size(d.done)} / ${size(d.total)}" else size(d.done)
    return when (d.state) {
        State.QUEUED -> tr("Queued", "Dalam giliran")
        State.RUNNING -> if (d.done == 0L && d.speed == 0L) tr("Connecting…", "Menyambung…") else listOfNotNull(amount, d.secondsLeft?.let { tr("${duration(it)} left", "lagi ${duration(it)}") }).joinToString(" · ")
        State.PAUSED -> tr("Paused · $amount", "Dijeda · $amount")
        State.WAITING -> tr("Waiting for a connection, will retry · $amount", "Menunggu sambungan, akan cuba semula · $amount")
        State.DONE -> listOfNotNull(size(d.total), if (d.took > 0) tr("in ", "dalam ") + duration(((d.took + 500) / 1000).coerceAtLeast(1)) else null, ago(d.time)).joinToString(" · ")
        State.FAILED -> tr("Failed: ", "Gagal: ") + (d.error ?: tr("unknown", "tidak diketahui"))
    }
}

/** One lane per connection's part of the file. */
@Composable
private fun Segments(d: Download, modifier: Modifier) {
    val c = MaterialTheme.colorScheme
    Canvas(modifier.clip(CircleShape)) {
        drawRect(c.surfaceContainerHighest)
        if (d.total <= 0) return@Canvas
        val per = size.width / d.total
        d.segments.forEach { (start, pos, end) ->
            drawRect(if (d.state == State.RUNNING) c.primary else c.outline, Offset(start * per, 0f), Size((pos - start) * per, size.height))
            if (start > 0) drawRect(c.surfaceContainer, Offset(start * per - 1, 0f), Size(2f, size.height))
            if (pos in (start + 1)..<end && d.state == State.RUNNING) drawRect(c.tertiary, Offset(pos * per - 2, 0f), Size(4f, size.height))
        }
    }
}

/** Shown before a download starts. */
@Composable
fun OfferDialog(o: Offer, onClose: () -> Unit) {
    var name by remember { mutableStateOf(o.name) }
    var connections by remember { mutableFloatStateOf(Settings.now.connections.toFloat()) }
    AlertDialog(
        onClose, title = { Text(tr("Download file?", "Muat turun fail?")) },
        confirmButton = { Button({ Downloads.start(o, name, connections.toInt()); onClose() }, enabled = name.isNotBlank()) { Text(tr("Download", "Muat turun")) } },
        dismissButton = { TextButton(onClose) { Text(tr("Cancel", "Batal")) } },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(tr("File name", "Nama fail")) })
                Text(if (o.size > 0) size(o.size) else tr("Size unknown", "Saiz tidak diketahui"), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium)
                Text(tr("Connections at once: ${connections.toInt()}", "Sambungan serentak: ${connections.toInt()}"), Modifier.padding(top = 14.dp), style = MaterialTheme.typography.labelLarge)
                Slider(connections, { connections = it }, valueRange = 1f..16f, steps = 14)
            }
        },
    )
}
