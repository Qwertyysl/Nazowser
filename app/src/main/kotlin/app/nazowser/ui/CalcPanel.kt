package app.nazowser.ui

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.shape.AbsoluteRoundedCornerShape
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.nazowser.core.Calc
import app.nazowser.core.Db
import app.nazowser.core.Formula
import app.nazowser.core.Settings
import app.nazowser.core.tr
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
    var at by mutableIntStateOf(0); private set
    /** Which result "copy" and "fill in" use. */
    var result by mutableIntStateOf(0)
    /** The next digit starts the number over instead of adding to it. */
    var fresh = true
    /** Where it is in the window. */
    internal var place = Rect.Zero
    /** A finger came down there. Beside the calculator, that puts it away; what is on it stays. */
    fun touched(x: Float, y: Float) { if (open && !place.contains(Offset(x, y))) open = false }

    fun pick(f: Formula?) {
        formula = f
        fields.clear()
        if (f != null) runCatching { Calc.inputs(f.text) }.getOrNull()?.forEach { if (it.usual.isNotEmpty()) fields[it.name] = it.usual }
        go(0)
    }
    /** Results the number being typed counts towards; the rest would only be in the way. */
    var seen by mutableStateOf<List<Int>>(emptyList()); private set
    fun go(to: Int) {
        at = to
        fresh = true
        seen = formula?.let { f -> runCatching { Calc.resultsOf(f.text, Calc.inputs(f.text)[to].name) }.getOrNull() }.orEmpty()
        result = seen.firstOrNull() ?: 0
    }
}

private val WIDTH = 252.dp
private val GRIP = DpSize(40.dp, 64.dp)

