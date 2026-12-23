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
import app.nazowser.core.DialSize
import app.nazowser.core.Net
import app.nazowser.core.Prefs
import app.nazowser.core.Saver
import app.nazowser.core.Search
import app.nazowser.core.Settings
import app.nazowser.core.Start
import app.nazowser.core.TabStrip
import app.nazowser.core.Theme
import app.nazowser.web.Blocker
import app.nazowser.web.Tabs
import app.nazowser.web.scriptsSupported
import java.io.File

/** Settings come in short parts, each about a screen tall. */
enum class SettingsPart(val title: String, val icon: ImageVector) {
    LOOK("Rupa", Icons.Palette), BAR("Bar dan tab", Icons.Tab), BLOCK("Sekatan iklan", Icons.Shield), VIDEO("Video dan YouTube", Icons.Play),
    DATA("Data dan DNS", Icons.Dns), DOWNLOAD("Muat turun", Icons.Download), WORK("Papan kekunci dan alat", Icons.Keyboard), GENERAL("Umum", Icons.Settings);

    companion object {
        /** The one being looked at; `null` for the list of them. */
        var open by mutableStateOf<SettingsPart?>(null)
    }
}

private val Theme.label get() = when (this) { Theme.SYSTEM -> "Ikut sistem"; Theme.LIGHT -> "Cerah"; Theme.DARK -> "Gelap"; Theme.BLACK -> "Hitam" }
private val Saver.label get() = when (this) { Saver.OFF -> "Tutup"; Saver.BALANCED -> "Seimbang"; Saver.MAX -> "Jimat" }

/** What a part is set to, in a few words. */
private fun summary(part: SettingsPart, p: Prefs, blocked: Long) = when (part) {
    SettingsPart.LOOK -> "${p.theme.label}, warna, saiz dail"
    SettingsPart.BAR -> "Bar di ${if (p.barAtBottom) "bawah" else "atas"}, gaya memuat ${p.loading.label}"
    SettingsPart.BLOCK -> if (p.blocking) "Hidup, ${number(blocked)} disekat" else "Tutup"
    SettingsPart.VIDEO -> "Main di latar, langkau ${p.skipCategories.size} jenis"
    SettingsPart.DATA -> "Penjimat ${p.saver.label.lowercase()}, ${Net.find(p)?.name ?: "DNS sistem"}"
    SettingsPart.DOWNLOAD -> "${p.connections} sambungan serentak"
    SettingsPart.WORK -> "Papan nombor, kalkulator, tetingkap"
    SettingsPart.GENERAL -> "${p.search.label}, laman permulaan, padam data"
}

@Composable
fun SettingsScreen(p: Prefs, onBack: () -> Unit, go: (Screen) -> Unit) {
    val part = SettingsPart.open
    val up = { if (part != null) SettingsPart.open = null else onBack() }
    BackHandler(part != null, up)
    Scaffold(topBar = { Bar(part?.title ?: "Tetapan", up) }) { inner ->
        AnimatedContent(part, Modifier.padding(inner), transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "part") { at ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp, 0.dp, 16.dp, 24.dp), Arrangement.spacedBy(12.dp)) {
                when (at) {
                    null -> Parts(p)
                    SettingsPart.LOOK -> Look(p)
                    SettingsPart.BAR -> BarPart(p)
                    SettingsPart.BLOCK -> Block(p) { go(Screen.STATS) }
                    SettingsPart.VIDEO -> Video(p)
                    SettingsPart.DATA -> Data(p, go)
                    SettingsPart.DOWNLOAD -> Download(p)
                    SettingsPart.WORK -> Work(p)
                    SettingsPart.GENERAL -> General(p)
                }
            }
        }
    }
}

