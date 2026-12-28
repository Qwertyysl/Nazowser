@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package app.nazowser.ui

import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.nazowser.core.Bars
import app.nazowser.core.Db
import app.nazowser.core.Dial
import app.nazowser.core.Net
import app.nazowser.core.Page
import app.nazowser.core.Prefs
import app.nazowser.core.Saver
import app.nazowser.core.Settings
import app.nazowser.core.Stats
import app.nazowser.core.TabStrip
import app.nazowser.core.count
import app.nazowser.core.tr
import app.nazowser.download.Downloads
import app.nazowser.web.Backstage
import app.nazowser.web.Near
import app.nazowser.web.Printer
import app.nazowser.web.Prompts
import app.nazowser.web.Pull
import app.nazowser.web.Tab
import app.nazowser.web.Tabs
import app.nazowser.web.Tint
import app.nazowser.web.Twice
import app.nazowser.web.hostOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

enum class Screen { PAGE, TABS, DOWNLOADS, SETTINGS, DNS, BOOKMARKS, HISTORY, STATS }

@Composable
fun Browser(p: Prefs, screen: Screen, go: (Screen) -> Unit) {
    val back = { go(if (screen == Screen.DNS || screen == Screen.STATS && SettingsPart.open != null) Screen.SETTINGS else Screen.PAGE) }
    BackHandler(screen != Screen.PAGE, back)
    Clock(p, screen)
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

/** Apart, so that only this is done again when a page brings another colour. */
@Composable
private fun Clock(p: Prefs, screen: Screen) = ClockColour(if (screen == Screen.PAGE) Tabs.front.last().tint(p) else null)

/** What the page asks for, when the bars are to follow it. */
private fun Tab.tint(p: Prefs) = if (p.bars == Bars.PAGE && !home) tint?.of(url) else null

@Composable
private fun Page(p: Prefs, go: (Screen) -> Unit) {
    val top = Tabs.current
    // What the bar is about: the page under any windows it opened.
    val tab = Tabs.front.last()
    // Settings start over once they are left for the page.
    LaunchedEffect(Unit) { SettingsPart.open = null }
    var editing by rememberSaveable { mutableStateOf(false) }
    var behind by remember { mutableStateOf<ImageBitmap?>(null) }
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }
    val leave = LocalContext.current as android.app.Activity
    BackHandler {
        when {
            editing -> editing = false
            finding && top == tab -> { finding = false; tab.view?.clearMatches() }
            top.twice != null && !top.home && top.fullscreen == null -> top.twice?.close()
            CalcState.open && top.fullscreen == null -> CalcState.open = false
            !top.back() -> leave.moveTaskToBack(true)
        }
    }

    if (p.bars == Bars.PAGE) LaunchedEffect(top, top.url, top.title, top.loading, top.painted) { Tint.ask(top) }
    val tint = tab.tint(p)
    val bar = @Composable {
        Painted(tint) { Box(Modifier.background(MaterialTheme.colorScheme.surface)) {
        if (finding) FindBar(tab) { finding = false; tab.view?.clearMatches() }
        else AddressBar(tab, p, onEdit = { scope.launch { behind = null; val seen = glance(leave.window); editing = true; behind = seen?.let { blurred(it) } } }, onStats = { data -> StatsPart.data = data; go(Screen.STATS) }, onTabs = { go(Screen.TABS) }, onMenu = { menu = true }, onBookmarks = { go(Screen.BOOKMARKS) })
        } }
    }
    val strip = @Composable { Painted(tint) { Strip() } }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(Modifier.fillMaxSize()) { Edges(tint) }
        Column(Modifier.windowInsetsPadding(WindowInsets.statusBars).aboveKeyboard()) {
            if (p.tabStrip == TabStrip.TOP) strip()
            if (!p.barAtBottom) bar()
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (!tab.home) PageArea(tab, p)
                if (tab.home) Home(p, onStats = { data -> StatsPart.data = data; go(Screen.STATS) }, onOpen = tab::load)
                if (top == tab) Column(Modifier.align(Alignment.BottomCenter).ridesKeyboard()) { Notices(); TwiceButton(tab); UsualRow(tab); SignInRow(tab); KeepQuestion(tab) }
            }
            Column(Modifier.ridesKeyboard()) {
                if (top == tab) TwiceList(tab)
                if (p.barAtBottom) bar()
                if (p.tabStrip == TabStrip.BOTTOM) strip()
            }
        }
        if (top != tab) WindowLayer(top, p, top.tint(p)) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                PageArea(top, p)
                Column(Modifier.align(Alignment.BottomCenter).ridesKeyboard()) { Notices(); TwiceButton(top); UsualRow(top); SignInRow(top); KeepQuestion(top) }
            }
            Column(Modifier.ridesKeyboard()) { TwiceList(top) }
        }
        if (editing) Edit(tab, p, behind) { input -> editing = false; if (input != null) tab.load(toUrl(input)) }
        top.fullscreen?.let { v ->
            AndroidView({ c -> FrameLayout(c).apply { setBackgroundColor(android.graphics.Color.BLACK); (v.parent as? ViewGroup)?.removeView(v); addView(v) } }, Modifier.fillMaxSize(), onRelease = { it.removeAllViews() })
        }
    }
    if (top.fullscreen == null && !editing) {
        CalcOverlay(p.calculator)
        DownloadNotice(p.barAtBottom) { go(Screen.DOWNLOADS) }
    }
    if (menu) Menu(tab, onFind = { finding = true }, go = go) { menu = false }
}

