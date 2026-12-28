package app.nazowser.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.nazowser.core.tr
import app.nazowser.download.Downloads
import app.nazowser.web.Prompts
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter

/** Where the menu button is, for downloads to fly to. */
private var menuAt by mutableStateOf<Offset?>(null)
/** The card a download was started from, until it is on its way. */
var thrown: Rect? = null
const val SCRIM = .45f
val CORNER = 28.dp

/** How large each dot of the menu button is: gone while a download is on its way, and swollen when one lands. */
private val dots = List(3) { mutableFloatStateOf(1f) }
private val APART = 6.dp
private const val FOLD = 300
private const val FLIGHT = 560
/** Between one dot and the next. */
private const val AFTER = 110
private const val LAND = 180
/** The finished download the mark was last shown for. */
private var marked = 0L

/** The menu button, with the progress of what is being downloaded around it. */
@Composable
fun MenuButton(onClick: () -> Unit) {
    val list by Downloads.list.collectAsState()
    val notice by Prompts.notice.collectAsState()
    val busy = list.filter { it.busy }
    val tick = remember { Animatable(0f) }
    val done = notice?.file?.id
    LaunchedEffect(done) {
        if (done == null || done == marked) return@LaunchedEffect tick.snapTo(0f)
        marked = done
        tick.animateTo(1f, tween(180))
        delay(900)
        tick.animateTo(0f, tween(180))
    }
    IconButton(onClick, Modifier.onGloballyPositioned { menuAt = it.boundsInRoot().center }) {
        val primary = MaterialTheme.colorScheme.primary
        if (busy.isNotEmpty()) {
            val known = busy.filter { it.total > 0 }
            if (known.isEmpty()) CircularProgressIndicator(Modifier.size(34.dp), primary, 2.5.dp)
            else CircularProgressIndicator({ known.sumOf { it.done }.toFloat() / known.sumOf { it.total } }, Modifier.size(34.dp), primary, 2.5.dp)
        }
        val colour = LocalContentColor.current
        Canvas(Modifier.size(24.dp).semantics { contentDescription = "Menu" }) {
            dots.forEachIndexed { i, size -> drawCircle(colour, 2.dp.toPx() * size.floatValue, center + Offset(0f, (i - 1) * APART.toPx()), 1 - tick.value) }
        }
        Icon(Icons.Check, null, Modifier.graphicsLayer { alpha = tick.value; scaleX = .4f + .6f * tick.value; scaleY = scaleX }, tint = primary)
    }
}

/** A download folds up into the three dots of the menu, and a note stays a moment that opens the list. */
@Composable
fun DownloadNotice(bottom: Boolean, onOpen: () -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val notice by Prompts.notice.collectAsState()
    var shown by remember { mutableStateOf<Prompts.Notice?>(null) }
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(notice) {
        val n = notice ?: return@LaunchedEffect
        shown = n
        visible = true
        // Long enough to be seen and tapped after looking away.
        delay(if (n.file == null) 3000 else 30_000)
        visible = false
        Prompts.notice.value = null
    }
    val c = MaterialTheme.colorScheme
    AnimatedVisibility(
        visible, Modifier.align(Alignment.BottomCenter).ridesKeyboard().aboveKeyboard().padding(12.dp, 0.dp, 12.dp, if (bottom) 72.dp else 20.dp),
        enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut(),
    ) {
        val n = shown ?: return@AnimatedVisibility
        Surface(Modifier.fillMaxWidth(), RoundedCornerShape(24.dp), c.primaryContainer, shadowElevation = 6.dp) {
            val close = { visible = false; Prompts.notice.value = null }
            val file = n.file
            Column(Modifier.clickable { close(); onOpen() }.padding(12.dp, 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp).background(c.primary, CircleShape), Alignment.Center) { Icon(if (file != null) Icons.Check else Icons.Download, null, tint = c.onPrimary) }
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(if (file != null) tr("Download finished", "Siap dimuat turun") else tr("Downloading", "Memuat turun"), style = MaterialTheme.typography.labelMedium, color = c.onPrimaryContainer)
                        Text(n.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.titleSmall, color = c.onPrimaryContainer)
                        if (file != null) Text(
                            listOfNotNull(finishedIn(file), size(file.total), if (n.more > 0) tr("and ${n.more} more", "dan ${n.more} lagi") else null).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = c.onPrimaryContainer,
                        )
                    }
                    if (file != null) IconButton(close) { Icon(Icons.Close, tr("Close", "Tutup"), tint = c.onPrimaryContainer) }
                    else Text(tr("View", "Lihat"), Modifier.padding(end = 6.dp), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = c.primary)
                }
                if (file != null) Row(Modifier.align(Alignment.End).padding(top = 6.dp), Arrangement.spacedBy(8.dp)) {
                    TextButton({ close(); onOpen() }) { Text(tr("All downloads", "Semua muat turun")) }
                    if (remember(file.id) { Downloads.canOpen(file) }) Button({ close(); Downloads.open(file) }) { Text(tr("Open", "Buka")) }
                }
            }
        }
    }
    Flight(constraints.maxWidth, constraints.maxHeight)
}

