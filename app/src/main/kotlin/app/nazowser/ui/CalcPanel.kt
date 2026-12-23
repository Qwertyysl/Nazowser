package app.nazowser.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.nazowser.core.Calc
import app.nazowser.core.Db
import app.nazowser.core.Formula
import app.nazowser.core.Settings
import app.nazowser.web.Prompts
import app.nazowser.web.Tabs
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** What is on the calculator; stays while the browser runs. */
object CalcState {
    var open by mutableStateOf(false)
    var sum by mutableStateOf("")
    var formula by mutableStateOf<Formula?>(null)
    /** What was typed for each name of the formula. */
    val fields = mutableStateMapOf<String, String>()
    var at by mutableIntStateOf(0)

    fun pick(f: Formula?) { formula = f; fields.clear(); at = 0 }
}

private val WIDTH = 252.dp

/** A small calculator that slides in from the right edge and floats over the page. */
@Composable
fun CalcOverlay(handle: Boolean) = BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val wide = with(density) { WIDTH.toPx() }
    val tall = constraints.maxHeight.toFloat()
    /** How far out it is: 0 hidden, 1 open. */
    val out = remember { Animatable(if (CalcState.open) 1f else 0f) }
    var x by remember { mutableFloatStateOf(0f) }
    var y by remember { mutableFloatStateOf(Settings.mark("calcY").toFloat()) }
    var grip by remember { mutableFloatStateOf(Settings.mark("gripY").let { if (it == 0L) tall * .45f else it.toFloat() }) }
    LaunchedEffect(CalcState.open) {
        if (CalcState.open) keyboard?.hide()
        out.animateTo(if (CalcState.open) 1f else 0f)
        if (!CalcState.open) x = 0f
    }

    if (handle && !CalcState.open) Box(
        Modifier.align(Alignment.TopEnd).offset { IntOffset(0, grip.coerceIn(0f, (tall - 72.dp.toPx()).coerceAtLeast(0f)).roundToInt()) }
            // Otherwise Android takes a swipe from the edge as "back".
            .systemGestureExclusion().width(22.dp).height(72.dp)
            .pointerInput(wide) {
                var along = 0f
                detectDragGestures(
                    onDragEnd = { along = 0f; Settings.mark("gripY", grip.toLong()); if (out.value > .25f) CalcState.open = true else scope.launch { out.animateTo(0f) } },
                    onDragCancel = { along = 0f; scope.launch { out.animateTo(0f) } },
                ) { change, by ->
                    change.consume()
                    along -= by.x
                    if (along > 24f || out.value > 0f) scope.launch { out.snapTo((along / wide).coerceIn(0f, 1f)) } else grip = (grip + by.y).coerceIn(0f, tall)
                }
            }
            .clickable(onClickLabel = "Buka kalkulator") { CalcState.open = true }.semantics { contentDescription = "Kalkulator" },
        contentAlignment = Alignment.CenterEnd,
    ) {
        Box(Modifier.width(18.dp).height(56.dp).background(MaterialTheme.colorScheme.primary.copy(alpha = .85f), RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp)), contentAlignment = Alignment.Center) {
            Icon(Icons.Calculator, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onPrimary)
        }
    }

    if (out.value > 0f || CalcState.open) Surface(
        Modifier.align(Alignment.TopEnd).offset {
            val room = 8.dp.toPx()
            IntOffset((x - room + (1 - out.value) * (wide + room)).roundToInt(), y.coerceIn(0f, (tall - 340.dp.toPx()).coerceAtLeast(0f)).roundToInt())
        }.width(WIDTH),
        shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 10.dp, tonalElevation = 2.dp,
    ) {
        Panel(Modifier.pointerInput(wide, tall) {
            detectDragGestures(onDragEnd = { Settings.mark("calcY", y.toLong()); if (x > wide / 3) CalcState.open = false else if (x > 0) x = 0f }) { change, by ->
                change.consume()
                x = (x + by.x).coerceIn(-(constraints.maxWidth - wide - 16.dp.toPx()).coerceAtLeast(0f), wide)
                y = (y + by.y).coerceIn(0f, (tall - 340.dp.toPx()).coerceAtLeast(0f))
            }
        })
    }
}

