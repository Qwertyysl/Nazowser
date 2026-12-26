package app.nazowser.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.nazowser.App
import app.nazowser.R
import app.nazowser.core.Db
import app.nazowser.core.Dial
import app.nazowser.core.Native
import app.nazowser.core.Prefs
import app.nazowser.core.Settings
import app.nazowser.core.Stats
import app.nazowser.core.tr
import app.nazowser.web.Blocker
import app.nazowser.web.Near
import app.nazowser.web.hostOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

private val palette = listOf(0xFFE53935, 0xFFF4511E, 0xFFFB8C00, 0xFF43A047, 0xFF00897B, 0xFF1E88E5, 0xFF3949AB, 0xFF8E24AA, 0xFFD81B60, 0xFF546E7A, 0xFF424242)
    .map { it.toInt() }
fun dialColor(url: String) = palette[Math.floorMod(hostOf(url).hashCode(), palette.size)]

@Composable
fun Home(p: Prefs, onStats: (Boolean) -> Unit, onOpen: (String) -> Unit) {
    val dials by Db.dials.collectAsState()
    val blocked by Blocker.total.collectAsState()
    val saved by Stats.savedTotal.collectAsState()
    LaunchedEffect(Unit) { Stats.countSaved() }
    var editing by rememberSaveable { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<Dial?>(null) }
    val state = rememberLazyGridState()
    val haptics = LocalHapticFeedback.current
    val makeDefault = offerDefaultBrowser()
    var declined by remember { mutableStateOf(Settings.mark("declinedDefault") != 0L) }

    // The order while dragging; saved when the finger lifts.
    var order by remember { mutableStateOf(dials) }
    var dragged by remember { mutableStateOf<Long?>(null) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(dials) { if (dragged == null) order = dials }
    val latest by rememberUpdatedState(order)

    fun info(id: Any?): LazyGridItemInfo? = state.layoutInfo.visibleItemsInfo.find { it.key == id }

    LazyVerticalGrid(
        GridCells.Adaptive((p.dialSize.dp + 16).dp), Modifier.fillMaxSize().pointerInput(Unit) {
            detectDragGesturesAfterLongPress(
                onDragStart = { at ->
                    val hit = state.layoutInfo.visibleItemsInfo.find { i ->
                        i.key is Long && at.x.toInt() in i.offset.x..(i.offset.x + i.size.width) && at.y.toInt() in i.offset.y..(i.offset.y + i.size.height)
                    }
                    if (hit != null) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        editing = true
                        dragged = hit.key as Long
                        offset = Offset.Zero
                    }
                },
                onDrag = { change, by ->
                    val id = dragged ?: return@detectDragGesturesAfterLongPress
                    change.consume()
                    offset += by
                    val me = info(id) ?: return@detectDragGesturesAfterLongPress
                    val x = me.offset.x + offset.x + me.size.width / 2
                    val y = me.offset.y + offset.y + me.size.height / 2
                    val over = state.layoutInfo.visibleItemsInfo.find { i ->
                        i.key is Long && i.key != id && x.toInt() in i.offset.x..(i.offset.x + i.size.width) && y.toInt() in i.offset.y..(i.offset.y + i.size.height)
                    }
                    if (over != null) {
                        val list = latest.toMutableList()
                        val from = list.indexOfFirst { it.id == id }
                        val to = list.indexOfFirst { it.id == over.key }
                        if (from >= 0 && to >= 0) {
                            list.add(to, list.removeAt(from))
                            order = list
                            // Stay under the finger although the slot changed.
                            offset += Offset((me.offset.x - over.offset.x).toFloat(), (me.offset.y - over.offset.y).toFloat())
                        }
                    }
                },
                onDragEnd = { dragged = null; offset = Offset.Zero; Db.orderDials(latest) },
                onDragCancel = { dragged = null; offset = Offset.Zero },
            )
        },
        state, PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item("head", span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Image(painterResource(R.drawable.ic_launcher_foreground), "Nazowser", Modifier.size(150.dp).height(110.dp), contentScale = ContentScale.Crop)
                Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    val c = MaterialTheme.colorScheme
                    Fact(Icons.Shield, number(blocked), tr("ads blocked", "iklan disekat"), c.primary) { onStats(false) }
                    Fact(Icons.Leaf, size(saved), tr("data saved", "data dijimat"), c.eco) { onStats(true) }
                }
                Box(Modifier.fillMaxWidth(), Alignment.CenterEnd) {
                    if (editing) FilledTonalButton({ editing = false }) { Text(tr("Done", "Siap")) }
                    else TextButton({ editing = true }) { Text(tr("Edit", "Ubah")) }
                }
            }
        }
        if (makeDefault != null && !declined) item("default", span = { GridItemSpan(maxLineSpan) }) {
            Surface(Modifier.fillMaxWidth(), RoundedCornerShape(24.dp), MaterialTheme.colorScheme.secondaryContainer) {
                Row(Modifier.padding(start = 18.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Open links from all apps here", "Buka pautan dari semua app di sini"), Modifier.weight(1f).padding(vertical = 14.dp), style = MaterialTheme.typography.bodyMedium)
                    TextButton(makeDefault) { Text(tr("Set", "Tetapkan")) }
                    Action(Icons.Close, tr("No thanks", "Tak perlu")) { declined = true; Settings.mark("declinedDefault", 1) }
                }
            }
        }
        items(order, key = { it.id }) { d ->
            val lifted = d.id == dragged
            val scale by animateFloatAsState(if (lifted) 1.12f else 1f, label = "lift")
            Tile(
                p.dialSize.dp, d.title, editing,
                Modifier.zIndex(if (lifted) 1f else 0f).then(if (lifted) Modifier else Modifier.animateItem()).graphicsLayer {
                    if (lifted) { translationX = offset.x; translationY = offset.y }
                    scaleX = scale; scaleY = scale
                },
                onRemove = { Db.removeDial(d.id) }, onTouch = { if (!editing) Near.to(d.url) }, onClick = { if (editing) dialog = d else onOpen(d.url) },
            ) { SiteIcon(d.url, d.title, p.dialSize.dp, if (d.color != 0) d.color else dialColor(d.url)) }
        }
        item("add") {
            Tile(p.dialSize.dp, tr("Add", "Tambah"), false, onRemove = {}, onClick = { dialog = Dial(0, "", "", 0) }) {
                Box(
                    Modifier.fillMaxSize().border(2.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(28)),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Add, null, Modifier.size((p.dialSize.dp * .4f).dp), tint = MaterialTheme.colorScheme.primary) }
            }
        }
    }
    dialog?.let { d -> DialDialog(d) { dialog = null } }
}

