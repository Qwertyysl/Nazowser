@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package app.nazowser.ui

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.nazowser.core.Db
import app.nazowser.core.Dial
import app.nazowser.core.Net
import app.nazowser.core.Page
import app.nazowser.core.Prefs
import app.nazowser.core.Settings
import app.nazowser.core.TabStrip
import app.nazowser.download.Downloads
import app.nazowser.web.Printer
import app.nazowser.web.Prompts
import app.nazowser.web.Tab
import app.nazowser.web.Tabs
import app.nazowser.web.hostOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

enum class Screen { PAGE, TABS, DOWNLOADS, SETTINGS, DNS, BOOKMARKS, HISTORY, STATS }

@Composable
fun Browser(p: Prefs, screen: Screen, go: (Screen) -> Unit) {
    val back = { go(if (screen == Screen.DNS) Screen.SETTINGS else Screen.PAGE) }
    BackHandler(screen != Screen.PAGE, back)
    AnimatedContent(screen, transitionSpec = { (fadeIn() + slideInVertically { it / 24 }) togetherWith fadeOut() }, label = "screen") { s ->
        when (s) {
            Screen.PAGE -> Page(p, go)
            Screen.TABS -> TabsScreen(back)
            Screen.DOWNLOADS -> DownloadsScreen(back)
            Screen.SETTINGS -> SettingsScreen(p, back, go)
            Screen.DNS -> DnsScreen(p, back)
            Screen.STATS -> StatsScreen(back)
            Screen.BOOKMARKS, Screen.HISTORY -> LibraryScreen(if (s == Screen.HISTORY) 1 else 0, back) { url -> Tabs.current.load(url); go(Screen.PAGE) }
        }
    }
    Questions()
}

@Composable
private fun Page(p: Prefs, go: (Screen) -> Unit) {
    val tab = Tabs.current
    var editing by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var shield by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }
    val leave = LocalContext.current as android.app.Activity
    BackHandler {
        when {
            editing -> editing = false
            finding -> { finding = false; tab.view?.clearMatches() }
            CalcState.open && tab.fullscreen == null -> CalcState.open = false
            !tab.back() -> leave.moveTaskToBack(true)
        }
    }

    val bar = @Composable {
        if (finding) FindBar(tab) { finding = false; tab.view?.clearMatches() }
        else AddressBar(tab, p, onEdit = { editing = true }, onShield = { shield = true }, onTabs = { go(Screen.TABS) }, onMenu = { menu = true }, onBookmarks = { go(Screen.BOOKMARKS) })
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.windowInsetsPadding(WindowInsets.statusBars).windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))) {
            if (p.tabStrip == TabStrip.TOP) Strip()
            if (!p.barAtBottom) bar()
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (!tab.home) PageView(tab)
                if (tab.home) Home(p, onSearch = { editing = true }, onStats = { go(Screen.STATS) }, onOpen = tab::load)
                val error = tab.error
                if (error != null && !tab.home) Trouble(tab, error, p)
                else if (!tab.painted && !tab.home) Waiting(tab)
                if (tab.loading && !tab.home) LinearProgressIndicator({ tab.progress.coerceAtLeast(.08f) }, Modifier.fillMaxWidth().align(if (p.barAtBottom) Alignment.BottomCenter else Alignment.TopCenter))
                Column(Modifier.align(Alignment.BottomCenter)) { Notices() }
            }
            if (p.barAtBottom) bar()
            if (p.tabStrip == TabStrip.BOTTOM) Strip()
        }
        if (editing) Edit(tab, p) { input -> editing = false; if (input != null) tab.load(toUrl(input)) }
        tab.fullscreen?.let { v ->
            AndroidView({ c -> FrameLayout(c).apply { setBackgroundColor(android.graphics.Color.BLACK); (v.parent as? ViewGroup)?.removeView(v); addView(v) } }, Modifier.fillMaxSize(), onRelease = { it.removeAllViews() })
        }
    }
    if (tab.fullscreen == null && !editing) CalcOverlay(p.calculator)
    if (menu) Menu(tab, onFind = { finding = true }, go = go) { menu = false }
    if (shield) ShieldSheet(tab, p, { go(Screen.STATS) }) { shield = false }
}

/** One of our own text fields has the keyboard, not the page. */
var typing = false; private set