@Composable
private fun Parts(p: Prefs) {
    val c = MaterialTheme.colorScheme
    val blocked by Blocker.total.collectAsState()
    if (!scriptsSupported) Surface(Modifier.fillMaxWidth(), RoundedCornerShape(24.dp), c.errorContainer) {
        Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Warning, null)
            Text("Android System WebView telefon ini terlalu lama, jadi ciri YouTube tidak berfungsi. Kemas kini di Play Store.", style = MaterialTheme.typography.bodyMedium)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        SettingsPart.entries.forEachIndexed { i, part ->
            val top = if (i == 0) 24.dp else 6.dp
            val bottom = if (i == SettingsPart.entries.lastIndex) 24.dp else 6.dp
            Surface({ SettingsPart.open = part }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(top, top, bottom, bottom), color = c.surfaceContainer) {
                Row(Modifier.padding(14.dp, 11.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(42.dp).background(c.primaryContainer, CircleShape), Alignment.Center) { Icon(part.icon, null, Modifier.size(22.dp), tint = c.onPrimaryContainer) }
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
        Choice("Tema", Theme.entries, p.theme, { it.label }) { Settings.update { copy(theme = it) } }
        if (Build.VERSION.SDK_INT >= 31) Toggle("Warna ikut wallpaper", null, p.dynamicColor) { Settings.update { copy(dynamicColor = it) } }
        if (!p.dynamicColor || Build.VERSION.SDK_INT < 31) Column(Modifier.padding(16.dp, 10.dp)) {
            Text("Warna aksen")
            Row(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                accents.forEachIndexed { i, (name, color) ->
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).background(color).clickable { Settings.update { copy(accent = i) } }.semantics { contentDescription = name },
                        contentAlignment = Alignment.Center,
                    ) { if (i == p.accent) Icon(Icons.Check, "Dipilih", tint = Color.White) }
                }
            }
        }
    }
    Card { Choice("Saiz dail di laman utama", DialSize.entries, p.dialSize, { when (it) { DialSize.MEDIUM -> "Sederhana"; DialSize.LARGE -> "Besar"; DialSize.HUGE -> "Sangat besar" } }) { Settings.update { copy(dialSize = it) } } }
    Card { Toggle("Gelapkan laman web", "Untuk laman tanpa tema gelap sendiri, bila tema gelap", p.darkPages) { Settings.update { copy(darkPages = it) } } }
}

@Composable
private fun BarPart(p: Prefs) {
    Card {
        Choice("Bar alamat", listOf(false, true), p.barAtBottom, { if (it) "Bawah" else "Atas" }) { Settings.update { copy(barAtBottom = it) } }
        Choice("Jalur tab", TabStrip.entries, p.tabStrip, { when (it) { TabStrip.TOP -> "Atas"; TabStrip.BOTTOM -> "Bawah"; TabStrip.HIDDEN -> "Sorok" } }) { Settings.update { copy(tabStrip = it) } }
    }
    Card {
        Text("Gaya memuat laman", Modifier.padding(16.dp, 8.dp, 16.dp, 0.dp))
        Hint("Tekan satu untuk pakai")
        LoadingChoices(p.loading) { Settings.update { copy(loading = it) } }
    }
}

@Composable
private fun Video(p: Prefs) {
    Card {
        Toggle("Main di latar", "Audio terus main bila browser ditutup dari senarai app", p.background) { Settings.update { copy(background = it) } }
        Toggle("Decode guna hardware sahaja", "Lebih jimat bateri dan tak panas", p.hardwareVideo) { Settings.update { copy(hardwareVideo = it) } }
    }
    Card {
        Text("Langkau automatik di YouTube", Modifier.padding(16.dp, 8.dp, 16.dp, 0.dp))
        Hint("Data komuniti SponsorBlock")
        FlowRow(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
            skipNames.forEach { (id, name) ->
                val on = id in p.skipCategories
                FilterChip(on, { Settings.update { copy(skipCategories = if (on) skipCategories - id else skipCategories + id) } }, { Text(name) }, leadingIcon = if (on) ({ Icon(Icons.Check, null, Modifier.size(18.dp)) }) else null)
            }
        }
    }
}