/** A small calculator that floats over the page, and the handle that opens it: at either side, where it is dragged to. */
@Composable
fun CalcOverlay(handle: Boolean) = BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).union(WindowInsets.keyboard))) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val wide = with(density) { WIDTH.toPx() }
    val tall = constraints.maxHeight.toFloat()
    /** How far out it is: 0 hidden, 1 open. */
    val out = remember { Animatable(if (CalcState.open) 1f else 0f) }
    /** Left of the right edge, so never above 0. */
    var x by remember { mutableFloatStateOf(Settings.mark("calcX").toFloat()) }
    val far = with(density) { -(constraints.maxWidth - wide - 16.dp.toPx()).coerceAtLeast(0f) }
    var y by remember { mutableFloatStateOf(Settings.mark("calcY").let { if (it == 0L) with(density) { 60.dp.toPx() } else it.toFloat() }) }
    /** How tall it is drawn, so that it can go to the foot of the screen and no further. */
    var high by remember { mutableIntStateOf(with(density) { 400.dp.roundToPx() }) }
    /** The handle between the left edge, 0, and the right one, 1. */
    var left by remember { mutableStateOf(Settings.mark("gripLeft") == 1L) }
    val side = remember { Animatable(if (left) 0f else 1f) }
    var grip by remember { mutableFloatStateOf(Settings.mark("gripY").let { if (it == 0L) tall * .45f else it.toFloat() }) }
    LaunchedEffect(CalcState.open) {
        if (CalcState.open) keyboard?.hide()
        out.animateTo(if (CalcState.open) 1f else 0f)
    }

    if (handle && !CalcState.open) {
        val c = MaterialTheme.colorScheme
        val room = constraints.maxWidth - with(density) { GRIP.width.toPx() }
        val free by remember { derivedStateOf { side.value > 0f && side.value < 1f } }
        val round by animateDpAsState(if (free) 16.dp else 0.dp, label = "grip")
        Box(
            Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset { IntOffset((side.value * room).roundToInt(), grip.coerceIn(0f, (tall - GRIP.height.toPx()).coerceAtLeast(0f)).roundToInt()) }
                // Otherwise Android takes a drag from the edge as "back".
                .systemGestureExclusion().size(GRIP)
                .pointerInput(room, tall) {
                    fun rest() {
                        left = side.value < .5f
                        Settings.mark("gripLeft", if (left) 1 else 0)
                        Settings.mark("gripY", grip.toLong())
                        // It opens on the side it was put.
                        x = if (left) far else 0f
                        Settings.mark("calcX", x.toLong())
                        scope.launch { side.animateTo(if (left) 0f else 1f) }
                    }
                    detectDragGestures(onDragEnd = ::rest, onDragCancel = ::rest) { change, by ->
                        change.consume()
                        grip = (grip + by.y).coerceIn(0f, (tall - GRIP.height.toPx()).coerceAtLeast(0f))
                        val to = (side.value + by.x / room).coerceIn(0f, 1f)
                        scope.launch { side.snapTo(to) }
                    }
                }
                .clickable(remember { MutableInteractionSource() }, null, onClickLabel = tr("Open calculator", "Buka kalkulator")) { CalcState.open = true }.semantics { contentDescription = tr("Calculator", "Kalkulator") },
            contentAlignment = if (free) Alignment.Center else if (left) AbsoluteAlignment.CenterLeft else AbsoluteAlignment.CenterRight,
        ) {
            val shape = if (left && !free) AbsoluteRoundedCornerShape(round, 16.dp, 16.dp, round) else if (!free) AbsoluteRoundedCornerShape(16.dp, round, round, 16.dp) else AbsoluteRoundedCornerShape(16.dp)
            Box(Modifier.size(if (free) 40.dp else 26.dp, if (free) 40.dp else 52.dp).background(c.primary.copy(alpha = .88f), shape), contentAlignment = Alignment.Center) {
                Icon(Icons.Calculator, null, Modifier.size(18.dp), tint = c.onPrimary)
            }
        }
    }

    if (out.value > 0f || CalcState.open) Surface(
        Modifier.align(Alignment.TopEnd).offset {
            val room = 8.dp.toPx()
            val at = x.coerceIn(far, 0f)
            val end = at - room
            // Out of the side where the handle is.
            val start = if (left) -constraints.maxWidth.toFloat() else wide
            IntOffset((end + (1 - out.value) * (start - end)).roundToInt(), y.coerceIn(0f, (tall - high).coerceAtLeast(0f)).roundToInt())
        }.width(WIDTH).onSizeChanged { high = it.height }.onGloballyPositioned { CalcState.place = it.boundsInWindow() },
        shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 10.dp, tonalElevation = 2.dp,
    ) {
        Panel(Modifier.pointerInput(wide, tall, far) {
            detectDragGestures(onDragEnd = { Settings.mark("calcX", x.toLong()); Settings.mark("calcY", y.toLong()) }) { change, by ->
                change.consume()
                x = (x + by.x).coerceIn(far, 0f)
                y = (y + by.y).coerceIn(0f, (tall - high).coerceAtLeast(0f))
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
    val names = remember(f) { f?.let { runCatching { Calc.inputs(it.text) }.getOrNull() }.orEmpty().map { it.name } }

    // Whatever the keys go into: the sum, or one number of the formula.
    val key = names.getOrNull(CalcState.at)
    fun text() = if (f == null) CalcState.sum else CalcState.fields[key].orEmpty()
    fun type(s: String) { if (f == null) CalcState.sum = s else if (key != null) CalcState.fields[key] = s }

    val results = if (f == null) emptyList() else Calc.run(f.text, names.mapNotNull { n ->
        CalcState.fields[n]?.takeIf { it.isNotBlank() }?.let { t -> runCatching { Calc.eval(t) }.getOrNull() }?.let { n to it }
    }.toMap())
    val answer = if (f == null) runCatching { Calc.eval(CalcState.sum) }.getOrNull() else results.getOrNull(CalcState.result)?.second?.getOrNull()
    val left = results.filter { (n, r) -> Calc.leftover(n) && r.getOrNull().let { it != null && it.signum() != 0 } }
    /** A part of a pack can't be keyed in: better no number than a wrong one. */
    val rest = results.getOrNull(CalcState.result)?.first?.let { n -> left.find { it.first == n || Calc.leftoverOf(it.first, n) } }?.second?.getOrNull()
    val wrong = if (rest != null && answer != null && answer.stripTrailingZeros().scale() > 0) tr("not even, ${Calc.show(rest)} left over", "tak genap, baki ${Calc.show(rest)}") else null
    Column(Modifier.padding(8.dp)) {
        // The formulas scroll sideways themselves, so a finger needs a place of its own to move all of it by.
        Box(bar.fillMaxWidth().height(40.dp).semantics { contentDescription = tr("Move calculator", "Alih kalkulator") }) {
            Box(Modifier.align(Alignment.Center).size(48.dp, 5.dp).background(c.onSurfaceVariant.copy(alpha = .5f), CircleShape))
            Box(Modifier.align(Alignment.CenterEnd).size(36.dp).clip(CircleShape).clickable { CalcState.open = false }.semantics { contentDescription = tr("Close calculator", "Tutup kalkulator") }, Alignment.Center) { Icon(Icons.Close, null, Modifier.size(18.dp)) }
        }
        Row(Modifier.fillMaxWidth().height(32.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Pill(tr("Calculate", "Kira"), f == null) { CalcState.pick(null) }
            formulas.forEach { Pill(it.name, f?.id == it.id) { if (f?.id == it.id) editing = it else CalcState.pick(it) } }
            Pill("+ Formula", false) { editing = Formula(0, "", "") }
        }
        if (f == null) {
            Column(Modifier.fillMaxWidth().padding(8.dp, 6.dp), horizontalAlignment = Alignment.End) {
                Typed(CalcState.sum.ifEmpty { "0" }, Modifier, MaterialTheme.typography.titleMedium, c.onSurfaceVariant)
                Text(answer?.let(Calc::show) ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            }
        } else {
            Column(Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
                names.forEachIndexed { i, n ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (i == CalcState.at) c.secondaryContainer else Color.Transparent).clickable { CalcState.go(i) }.padding(8.dp, 5.dp),
                    ) {
                        Text(n, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        Typed(CalcState.fields[n].orEmpty().ifEmpty { "–" }, Modifier.padding(start = 8.dp).widthIn(max = 130.dp), MaterialTheme.typography.titleSmall, c.onSurface)
                    }
                }
                results.forEachIndexed { i, (n, r) ->
                    // Said beside the result it belongs to: a line that comes and
                    // goes would move the keys away from under the finger.
                    if (results.any { Calc.leftoverOf(n, it.first) } || CalcState.seen.isNotEmpty() && i !in CalcState.seen) return@forEachIndexed
                    val over = left.find { it.first == n || Calc.leftoverOf(it.first, n) }?.second?.getOrNull()
                    val color = if (over != null || r.isFailure) c.error else c.primary
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { CalcState.result = i }.padding(8.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (over == null || Calc.leftover(n)) n else tr("${Calc.show(over)} left over · $n", "baki ${Calc.show(over)} · $n"), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = color)
                        val main = i == CalcState.result && r.isSuccess
                        Text(r.fold({ it?.let(Calc::show) ?: "–" }, { it.message.orEmpty() }), style = if (main) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = color)
                    }
                }
            }
        }
        val context = LocalContext.current
        for (row in listOf(listOf("C", "(", ")", "⌫"), listOf("7", "8", "9", "÷"), listOf("4", "5", "6", "×"), listOf("1", "2", "3", "−"), listOf("0", ".", "%", "+"))) {
            Row(Modifier.padding(vertical = 2.dp), Arrangement.spacedBy(4.dp)) {
                row.forEach { k ->
                    Key(k, Modifier.weight(1f)) {
                        when (k) { "C" -> type(""); "⌫" -> type(text().dropLast(1)); else -> type(if (f != null && CalcState.fresh && (k[0].isDigit() || k == ".")) k else text() + k) }
                        CalcState.fresh = false
                    }
                }
            }
        }
        Row(Modifier.padding(top = 2.dp), Arrangement.spacedBy(4.dp)) {
            Key(tr("Copy", "Salin"), Modifier.weight(1f), answer != null) {
                if (wrong != null) Prompts.message.value = tr("Not copied: $wrong", "Tak disalin: $wrong")
                else answer?.let { context.copy(Calc.plain(it)); Prompts.message.value = tr("Copied: ${Calc.show(it)}", "Disalin: ${Calc.show(it)}") }
            }
            Key(tr("Fill in", "Isi"), Modifier.weight(1f), answer != null && !Tabs.current.home) {
                // Into the field chosen on the page.
                if (wrong != null) Prompts.message.value = tr("Not filled in: $wrong", "Tak diisi: $wrong")
                else answer?.let { a -> Tabs.current.view?.insert(Calc.plain(a)) { ok -> if (!ok) Prompts.message.value = tr("First tap the field on the page to fill in", "Tekan ruang yang nak diisi di laman dahulu") } }
            }
            Key(if (f == null) "=" else "↓", Modifier.weight(1f), if (f == null) answer != null else names.size > 1, true) {
                if (f == null) answer?.let { CalcState.sum = Calc.plain(it).replace('-', '−') } else CalcState.go((CalcState.at + 1) % names.size)
            }
        }
    }
    editing?.let { FormulaDialog(it) { saved -> editing = null; if (saved != null && saved.id == CalcState.formula?.id) CalcState.pick(saved.takeIf { it.text.isNotEmpty() }) } }
}

/** One line that holds on to its end, where the next digit comes; what is before it can be pulled back into view. */
@Composable
private fun Typed(text: String, modifier: Modifier, style: TextStyle, color: Color) {
    // Reversed, 0 is the end.
    val back = rememberScrollState()
    LaunchedEffect(text) { back.scrollTo(0) }
    Text(text, modifier.horizontalScroll(back, reverseScrolling = true), color, maxLines = 1, softWrap = false, style = style)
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
            .semantics { contentDescription = when (text) { "⌫" -> tr("Delete one", "Padam satu"); "C" -> tr("Clear", "Kosongkan"); "↓" -> tr("Next field", "Ruang seterusnya"); else -> text } },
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
        title = { Text(if (f.id == 0L) tr("New formula", "Formula baru") else tr("Edit formula", "Ubah formula")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(tr("Name", "Nama")) }, singleLine = true)
                OutlinedTextField(
                    text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Formula") }, minLines = 3, isError = text.isNotBlank() && inputs.isFailure,
                    placeholder = { Text("harga jual = kos / (1 - margin%)\nuntung = harga jual - kos") },
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false),
                )
                Text(
                    if (text.isBlank()) tr("One sum per line. The words you write become fields to fill in. You can use + - * / ^ % ( ), round(x, 2), sen5(x), ceil, floor, baki(x, y) for what is left over, min, max and if(a > b, x, y). Usual value: pcs per bundle[50]. An answer named \"baki box\" becomes a red warning on the answer \"box\" when it is not 0.", "Satu kiraan sebaris. Perkataan yang kau tulis jadi ruang untuk diisi. Boleh guna + - * / ^ % ( ), bundar(x, 2), sen5(x), atas, bawah, baki(x, y), min, max dan jika(a > b, x, y). Nilai biasa: pcs sebundle[50]. Jawapan bernama \"baki kotak\" jadi amaran merah pada jawapan \"kotak\" bila bukan 0.")
                    else inputs.fold({ if (it.isEmpty()) tr("No fields to fill in", "Tiada ruang untuk diisi") else tr("Fields: ", "Ruang diisi: ") + it.joinToString(", ") { i -> i.name + if (i.usual.isEmpty()) "" else " (${i.usual})" } }, { it.message.orEmpty() }),
                    style = MaterialTheme.typography.bodySmall, color = if (text.isNotBlank() && inputs.isFailure) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button({ val saved = f.copy(name = name.trim(), text = text.trim()); Db.saveFormula(saved); onClose(saved) }, enabled = name.isNotBlank() && inputs.isSuccess) { Text(tr("Save", "Simpan")) }
        },
        dismissButton = {
            if (f.id != 0L) TextButton({ Db.removeFormula(f.id); onClose(f.copy(text = "")) }) { Text(tr("Remove", "Buang")) }
            TextButton({ onClose(null) }) { Text(tr("Cancel", "Batal")) }
        },
    )
}