/** One of our own text fields has the keyboard, not the page. */
var typing = false; private set

@Composable
private fun Typing() = DisposableEffect(Unit) { typing = true; onDispose { typing = false } }

/** A tab's page, or what there is to say about it. */
@Composable
private fun PageArea(tab: Tab, p: Prefs) {
    PageView(tab)
    val error = tab.error
    if (error != null) Trouble(tab, error, p) else if (!tab.painted) Waiting(tab)
    tab.view?.let { Pulled(tab, it.pull) }
}

/** The mark that comes down with the finger, and turns until the page is there. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Pulled(tab: Tab, pull: Pull) {
    val state = rememberPullToRefreshState()
    LaunchedEffect(pull) {
        snapshotFlow { if (pull.held) pull.drawn else if (pull.busy) -1f else -2f }.collectLatest {
            when (it) { -1f -> state.animateToThreshold(); -2f -> state.animateToHidden(); else -> state.snapTo(it) }
        }
    }
    LaunchedEffect(pull, tab) {
        snapshotFlow { pull.busy && !tab.loading }.collectLatest { over ->
            // Long enough to be seen when the page was there at once.
            if (over) { delay(400); pull.busy = false }
        }
    }
    // Not even there while nobody pulls: this lies over every page.
    val shown by remember(pull) { derivedStateOf { pull.held || pull.busy || state.distanceFraction > 0f } }
    if (shown) Box(Modifier.fillMaxSize().clipToBounds(), Alignment.TopCenter) {
        PullToRefreshDefaults.LoadingIndicator(state, pull.busy, Modifier.semantics { if (pull.busy) contentDescription = tr("Loading the page again", "Memuat semula laman") })
    }
}

/** Hosts whichever tab's page is current; the views outlive this. */
@Composable
private fun PageView(tab: Tab) = AndroidView(
    { FrameLayout(it) }, Modifier.fillMaxSize(),
    update = { frame ->
        val v = tab.view
        if (frame.getChildAt(0) !== v) {
            frame.getChildAt(0)?.let(Backstage::leave)
            if (v != null) { (v.parent as? ViewGroup)?.removeView(v); frame.addView(v, FrameLayout.LayoutParams(-1, -1)) }
        }
    },
    onRelease = { it.getChildAt(0)?.let(Backstage::leave) },
)

