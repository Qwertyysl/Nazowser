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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.nazowser.web.Tab
import app.nazowser.web.Tabs
import app.nazowser.web.hostOf

@Composable
fun TabsScreen(onBack: () -> Unit) {
    val state = rememberLazyGridState((Tabs.list.indexOf(Tabs.current)).coerceAtLeast(0))
    Scaffold(
        topBar = { Bar("${Tabs.list.size} tab", onBack) { Action(Icons.Delete, "Tutup semua") { Tabs.closeAll(); onBack() } } },
        floatingActionButton = { ExtendedFloatingActionButton(onClick = { Tabs.open(); onBack() }, icon = { Icon(Icons.Add, null) }, text = { Text("Tab baru") }) },
    ) { inner ->
        LazyVerticalGrid(
            GridCells.Adaptive(160.dp), Modifier.padding(inner).fillMaxSize(), state, PaddingValues(16.dp, 4.dp, 16.dp, 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(Tabs.list, key = { it.id }) { t -> Card(t, Modifier.animateItem()) { Tabs.select(t); onBack() } }
        }
    }
}

@Composable
private fun Card(t: Tab, modifier: Modifier, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val here = t == Tabs.current
    Column(
        modifier.clip(RoundedCornerShape(24.dp)).background(if (here) c.primaryContainer else c.surfaceContainerHigh)
            .then(if (here) Modifier.border(2.dp, c.primary, RoundedCornerShape(24.dp)) else Modifier).clickable(onClick = onClick),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (t.media?.playing == true) Icon(Icons.Play, "Sedang main", Modifier.size(16.dp), tint = c.primary)
            Text(t.shownTitle, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
            Action(Icons.Close, "Tutup ${t.shownTitle}") { Tabs.close(t) }
        }
        Box(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp).fillMaxWidth().aspectRatio(.8f).clip(RoundedCornerShape(16.dp)).background(c.surface), contentAlignment = Alignment.Center) {
            val picture = t.preview
            if (t.home) Icon(Icons.Home, null, Modifier.size(40.dp), tint = c.outline)
            else if (picture != null) Image(picture.asImageBitmap(), null, Modifier.fillMaxSize(), alignment = Alignment.TopCenter, contentScale = ContentScale.Crop)
            else Text(hostOf(t.url), Modifier.padding(12.dp), color = c.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** The row of tabs beside the page. */
@Composable
fun Strip() {
    val state = rememberLazyListState()
    val at = Tabs.list.indexOf(Tabs.current)
    LaunchedEffect(at, Tabs.list.size) { if (at >= 0) state.animateScrollToItem(at) }
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
        LazyRow(Modifier.weight(1f), state, PaddingValues(start = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            items(Tabs.list, key = { it.id }) { t ->
                val here = t == Tabs.current
                Row(
                    Modifier.animateItem().height(38.dp).widthIn(min = 96.dp, max = 180.dp).clip(RoundedCornerShape(if (here) 19.dp else 12.dp))
                        .background(if (here) c.secondaryContainer else c.surfaceContainer).clickable { Tabs.select(t) }.padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (t.media?.playing == true) Icon(Icons.Play, "Sedang main", Modifier.size(14.dp), tint = c.primary)
                    Text(t.shownTitle, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                    Box(
                        Modifier.size(38.dp).clickable { Tabs.close(t) }.semantics { contentDescription = "Tutup ${t.shownTitle}" }, contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Close, null, Modifier.size(16.dp)) }
                }
            }
        }
        Action(Icons.Add, "Tab baru") { Tabs.open() }
    }
}
