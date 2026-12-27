@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.nazowser.ui

import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.webkit.WebViewCompat
import app.nazowser.BuildConfig
import app.nazowser.core.Db
import app.nazowser.core.Bars
import app.nazowser.core.DialSize
import app.nazowser.core.Language
import app.nazowser.core.Logins
import app.nazowser.core.Net
import app.nazowser.core.Prefs
import app.nazowser.core.Saver
import app.nazowser.core.Search
import app.nazowser.core.Settings
import app.nazowser.core.Start
import app.nazowser.core.TabStrip
import app.nazowser.core.Theme
import app.nazowser.core.Updates
import app.nazowser.core.language
import app.nazowser.core.tr
import app.nazowser.web.Blocker
import app.nazowser.web.Tab
import app.nazowser.web.Tabs
import app.nazowser.web.hostOf
import app.nazowser.web.scriptsSupported
import java.io.File

/** Settings come in short parts, each about a screen tall. */
enum class SettingsPart(val icon: ImageVector) {
    LOOK(Icons.Palette), BAR(Icons.Tab), BLOCK(Icons.Shield), SAVER(Icons.Leaf), VIDEO(Icons.Play),
    DOWNLOAD(Icons.Download), DNS(Icons.Dns), WORK(Icons.Keyboard), LOGINS(Icons.Lock), GENERAL(Icons.Settings), UPDATE(Icons.Update);

    val title get() = when (this) {
        LOOK -> tr("Look", "Rupa")
        BAR -> tr("Bar and tabs", "Bar dan tab")
        BLOCK -> tr("Ad blocking", "Sekatan iklan")
        SAVER -> tr("Data saving", "Jimat data")
        VIDEO -> tr("Video and YouTube", "Video dan YouTube")
        DOWNLOAD -> tr("Downloads", "Muat turun")
        DNS -> "DNS"
        WORK -> tr("Keyboard and tools", "Papan kekunci dan alat")
        LOGINS -> tr("Passwords", "Kata laluan")
        GENERAL -> tr("General and language", "Umum dan bahasa")
        UPDATE -> tr("Updates", "Kemas kini")
    }

    companion object {
        /** The one being looked at; `null` for the list of them. */
        var open by mutableStateOf<SettingsPart?>(null)
    }
}

private val Theme.label get() = when (this) { Theme.SYSTEM -> tr("System", "Ikut sistem"); Theme.LIGHT -> tr("Light", "Cerah"); Theme.DARK -> tr("Dark", "Gelap"); Theme.BLACK -> tr("Black", "Hitam") }
private val Saver.label get() = when (this) { Saver.OFF -> tr("Off", "Tutup"); Saver.BALANCED -> tr("Balanced", "Seimbang"); Saver.MAX -> tr("Maximum", "Jimat") }

/** What a part is set to, in a few words. */
private fun summary(part: SettingsPart, p: Prefs, blocked: Long) = when (part) {
    SettingsPart.LOOK -> tr("${p.theme.label}, colours, dial size", "${p.theme.label}, warna, saiz dail")
    SettingsPart.BAR -> tr("Bar at the ${if (p.barAtBottom) "bottom" else "top"}, loading style ${p.loading.label}", "Bar di ${if (p.barAtBottom) "bawah" else "atas"}, gaya memuat ${p.loading.label}")
    SettingsPart.BLOCK -> if (p.blocking) tr("On, ${number(blocked)} blocked", "Hidup, ${number(blocked)} disekat") else tr("Off", "Tutup")
    SettingsPart.SAVER -> p.saver.label + if (p.saver != Saver.OFF && p.compress) tr(", every picture compressed", ", semua gambar dimampat") else ""
    SettingsPart.VIDEO -> tr("Background play, skips ${p.skipCategories.size} kinds", "Main di latar, langkau ${p.skipCategories.size} jenis")
    SettingsPart.DOWNLOAD -> tr("${p.connections} connections at once", "${p.connections} sambungan serentak")
    SettingsPart.DNS -> Net.find(p)?.name ?: tr("System DNS", "DNS sistem")
    SettingsPart.WORK -> tr("Number pad, calculator, windows", "Papan nombor, kalkulator, tetingkap")
    SettingsPart.LOGINS -> if (p.logins) tr("Kept in this app only", "Disimpan dalam app ini sahaja") else tr("Off", "Tutup")
    SettingsPart.GENERAL -> "${language.label}, ${p.search.label}"
    SettingsPart.UPDATE -> Updates.now.value.newer?.let { tr("Nazowser ${it.version} is out", "Nazowser ${it.version} dah keluar") } ?: tr("Version ${BuildConfig.VERSION_NAME}", "Versi ${BuildConfig.VERSION_NAME}")
}

