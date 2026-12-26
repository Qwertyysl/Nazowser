package app.nazowser.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.nazowser.core.Db
import app.nazowser.core.Dial
import app.nazowser.core.Updates
import app.nazowser.core.tr
import app.nazowser.download.Downloads
import app.nazowser.web.Printer
import app.nazowser.web.Prompts
import app.nazowser.web.Tab
import app.nazowser.web.Tabs
import app.nazowser.web.hostOf

private class Tile(val icon: ImageVector, val label: String, val on: Boolean = false, val badge: String? = null, val enabled: Boolean = true, val run: () -> Unit)

@Composable
fun Menu(tab: Tab, onFind: () -> Unit, go: (Screen) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val c = MaterialTheme.colorScheme
    val bookmarks by Db.bookmarks.collectAsState()
    val downloads by Downloads.list.collectAsState()
    val busy = downloads.count { it.busy }
    val update by Updates.now.collectAsState()
    val marked = bookmarks.any { it.url == tab.url }
    val web = !tab.home && tab.url.startsWith("http")
    Sheet(onClose) {
        Column(Modifier.padding(16.dp, 0.dp, 16.dp, 16.dp), Arrangement.spacedBy(12.dp)) {
            Surface(shape = RoundedCornerShape(28.dp), color = c.surfaceContainerHighest) {
                Row(Modifier.fillMaxWidth().padding(8.dp, 4.dp), Arrangement.SpaceBetween) {
                    Action(Icons.Back, tr("Back", "Undur"), !tab.home) { tab.back(); onClose() }
                    Action(Icons.Forward, tr("Forward", "Maju"), tab.canForward || tab.home && tab.url.isNotEmpty()) { tab.forward(); onClose() }
                    Action(Icons.Refresh, tr("Reload", "Muat semula"), web) { tab.reload(); onClose() }
                    Action(if (marked) Icons.Star else Icons.StarOff, if (marked) tr("Remove bookmark", "Buang penanda") else tr("Bookmark page", "Tanda laman"), web) { if (marked) Db.unbookmark(tab.url) else Db.bookmark(tab.url, tab.title) }
                    Action(Icons.Share, tr("Share", "Kongsi"), web) { context.shareText(tab.url); onClose() }
                }
            }
            // Every tile keeps its place, so the hand learns where it is.
            val tiles = listOf(
                Tile(Icons.Add, tr("New tab", "Tab baru")) { Tabs.open() },
                Tile(Icons.Download, tr("Downloads", "Muat turun"), badge = if (busy > 0) "$busy" else null) { go(Screen.DOWNLOADS) },
                Tile(Icons.Star, tr("Bookmarks", "Penanda")) { go(Screen.BOOKMARKS) },
                Tile(Icons.History, tr("History", "Sejarah")) { go(Screen.HISTORY) },
                Tile(Icons.Calculator, tr("Calculator", "Kalkulator")) { CalcState.open = true },
                Tile(Icons.Search, tr("Find text", "Cari teks"), enabled = web, run = onFind),
                Tile(Icons.Print, tr("Print / PDF", "Cetak / PDF"), enabled = web) { tab.view?.let { Printer.print(it, tab.title.ifBlank { hostOf(tab.url) }) } },
                Tile(Icons.Chart, tr("Statistics", "Statistik")) { go(Screen.STATS) },
                Tile(Icons.Desktop, "Desktop", on = tab.desktop, enabled = web, run = tab::toggleDesktop),
                Tile(Icons.Grid, tr("Save dial", "Simpan dail"), enabled = web) {
                    Db.saveDial(Dial(0, tab.title.take(24).ifBlank { hostOf(tab.url) }, tab.url, dialColor(tab.url)))
                    Prompts.message.value = tr("Added to the home page", "Ditambah ke laman utama")
                },
                Tile(Icons.Tab, tr("All tabs", "Semua tab")) { go(Screen.TABS) },
                Tile(Icons.Settings, tr("Settings", "Tetapan"), badge = if (update.newer != null) "1" else null) { SettingsPart.open = null; go(Screen.SETTINGS) },
            )
            tiles.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                    row.forEach { t ->
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).clickable(t.enabled, role = Role.Button) { onClose(); t.run() }.alpha(if (t.enabled) 1f else .38f).padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            BadgedBox({ t.badge?.let { Badge(containerColor = c.boost) { Text(it) } } }) {
                                Box(Modifier.size(56.dp).clip(RoundedCornerShape(18.dp)).background(if (t.on) c.primary else c.secondaryContainer), Alignment.Center) {
                                    Icon(t.icon, null, tint = if (t.on) c.onPrimary else c.onSecondaryContainer)
                                }
                            }
                            Text(t.label, Modifier.padding(top = 6.dp), textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}