@Composable
private fun Data(p: Prefs, go: (Screen) -> Unit) {
    Card {
        Choice("Penjimat data", Saver.entries, p.saver, { it.label }) { Settings.update { copy(saver = it) } }
        Hint(when (p.saver) {
            Saver.OFF -> "Gambar dan video dimuat penuh."
            else -> "Gambar dihadkan ${p.saver.imageWidth}px lebar jika pelayan gambar menyokongnya, video YouTube automatik hingga ${p.saver.videoHeight}p."
        })
        Link("Data dijimatkan", "Lihat graf") { go(Screen.STATS) }
    }
    Card { Link("Pelayan DNS", Net.find(p)?.name ?: "DNS sistem") { go(Screen.DNS) } }
}

@Composable
private fun Download(p: Prefs) = Card {
    var n by remember(p.connections) { mutableFloatStateOf(p.connections.toFloat()) }
    Column(Modifier.padding(16.dp, 10.dp)) {
        Row {
            Text("Sambungan serentak (booster)", Modifier.weight(1f))
            Text("${n.toInt()}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.boost)
        }
        Slider(n, { n = it }, valueRange = 1f..16f, steps = 14, onValueChangeFinished = { Settings.update { copy(connections = n.toInt()) } })
    }
    Toggle("Tanya sebelum muat turun", null, p.askDownload) { Settings.update { copy(askDownload = it) } }
    Toggle("Guna Wi-Fi sahaja", null, p.wifiOnly) { Settings.update { copy(wifiOnly = it) } }
}

@Composable
private fun Work(p: Prefs) {
    Card {
        Toggle("Papan nombor automatik", "Ruang kuantiti dan harga terus keluar papan nombor. Butang 123/ABC di tepi untuk tukar", p.smartKeyboard) { Settings.update { copy(smartKeyboard = it) } }
        Toggle("Ingat apa yang selalu ditaip", "Teks yang dah diisi dua kali di ruang sama keluar sebagai cadangan. Tekan lama untuk buang. Kata laluan, PIN dan nombor kad tak disimpan", p.usual) { Settings.update { copy(usual = it) } }
        Toggle("Kalkulator di tepi skrin", "Slaid ke kiri untuk buka", p.calculator) { Settings.update { copy(calculator = it) } }
    }
    if (p.popups.isNotEmpty()) Card {
        Text("Boleh buka tetingkap sendiri", Modifier.padding(16.dp, 8.dp))
        p.popups.sorted().forEach { host -> Host(host, "Sekat tetingkap $host") { Settings.update { copy(popups = popups - host) } } }
    }
}

@Composable
private fun General(p: Prefs) {
    val context = LocalContext.current
    var clearing by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    offerDefaultBrowser()?.let { Button(it, Modifier.fillMaxWidth()) { Text("Buka semua pautan di Nazowser") } }
    Card { Choice("Enjin carian", Search.entries, p.search, { it.label }) { Settings.update { copy(search = it) } } }
    Card {
        Choice("Bila app dibuka semula", Start.entries, p.start, { when (it) { Start.CONTINUE -> "Sambung"; Start.PAGE -> "Laman sendiri"; Start.HOME -> "Laman utama" } }) {
            if (it == Start.PAGE && p.startPage.isEmpty()) choosing = true else Settings.update { copy(start = it) }
        }
        Hint(when (p.start) {
            Start.CONTINUE -> "Terus ke tempat terakhir kau tinggalkan."
            Start.PAGE -> "Buka laman di bawah. Tab lama masih ada dalam senarai tab."
            Start.HOME -> "Buka laman utama Nazowser. Tab lama masih ada dalam senarai tab."
        })
        if (p.start == Start.PAGE) Link("Alamat laman sendiri", p.startPage) { choosing = true }
    }
    Card {
        Link("Padam data pelayaran", "Sejarah, kuki, cache") { clearing = true }
    }
    val engine = remember { WebViewCompat.getCurrentWebViewPackage(context) }
    Text(
        "Nazowser ${BuildConfig.VERSION_NAME} · GPL-3.0\nEnjin paparan: Android System WebView ${engine?.versionName ?: "?"}\n" +
            "Teras Rust: sekatan iklan (adblock-rust, senarai uBlock Origin), DNS, muat turun",
        Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (clearing) ClearDialog { clearing = false }
    if (choosing) StartDialog(p.startPage) { choosing = false }
}

val skipNames = listOf(
    "sponsor" to "Iklan penaja", "selfpromo" to "Promosi diri", "intro" to "Intro", "outro" to "Penutup / end card",
    "interaction" to "Ajakan like & subscribe", "preview" to "Pratonton / imbas kembali", "music_offtopic" to "Bahagian bukan muzik",
)

@Composable
private fun Block(p: Prefs, onStats: () -> Unit) {
    val total by Blocker.total.collectAsState()
    val updating by Blocker.updating.collectAsState()
    val updated by Blocker.updated.collectAsState()
    var open by remember { mutableStateOf(false) }
    Card {
        Toggle("Sekat iklan dan penjejak", "${number(total)} disekat setakat ini", p.blocking) { Settings.update { copy(blocking = it) } }
        Link("Statistik", "Apa dan berapa banyak yang disekat, dengan graf", onStats)
        p.allowed.sorted().forEach { host -> Host("Dibenarkan: $host", "Sekat semula di $host") { Settings.update { copy(allowed = allowed - host) } } }
    }
    Card {
        Link(
            "Kemas kini senarai sekatan",
            when (updating) {
                Blocker.Update.RUNNING -> "Sedang dikemas kini…"
                Blocker.Update.FAILED -> "Gagal. Tekan untuk cuba lagi"
                Blocker.Update.IDLE -> if (updated > 0) "Dikemas kini ${ago(updated)}" else "Senarai dari pemasangan app"
            },
        ) { if (updating != Blocker.Update.RUNNING) Blocker.updateNow() }
        Link("Pilih senarai", "${Blocker.lists.count { it.id !in p.disabledLists }} daripada ${Blocker.lists.size} aktif") { open = !open }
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
        onClose, title = { Text("Laman sendiri") },
        confirmButton = { Button(save, enabled = url.isNotBlank()) { Text("Simpan") } },
        dismissButton = { TextButton(onClose) { Text("Batal") } },
        text = {
            OutlinedTextField(
                url, { url = it }, Modifier.fillMaxWidth(), label = { Text("Alamat") }, placeholder = { Text("contoh.com") }, singleLine = true,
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
    AlertDialog(
        onClose, title = { Text("Padam data pelayaran") },
        confirmButton = {
            Button({
                if (history) Db.clearHistory()
                if (inputs) { Db.clearInputs(); Tabs.list.forEach { it.usual = null } }
                if (cookies) { CookieManager.getInstance().removeAllCookies(null); WebStorage.getInstance().deleteAllData() }
                if (cache) {
                    (Tabs.list.firstNotNullOfOrNull { it.view } ?: android.webkit.WebView(context)).clearCache(true)
                    Db.io.execute { File(context.cacheDir, "images").listFiles()?.forEach { it.delete() } }
                }
                onClose()
            }, enabled = history || inputs || cookies || cache) { Text("Padam") }
        },
        dismissButton = { TextButton(onClose) { Text("Batal") } },
        text = {
            Column {
                @Composable
                fun row(text: String, on: Boolean, set: (Boolean) -> Unit) =
                    Row(Modifier.fillMaxWidth().clickable { set(!on) }, verticalAlignment = Alignment.CenterVertically) { Checkbox(on, set); Text(text) }
                row("Sejarah", history) { history = it }
                row("Teks yang selalu ditaip", inputs) { inputs = it }
                row("Kuki dan data laman (akan log keluar)", cookies) { cookies = it }
                row("Gambar dan fail cache", cache) { cache = it }
            }
        },
    )
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) =
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(24.dp), MaterialTheme.colorScheme.surfaceContainer) { Column(Modifier.padding(vertical = 8.dp), content = content) }

/** A site with something of its own allowed, and a cross to take that back. */
@Composable
private fun Host(text: String, undo: String, onUndo: () -> Unit) = Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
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
private fun <T> Choice(title: String, options: List<T>, value: T, label: (T) -> String, set: (T) -> Unit) = Column(Modifier.padding(16.dp, 8.dp)) {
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
private fun Link(title: String, about: String, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
        Text(title)
        Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Icon(Icons.Right, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Hint(text: String) = Text(text, Modifier.padding(16.dp, 0.dp, 16.dp, 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