@Composable
private fun Typing() = DisposableEffect(Unit) { typing = true; onDispose { typing = false } }

/** Hosts whichever tab's page is current; the views outlive this. */
@Composable
private fun PageView(tab: Tab) = AndroidView(
    { FrameLayout(it) }, Modifier.fillMaxSize(),
    update = { frame ->
        val v = tab.view
        if (frame.getChildAt(0) !== v) {
            frame.removeAllViews()
            if (v != null) { (v.parent as? ViewGroup)?.removeView(v); frame.addView(v, FrameLayout.LayoutParams(-1, -1)) }
        }
    },
    onRelease = { it.removeAllViews() },
)

@Composable
private fun AddressBar(tab: Tab, p: Prefs, onEdit: () -> Unit, onShield: () -> Unit, onTabs: () -> Unit, onMenu: () -> Unit, onBookmarks: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val host = hostOf(tab.url)
    val on = p.blocking && host !in p.allowed
    Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (tab.home) Action(Icons.Star, "Penanda dan sejarah", onClick = onBookmarks) else Action(Icons.Home, "Laman utama", onClick = tab::goHome)
        Row(
            Modifier.weight(1f).height(42.dp).clip(CircleShape).background(c.surfaceContainerHigh).clickable(onClickLabel = "Ubah alamat", onClick = onEdit),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.height(42.dp).clip(CircleShape).clickable(onClick = onShield).padding(start = 14.dp, end = 8.dp).semantics { contentDescription = "${tab.blocked} disekat di laman ini" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Shield, null, Modifier.size(20.dp), tint = if (on) c.primary else c.outline)
                if (!tab.home && on) Text("${tab.blocked}", Modifier.padding(start = 4.dp), style = MaterialTheme.typography.labelLarge, color = c.primary)
            }
            if (!tab.home && tab.url.startsWith("http:")) Icon(Icons.Warning, "Sambungan tidak selamat", Modifier.size(16.dp).padding(end = 2.dp), tint = c.error)
            Text(
                if (tab.home) "Cari atau taip alamat" else host.removePrefix("www.").removePrefix("m.").ifEmpty { tab.url }, Modifier.weight(1f).padding(horizontal = 4.dp),
                maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (tab.home) c.onSurfaceVariant else c.onSurface,
            )
            if (!tab.home) IconButton({ if (tab.loading) tab.stop() else tab.reload() }) { Icon(if (tab.loading) Icons.Close else Icons.Refresh, if (tab.loading) "Henti" else "Muat semula", Modifier.size(20.dp)) }
        }
        IconButton(onTabs) {
            Box(Modifier.size(24.dp).background(c.onSurfaceVariant, RoundedCornerShape(7.dp)).padding(2.dp).background(c.surface, RoundedCornerShape(5.dp)).semantics { contentDescription = "${Tabs.list.size} tab" }, contentAlignment = Alignment.Center) {
                Text(if (Tabs.list.size > 99) "∞" else "${Tabs.list.size}", style = MaterialTheme.typography.labelSmall)
            }
        }
        Action(Icons.More, "Menu", onClick = onMenu)
    }
}

@Composable
private fun Edit(tab: Tab, p: Prefs, done: (String?) -> Unit) {
    val start = if (tab.home) "" else tab.url
    var text by remember { mutableStateOf(TextFieldValue(start, TextRange(0, start.length))) }
    var found by remember { mutableStateOf<List<Page>>(emptyList()) }
    val focus = remember { FocusRequester() }
    Typing()
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(text.text) {
        delay(60)
        found = if (text.text == start) emptyList() else withContext(Dispatchers.IO) { Db.suggest(text.text.trim()) }
    }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing), verticalArrangement = if (p.barAtBottom) Arrangement.Bottom else Arrangement.Top) {
            val field = @Composable {
                TextField(
                    text, { text = it }, Modifier.fillMaxWidth().padding(12.dp, 8.dp).focusRequester(focus), shape = CircleShape, singleLine = true,
                    placeholder = { Text("Cari atau taip alamat") }, leadingIcon = { Action(Icons.Back, "Batal") { done(null) } },
                    trailingIcon = { if (text.text.isNotEmpty()) Action(Icons.Close, "Kosongkan") { text = TextFieldValue() } },
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { if (text.text.isNotBlank()) done(text.text) }),
                    colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                )
            }
            if (!p.barAtBottom) field()
            LazyColumn(Modifier.weight(1f, fill = false), reverseLayout = p.barAtBottom) {
                if (text.text.isNotBlank() && text.text != start) item {
                    Row(Modifier.fillMaxWidth().clickable { done(text.text) }.padding(20.dp, 14.dp)) {
                        Icon(if (asAddress(text.text) != null) Icons.Forward else Icons.Search, null, Modifier.padding(end = 14.dp))
                        Text(if (asAddress(text.text) != null) text.text else "Cari \"${text.text}\" di ${p.search.label}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                items(found, key = { it.url }) { PageRow(it, null, onOpen = done) }
            }
            if (p.barAtBottom) field()
        }
    }
}

