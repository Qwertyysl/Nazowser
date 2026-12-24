package app.nazowser.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.nazowser.core.Prefs
import app.nazowser.core.tr
import app.nazowser.web.Prompts
import app.nazowser.web.Tab
import app.nazowser.web.Tabs
import app.nazowser.web.hostOf
import kotlinx.coroutines.delay

/** A window a page opened, over that page. In the same Android window, so scanners, the keyboard and the calculator work in it. */
@Composable
fun WindowLayer(tab: Tab, p: Prefs, tint: Color?, page: @Composable ColumnScope.() -> Unit) = key(tab) {
    val c = MaterialTheme.colorScheme
    val grown = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        // One that is there only for a file closes again at once; do not flash it.
        if (tab.url.isEmpty() && tab.title.isEmpty()) delay(350)
        grown.animateTo(1f, tween(220))
    }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = grown.value }.background(c.scrim.copy(alpha = .5f)).pointerInput(Unit) { detectTapGestures {} }.windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.keyboard)).padding(10.dp, 34.dp, 10.dp, 22.dp)) {
        Surface(
            Modifier.fillMaxSize().graphicsLayer { scaleX = .92f + .08f * grown.value; scaleY = scaleX }, RoundedCornerShape(24.dp), c.surface, shadowElevation = 12.dp,
        ) {
            Column {
                Painted(tint) { val c = MaterialTheme.colorScheme; Row(Modifier.fillMaxWidth().height(48.dp).background(c.surface).loading(p.loading, tab.loading, tab.progress), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(start = 18.dp)) {
                        // The address is always there: a window must not pass for another site's.
                        val host = hostOf(tab.url).ifEmpty { hostOf(tab.opener?.url.orEmpty()) }
                        Text(tab.title.takeUnless { it.isBlank() || it.startsWith("about:") } ?: tr("Window", "Tetingkap"), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (tab.url.startsWith("http:")) Icon(Icons.Warning, tr("Connection is not secure", "Sambungan tidak selamat"), Modifier.size(13.dp).padding(end = 2.dp), tint = c.error)
                            Text(host, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
                        }
                    }
                    Action(Icons.Expand, tr("Make it a tab", "Jadikan tab")) { tab.floating = false; Tabs.sync() }
                    Action(Icons.Close, tr("Close window", "Tutup tetingkap")) { Tabs.close(tab, undo = false) }
                } }
                page()
            }
        }
    }
}

/** A page's own `alert`, `confirm` and `prompt`. */
@Composable
fun PageDialog(d: Prompts.Dialog) = key(d) {
    var text by remember { mutableStateOf(d.start) }
    val yes = { Prompts.answer(d, text) }
    val no = { Prompts.answer(d, null) }
    AlertDialog(
        { if (d.kind == Prompts.Kind.ALERT) yes() else no() },
        icon = { Icon(if (d.kind == Prompts.Kind.LEAVE) Icons.Warning else Icons.Info, null) },
        title = { Text(if (d.kind == Prompts.Kind.LEAVE) tr("Leave this page?", "Tinggalkan laman ini?") else d.host, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium) },
        text = {
            Column {
                Text(
                    if (d.kind == Prompts.Kind.LEAVE) tr("What you filled in may not be saved yet.", "Apa yang kau dah isi mungkin belum disimpan.") else d.text,
                    Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface,
                )
                if (d.kind == Prompts.Kind.PROMPT) OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().padding(top = 12.dp), singleLine = true)
            }
        },
        confirmButton = { Button(yes) { Text(if (d.kind == Prompts.Kind.LEAVE) tr("Leave", "Keluar") else "OK") } },
        dismissButton = if (d.kind == Prompts.Kind.ALERT) null else ({ TextButton(no) { Text(if (d.kind == Prompts.Kind.LEAVE) tr("Stay", "Kekal") else tr("Cancel", "Batal")) } }),
    )
}