/** A number that opens its graph. */
@Composable
private fun RowScope.Fact(icon: ImageVector, value: String, about: String, color: Color, onClick: () -> Unit) =
    Surface(onClick, Modifier.weight(1f), shape = RoundedCornerShape(22.dp), color = color.copy(alpha = .1f)) {
        Row(Modifier.padding(14.dp, 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(24.dp), tint = color)
            Column {
                Text(value, maxLines = 1, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(about, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

/** The moment a finger comes down, whatever it goes on to do. */
@Composable
private fun Modifier.onTouch(then: () -> Unit): Modifier {
    val now by rememberUpdatedState(then)
    return pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false); now() } }
}

@Composable
private fun Tile(dp: Int, label: String, editing: Boolean, modifier: Modifier = Modifier, onRemove: () -> Unit, onTouch: () -> Unit = {}, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(24.dp)).onTouch(onTouch).clickable(onClickLabel = if (editing) tr("Edit", "Ubah") else tr("Open", "Buka"), onClick = onClick).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(dp.dp)) {
            icon()
            androidx.compose.animation.AnimatedVisibility(editing, Modifier.align(Alignment.TopEnd)) {
                Box(
                    Modifier.size(30.dp).clip(CircleShape).background(MaterialTheme.colorScheme.errorContainer).clickable(onClickLabel = tr("Remove $label", "Buang $label"), onClick = onRemove)
                        .semantics { contentDescription = tr("Remove $label", "Buang $label") },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Close, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onErrorContainer) }
            }
        }
        Text(
            label, Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

private val iconCache = object : LinkedHashMap<String, Bitmap?>(16, .75f, true) {
    override fun removeEldestEntry(eldest: Map.Entry<String, Bitmap?>) = size > 48
}

/** The site's own icon when it has a good one, else its initial. */
@Composable
fun SiteIcon(url: String, title: String, dp: Int, color: Int = dialColor(url)) {
    val host = hostOf(url)
    val icon by produceState(iconCache[host], host) {
        if (host.isNotEmpty() && host !in iconCache) { value = withContext(Dispatchers.IO) { siteIcon(host) }; iconCache[host] = value }
    }
    val bitmap = icon
    Box(
        Modifier.size(dp.dp).clip(RoundedCornerShape(28)).background(if (bitmap != null) MaterialTheme.colorScheme.surfaceContainerHigh else Color(color)),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(if (dp < 40) 1f else .68f).clip(RoundedCornerShape(22)), contentScale = ContentScale.Fit)
        else Text(title.trim().take(1).uppercase(), color = Color.White, fontSize = (dp * .46f).sp, fontWeight = FontWeight.Bold)
    }
}

