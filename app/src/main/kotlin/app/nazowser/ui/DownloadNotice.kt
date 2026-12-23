package app.nazowser.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.nazowser.core.tr
import app.nazowser.download.Downloads
import app.nazowser.web.Prompts
import kotlinx.coroutines.delay

/** Where the menu button is, for downloads to fly to. */
private var menuAt by mutableStateOf<Offset?>(null)
/** The menu button swells when one lands. */
private val landing = Animatable(1f)

/** The menu button, with the progress of what is being downloaded around it. */
@Composable
fun MenuButton(onClick: () -> Unit) {
    val list by Downloads.list.collectAsState()
    val busy = list.filter { it.busy }
    IconButton(onClick, Modifier.onGloballyPositioned { menuAt = it.boundsInRoot().center }.graphicsLayer { scaleX = landing.value; scaleY = landing.value }) {
        if (busy.isNotEmpty()) {
            val known = busy.filter { it.total > 0 }
            val color = MaterialTheme.colorScheme.primary
            if (known.isEmpty()) CircularProgressIndicator(Modifier.size(34.dp), color, 2.5.dp)
            else CircularProgressIndicator({ known.sumOf { it.done }.toFloat() / known.sumOf { it.total } }, Modifier.size(34.dp), color, 2.5.dp)
        }
        Icon(Icons.More, "Menu")
    }
}

/** A download flies into the menu, and a note stays a moment that opens the list. */
@Composable
fun DownloadNotice(bottom: Boolean, onOpen: () -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val notice by Prompts.notice.collectAsState()
    var shown by remember { mutableStateOf<Prompts.Notice?>(null) }
    var visible by remember { mutableStateOf(false) }
    val way = remember { Animatable(1f) }
    val density = LocalDensity.current
    LaunchedEffect(notice) {
        val n = notice ?: return@LaunchedEffect
        shown = n
        visible = true
        if (n.file == null && menuAt != null) {
            way.snapTo(0f)
            way.animateTo(1f, tween(800, easing = FastOutSlowInEasing))
            landing.animateTo(1.35f, tween(110))
            landing.animateTo(1f, tween(260))
        }
        // Long enough to be seen and tapped after looking away.
        delay(if (n.file == null) 3000 else 30_000)
        visible = false
        Prompts.notice.value = null
    }
    val c = MaterialTheme.colorScheme
    AnimatedVisibility(
        visible, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)).padding(12.dp, 0.dp, 12.dp, if (bottom) 72.dp else 20.dp),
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
    val to = menuAt
    if (way.value < 1f && to != null) {
        val half = with(density) { 24.dp.toPx() }
        val from = Offset(constraints.maxWidth / 2f, constraints.maxHeight * .72f)
        Box(
            Modifier.size(48.dp).graphicsLayer {
                val t = way.value
                // A thrown arc rather than a straight line.
                val over = Offset(from.x * .55f, (from.y + to.y) / 2)
                val at = from * ((1 - t) * (1 - t)) + over * (2 * t * (1 - t)) + to * (t * t)
                translationX = at.x - half; translationY = at.y - half
                scaleX = 1.15f - .7f * t; scaleY = scaleX
                alpha = if (t < .85f) 1f else (1 - t) / .15f
            }.background(c.primary, CircleShape), Alignment.Center,
        ) { Icon(Icons.Download, null, tint = c.onPrimary) }
    }
}