@Composable
private fun Panel(bar: Modifier) {
    val formulas by Db.formulas.collectAsState()
    var editing by remember { mutableStateOf<Formula?>(null) }
    val f = CalcState.formula
    val c = MaterialTheme.colorScheme
    val names = remember(f) { f?.let { runCatching { Calc.inputs(it.text) }.getOrNull() }.orEmpty() }

    // Whatever the keys go into: the sum, or one number of the formula.
    val key = names.getOrNull(CalcState.at)
    fun text() = if (f == null) CalcState.sum else CalcState.fields[key].orEmpty()
    fun type(s: String) { if (f == null) CalcState.sum = s else if (key != null) CalcState.fields[key] = s }

    val results = if (f == null) emptyList() else Calc.run(f.text, names.mapNotNull { n ->
        CalcState.fields[n]?.takeIf { it.isNotBlank() }?.let { t -> runCatching { Calc.eval(t) }.getOrNull() }?.let { n to it }
    }.toMap())
    val answer = if (f == null) runCatching { Calc.eval(CalcState.sum) }.getOrNull() else results.lastOrNull()?.second?.getOrNull()
    Column(Modifier.padding(8.dp)) {
        Row(bar.fillMaxWidth().height(32.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Pill("Kira", f == null) { CalcState.pick(null) }
                formulas.forEach { Pill(it.name, f?.id == it.id) { if (f?.id == it.id) editing = it else CalcState.pick(it) } }
                Pill("+ Formula", false) { editing = Formula(0, "", "") }
            }
            Box(Modifier.padding(start = 4.dp).size(32.dp).clip(CircleShape).clickable { CalcState.open = false }.semantics { contentDescription = "Tutup kalkulator" }, Alignment.Center) { Icon(Icons.Close, null, Modifier.size(18.dp)) }
        }
        if (f == null) {
            Column(Modifier.fillMaxWidth().padding(8.dp, 6.dp), horizontalAlignment = Alignment.End) {
                Text(CalcState.sum.ifEmpty { "0" }, Modifier.horizontalScroll(rememberScrollState(Int.MAX_VALUE)), maxLines = 1, style = MaterialTheme.typography.titleMedium, color = c.onSurfaceVariant)
                Text(answer?.let(Calc::show) ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            }
        } else {
            Column(Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
                names.forEachIndexed { i, n ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (i == CalcState.at) c.secondaryContainer else Color.Transparent).clickable { CalcState.at = i }.padding(8.dp, 5.dp),
                    ) {
                        Text(n, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        Text(CalcState.fields[n].orEmpty().ifEmpty { "–" }, maxLines = 1, style = MaterialTheme.typography.titleSmall)
                    }
                }
                results.forEach { (n, r) ->
                    Row(Modifier.fillMaxWidth().padding(8.dp, 5.dp)) {
                        Text(n, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = c.primary)
                        Text(r.fold({ it?.let(Calc::show) ?: "–" }, { it.message.orEmpty() }), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = c.primary)
                    }
                }
            }
        }
        val context = LocalContext.current
        for (row in listOf(listOf("C", "(", ")", "⌫"), listOf("7", "8", "9", "÷"), listOf("4", "5", "6", "×"), listOf("1", "2", "3", "−"), listOf("0", ".", "%", "+"))) {
            Row(Modifier.padding(vertical = 2.dp), Arrangement.spacedBy(4.dp)) {
                row.forEach { k ->
                    Key(k, Modifier.weight(1f)) {
                        when (k) { "C" -> type(""); "⌫" -> type(text().dropLast(1)); else -> type(text() + k) }
                    }
                }
            }
        }
        Row(Modifier.padding(top = 2.dp), Arrangement.spacedBy(4.dp)) {
            Key("Salin", Modifier.weight(1f), answer != null) { answer?.let { context.copy(Calc.plain(it)); Prompts.message.value = "Disalin: ${Calc.show(it)}" } }
            Key("Isi", Modifier.weight(1f), answer != null && !Tabs.current.home) {
                // Into the field chosen on the page.
                answer?.let { a -> Tabs.current.view?.insert(Calc.plain(a)) { ok -> if (!ok) Prompts.message.value = "Tekan ruang yang nak diisi di laman dahulu" } }
            }
            Key(if (f == null) "=" else "↵", Modifier.weight(1f), if (f == null) answer != null else names.size > 1, true) {
                if (f == null) answer?.let { CalcState.sum = Calc.plain(it).replace('-', '−') } else CalcState.at = (CalcState.at + 1) % names.size
            }
        }
    }
    editing?.let { FormulaDialog(it) { saved -> editing = null; if (saved != null && saved.id == CalcState.formula?.id) CalcState.pick(saved.takeIf { it.text.isNotEmpty() }) } }
}