private fun siteIcon(host: String): Bitmap? {
    val cache = File(App.it.cacheDir, "images").path
    for (path in listOf("apple-touch-icon.png", "favicon.ico")) {
        val b = Native.fetchImage("https://$host/$path", "", "[]", cache) ?: continue
        val head = 4 + ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).int
        val icon = BitmapFactory.decodeByteArray(b, head, b.size - head) ?: continue
        if (icon.width >= 32) return if (icon.width > 192) Bitmap.createScaledBitmap(icon, 192, 192 * icon.height / icon.width, true) else icon
    }
    return null
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DialDialog(d: Dial, onClose: () -> Unit) {
    var title by remember { mutableStateOf(d.title) }
    var url by remember { mutableStateOf(d.url) }
    var color by remember { mutableIntStateOf(d.color) }
    AlertDialog(
        onClose,
        confirmButton = {
            Button({
                val address = asAddress(url) ?: "https://${url.trim()}"
                Db.saveDial(d.copy(title = title.trim().ifEmpty { hostOf(address).removePrefix("www.") }, url = address, color = if (color != 0) color else dialColor(address)))
                onClose()
            }, enabled = url.isNotBlank()) { Text(tr("Save", "Simpan")) }
        },
        dismissButton = {
            if (d.id != 0L) TextButton({ Db.removeDial(d.id); onClose() }) { Text(tr("Remove", "Buang")) }
            TextButton(onClose) { Text(tr("Cancel", "Batal")) }
        },
        title = { Text(if (d.id == 0L) tr("Add dial", "Tambah dail") else tr("Edit dial", "Ubah dail")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text(tr("Address", "Alamat")) }, placeholder = { Text("contoh.com") }, singleLine = true)
                OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text(tr("Name", "Nama")) }, singleLine = true)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    palette.forEachIndexed { i, c ->
                        Box(
                            Modifier.size(36.dp).clip(CircleShape).background(Color(c)).clickable { color = c }.semantics { contentDescription = tr("Colour ${i + 1}", "Warna ${i + 1}") },
                            contentAlignment = Alignment.Center,
                        ) { if (c == color) Icon(Icons.Check, tr("Selected", "Dipilih"), tint = Color.White) }
                    }
                }
            }
        },
    )
}