@Composable
fun SettingsScreen(p: Prefs, onBack: () -> Unit, go: (Screen) -> Unit) {
    val part = SettingsPart.open
    val up = { if (part != null) SettingsPart.open = null else onBack() }
    BackHandler(part != null, up)
    Scaffold(bottomBar = { Foot() }, topBar = { Bar(part?.title ?: tr("Settings", "Tetapan"), up) }) { inner ->
        AnimatedContent(part, Modifier.padding(inner), transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "part") { at ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp, 0.dp, 16.dp, 24.dp), Arrangement.spacedBy(12.dp)) {
                when (at) {
                    null -> Parts(p, go)
                    SettingsPart.LOOK -> Look(p)
                    SettingsPart.BAR -> BarPart(p)
                    SettingsPart.BLOCK -> Block(p) { StatsPart.data = false; go(Screen.STATS) }
                    SettingsPart.VIDEO -> Video(p)
                    SettingsPart.SAVER -> Data(p) { StatsPart.data = true; go(Screen.STATS) }
                    SettingsPart.DNS -> Unit
                    SettingsPart.DOWNLOAD -> Download(p)
                    SettingsPart.WORK -> Work(p)
                    SettingsPart.LOGINS -> LoginPart(p)
                    SettingsPart.GENERAL -> General(p)
                    SettingsPart.UPDATE -> UpdatePart(p)
                }
            }
        }
    }
}