@Composable
private fun FindBar(tab: Tab, onClose: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    Typing()
    val focus = remember { FocusRequester() }
    LaunchedEffect(tab) { tab.view?.setFindListener { at, count, _ -> result = if (count == 0) "0" else "${at + 1}/$count" }; focus.requestFocus() }
    Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        TextField(
            text, { text = it; tab.view?.findAllAsync(it) }, Modifier.weight(1f).focusRequester(focus), singleLine = true, shape = CircleShape, placeholder = { Text("Cari dalam laman") },
            suffix = { Text(result) }, colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
        )
        Action(Icons.Up, "Sebelum") { tab.view?.findNext(false) }
        Action(Icons.Down, "Seterusnya") { tab.view?.findNext(true) }
        Action(Icons.Close, "Tutup", onClick = onClose)
    }
}

/** In place of an empty screen while a page has nothing to show yet. */
@Composable
private fun Waiting(tab: Tab) = Surface(Modifier.fillMaxSize()) {
    // Fast pages should not flash this.
    var stage by remember(tab, tab.loading) { mutableIntStateOf(0) }
    LaunchedEffect(tab, tab.loading) { delay(700); stage = 1; delay(12_000); stage = 2 }
    if (stage > 0) Column(Modifier.padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        if (tab.loading) CircularProgressIndicator(Modifier.padding(bottom = 20.dp))
        Text(hostOf(tab.url), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            if (!tab.loading) "Laman belum dimuat" else if (stage == 1) "Menunggu laman menjawab…" else "Laman ini lambat menjawab. Semak talian kau, atau cuba lagi.",
            Modifier.padding(top = 6.dp, bottom = 16.dp), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!tab.loading || stage == 2) Button({ tab.load(tab.url) }) { Text(if (tab.loading) "Cuba lagi" else "Muat laman") }
    }
}

/** What Chromium's error names mean to a person. */
private fun explain(error: String) = when {
    !error.startsWith("net::") -> error
    "DISCONNECTED" in error -> "Telefon tiada sambungan internet. Laman akan dimuat sendiri bila talian kembali."
    "CACHE_MISS" in error -> "Laman ini hasil daripada borang. Tekan butang untuk hantar borang itu semula."
    "NAME_NOT" in error -> "Alamat ini tak dijumpai. Semak ejaannya."
    "TIMED_OUT" in error -> "Laman ini terlalu lambat menjawab."
    Regex("TUNNEL|PROXY|CONNECTION|NETWORK|EMPTY").containsMatchIn(error) -> "Sambungan ke laman ini gagal."
    else -> error
}