/** An icon in the address, with how often it did its work. */
@Composable
private fun Counter(icon: ImageVector, n: Int, on: Boolean, color: Color, label: String, onClick: () -> Unit, bubble: @Composable () -> Unit) = Box {
    val c = MaterialTheme.colorScheme
    Box(Modifier.size(38.dp, 42.dp).clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).semantics { contentDescription = label }, Alignment.Center) {
        Icon(icon, null, Modifier.size(22.dp), tint = if (on) color else c.outline)
        if (on && n > 0) Text(
            if (n > 99) "99+" else "$n", Modifier.align(Alignment.Center).offset(9.dp, 9.dp).background(c.surfaceContainerHigh, CircleShape).padding(horizontal = 2.dp),
            fontSize = 10.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold, color = color,
        )
    }
    bubble()
}

/** `news.example.com`: the part that says whose page it is stands out. */
private fun shownHost(tab: Tab, faded: Color): AnnotatedString {
    val host = hostOf(tab.url).removePrefix("www.").removePrefix("m.")
    if (host.isEmpty()) return AnnotatedString(tab.url)
    val own = Stats.site(host)
    return buildAnnotatedString {
        // Whole or not at all: half a name reads badly.
        if (host.length <= 19) withStyle(SpanStyle(color = faded)) { append(host.removeSuffix(own)) }
        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(own) }
    }
}

@Composable
private fun AddressBar(tab: Tab, p: Prefs, onEdit: () -> Unit, onStats: (Boolean) -> Unit, onTabs: () -> Unit, onMenu: () -> Unit, onBookmarks: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val host = hostOf(tab.url)
    val on = p.blocking && host !in p.allowed
    val light = p.saver != Saver.OFF && host !in p.heavy
    var shield by remember { mutableStateOf(false) }
    var leaf by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (tab.home) Action(Icons.Star, tr("Bookmarks and history", "Penanda dan sejarah"), onClick = onBookmarks) else Action(Icons.Home, tr("Home", "Laman utama"), onClick = tab::goHome)
        Row(
            Modifier.weight(1f).height(42.dp).clip(CircleShape).background(c.surfaceContainerHigh).loading(p.loading, tab.loading && !tab.home, tab.progress).clickable(onClickLabel = tr("Edit address", "Ubah alamat"), onClick = onEdit),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (tab.home) {
                Icon(Icons.Search, null, Modifier.padding(start = 16.dp, end = 12.dp).size(20.dp), tint = c.onSurfaceVariant)
                Text(tr("Search or enter address", "Cari atau taip alamat"), Modifier.weight(1f).padding(end = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = barText, color = c.onSurfaceVariant)
            } else {
                Counter(Icons.Shield, tab.blocked, on, c.primary, tr("${tab.blocked} blocked on this page", "${tab.blocked} disekat di laman ini"), { shield = true }) {
                    Bubble(shield, p.barAtBottom, { shield = false }) { ShieldCard(tab, p) { shield = false; onStats(false) } }
                }
                Row(Modifier.weight(1f), Arrangement.Center, Alignment.CenterVertically) {
                    if (tab.url.startsWith("http:")) Icon(Icons.Warning, tr("Connection is not secure", "Sambungan tidak selamat"), Modifier.padding(end = 4.dp).size(15.dp), tint = c.error)
                    // Cut at the front: whose page it is stands at the end.
                    Text(shownHost(tab, c.onSurfaceVariant), maxLines = 1, softWrap = false, overflow = TextOverflow.StartEllipsis, style = barText, color = c.onSurface)
                }
                Box(
                    Modifier.size(30.dp, 42.dp).clip(RoundedCornerShape(14.dp)).clickable { if (tab.loading) tab.stop() else tab.reload() }
                        .semantics { contentDescription = if (tab.loading) tr("Stop", "Henti") else tr("Reload", "Muat semula") }, Alignment.Center,
                ) { Icon(if (tab.loading) Icons.Close else Icons.Refresh, null, Modifier.size(20.dp), tint = c.onSurfaceVariant) }
                Counter(Icons.Leaf, tab.light, light, c.eco, tr("${tab.light} pictures made lighter", "${tab.light} gambar diringankan"), { leaf = true }) {
                    Bubble(leaf, p.barAtBottom, { leaf = false }) { LeafCard(tab, p) { leaf = false; onStats(true) } }
                }
            }
        }
        IconButton(onTabs, Modifier.width(44.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Box(Modifier.size(24.dp).background(c.onSurfaceVariant, RoundedCornerShape(7.dp)).padding(2.dp).background(c.surface, RoundedCornerShape(5.dp)).semantics { contentDescription = count(Tabs.list.size, "tab", "tab") }, contentAlignment = Alignment.Center) {
                    Text(if (Tabs.list.size > 99) "∞" else "${Tabs.list.size}", style = MaterialTheme.typography.labelSmall)
                }
                // The list is closed most of the time: say here that a tab left behind is heard.
                if (Tabs.list.any { it != tab && it.sounds }) Icon(
                    Icons.Sound, tr("Sound from another tab", "Bunyi dari tab lain"),
                    Modifier.offset(11.dp, (-11).dp).size(16.dp).background(c.surface, CircleShape).padding(1.dp), tint = c.primary,
                )
            }
        }
        MenuButton(onMenu)
    }
}

