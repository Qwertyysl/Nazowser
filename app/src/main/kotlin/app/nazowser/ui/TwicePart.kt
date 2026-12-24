package app.nazowser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.nazowser.core.tr
import app.nazowser.web.Tab
import app.nazowser.web.Twice

/** Pages that list items offer to look for those that were scanned twice. */
@Composable
fun TwiceButton(tab: Tab) {
    if (tab.home || tab.twice != null) return
    var hidden by rememberSaveable(tab.id) { mutableStateOf("") }
    val page = tab.url.substringBefore('?')
    if (!tab.loading && page != hidden && tab.usual?.shown.isNullOrEmpty() && Twice.offered(tab.url, tab.title, tab.said)) Surface(Modifier.padding(12.dp), CircleShape, MaterialTheme.colorScheme.primaryContainer, shadowElevation = 4.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.clickable { Twice.open(tab) }.heightIn(min = 48.dp).padding(start = 16.dp, end = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Icon(Icons.Twice, null, Modifier.size(20.dp))
                Text(tr("Find duplicates", "Cari berganda"), style = MaterialTheme.typography.labelLarge)
            }
            Action(Icons.Close, tr("Hide", "Sorok")) { hidden = page }
        }
    }
}

/** What was found. Below the page and not over it, or the last rows could not be seen. */
@Composable
fun TwiceList(tab: Tab) { if (!tab.home) tab.twice?.let { Results(it) } }

@Composable
private fun Results(twice: Twice) = Surface(Modifier.fillMaxWidth(), RoundedCornerShape(28.dp, 28.dp), MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 8.dp) {
    val c = MaterialTheme.colorScheme
    val f = twice.found
    // The page needs the little room there is beside the keyboard.
    val small = WindowInsets.keyboard.getBottom(LocalDensity.current) > 0
    Column(Modifier.padding(bottom = 8.dp)) {
        Row(Modifier.padding(start = 20.dp, top = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        f == null -> tr("Looking…", "Mencari…")
                        f.rows == 0 -> tr("No list found on this page", "Tiada senarai dalam laman ni")
                        f.groups.isEmpty() -> tr("Nothing is here twice", "Tiada yang berganda")
                        f.groups.size == 1 -> tr("1 item is here more than once", "1 barang ada lebih dari sekali")
                        else -> tr("${f.groups.size} items are here more than once", "${f.groups.size} barang ada lebih dari sekali")
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
                // Which column was compared is a guess, so it is always told.
                if (f != null && f.rows > 0) Text(tr("${f.rows} rows compared by “${f.by}”", "${f.rows} baris dibanding ikut “${f.by}”"), color = c.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            }
            Action(Icons.Refresh, tr("Look again", "Cari semula")) { twice.find(f?.by.orEmpty()) }
            Action(Icons.Close, tr("Close", "Tutup"), onClick = twice::close)
        }
        if (f != null && f.columns.size > 1 && !small) LazyRow(contentPadding = PaddingValues(20.dp, 0.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(f.columns) { FilterChip(it == f.by, { twice.find(it) }, { Text(it, maxLines = 1) }) }
        }
        if (f != null && !small) LazyColumn(Modifier.heightIn(max = 208.dp)) {
            itemsIndexed(f.groups) { i, g ->
                val here = i == twice.group
                Row(
                    Modifier.fillMaxWidth().background(if (here) c.secondaryContainer else Color.Transparent).clickable { twice.go(i) }.heightIn(min = 52.dp).padding(20.dp, 6.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(16.dp).clip(CircleShape).background(Color(g.color)))
                    Column(Modifier.weight(1f)) {
                        Text(g.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(tr("Rows ", "Baris ") + g.at.joinToString(), color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                    }
                    Text(if (here) "${twice.which + 1}/${g.at.size}" else "×${g.at.size}", color = c.boost, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}
