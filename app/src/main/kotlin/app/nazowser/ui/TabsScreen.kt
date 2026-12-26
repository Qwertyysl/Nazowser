package app.nazowser.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.nazowser.core.count
import app.nazowser.core.tr
import app.nazowser.web.Tab
import app.nazowser.web.Tabs
import app.nazowser.web.hostOf

@Composable
fun TabsScreen(onBack: () -> Unit) {
    val state = rememberLazyGridState((Tabs.list.indexOf(Tabs.current)).coerceAtLeast(0))
    var asking by remember { mutableStateOf(false) }
    if (asking) AskDialog(tr("${Tabs.list.size} tabs will be closed.", "${Tabs.list.size} tab akan ditutup."), tr("Close all tabs?", "Tutup semua tab?"), tr("Close", "Tutup"), tr("Cancel", "Batal")) { yes -> asking = false; if (yes) { Tabs.closeAll(); onBack() } }
    Scaffold(
        bottomBar = { Foot() },
        topBar = {
            Bar(count(Tabs.list.size, "tab", "tab"), onBack) {
                Action(Icons.Delete, tr("Close all", "Tutup semua")) { asking = true }
                Action(Icons.Add, tr("New tab", "Tab baru")) { Tabs.open(); onBack() }
            }
        },
    ) { inner ->
        LazyVerticalGrid(
            GridCells.Adaptive(300.dp), Modifier.padding(inner).fillMaxSize(), state, PaddingValues(12.dp, 0.dp, 12.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(Tabs.list, key = { it.id }) { t -> TabRow(t, Modifier.animateItem()) { Tabs.select(t); onBack() } }
        }
    }
}

@Composable
private fun Mark(t: Tab, dp: Int) {
    if (t.home) Icon(Icons.Home, null, Modifier.size(dp.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    else SiteIcon(t.url, hostOf(t.url).removePrefix("www."), dp)
}

/** Whether something is heard from this tab. */
internal val Tab.sounds get() = media?.let { it.playing && it.loud } == true

/** Which tab the sound comes from. */
@Composable
private fun Sounds(t: Tab, modifier: Modifier) {
    if (t.sounds) Icon(Icons.Sound, tr("Playing", "Sedang main"), modifier, tint = MaterialTheme.colorScheme.primary)
}

@Composable
private fun TabRow(t: Tab, modifier: Modifier, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(14.dp)).background(if (t == Tabs.current) c.secondaryContainer else c.surface)
            .clickable(onClick = onClick).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Mark(t, 24)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(t.shownTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            if (!t.home) Text(hostOf(t.url).removePrefix("www."), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
        }
        Sounds(t, Modifier.padding(start = 8.dp).size(20.dp))
        IconButton({ Tabs.close(t) }) { Icon(Icons.Close, tr("Close ${t.shownTitle}", "Tutup ${t.shownTitle}"), Modifier.size(18.dp), tint = c.onSurfaceVariant) }
    }
}

/** The row of tabs beside the page. */
@Composable
fun Strip() {
    val state = rememberLazyListState()
    val at = Tabs.list.indexOf(Tabs.current)
    LaunchedEffect(at, Tabs.list.size) { if (at >= 0) state.animateScrollToItem(at) }
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().background(c.surface).height(36.dp), verticalAlignment = Alignment.CenterVertically) {
        LazyRow(Modifier.weight(1f), state, PaddingValues(start = 6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            items(Tabs.list, key = { it.id }) { t ->
                val here = t == Tabs.current
                Row(
                    Modifier.animateItem().height(32.dp).widthIn(max = if (here) 160.dp else 112.dp).clip(RoundedCornerShape(10.dp))
                        .background(if (here) c.secondaryContainer else c.surface).clickable { Tabs.select(t) }.padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Mark(t, 16)
                    Sounds(t, Modifier.padding(start = 4.dp).size(16.dp))
                    Text(t.shownTitle, Modifier.weight(1f, fill = false).padding(start = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                    // Only here, so that choosing a tab never closes it.
                    if (here) Box(
                        Modifier.padding(start = 2.dp).size(32.dp).clip(CircleShape).clickable { Tabs.close(t) }.semantics { contentDescription = tr("Close ${t.shownTitle}", "Tutup ${t.shownTitle}") }, contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Close, null, Modifier.size(14.dp)) }
                }
            }
        }
        IconButton({ Tabs.open() }, Modifier.size(40.dp, 36.dp)) { Icon(Icons.Add, tr("New tab", "Tab baru"), Modifier.size(20.dp)) }
    }
}