private val barText = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = 0.sp)

/** The address stands a little above the middle: what is suggested comes below it. */
private const val ABOVE = .8f

private val lineEnd = Regex("[\\r\\n]+")
private fun oneLine(v: TextFieldValue): TextFieldValue {
    if ('\n' !in v.text && '\r' !in v.text) return v
    // An address that was broken over lines is put together again; words stay apart.
    val between = if (asAddress(v.text.replace(lineEnd, "")) != null) "" else " "
    return TextFieldValue(v.text.replace(lineEnd, between), TextRange(v.text.take(v.selection.end).replace(lineEnd, between).length))
}

@Composable
private fun Edit(tab: Tab, p: Prefs, behind: ImageBitmap?, done: (String?) -> Unit) {
    val start = if (tab.home) "" else tab.url
    var text by remember { mutableStateOf(TextFieldValue(start, TextRange(0, start.length))) }
    var found by remember { mutableStateOf<List<Page>>(emptyList()) }
    val focus = remember { FocusRequester() }
    Typing()
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(text.text) {
        delay(60)
        found = if (text.text == start) emptyList() else withContext(Dispatchers.IO) { Db.suggest(text.text.trim()) }
        // Not to a half-typed address, which may be somebody else's.
        if (text.text.isNotBlank() && text.text != start) {
            if (asAddress(text.text) == null) Near.to(p.search.url)
            Near.to(found.firstOrNull()?.url)
        }
    }
    val c = MaterialTheme.colorScheme
    val grown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { grown.animateTo(1f, tween(180)) }
    if (behind != null) {
        val seen = remember { Animatable(0f) }
        LaunchedEffect(Unit) { seen.animateTo(1f, tween(180)) }
        Image(behind, null, Modifier.fillMaxSize().graphicsLayer { alpha = seen.value }, contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.Medium)
    }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = grown.value }.background(c.scrim.copy(alpha = .4f)).pointerInput(Unit) { detectTapGestures { done(null) } })

    val go = { if (text.text.isNotBlank()) done(text.text) }
    val density = LocalDensity.current
    val now = WindowInsets.navigationBars.union(WindowInsets.ime)
    val then = WindowInsets.navigationBars.union(WindowInsets.keyboard)
    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).union(WindowInsets.keyboard)).padding(16.dp, 8.dp)
            // In the middle of what the keyboard leaves, and on its way there together with it.
            .graphicsLayer { alpha = grown.value; translationY = (then.getBottom(density) - now.getBottom(density)) * ABOVE / (ABOVE + 1) },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(ABOVE))
        Surface(Modifier.widthIn(max = 560.dp).fillMaxWidth().graphicsLayer { scaleX = .94f + .06f * grown.value; scaleY = scaleX }, RoundedCornerShape(28.dp), c.surfaceContainerHigh, shadowElevation = 12.dp) {
            Column(Modifier.padding(16.dp, 16.dp, 16.dp, 10.dp)) {
                TextField(
                    // Several lines: any part of a long address can be tapped, with nothing to slide.
                    text, { new ->
                        // Enter, also a scanner's or a real keyboard's, goes there. Line ends in what is pasted are left out.
                        val enter = new.text.length == text.text.length - text.selection.length + 1 && new.text.getOrNull(new.selection.start - 1) == '\n'
                        if (enter) go() else text = oneLine(new)
                    }, Modifier.weight(1f, fill = false).fillMaxWidth().focusRequester(focus), shape = RoundedCornerShape(18.dp), maxLines = 5, textStyle = barText,
                    placeholder = { Text(tr("Search or enter address", "Cari atau taip alamat"), style = barText) },
                    trailingIcon = { if (text.text.isNotEmpty()) Action(Icons.Close, tr("Clear", "Kosongkan")) { text = TextFieldValue() } },
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { go() }),
                    colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                )
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(8.dp, Alignment.End)) {
                    TextButton({ done(null) }) { Text(tr("Cancel", "Batal")) }
                    Button(go, enabled = text.text.isNotBlank()) { Text(if (text.text.isBlank() || asAddress(text.text) != null) tr("Go", "Pergi") else tr("Search", "Cari")) }
                }
            }
        }
        Box(Modifier.weight(1f).widthIn(max = 560.dp).fillMaxWidth().padding(top = 8.dp)) {
            if (found.isNotEmpty()) Surface(shape = RoundedCornerShape(20.dp), color = c.surfaceContainerHigh, shadowElevation = 6.dp) {
                LazyColumn { items(found, key = { it.url }) { PageRow(it, null, onOpen = done) } }
            }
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
            text, { text = it; tab.view?.findAllAsync(it) }, Modifier.weight(1f).focusRequester(focus), singleLine = true, shape = CircleShape, placeholder = { Text(tr("Find in page", "Cari dalam laman")) },
            suffix = { Text(result) }, colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
        )
        if (text.isEmpty()) Action(Icons.Twice, tr("Find duplicates", "Cari berganda")) { onClose(); Twice.open(tab) }
        else {
            Action(Icons.Up, tr("Previous", "Sebelum")) { tab.view?.findNext(false) }
            Action(Icons.Down, tr("Next", "Seterusnya")) { tab.view?.findNext(true) }
        }
        Action(Icons.Close, tr("Close", "Tutup"), onClick = onClose)
    }
}