@Composable
private fun Pill(text: String, on: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Text(
        text, Modifier.clip(CircleShape).background(if (on) c.primary else c.surfaceContainerHighest).clickable(onClick = onClick).padding(12.dp, 5.dp),
        maxLines = 1, style = MaterialTheme.typography.labelLarge, color = if (on) c.onPrimary else c.onSurface,
    )
}

@Composable
private fun Key(text: String, modifier: Modifier, enabled: Boolean = true, strong: Boolean = false, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val digit = text[0].isDigit() || text == "."
    Box(
        modifier.height(38.dp).clip(RoundedCornerShape(12.dp))
            .background(if (strong) c.primary else if (digit) c.surfaceContainerHighest else c.secondaryContainer)
            .clickable(enabled) { haptics.performHapticFeedback(HapticFeedbackType.KeyboardTap); onClick() }
            .semantics { contentDescription = when (text) { "⌫" -> "Padam satu"; "C" -> "Kosongkan"; "↵" -> "Ruang seterusnya"; else -> text } },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, style = if (text.length > 1) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleMedium,
            color = (if (strong) c.onPrimary else if (digit) c.onSurface else c.onSecondaryContainer).copy(alpha = if (enabled) 1f else .4f),
        )
    }
}

/** Calls back with the formula as saved, with no text when removed, or `null`. */
@Composable
private fun FormulaDialog(f: Formula, onClose: (Formula?) -> Unit) {
    var name by remember { mutableStateOf(f.name) }
    var text by remember { mutableStateOf(f.text) }
    val inputs = remember(text) { runCatching { Calc.inputs(text) } }
    AlertDialog(
        { onClose(null) },
        title = { Text(if (f.id == 0L) "Formula baru" else "Ubah formula") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Nama") }, singleLine = true)
                OutlinedTextField(
                    text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Formula") }, minLines = 3, isError = text.isNotBlank() && inputs.isFailure,
                    placeholder = { Text("harga jual = kos / (1 - margin%)\nuntung = harga jual - kos") },
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false),
                )
                Text(
                    if (text.isBlank()) "Satu kiraan sebaris. Perkataan yang kau tulis jadi ruang untuk diisi. Boleh guna + - * / ^ % ( ), bundar(x, 2), sen5(x), atas, bawah, min, max dan jika(a > b, x, y)."
                    else inputs.fold({ if (it.isEmpty()) "Tiada ruang untuk diisi" else "Ruang diisi: " + it.joinToString(", ") }, { it.message.orEmpty() }),
                    style = MaterialTheme.typography.bodySmall, color = if (text.isNotBlank() && inputs.isFailure) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button({ val saved = f.copy(name = name.trim(), text = text.trim()); Db.saveFormula(saved); onClose(saved) }, enabled = name.isNotBlank() && inputs.isSuccess) { Text("Simpan") }
        },
        dismissButton = {
            if (f.id != 0L) TextButton({ Db.removeFormula(f.id); onClose(f.copy(text = "")) }) { Text("Buang") }
            TextButton({ onClose(null) }) { Text("Batal") }
        },
    )
}