@Composable
private fun Trouble(tab: Tab, error: String, p: Prefs) = Surface(Modifier.fillMaxSize()) {
    Column(Modifier.padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Icon(Icons.Warning, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.error)
        Text("Laman tak dapat dibuka", Modifier.padding(top = 16.dp), style = MaterialTheme.typography.headlineSmall)
        val dns = Net.find(p)
        Text(
            hostOf(tab.url) + "\n" + explain(error) + if (dns != null && tab.offline) "\n\nDNS sekarang: ${dns.name}. Kalau semua laman gagal, cuba tukar DNS di Tetapan." else "",
            Modifier.padding(top = 8.dp, bottom = 20.dp), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(tab::reload) { Text("Cuba lagi") }
    }
}

@Composable
private fun Menu(tab: Tab, onFind: () -> Unit, go: (Screen) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val bookmarks by Db.bookmarks.collectAsState()
    val marked = bookmarks.any { it.url == tab.url }
    val web = !tab.home && tab.url.startsWith("http")
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), Arrangement.SpaceBetween) {
            Action(Icons.Back, "Undur", !tab.home) { tab.back(); onClose() }
            Action(Icons.Forward, "Maju", tab.canForward || tab.home && tab.url.isNotEmpty()) { tab.forward(); onClose() }
            Action(if (marked) Icons.Star else Icons.StarOff, if (marked) "Buang penanda" else "Tanda laman", web) { if (marked) Db.unbookmark(tab.url) else Db.bookmark(tab.url, tab.title) }
            Action(Icons.Share, "Kongsi", web) { context.shareText(tab.url); onClose() }
            Action(Icons.Refresh, "Muat semula", web) { tab.reload(); onClose() }
        }
        @Composable
        fun item(icon: ImageVector, text: String, enabled: Boolean = true, trailing: String? = null, run: () -> Unit) {
            if (enabled) Row(Modifier.fillMaxWidth().clickable { onClose(); run() }.padding(24.dp, 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(text, Modifier.weight(1f).padding(start = 20.dp))
                if (trailing != null) Text(trailing, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
            }
        }
        val downloads by Downloads.list.collectAsState()
        val busy = downloads.count { it.busy }
        item(Icons.Add, "Tab baru") { Tabs.open() }
        item(Icons.Download, "Muat turun", trailing = if (busy > 0) "$busy berjalan" else null) { go(Screen.DOWNLOADS) }
        item(Icons.Grid, "Tambah ke dail laman utama", web) {
            Db.saveDial(Dial(0, tab.title.take(24).ifBlank { hostOf(tab.url) }, tab.url, dialColor(tab.url)))
            Prompts.message.value = "Ditambah ke laman utama"
        }
        item(Icons.Star, "Penanda") { go(Screen.BOOKMARKS) }
        item(Icons.History, "Sejarah") { go(Screen.HISTORY) }
        item(Icons.Chart, "Statistik") { go(Screen.STATS) }
        item(Icons.Search, "Cari dalam laman", web, run = onFind)
        item(Icons.Print, "Cetak / simpan PDF", web) { tab.view?.let { Printer.print(it, tab.title.ifBlank { hostOf(tab.url) }) } }
        item(Icons.Calculator, "Kalkulator") { CalcState.open = true }
        item(Icons.Desktop, "Laman desktop", web, trailing = if (tab.desktop) "Hidup" else null, run = tab::toggleDesktop)
        item(Icons.Settings, "Tetapan") { go(Screen.SETTINGS) }
        Box(Modifier.height(12.dp))
    }
}