/** In place of an empty screen while a page has nothing to show yet. */
@Composable
private fun Waiting(tab: Tab) = Surface(Modifier.fillMaxSize()) {
    // Fast pages should not flash this.
    var stage by remember(tab, tab.loading) { mutableIntStateOf(0) }
    LaunchedEffect(tab, tab.loading) { delay(700); stage = 1; delay(12_000); stage = 2 }
    if (stage > 0) Column(Modifier.padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        if (tab.loading) LoadingIndicator(Modifier.padding(bottom = 20.dp).size(64.dp))
        Text(hostOf(tab.url), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            if (!tab.loading) tr("Page not loaded yet", "Laman belum dimuat") else if (stage == 1) tr("Waiting for the site to answer…", "Menunggu laman menjawab…") else tr("This site is slow to answer. Check your connection, or try again.", "Laman ini lambat menjawab. Semak talian kau, atau cuba lagi."),
            Modifier.padding(top = 6.dp, bottom = 16.dp), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!tab.loading || stage == 2) Button({ tab.load(tab.url) }) { Text(if (tab.loading) tr("Try again", "Cuba lagi") else tr("Load page", "Muat laman")) }
    }
}

/** What Chromium's error names mean to a person. */
private fun explain(error: String) = when {
    !error.startsWith("net::") -> error
    "DISCONNECTED" in error -> tr("The phone has no internet. The page will load by itself once it is back.", "Telefon tiada sambungan internet. Laman akan dimuat sendiri bila talian kembali.")
    "CACHE_MISS" in error -> tr("This page is the result of a form. Press the button to send the form again.", "Laman ini hasil daripada borang. Tekan butang untuk hantar borang itu semula.")
    "NAME_NOT" in error -> tr("This address was not found. Check the spelling.", "Alamat ini tak dijumpai. Semak ejaannya.")
    "TIMED_OUT" in error -> tr("This site took too long to answer.", "Laman ini terlalu lambat menjawab.")
    Regex("TUNNEL|PROXY|CONNECTION|NETWORK|EMPTY").containsMatchIn(error) -> tr("The connection to this site failed.", "Sambungan ke laman ini gagal.")
    else -> error
}

