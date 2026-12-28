package app.nazowser.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.nazowser.core.Settings
import app.nazowser.core.tr
import app.nazowser.download.Downloads
import app.nazowser.download.Offer
import app.nazowser.web.Tabs
import app.nazowser.web.hostOf

/** Asked before a download starts. Not a window of its own: the card itself goes into the menu, see [DownloadNotice]. */
@Composable
fun OfferCard(o: Offer, onClose: () -> Unit) = key(o) {
    var name by remember { mutableStateOf(TextFieldValue(o.name)) }
    var renaming by remember { mutableStateOf(false) }
    var boost by remember { mutableStateOf(true) }
    var at by remember { mutableStateOf<Rect?>(null) }
    val most = remember { Settings.now.connections }
    val c = MaterialTheme.colorScheme
    val grown = remember { Animatable(0f) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { grown.animateTo(1f, tween(200)) }
    // Keys, a scanner's too, are not for the page while this is open.
    LaunchedEffect(Unit) { focus.requestFocus() }
    DisposableEffect(Unit) { onDispose { Tabs.current.view?.requestFocus() } }
    BackHandler(onBack = onClose)
    val go = {
        if (name.text.isNotBlank()) {
            thrown = at
            Downloads.start(o, name.text, if (boost) most else 1)
            onClose()
        }
    }
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = grown.value }.background(c.scrim.copy(alpha = SCRIM)).pointerInput(Unit) { detectTapGestures { onClose() } }
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).union(WindowInsets.keyboard)).padding(20.dp, 8.dp),
        Alignment.Center,
    ) {
        val title = tr("Download file?", "Muat turun fail?")
        Surface(
            Modifier.widthIn(max = 440.dp).fillMaxWidth().onGloballyPositioned { at = it.boundsInRoot() }.graphicsLayer { scaleX = .92f + .08f * grown.value; scaleY = scaleX }
                .semantics { paneTitle = title }.focusRequester(focus).focusable().pointerInput(Unit) { detectTapGestures {} },
            RoundedCornerShape(CORNER), c.surfaceContainerHigh, shadowElevation = 12.dp,
        ) {
            Column(Modifier.padding(20.dp)) {
                if (renaming) NameField(name, { name = it }) { renaming = false; focus.requestFocus() }
                else Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(48.dp).background(c.primary, RoundedCornerShape(14.dp)), Alignment.Center) {
                        val kind = name.text.substringAfterLast('.', "").uppercase()
                        if (kind.length in 1..4) Text(kind, color = c.onPrimary, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        else Icon(Icons.File, null, tint = c.onPrimary)
                    }
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(name.text, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        Text(
                            listOf(if (o.size > 0) size(o.size) else tr("Size unknown", "Saiz tidak diketahui"), hostOf(o.url)).filter { it.isNotEmpty() }.joinToString(" · "),
                            Modifier.padding(top = 2.dp), color = c.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    Action(Icons.Edit, tr("Rename", "Tukar nama")) { name = name.copy(selection = TextRange(0, name.text.substringBeforeLast('.').length)); renaming = true }
                }
                // With one connection in the settings there is nothing to switch.
                if (most > 1) Row(
                    Modifier.padding(top = 18.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surfaceContainerLow).toggleable(boost, role = Role.Switch) { boost = it }.heightIn(min = 56.dp).padding(16.dp, 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Booster", Modifier.weight(1f), color = if (boost) c.boost else c.onSurfaceVariant, style = MaterialTheme.typography.titleSmall)
                    Switch(boost, null, colors = SwitchDefaults.colors(checkedTrackColor = c.boost, checkedThumbColor = c.surfaceContainerLow))
                }
                Row(Modifier.fillMaxWidth().padding(top = 18.dp), Arrangement.spacedBy(8.dp, Alignment.End)) {
                    TextButton(onClose) { Text(tr("Cancel", "Batal")) }
                    Button(go, enabled = name.text.isNotBlank()) { Text(tr("Download", "Muat turun")) }
                }
            }
        }
    }
}

@Composable
private fun NameField(name: TextFieldValue, onChange: (TextFieldValue) -> Unit, onDone: () -> Unit) {
    val focus = remember { FocusRequester() }
    Typing()
    LaunchedEffect(Unit) { focus.requestFocus() }
    OutlinedTextField(
        // Over more than one line, so that the end of a long name can be tapped too.
        name, { new -> if (new.text.length == name.text.length - name.selection.length + 1 && new.text.getOrNull(new.selection.start - 1) == '\n') { if (name.text.isNotBlank()) onDone() } else onChange(oneLine(new)) },
        Modifier.fillMaxWidth().focusRequester(focus), label = { Text(tr("File name", "Nama fail")) }, maxLines = 4, shape = RoundedCornerShape(14.dp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { if (name.text.isNotBlank()) onDone() }),
    )
}