@Composable
private fun ShieldSheet(tab: Tab, p: Prefs, onStats: () -> Unit, onClose: () -> Unit) {
    val host = hostOf(tab.url)
    ModalBottomSheet(onClose) {
        Column(Modifier.padding(bottom = 20.dp)) {
            if (!tab.home) {
                Text("${tab.blocked}", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.displayMediumEmphasized, color = MaterialTheme.colorScheme.primary)
                Text("permintaan iklan dan penjejak disekat di $host", Modifier.padding(horizontal = 24.dp).padding(bottom = 12.dp))
                val sites = remember(tab.blocked) { tab.sites.entries.map { it.key to it.value }.sortedByDescending { it.second } }
                Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
                    sites.forEach { (site, n) ->
                        Row(Modifier.padding(vertical = 4.dp)) {
                            Text(site, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                            Text("$n", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                Toggle("Sekat di laman ini", null, p.blocking && host !in p.allowed) { on ->
                    if (p.blocking) Settings.update { copy(allowed = if (on) allowed - host else allowed + host) } else Settings.update { copy(blocking = true) }
                }
            }
            Toggle("Sekat di semua laman", null, p.blocking) { Settings.update { copy(blocking = it) } }
            TextButton({ onClose(); onStats() }, Modifier.padding(horizontal = 12.dp)) { Icon(Icons.Chart, null); Text("Lihat statistik penuh", Modifier.padding(start = 8.dp)) }
        }
    }
}

/** Short messages above the bar. */
@Composable
private fun Notices() {
    val skipped by Prompts.skipped.collectAsState()
    val message by Prompts.message.collectAsState()
    val popup by Prompts.popup.collectAsState()
    val closed = Tabs.closed
    LaunchedEffect(skipped) { if (skipped != null) { delay(2500); Prompts.skipped.value = null } }
    LaunchedEffect(message) { if (message != null) { delay(3500L.coerceAtLeast(message!!.length * 70L)); Prompts.message.value = null } }
    LaunchedEffect(popup) { if (popup != null) { delay(6000); Prompts.popup.value = null } }
    LaunchedEffect(closed) { if (closed != null) { delay(5000); Tabs.closed = null } }
    AnimatedVisibility(skipped != null) {
        val s = remember { skipped }
        if (s != null) Snackbar(Modifier.padding(12.dp)) { Text("Dilangkau: ${skipNames.toMap()[s.category] ?: s.category} (${duration(s.seconds.toLong())})") }
    }
    popup?.let { host ->
        Snackbar(Modifier.padding(12.dp), action = {
            TextButton({ Settings.update { copy(popups = popups + host) }; Prompts.popup.value = null; Prompts.message.value = "Dibenarkan. Tekan butang di laman itu sekali lagi." }) { Text("Benarkan", color = MaterialTheme.colorScheme.inversePrimary) }
        }) { Text("Tetingkap baharu disekat") }
    }
    message?.let { Snackbar(Modifier.padding(12.dp)) { Text(it) } }
    if (closed != null) Snackbar(Modifier.padding(12.dp), action = { TextButton(Tabs::undoClose) { Text("Batal", color = MaterialTheme.colorScheme.inversePrimary) } }) { Text("Tab ditutup", maxLines = 1) }
}

@Composable
private fun Questions() {
    val context = LocalContext.current
    val offer by Prompts.download.collectAsState()
    val link by Prompts.link.collectAsState()
    val login by Prompts.login.collectAsState()
    login?.let { l -> LoginDialog(l.host) { Prompts.login.value = null; l.answer(it) } }
    offer?.let { OfferDialog(it) { Prompts.download.value = null } }
    link?.let { l ->
        val close = { Prompts.link.value = null }
        ModalBottomSheet(close) {
            Text(l.title.ifBlank { l.url ?: l.image.orEmpty() }, Modifier.padding(24.dp, 0.dp, 24.dp, 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            @Composable
            fun item(icon: ImageVector, text: String, run: () -> Unit) = Row(Modifier.fillMaxWidth().clickable { close(); run() }.padding(24.dp, 14.dp)) { Icon(icon, null); Text(text, Modifier.padding(start = 20.dp)) }
            l.url?.let { url ->
                item(Icons.Tab, "Buka di tab baru") { Tabs.open(url, background = true); Prompts.message.value = "Dibuka di tab baru" }
                item(Icons.Copy, "Salin pautan") { context.copy(url) }
                item(Icons.Share, "Kongsi pautan") { context.shareText(url) }
                item(Icons.Download, "Muat turun pautan") { Downloads.request(url, l.tab.view?.settings?.userAgentString, null, null, 0, l.tab) }
            }
            l.image?.let { url ->
                item(Icons.Image, "Buka gambar di tab baru") { Tabs.open(url, background = true) }
                item(Icons.Download, "Muat turun gambar") { Downloads.request(url, l.tab.view?.settings?.userAgentString, null, null, 0, l.tab) }
            }
            Box(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun LoginDialog(host: String, answer: (Pair<String, String>?) -> Unit) {
    var name by remember { mutableStateOf("") }
    var word by remember { mutableStateOf("") }
    AlertDialog(
        { answer(null) }, title = { Text("Log masuk") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("$host minta nama dan kata laluan.")
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Nama pengguna") }, singleLine = true, keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false))
                OutlinedTextField(word, { word = it }, Modifier.fillMaxWidth(), label = { Text("Kata laluan") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            }
        },
        confirmButton = { Button({ answer(name to word) }) { Text("Masuk") } }, dismissButton = { TextButton({ answer(null) }) { Text("Batal") } },
    )
}

/** A site's request, answered with yes or no. */
@Composable
fun AskDialog(text: String, title: String = "Kebenaran", yes: String = "Benarkan", no: String = "Tolak", answer: (Boolean) -> Unit) = AlertDialog(
    { answer(false) }, title = { Text(title) }, text = { Text(text) },
    confirmButton = { Button({ answer(true) }) { Text(yes) } }, dismissButton = { TextButton({ answer(false) }) { Text(no) } },
)