@Composable
private fun Trouble(tab: Tab, error: String, p: Prefs) = Surface(Modifier.fillMaxSize()) {
    Column(Modifier.padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Icon(Icons.Warning, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.error)
        Text(tr("The page cannot be opened", "Laman tak dapat dibuka"), Modifier.padding(top = 16.dp), style = MaterialTheme.typography.headlineSmall)
        val dns = Net.find(p)
        Text(
            hostOf(tab.url) + "\n" + explain(error) + if (dns != null && tab.offline) tr("\n\nDNS now: ${dns.name}. If every site fails, try another DNS in Settings.", "\n\nDNS sekarang: ${dns.name}. Kalau semua laman gagal, cuba tukar DNS di Tetapan.") else "",
            Modifier.padding(top = 8.dp, bottom = 20.dp), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(tab::reload) { Text(tr("Try again", "Cuba lagi")) }
    }
}

@Composable
private fun ShieldCard(tab: Tab, p: Prefs, onStats: () -> Unit) {
    val host = hostOf(tab.url)
    val c = MaterialTheme.colorScheme
    Headline("${tab.blocked}", tr("ads and trackers blocked on this page", "iklan dan penjejak disekat di laman ini"), Icons.Shield, c.primary)
    val sites = remember(tab.blocked) { tab.sites.entries.map { it.key to it.value }.sortedByDescending { it.second } }
    if (sites.isNotEmpty()) Column(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        sites.forEach { (site, n) ->
            Row(Modifier.padding(vertical = 3.dp)) {
                Text(site, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                Text("$n", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
    Toggle(tr("Block on this site", "Sekat di laman ini"), null, p.blocking && host !in p.allowed) { on ->
        if (p.blocking) Settings.update { copy(allowed = if (on) allowed - host else allowed + host) } else Settings.update { copy(blocking = true) }
    }
    Toggle(tr("Block on all sites", "Sekat di semua laman"), null, p.blocking) { Settings.update { copy(blocking = it) } }
    TextButton(onStats, Modifier.padding(horizontal = 8.dp)) { Icon(Icons.Chart, null); Text(tr("Blocking statistics", "Statistik sekatan"), Modifier.padding(start = 8.dp)) }
}

@Composable
private fun LeafCard(tab: Tab, p: Prefs, onStats: () -> Unit) {
    val host = hostOf(tab.url)
    val c = MaterialTheme.colorScheme
    Headline(
        if (tab.spared > 0) size(tab.spared) else "${tab.light}",
        if (tab.spared > 0) tr("saved on this page, ${count(tab.light, "picture", "gambar")} made lighter", "dijimatkan di laman ini, ${tab.light} gambar diringankan") else tr("pictures made lighter on this page", "gambar diringankan di laman ini"),
        Icons.Leaf, c.eco,
    )
    SaverLevel(p)
    val changed = { Prompts.message.value = tr("Reload the page to see the change", "Muat semula laman untuk nampak perubahan") }
    if (p.saver != Saver.OFF) {
        Toggle(tr("Save data on this site", "Jimat data di laman ini"), null, host !in p.heavy) { on -> Settings.update { copy(heavy = if (on) heavy - host else heavy + host) }; changed() }
        if (tab.full > 0) Hint(count(tab.full, "picture", "gambar") + " " + when (tab.why) {
            1 -> tr("came in full: the site has no smaller ones. Compression, below, makes them small", "dimuat penuh: laman ini tiada saiz kecil. Mampatan di bawah boleh kecilkan")
            2 -> tr("came in full: they may be private, on a site you sign in to", "dimuat penuh: mungkin peribadi, laman ini tempat kau log masuk")
            3 -> tr("came in full: the site knows you by a cookie, so they may be for you alone", "dimuat penuh: laman ini kenal kau melalui kuki, jadi mungkin untuk kau seorang")
            else -> tr("came in full: the compression service could not get them, or is resting", "dimuat penuh: servis mampatan tak dapat ambil gambar itu, atau sedang berehat")
        })
        CompressToggle(p, short = true)
        val site = Stats.site(host)
        if (p.compress && site in p.signedIn) Toggle(
            tr("Also here, where you sign in", "Juga di sini, tempat kau log masuk"),
            tr("Off, so that private pictures stay between you and the site", "Tutup, supaya gambar peribadi kekal antara kau dan laman ini"), site in p.trusted,
        ) { on -> Settings.update { copy(trusted = if (on) trusted + site else trusted - site) }; changed() }
    }
    TextButton(onStats, Modifier.padding(horizontal = 8.dp), colors = ButtonDefaults.textButtonColors(contentColor = c.eco)) { Icon(Icons.Chart, null); Text(tr("Data saving statistics", "Statistik jimat data"), Modifier.padding(start = 8.dp)) }
}

@Composable
private fun Headline(value: String, about: String, icon: ImageVector, color: Color) = Row(Modifier.padding(20.dp, 0.dp, 20.dp, 10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    Box(Modifier.size(48.dp).background(color.copy(alpha = .16f), CircleShape), Alignment.Center) { Icon(icon, null, Modifier.size(26.dp), tint = color) }
    Column {
        Text(value, style = MaterialTheme.typography.headlineMedium, color = color, maxLines = 1)
        Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
        if (s != null) Snackbar(Modifier.padding(12.dp)) { Text(tr("Skipped: ", "Dilangkau: ") + "${skipNames.toMap()[s.category] ?: s.category} (${duration(s.seconds.toLong())})") }
    }
    popup?.let { host ->
        Snackbar(Modifier.padding(12.dp), action = {
            TextButton({ Settings.update { copy(popups = popups + host) }; Prompts.popup.value = null; Prompts.message.value = tr("Allowed. Press the button on the page once more.", "Dibenarkan. Tekan butang di laman itu sekali lagi.") }) { Text(tr("Allow", "Benarkan"), color = MaterialTheme.colorScheme.inversePrimary) }
        }) { Text(tr("New window blocked", "Tetingkap baharu disekat")) }
    }
    message?.let { Snackbar(Modifier.padding(12.dp)) { Text(it) } }
    if (closed != null) Snackbar(Modifier.padding(12.dp), action = { TextButton(Tabs::undoClose) { Text(tr("Undo", "Batal"), color = MaterialTheme.colorScheme.inversePrimary) } }) { Text(tr("Tab closed", "Tab ditutup"), maxLines = 1) }
}

/** What the user usually types in the field they are in. Beside the page's 123/ABC switch, and like it above the keyboard. */
@Composable
private fun UsualRow(tab: Tab) {
    val usual = tab.usual?.takeIf { !tab.home } ?: return
    val shown = usual.shown
    if (shown.isEmpty()) return
    val c = MaterialTheme.colorScheme
    LazyRow(Modifier.fillMaxWidth().padding(end = 64.dp), contentPadding = PaddingValues(8.dp, 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(shown, key = { it }) { value ->
            Surface(Modifier.animateItem(), CircleShape, c.primary, shadowElevation = 3.dp) {
                Text(
                    value, Modifier.combinedClickable(onClickLabel = tr("Fill in", "Isi"), onLongClickLabel = tr("Remove suggestion", "Buang cadangan"), onLongClick = { usual.forget(value) }) { usual.pick(value) }
                        .heightIn(min = 36.dp).widthIn(min = 52.dp, max = 240.dp).padding(16.dp, 8.dp),
                    color = c.onPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleSmall,
                )
            }
        }
    }
}

@Composable
private fun Questions() {
    val prefs by Settings.flow.collectAsState()
    CompressQuestion(prefs, Tabs.current)
    val context = LocalContext.current
    val offer by Prompts.download.collectAsState()
    val link by Prompts.link.collectAsState()
    val login by Prompts.login.collectAsState()
    val dialog by Prompts.dialog.collectAsState()
    dialog?.let { PageDialog(it) }
    login?.let { l -> LoginDialog(l.host) { Prompts.login.value = null; l.answer(it) } }
    offer?.let { OfferDialog(it) { Prompts.download.value = null } }
    link?.let { l ->
        val close = { Prompts.link.value = null }
        Sheet(close) {
            Text(l.title.ifBlank { l.url ?: l.image.orEmpty() }, Modifier.padding(24.dp, 0.dp, 24.dp, 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            @Composable
            fun item(icon: ImageVector, text: String, run: () -> Unit) = Row(Modifier.fillMaxWidth().clickable { close(); run() }.padding(24.dp, 14.dp)) { Icon(icon, null); Text(text, Modifier.padding(start = 20.dp)) }
            l.url?.let { url ->
                item(Icons.Tab, tr("Open in new tab", "Buka di tab baru")) { Tabs.open(url, background = true); Prompts.message.value = tr("Opened in a new tab", "Dibuka di tab baru") }
                item(Icons.Copy, tr("Copy link", "Salin pautan")) { context.copy(url) }
                item(Icons.Share, tr("Share link", "Kongsi pautan")) { context.shareText(url) }
                item(Icons.Download, tr("Download link", "Muat turun pautan")) { Downloads.request(url, l.tab.view?.settings?.userAgentString, null, null, 0, l.tab) }
            }
            l.image?.let { url ->
                item(Icons.Image, tr("Open picture in new tab", "Buka gambar di tab baru")) { Tabs.open(url, background = true) }
                item(Icons.Download, tr("Download picture", "Muat turun gambar")) { Downloads.request(url, l.tab.view?.settings?.userAgentString, null, null, 0, l.tab) }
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
        { answer(null) }, title = { Text(tr("Sign in", "Log masuk")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // A dialog is a window of its own, with its own say about autofill.
                val root = LocalView.current.rootView
                SideEffect { if (Settings.now.logins) root.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS }
                Text(tr("$host asks for a name and password.", "$host minta nama dan kata laluan."))
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(tr("User name", "Nama pengguna")) }, singleLine = true, keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false))
                OutlinedTextField(word, { word = it }, Modifier.fillMaxWidth(), label = { Text(tr("Password", "Kata laluan")) }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            }
        },
        confirmButton = { Button({ answer(name to word) }) { Text(tr("Sign in", "Masuk")) } }, dismissButton = { TextButton({ answer(null) }) { Text(tr("Cancel", "Batal")) } },
    )
}

/** A site's request, answered with yes or no. */
@Composable
fun AskDialog(text: String, title: String = tr("Permission", "Kebenaran"), yes: String = tr("Allow", "Benarkan"), no: String = tr("Deny", "Tolak"), answer: (Boolean) -> Unit) = AlertDialog(
    { answer(false) }, title = { Text(title) }, text = { Text(text) },
    confirmButton = { Button({ answer(true) }) { Text(yes) } }, dismissButton = { TextButton({ answer(false) }) { Text(no) } },
)
