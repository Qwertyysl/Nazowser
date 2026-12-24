package app.nazowser.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.nazowser.core.Db
import app.nazowser.core.Page
import app.nazowser.core.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(start: Int, onBack: () -> Unit, onOpen: (String) -> Unit) {
    var tab by remember { mutableIntStateOf(start) }
    var search by remember { mutableStateOf("") }
    var history by remember { mutableStateOf<List<Page>>(emptyList()) }
    val bookmarks by Db.bookmarks.collectAsState()
    LaunchedEffect(search) { history = withContext(Dispatchers.IO) { Db.history(search) } }
    val list = if (tab == 1) history else bookmarks.filter { search.isBlank() || it.title.contains(search, true) || it.url.contains(search, true) }
    Scaffold(bottomBar = { Foot() }, topBar = { Bar(tr("Library", "Pustaka"), onBack) }) { inner ->
        Column(Modifier.padding(inner)) {
            PrimaryTabRow(tab) {
                Tab(tab == 0, { tab = 0 }, text = { Text(tr("Bookmarks", "Penanda")) })
                Tab(tab == 1, { tab = 1 }, text = { Text(tr("History", "Sejarah")) })
            }
            OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth().padding(16.dp, 12.dp), placeholder = { Text(tr("Search", "Cari")) }, singleLine = true, shape = androidx.compose.foundation.shape.CircleShape)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 48.dp)) {
                if (list.isEmpty()) item { Text(if (tab == 0) tr("No bookmarks yet", "Belum ada penanda") else tr("No history", "Tiada sejarah"), Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(list, key = { it.url }) { p ->
                    PageRow(p, if (tab == 1) ago(p.time) else null, Modifier.animateItem(), onOpen) {
                        Action(Icons.Close, tr("Remove ${p.title}", "Buang ${p.title}")) {
                            if (tab == 0) Db.unbookmark(p.url) else { Db.forget(p.url); history = history - p }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PageRow(p: Page, time: String?, modifier: Modifier = Modifier, onOpen: (String) -> Unit, trailing: @Composable () -> Unit = {}) =
    Row(modifier.fillMaxWidth().clickable { onOpen(p.url) }.padding(start = 20.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(p.title.ifBlank { p.url }, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(time, p.url.removePrefix("https://").removePrefix("www.")).joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        trailing()
    }