/** Apart from the note: a small file may be done before its dots are there. */
@Composable
private fun Flight(width: Int, height: Int) {
    var card by remember { mutableStateOf<Rect?>(null) }
    var fold by remember { mutableFloatStateOf(1f) }
    // Milliseconds since the first dot left.
    var time by remember { mutableFloatStateOf(-1f) }
    LaunchedEffect(Unit) {
        Prompts.notice.filter { it != null && it.file == null }.collect {
            card = thrown.also { thrown = null }
            if (menuAt == null) return@collect
            try {
                if (card != null) animate(0f, 1f, animationSpec = tween(FOLD, easing = FastOutSlowInEasing)) { v, _ -> fold = v; dots.forEach { it.floatValue = 1 - v } }
                else dots.forEach { it.floatValue = 0f }
                val all = FLIGHT + 2 * AFTER + LAND
                animate(0f, all.toFloat(), animationSpec = tween(all, easing = LinearEasing)) { v, _ ->
                    time = v
                    dots.forEachIndexed { i, size ->
                        val landed = (v - i * AFTER - FLIGHT) / LAND
                        size.floatValue = if (landed < 0) 0f else 1 + 1.4f * (1 - landed.coerceAtMost(1f))
                    }
                }
            } finally {
                fold = 1f; time = -1f
                dots.forEach { it.floatValue = 1f }
            }
        }
    }
    val c = MaterialTheme.colorScheme
    Canvas(Modifier.fillMaxSize()) {
        val menu = menuAt ?: return@Canvas
        val from = card?.center ?: Offset(width / 2f, height * .72f)
        val small = Size(90.dp.toPx(), 22.dp.toPx())
        card?.takeIf { fold < 1f }?.let {
            drawRect(c.scrim, alpha = SCRIM * (1 - fold))
            val size = lerp(it.size, small, fold)
            drawRoundRect(lerp(c.surfaceContainerHigh, c.primary, fold), from - size.center, size, CornerRadius(minOf(CORNER.toPx(), size.minDimension / 2)))
        }
        if (time >= 0) for (i in 0..2) {
            val part = (time - i * AFTER) / FLIGHT
            if (part >= 1f) continue
            val t = FastOutSlowInEasing.transform(part.coerceAtLeast(0f))
            val start = from + Offset((i - 1) * 34.dp.toPx(), 0f)
            val to = menu + Offset(0f, (i - 1) * APART.toPx())
            // Thrown in arcs that part and meet again.
            val over = Offset(start.x + ((i - 1) * 46 - 30).dp.toPx(), (start.y + to.y) * .38f)
            drawCircle(c.primary, lerp(11.dp.toPx(), 2.dp.toPx(), t), start * ((1 - t) * (1 - t)) + over * (2 * t * (1 - t)) + to * (t * t))
        }
    }
}