@Composable
private fun Parts(p: Prefs, go: (Screen) -> Unit) {
    val c = MaterialTheme.colorScheme
    val blocked by Blocker.total.collectAsState()
    if (!scriptsSupported) Surface(Modifier.fillMaxWidth(), RoundedCornerShape(24.dp), c.errorContainer) {
        Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Warning, null)
            Text(tr("This phone's Android System WebView is too old, so much of this app does not work: YouTube without ads, saved passwords, hiding what ads leave behind. Update it in the Play Store.", "Android System WebView telefon ini terlalu lama, jadi banyak ciri app ini tidak berfungsi: YouTube tanpa iklan, kata laluan yang disimpan, menyorok sisa iklan. Kemas kini di Play Store."), style = MaterialTheme.typography.bodyMedium)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        SettingsPart.entries.forEachIndexed { i, part ->
            val top = if (i == 0) 24.dp else 6.dp
            val bottom = if (i == SettingsPart.entries.lastIndex) 24.dp else 6.dp
            Surface({ if (part == SettingsPart.DNS) go(Screen.DNS) else SettingsPart.open = part }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(top, top, bottom, bottom), color = c.surfaceContainer) {
                Row(Modifier.padding(14.dp, 11.dp), verticalAlignment = Alignment.CenterVertically) {
                    val eco = part == SettingsPart.SAVER
                    Box(Modifier.size(42.dp).background(if (eco) c.eco.copy(alpha = .18f) else c.primaryContainer, CircleShape), Alignment.Center) { Icon(part.icon, null, Modifier.size(22.dp), tint = if (eco) c.eco else c.onPrimaryContainer) }
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Text(part.title, style = MaterialTheme.typography.titleMedium)
                        Text(summary(part, p, blocked), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                    }
                    Icon(Icons.Right, null, tint = c.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun Look(p: Prefs) {
    Card {
        Choice(tr("Theme", "Tema"), Theme.entries, p.theme, { it.label }) { Settings.update { copy(theme = it) } }
        if (Build.VERSION.SDK_INT >= 31) Toggle(tr("Colours from wallpaper", "Warna ikut wallpaper"), null, p.dynamicColor) { Settings.update { copy(dynamicColor = it) } }
        if (!p.dynamicColor || Build.VERSION.SDK_INT < 31) Column(Modifier.padding(16.dp, 10.dp)) {
            Text(tr("Accent colour", "Warna aksen"))
            Row(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                accents.forEachIndexed { i, (name, color) ->
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).background(color).clickable { Settings.update { copy(accent = i) } }.semantics { contentDescription = name },
                        contentAlignment = Alignment.Center,
                    ) { if (i == p.accent) Icon(Icons.Check, tr("Selected", "Dipilih"), tint = Color.White) }
                }
            }
        }
        Choice(tr("Colour of the bars", "Warna bar"), Bars.entries, p.bars, { when (it) { Bars.SOFT -> tr("Soft", "Lembut"); Bars.FULL -> tr("Full", "Penuh"); Bars.PAGE -> tr("From the page", "Ikut laman") } }) { Settings.update { copy(bars = it) } }
        if (p.bars == Bars.PAGE) Hint(tr("The colour a site asks for, where it has one; otherwise Soft", "Warna yang laman itu minta, kalau ada; kalau tak, Lembut"))
    }
    Card { Choice(tr("Dial size on the home page", "Saiz dail di laman utama"), DialSize.entries, p.dialSize, { when (it) { DialSize.MEDIUM -> tr("Medium", "Sederhana"); DialSize.LARGE -> tr("Large", "Besar"); DialSize.HUGE -> tr("Huge", "Sangat besar") } }) { Settings.update { copy(dialSize = it) } } }
    Card { Toggle(tr("Darken web pages", "Gelapkan laman web"), tr("For sites without a dark theme of their own, when the theme is dark", "Untuk laman tanpa tema gelap sendiri, bila tema gelap"), p.darkPages) { Settings.update { copy(darkPages = it) } } }
}

@Composable
private fun BarPart(p: Prefs) {
    Card {
        Choice(tr("Address bar", "Bar alamat"), listOf(false, true), p.barAtBottom, { if (it) tr("Bottom", "Bawah") else tr("Top", "Atas") }) { Settings.update { copy(barAtBottom = it) } }
        Choice(tr("Tab strip", "Jalur tab"), TabStrip.entries, p.tabStrip, { when (it) { TabStrip.TOP -> tr("Top", "Atas"); TabStrip.BOTTOM -> tr("Bottom", "Bawah"); TabStrip.HIDDEN -> tr("Hidden", "Sorok") } }) { Settings.update { copy(tabStrip = it) } }
    }
    Card {
        Text(tr("Page loading style", "Gaya memuat laman"), Modifier.padding(16.dp, 8.dp, 16.dp, 0.dp))
        Hint(tr("Tap one to use it", "Tekan satu untuk pakai"))
        LoadingChoices(p.loading) { Settings.update { copy(loading = it) } }
    }
    Card { Toggle(tr("Pull down to reload", "Tarik ke bawah untuk muat semula"), tr("From the top of a page, except while the keyboard is up", "Dari atas laman, kecuali bila papan kekunci terbuka"), p.pull) { Settings.update { copy(pull = it) } } }
}

@Composable
private fun Video(p: Prefs) {
    Card {
        Toggle(tr("Background play", "Main di latar"), tr("Audio plays on when the browser is swiped away", "Audio terus main bila browser ditutup dari senarai app"), p.background) { Settings.update { copy(background = it) } }
        Toggle(tr("Hardware decoding only", "Decode guna hardware sahaja"), tr("Saves battery and stays cool", "Lebih jimat bateri dan tak panas"), p.hardwareVideo) { Settings.update { copy(hardwareVideo = it) } }
    }
    Card {
        Text(tr("Skip by itself on YouTube", "Langkau automatik di YouTube"), Modifier.padding(16.dp, 8.dp, 16.dp, 0.dp))
        Hint(tr("From the SponsorBlock community", "Data komuniti SponsorBlock"))
        FlowRow(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
            skipNames.forEach { (id, name) ->
                val on = id in p.skipCategories
                FilterChip(on, { Settings.update { copy(skipCategories = if (on) skipCategories - id else skipCategories + id) } }, { Text(name) }, leadingIcon = if (on) ({ Icon(Icons.Check, null, Modifier.size(18.dp)) }) else null)
            }
        }
    }
}

/** How much to save. Both here and behind the leaf. */
@Composable
fun SaverLevel(p: Prefs) = Choice(tr("Saving level", "Tahap jimat"), Saver.entries, p.saver, { it.label }) { Settings.update { copy(saver = it) } }

@Composable
fun CompressToggle(p: Prefs, short: Boolean = false) = Toggle(
    tr("Compress every picture", "Mampat semua gambar"),
    if (short) tr("Through the wsrv.nl service", "Melalui servis wsrv.nl")
    else tr(
        "Pictures, icons included, are made small by wsrv.nl, a free public service, before they reach your phone. It sees the addresses of the pictures and your IP address, never your cookies or the page you are on. Pictures of your own network and of sites you sign in to are not sent.",
        "Gambar, termasuk ikon, dikecilkan oleh wsrv.nl, servis awam percuma, sebelum sampai ke telefon. Servis itu nampak alamat gambar dan alamat IP kau, tetapi bukan kuki atau laman yang kau buka. Gambar dalam rangkaian sendiri dan laman yang kau log masuk tidak dihantar.",
    ), p.compress,
) { Settings.update { copy(compress = it) } }

/**
 * Once: without it little can be done on most sites. At once to those who want to
 * save the most, to others on a page where it would have helped.
 */
@Composable
fun CompressQuestion(p: Prefs, tab: Tab?) {
    var asked by remember { mutableStateOf(Settings.mark("askedCompress") != 0L) }
    // Not over work: a site signed in to would not be compressed anyway.
    val due = p.saver == Saver.MAX || p.saver != Saver.OFF && tab != null && !tab.home && tab.why == 1 && tab.full >= 10 && !Blocker.privatePage(hostOf(tab.url))
    // It stays until it is answered, also when the page loads anew.
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(due) { if (due) open = true }
    if (!open || p.saver == Saver.OFF || p.compress || asked) return
    val answer = { yes: Boolean -> asked = true; Settings.mark("askedCompress", 1); if (yes) Settings.update { copy(compress = true) } }
    // A tap beside it answers nothing: it is asked again another day.
    AlertDialog(
        { asked = true }, icon = { Icon(Icons.Leaf, null, tint = MaterialTheme.colorScheme.eco) },
        title = { Text(tr("Compress every picture?", "Mampat semua gambar?")) },
        text = {
            Text(tr(
                "Most sites only have pictures in full size. The free service wsrv.nl can make them, and icons, small before they reach your phone.\n\nIt will see the addresses of the pictures and your IP address, but no cookies and not the page you are on. Pictures of your own network and of sites you sign in to are never sent.\n\nYou can change this behind the leaf.",
                "Kebanyakan laman hanya ada gambar saiz penuh. Servis percuma wsrv.nl boleh kecilkan gambar dan ikon sebelum sampai ke telefon.\n\nServis itu akan nampak alamat gambar dan alamat IP kau, tetapi bukan kuki dan bukan laman yang kau buka. Gambar dalam rangkaian sendiri dan laman yang kau log masuk tidak dihantar.\n\nBoleh ditukar pada ikon daun.",
            ))
        },
        confirmButton = { Button({ answer(true) }) { Text(tr("Compress", "Mampat")) } },
        dismissButton = { TextButton({ answer(false) }) { Text(tr("Not now", "Tak perlu")) } },
    )
}

@Composable
private fun Data(p: Prefs, onStats: () -> Unit) {
    Card {
        SaverLevel(p)
        Hint(when (p.saver) {
            Saver.OFF -> tr("Pictures and videos load in full.", "Gambar dan video dimuat penuh.")
            Saver.BALANCED -> tr("Pictures as sharp as the screen can show, YouTube up to ${p.saver.videoHeight}p.", "Gambar setajam yang skrin boleh tunjuk, YouTube hingga ${p.saver.videoHeight}p.")
            Saver.MAX -> tr("Pictures and icons as small as they go, YouTube up to ${p.saver.videoHeight}p.", "Gambar dan ikon sekecil yang boleh, YouTube hingga ${p.saver.videoHeight}p.")
        })
    }
    if (p.saver != Saver.OFF) Card {
        if (!p.compress) Hint(tr("Without this, few sites have smaller pictures to give, and little is saved.", "Tanpa ini, tak banyak laman ada gambar kecil, jadi sedikit sahaja dijimatkan."))
        CompressToggle(p)
    }
    Card {
        Link(tr("Statistics", "Statistik"), tr("How much was saved, and where", "Berapa banyak dijimatkan, dan di mana"), onStats)
        p.heavy.sorted().forEach { host -> Host(tr("Full pictures: $host", "Gambar penuh: $host"), tr("Save data again on $host", "Jimat semula di $host")) { Settings.update { copy(heavy = heavy - host) } } }
    }
}

@Composable
private fun Download(p: Prefs) = Card {
    var n by remember(p.connections) { mutableFloatStateOf(p.connections.toFloat()) }
    Column(Modifier.padding(16.dp, 10.dp)) {
        Row {
            Text(tr("Connections at once (booster)", "Sambungan serentak (booster)"), Modifier.weight(1f))
            Text("${n.toInt()}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.boost)
        }
        Slider(n, { n = it }, valueRange = 1f..16f, steps = 14, onValueChangeFinished = { Settings.update { copy(connections = n.toInt()) } })
    }
    Toggle(tr("Ask before downloading", "Tanya sebelum muat turun"), null, p.askDownload) { Settings.update { copy(askDownload = it) } }
    Toggle(tr("Wi-Fi only", "Guna Wi-Fi sahaja"), null, p.wifiOnly) { Settings.update { copy(wifiOnly = it) } }
}

@Composable
private fun Work(p: Prefs) {
    Card {
        Toggle(tr("Automatic number pad", "Papan nombor automatik"), tr("Quantity and price fields bring up the number pad. The 123/ABC button beside it switches", "Ruang kuantiti dan harga terus keluar papan nombor. Butang 123/ABC di tepi untuk tukar"), p.smartKeyboard) { Settings.update { copy(smartKeyboard = it) } }
        Toggle(tr("Remember what I usually type", "Ingat apa yang selalu ditaip"), tr("Text entered twice in the same field comes up as a suggestion. Hold it to remove it. Passwords, PINs and card numbers are never kept", "Teks yang dah diisi dua kali di ruang sama keluar sebagai cadangan. Tekan lama untuk buang. Kata laluan, PIN dan nombor kad tak disimpan"), p.usual) { Settings.update { copy(usual = it) } }
        Toggle(tr("Calculator at the screen edge", "Kalkulator di tepi skrin"), tr("Tap to open, drag to move it to the other side", "Tekan untuk buka, seret untuk alih ke tepi sebelah"), p.calculator) { Settings.update { copy(calculator = it) } }
    }
    if (p.popups.isNotEmpty()) Card {
        Text(tr("May open windows by themselves", "Boleh buka tetingkap sendiri"), Modifier.padding(16.dp, 8.dp))
        p.popups.sorted().forEach { host -> Host(host, tr("Block windows from $host", "Sekat tetingkap $host")) { Settings.update { copy(popups = popups - host) } } }
    }
}

@Composable
private fun General(p: Prefs) {
    val context = LocalContext.current
    var clearing by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    Card { Choice(tr("Language", "Bahasa"), Language.entries, p.language, { it.label }) { Settings.update { copy(language = it) } } }
    offerDefaultBrowser()?.let { Button(it, Modifier.fillMaxWidth()) { Text(tr("Open all links in Nazowser", "Buka semua pautan di Nazowser")) } }
    Card { Choice(tr("Search engine", "Enjin carian"), Search.entries, p.search, { it.label }) { Settings.update { copy(search = it) } } }
    Card {
        Choice(tr("When the app is opened again", "Bila app dibuka semula"), Start.entries, p.start, { when (it) { Start.CONTINUE -> tr("Continue", "Sambung"); Start.PAGE -> tr("Own page", "Laman sendiri"); Start.HOME -> tr("Home", "Laman utama") } }) {
            if (it == Start.PAGE && p.startPage.isEmpty()) choosing = true else Settings.update { copy(start = it) }
        }
        Hint(when (p.start) {
            Start.CONTINUE -> tr("Continues where you left off.", "Terus ke tempat terakhir kau tinggalkan.")
            Start.PAGE -> tr("Opens the page below. Your old tabs stay in the tab list.", "Buka laman di bawah. Tab lama masih ada dalam senarai tab.")
            Start.HOME -> tr("Opens the Nazowser home page. Your old tabs stay in the tab list.", "Buka laman utama Nazowser. Tab lama masih ada dalam senarai tab.")
        })
        if (p.start == Start.PAGE) Link(tr("Address of your page", "Alamat laman sendiri"), p.startPage) { choosing = true }
    }
    Card {
        Link(tr("Clear browsing data", "Padam data pelayaran"), tr("History, cookies, cache", "Sejarah, kuki, cache")) { clearing = true }
    }
    val engine = remember { WebViewCompat.getCurrentWebViewPackage(context) }
    Text(
        "Nazowser ${BuildConfig.VERSION_NAME} · GPL-3.0\n" + tr("Rendering engine", "Enjin paparan") + ": Android System WebView ${engine?.versionName ?: "?"}\n" +
            tr("Rust core: ad blocking (adblock-rust, uBlock Origin's lists), DNS, downloads", "Teras Rust: sekatan iklan (adblock-rust, senarai uBlock Origin), DNS, muat turun"),
        Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (clearing) ClearDialog { clearing = false }
    if (choosing) StartDialog(p.startPage) { choosing = false }
}

val skipNames get() = listOf(
    "sponsor" to tr("Sponsors", "Iklan penaja"), "selfpromo" to tr("Self-promotion", "Promosi diri"), "intro" to "Intro", "outro" to tr("Outro / end cards", "Penutup / end card"),
    "interaction" to tr("Like & subscribe reminders", "Ajakan like & subscribe"), "preview" to tr("Previews / recaps", "Pratonton / imbas kembali"), "music_offtopic" to tr("Non-music parts", "Bahagian bukan muzik"),
)

@Composable
private fun Block(p: Prefs, onStats: () -> Unit) {
    val total by Blocker.total.collectAsState()
    val updating by Blocker.updating.collectAsState()
    val updated by Blocker.updated.collectAsState()
    var open by remember { mutableStateOf(false) }
    Card {
        Toggle(tr("Block ads and trackers", "Sekat iklan dan penjejak"), tr("${number(total)} blocked so far", "${number(total)} disekat setakat ini"), p.blocking) { Settings.update { copy(blocking = it) } }
        Link(tr("Statistics", "Statistik"), tr("What was blocked and how much, with graphs", "Apa dan berapa banyak yang disekat, dengan graf"), onStats)
        p.allowed.sorted().forEach { host -> Host(tr("Allowed: $host", "Dibenarkan: $host"), tr("Block again on $host", "Sekat semula di $host")) { Settings.update { copy(allowed = allowed - host) } } }
    }
    Card {
        Link(
            tr("Update block lists", "Kemas kini senarai sekatan"),
            when (updating) {
                Blocker.Update.RUNNING -> tr("Updating…", "Sedang dikemas kini…")
                Blocker.Update.FAILED -> tr("Failed. Tap to try again", "Gagal. Tekan untuk cuba lagi")
                Blocker.Update.IDLE -> if (updated > 0) tr("Updated ${ago(updated)}", "Dikemas kini ${ago(updated)}") else tr("Lists that came with the app", "Senarai dari pemasangan app")
            },
        ) { if (updating != Blocker.Update.RUNNING) Blocker.updateNow() }
        Link(tr("Choose lists", "Pilih senarai"), tr("${Blocker.lists.count { it.id !in p.disabledLists }} of ${Blocker.lists.size} on", "${Blocker.lists.count { it.id !in p.disabledLists }} daripada ${Blocker.lists.size} aktif")) { open = !open }
        if (open) Blocker.lists.forEach { l ->
            Toggle(l.name, null, l.id !in p.disabledLists) { on -> Settings.update { copy(disabledLists = if (on) disabledLists - l.id else disabledLists + l.id) } }
        }
    }
}

@Composable
private fun StartDialog(now: String, onClose: () -> Unit) {
    var url by remember { mutableStateOf(now) }
    val save = {
        if (url.isNotBlank()) {
            val address = asAddress(url) ?: "https://${url.trim()}"
            Settings.update { copy(start = Start.PAGE, startPage = address) }
            onClose()
        }
    }
    AlertDialog(
        onClose, title = { Text(tr("Own page", "Laman sendiri")) },
        confirmButton = { Button(save, enabled = url.isNotBlank()) { Text(tr("Save", "Simpan")) } },
        dismissButton = { TextButton(onClose) { Text(tr("Cancel", "Batal")) } },
        text = {
            OutlinedTextField(
                url, { url = it }, Modifier.fillMaxWidth(), label = { Text(tr("Address", "Alamat")) }, placeholder = { Text("contoh.com") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { save() },
            )
        },
    )
}

@Composable
private fun ClearDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    var history by remember { mutableStateOf(true) }
    var cookies by remember { mutableStateOf(false) }
    var cache by remember { mutableStateOf(true) }
    var inputs by remember { mutableStateOf(false) }
    var logins by remember { mutableStateOf(false) }
    AlertDialog(
        onClose, title = { Text(tr("Clear browsing data", "Padam data pelayaran")) },
        confirmButton = {
            Button({
                if (history) { Db.clearHistory(); Blocker.forget() }
                if (inputs) { Db.clearInputs(); Tabs.list.forEach { it.usual = null } }
                if (logins) { Logins.clear(); Tabs.list.forEach { it.signIn = null } }
                if (cookies) { Settings.update { copy(signedIn = emptySet(), trusted = emptySet(), unnamed = emptySet()) }; CookieManager.getInstance().removeAllCookies(null); WebStorage.getInstance().deleteAllData() }
                if (cache) {
                    (Tabs.list.firstNotNullOfOrNull { it.view } ?: android.webkit.WebView(context)).clearCache(true)
                    Db.io.execute { File(context.cacheDir, "images").listFiles()?.forEach { it.delete() } }
                }
                onClose()
            }, enabled = history || inputs || logins || cookies || cache) { Text(tr("Clear", "Padam")) }
        },
        dismissButton = { TextButton(onClose) { Text(tr("Cancel", "Batal")) } },
        text = {
            Column {
                @Composable
                fun row(text: String, on: Boolean, set: (Boolean) -> Unit) =
                    Row(Modifier.fillMaxWidth().clickable { set(!on) }, verticalAlignment = Alignment.CenterVertically) { Checkbox(on, set); Text(text) }
                row(tr("History", "Sejarah"), history) { history = it }
                row(tr("What I usually type", "Teks yang selalu ditaip"), inputs) { inputs = it }
                row(tr("Saved passwords", "Kata laluan disimpan"), logins) { logins = it }
                row(tr("Cookies and site data (signs you out)", "Kuki dan data laman (akan log keluar)"), cookies) { cookies = it }
                row(tr("Cached pictures and files", "Gambar dan fail cache"), cache) { cache = it }
            }
        },
    )
}

@Composable
internal fun Card(content: @Composable ColumnScope.() -> Unit) =
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(24.dp), MaterialTheme.colorScheme.surfaceContainer) { Column(Modifier.padding(vertical = 8.dp), content = content) }

/** A site with something of its own allowed, and a cross to take that back. */
@Composable
internal fun Host(text: String, undo: String, onUndo: () -> Unit) = Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    Action(Icons.Close, undo, onClick = onUndo)
}

@Composable
fun Toggle(title: String, about: String?, on: Boolean, set: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().clickable { set(!on) }.heightIn(min = 52.dp).padding(16.dp, 6.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f).padding(end = 12.dp)) {
        Text(title)
        if (about != null) Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Switch(on, set)
}

/** All options in sight, however many. */
@Composable
fun <T> Choice(title: String, options: List<T>, value: T, label: (T) -> String, set: (T) -> Unit) = Column(Modifier.padding(16.dp, 8.dp)) {
    val c = MaterialTheme.colorScheme
    Text(title)
    if (options.size > 4) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { options.forEach { o -> FilterChip(o == value, { set(o) }, { Text(label(o)) }) } }
    else Row(Modifier.padding(top = 8.dp).fillMaxWidth().clip(CircleShape).background(c.surfaceContainerHighest).padding(4.dp).selectableGroup()) {
        options.forEach { o ->
            val on = o == value
            Box(Modifier.weight(1f).heightIn(min = 40.dp).clip(CircleShape).background(if (on) c.primary else Color.Transparent).selectable(on, role = Role.RadioButton) { set(o) }.padding(4.dp), Alignment.Center) {
                Text(label(o), maxLines = 2, textAlign = TextAlign.Center, color = if (on) c.onPrimary else c.onSurface, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
internal fun Link(title: String, about: String, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
        Text(title)
        Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Icon(Icons.Right, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun Hint(text: String) = Text(text, Modifier.padding(16.dp, 0.dp, 16.dp, 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
