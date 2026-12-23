@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.nazowser.ui

import android.app.role.RoleManager
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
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
import app.nazowser.core.TabStrip
import app.nazowser.core.Theme
import app.nazowser.web.Blocker
import app.nazowser.web.Tabs
import app.nazowser.web.scriptsSupported
import java.io.File

@Composable
fun SettingsScreen(p: Prefs, onBack: () -> Unit, go: (Screen) -> Unit) {
    val context = LocalContext.current
    var clearing by remember { mutableStateOf(false) }
    val makeDefault = offerDefaultBrowser()

    Scaffold(topBar = { Bar("Tetapan", onBack) }) { inner ->
        LazyColumn(Modifier.padding(inner).fillMaxSize(), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 48.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            if (makeDefault != null) item {
                Button(makeDefault, Modifier.fillMaxWidth()) { Text("Buka semua pautan di Nazowser") }
            }
            if (!scriptsSupported) item {
                Surface(Modifier.fillMaxWidth(), RoundedCornerShape(28.dp), MaterialTheme.colorScheme.errorContainer) {
                    Text("Android System WebView telefon ini terlalu lama. Iklan masih disekat, tetapi langkau penaja, buang iklan YouTube dan main di latar tidak berfungsi. Kemas kini WebView di Play Store.", Modifier.padding(20.dp))
                }
            }
            item {
                Section("Rupa", Icons.Palette) {
                    Choice("Tema", Theme.entries, p.theme, { when (it) { Theme.SYSTEM -> "Ikut sistem"; Theme.LIGHT -> "Cerah"; Theme.DARK -> "Gelap"; Theme.BLACK -> "Hitam pekat" } }) { Settings.update { copy(theme = it) } }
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
                    Choice("Bar alamat", listOf(false, true), p.barAtBottom, { if (it) "Bawah" else "Atas" }) { Settings.update { copy(barAtBottom = it) } }
                    Choice("Jalur tab", TabStrip.entries, p.tabStrip, { when (it) { TabStrip.TOP -> "Atas"; TabStrip.BOTTOM -> "Bawah"; TabStrip.HIDDEN -> "Sorok" } }) { Settings.update { copy(tabStrip = it) } }
                    Choice("Saiz dail di laman utama", DialSize.entries, p.dialSize, { when (it) { DialSize.MEDIUM -> "Sederhana"; DialSize.LARGE -> "Besar"; DialSize.HUGE -> "Sangat besar" } }) { Settings.update { copy(dialSize = it) } }
                    Toggle("Gelapkan laman web", "Laman tanpa tema gelap sendiri akan digelapkan bila tema gelap", p.darkPages) { Settings.update { copy(darkPages = it) } }
                }
            }
            item { BlockSection(p) { go(Screen.STATS) } }
            item {
                Section("Video", Icons.Play) {
                    Toggle("Main di latar", "Audio terus main bila browser ditutup dari senarai app", p.background) { Settings.update { copy(background = it) } }
                    Toggle("Decode guna hardware sahaja", "Lebih jimat bateri dan tak panas", p.hardwareVideo) { Settings.update { copy(hardwareVideo = it) } }
                    Text("Langkau automatik di YouTube", Modifier.padding(16.dp, 12.dp, 16.dp, 0.dp))
                    Text("Data komuniti SponsorBlock", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    skipNames.forEach { (id, name) ->
                        Toggle(name, null, id in p.skipCategories) { on -> Settings.update { copy(skipCategories = if (on) skipCategories + id else skipCategories - id) } }
                    }
                }
            }
            item {
                Section("Data dan sambungan", Icons.Dns) {
                    Choice("Penjimat data", Saver.entries, p.saver, { when (it) { Saver.OFF -> "Tutup"; Saver.BALANCED -> "Seimbang"; Saver.MAX -> "Jimat" } }) { Settings.update { copy(saver = it) } }
                    Hint(when (p.saver) {
                        Saver.OFF -> "Gambar dan video dimuat penuh."
                        else -> "Gambar dihadkan ${p.saver.imageWidth}px lebar jika pelayan gambar menyokongnya, video YouTube automatik hingga ${p.saver.videoHeight}p."
                    })
                    Link("DNS", Net.find(p)?.name ?: "DNS sistem") { go(Screen.DNS) }
                    Link("Data dijimatkan", "Lihat graf") { go(Screen.STATS) }
                }
            }
            item {
                Section("Muat turun", Icons.Download) {
                    var n by remember(p.connections) { mutableFloatStateOf(p.connections.toFloat()) }
                    Column(Modifier.padding(16.dp, 10.dp)) {
                        Text("Sambungan serentak (booster): ${n.toInt()}")
                        Slider(n, { n = it }, valueRange = 1f..16f, steps = 14, onValueChangeFinished = { Settings.update { copy(connections = n.toInt()) } })
                    }
                    Toggle("Tanya sebelum muat turun", null, p.askDownload) { Settings.update { copy(askDownload = it) } }
                    Toggle("Guna Wi-Fi sahaja", null, p.wifiOnly) { Settings.update { copy(wifiOnly = it) } }
                }
            }
            item {
                Section("Umum", Icons.Settings) {
                    Choice("Enjin carian", Search.entries, p.search, { it.label }) { Settings.update { copy(search = it) } }
                    Toggle("Papan nombor automatik", "Ruang kuantiti dan harga terus keluar papan nombor. Butang 123/ABC di tepi untuk tukar", p.smartKeyboard) { Settings.update { copy(smartKeyboard = it) } }
                    Toggle("Kalkulator di tepi skrin", "Slaid ke kiri untuk buka", p.calculator) { Settings.update { copy(calculator = it) } }
                    p.popups.sorted().forEach { host ->
                        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Boleh buka tetingkap: $host", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Action(Icons.Close, "Sekat tetingkap $host") { Settings.update { copy(popups = popups - host) } }
                        }
                    }
                    Toggle("Buka semula tab lama", null, p.restoreTabs) { Settings.update { copy(restoreTabs = it) } }
                    Link("Padam data pelayaran", "Sejarah, kuki, cache") { clearing = true }
                }
            }
            item {
                val engine = remember { WebViewCompat.getCurrentWebViewPackage(context) }
                Text(
                    "Nazowser ${BuildConfig.VERSION_NAME} · GPL-3.0\nEnjin paparan: Android System WebView ${engine?.versionName ?: "?"}\n" +
                        "Teras Rust: sekatan iklan (adblock-rust, senarai uBlock Origin), DNS, muat turun",
                    Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    if (clearing) ClearDialog { clearing = false }
}

val skipNames = listOf(
    "sponsor" to "Iklan penaja", "selfpromo" to "Promosi diri", "intro" to "Intro", "outro" to "Penutup / end card",
    "interaction" to "Ajakan like & subscribe", "preview" to "Pratonton / imbas kembali", "music_offtopic" to "Bahagian bukan muzik",
)

@Composable
private fun BlockSection(p: Prefs, onStats: () -> Unit) {
    val total by Blocker.total.collectAsState()
    val updating by Blocker.updating.collectAsState()
    val updated by Blocker.updated.collectAsState()
    var open by remember { mutableStateOf(false) }
    Section("Sekatan iklan", Icons.Shield) {
        Toggle("Sekat iklan dan penjejak", "${number(total)} disekat setakat ini", p.blocking) { Settings.update { copy(blocking = it) } }
        Link("Statistik", "Apa dan berapa banyak yang disekat, dengan graf", onStats)
        if (p.allowed.isNotEmpty()) p.allowed.sorted().forEach { host ->
            Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Dibenarkan: $host", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Action(Icons.Close, "Sekat semula di $host") { Settings.update { copy(allowed = allowed - host) } }
            }
        }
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
private fun ClearDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    var history by remember { mutableStateOf(true) }
    var cookies by remember { mutableStateOf(false) }
    var cache by remember { mutableStateOf(true) }
    AlertDialog(
        onClose, title = { Text("Padam data pelayaran") },
        confirmButton = {
            Button({
                if (history) Db.clearHistory()
                if (cookies) { CookieManager.getInstance().removeAllCookies(null); WebStorage.getInstance().deleteAllData() }
                if (cache) {
                    (Tabs.list.firstNotNullOfOrNull { it.view } ?: android.webkit.WebView(context)).clearCache(true)
                    Db.io.execute { File(context.cacheDir, "images").listFiles()?.forEach { it.delete() } }
                }
                onClose()
            }, enabled = history || cookies || cache) { Text("Padam") }
        },
        dismissButton = { TextButton(onClose) { Text("Batal") } },
        text = {
            Column {
                @Composable
                fun row(text: String, on: Boolean, set: (Boolean) -> Unit) =
                    Row(Modifier.fillMaxWidth().clickable { set(!on) }, verticalAlignment = Alignment.CenterVertically) { Checkbox(on, set); Text(text) }
                row("Sejarah", history) { history = it }
                row("Kuki dan data laman (akan log keluar)", cookies) { cookies = it }
                row("Gambar dan fail cache", cache) { cache = it }
            }
        },
    )
}

@Composable
private fun Section(title: String, icon: ImageVector, content: @Composable ColumnScope.() -> Unit) = Column {
    Row(Modifier.padding(start = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Text(title, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.titleMediumEmphasized, color = MaterialTheme.colorScheme.primary)
    }
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(28.dp), MaterialTheme.colorScheme.surfaceContainer) { Column(Modifier.padding(vertical = 8.dp), content = content) }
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

@Composable
private fun <T> Choice(title: String, options: List<T>, value: T, label: (T) -> String, set: (T) -> Unit) = Column(Modifier.padding(vertical = 6.dp)) {
    Text(title, Modifier.padding(horizontal = 16.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o -> FilterChip(o == value, { set(o) }, { Text(label(o)) }) }
    }
}

@Composable
private fun Link(title: String, about: String, onClick: () -> Unit) = Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp, 10.dp)) {
    Text(title)
    Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Hint(text: String) = Text(text, Modifier.padding(16.dp, 0.dp, 16.dp, 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
