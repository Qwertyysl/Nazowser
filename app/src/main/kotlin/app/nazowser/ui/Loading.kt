package app.nazowser.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import app.nazowser.core.Loading
import app.nazowser.core.tr
import kotlin.math.PI
import kotlin.math.sin

val Loading.label get() = when (this) { Loading.FADE -> tr("Fade", "Pudar"); Loading.SHINE -> tr("Shine", "Kilau"); Loading.FRAME -> tr("Frame", "Bingkai"); Loading.AURORA -> "Aurora"; Loading.LINE -> tr("Line", "Garis") }

/** Draws how far a page is inside the pill that shows its address. */
@Composable
fun Modifier.loading(style: Loading, on: Boolean, progress: Float): Modifier {
    val done = remember { Animatable(0f) }
    val alpha = remember { Animatable(0f) }
    var time by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(on) {
        if (on) { done.snapTo(0f); alpha.animateTo(1f, tween(180)) }
        // Runs to the end, then melts away.
        else if (alpha.value > 0f) { done.animateTo(1f, tween(220)); alpha.animateTo(0f, tween(480)) }
    }
    LaunchedEffect(on, progress) { if (on) done.animateTo(progress.coerceIn(.1f, 1f), tween(500, easing = FastOutSlowInEasing)) }
    // Moves only while something loads, and not for ever: a page that never
    // ends must not keep the screen busy.
    if (on) LaunchedEffect(Unit) {
        time = 0f
        val start = withInfiniteAnimationFrameMillis { it }
        while (time < 30f) withInfiniteAnimationFrameMillis { time = (it - start) / 1000f }
    }
    val colors = MaterialTheme.colorScheme
    val main = colors.primary
    val warm = colors.boost
    return drawWithContent {
        if (alpha.value > 0f) loading(style, done.value, time, alpha.value, main, warm)
        drawContent()
    }
}

/** The styles as they look at work, to pick from. */
@Composable
fun LoadingChoices(value: Loading, time: Float? = null, set: (Loading) -> Unit) = Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).selectableGroup(), Arrangement.spacedBy(8.dp)) {
    var clock by remember { mutableFloatStateOf(1.3f) }
    LaunchedEffect(Unit) {
        val start = withInfiniteAnimationFrameMillis { it }
        while (true) withInfiniteAnimationFrameMillis { clock = (it - start) / 1000f }
    }
    val c = MaterialTheme.colorScheme
    val warm = c.boost
    Loading.entries.forEach { style ->
        val on = style == value
        Row(
            Modifier.fillMaxWidth().height(42.dp).clip(CircleShape).background(c.surfaceContainerHighest).selectable(on, role = Role.RadioButton) { set(style) }
                .drawBehind { val t = time ?: clock; val at = t % PREVIEW; loading(style, previewDone(at), t, previewAlpha(at), c.primary, warm) }.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Lock, null, Modifier.size(16.dp), tint = c.onSurfaceVariant)
            Text(style.label, Modifier.weight(1f).padding(start = 10.dp), style = MaterialTheme.typography.bodyLarge)
            if (on) Icon(Icons.Check, tr("Selected", "Dipilih"), tint = c.primary)
        }
    }
}

/** Seconds one pretended page takes in the previews. */
const val PREVIEW = 3.6f
private fun previewDone(t: Float) = FastOutSlowInEasing.transform((t / 2.6f).coerceIn(0f, 1f)).coerceAtLeast(.02f)
private fun previewAlpha(t: Float) = if (t < .2f) t / .2f else (1 - (t - 2.7f) / .5f).coerceIn(0f, 1f)

/** `done` 0 to 1, `time` in seconds. */
fun DrawScope.loading(style: Loading, done: Float, time: Float, alpha: Float, primary: Color, warm: Color) {
    // Theme colours are meant for solid areas; washed over grey they turn to mud.
    val main = primary.hue(0f)
    // A thin line on a dark or coloured bar has to be brighter than an area there.
    val thin = if (primary.luminance() > .3f) lerp(main, Color.White, .45f) else main
    val round = CornerRadius(size.height / 2)
    val pill = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, round)) }
    val soft = 56.dp.toPx()
    val front = done * (size.width + soft)
    /** Up to `front`, with an edge that dissolves. */
    fun fill(from: Float, to: Float) = drawRect(
        Brush.horizontalGradient(0f to main.copy(from * alpha), ((front - soft) / front).coerceIn(0f, 1f) to main.copy(to * alpha), 1f to main.copy(0f), startX = 0f, endX = front.coerceAtLeast(1f)),
        size = Size(front.coerceAtMost(size.width), size.height),
    )
    fun wave(speed: Float, shift: Float = 0f) = (sin((time * speed + shift) * 2 * PI).toFloat() + 1) / 2
    when (style) {
        Loading.FADE -> clipPath(pill) { fill(.08f, .4f + .14f * wave(.7f)) }
        Loading.SHINE -> clipPath(pill) {
            fill(.14f, .3f)
            // A light that runs up to the front and dies out before it.
            val width = 110.dp.toPx().coerceAtMost(front)
            val at = time * .8f % 1f
            val x = at * (front - width)
            val light = lerp(main, Color.White, .45f)
            drawRect(
                Brush.horizontalGradient(listOf(light.copy(0f), light.copy(.75f * sin(at * PI).toFloat() * alpha), light.copy(0f)), startX = x, endX = x + width),
                topLeft = Offset(x, 0f), size = Size(width, size.height),
            )
        }
        Loading.AURORA -> clipPath(pill) {
            fill(.12f, .2f)
            fun glow(color: Color, x: Float, radius: Float, strength: Float) {
                val at = Offset(x, size.height * (.2f + .6f * wave(.35f, x / size.width)))
                drawCircle(Brush.radialGradient(listOf(color.copy(strength * alpha), color.copy(0f)), at, radius), radius, at)
            }
            val r = size.height * 1.9f
            glow(main, front * (.15f + .5f * wave(.23f)), r, .5f)
            glow(warm, front * (.3f + .55f * wave(.31f, .4f)), r * .8f, .38f)
            glow(primary.hue(62f), front * (.05f + .8f * wave(.17f, .7f)), r, .45f)
        }
        Loading.FRAME -> {
            val line = 2.5.dp.toPx()
            val edge = Path().apply {
                // Starts at the top middle and goes round.
                val i = line / 2; val rr = size.height / 2 - i
                moveTo(size.width / 2, i); lineTo(size.width - i - rr, i)
                arcTo(androidx.compose.ui.geometry.Rect(size.width - i - 2 * rr, i, size.width - i, size.height - i), -90f, 180f, false)
                lineTo(i + rr, size.height - i)
                arcTo(androidx.compose.ui.geometry.Rect(i, i, i + 2 * rr, size.height - i), 90f, 180f, false)
                close()
            }
            val measure = PathMeasure().apply { setPath(edge, false) }
            val way = Path().also { measure.getSegment(0f, measure.length * done, it, true) }
            for (i in 1..3) drawPath(way, thin.copy(.09f * alpha), style = Stroke(line * (1 + 2.2f * i), cap = StrokeCap.Round))
            drawPath(way, thin.copy(alpha), style = Stroke(line, cap = StrokeCap.Round))
            val head = measure.getPosition(measure.length * done)
            val halo = line * (4.5f + wave(1.1f))
            clipPath(pill) { drawCircle(Brush.radialGradient(listOf(warm.copy(.8f * alpha), warm.copy(0f)), head, halo), halo, head) }
            drawCircle(warm.copy(alpha), line * .9f, head)
        }
        Loading.LINE -> clipPath(pill) {
            val h = 3.dp.toPx()
            val end = done * size.width
            drawRect(Brush.horizontalGradient(listOf(thin.copy(0f), thin.copy(alpha)), 0f, end.coerceAtLeast(1f)), Offset(0f, size.height - h), Size(end, h))
        }
    }
}

/** The colour at full strength, or its neighbour on the wheel. */
private fun Color.hue(turn: Float): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(toArgb(), hsv)
    // A grey theme stays grey.
    return Color.hsv((hsv[0] + turn) % 360, if (hsv[1] < .08f) hsv[1] else hsv[1].coerceAtLeast(.72f), hsv[2].coerceAtLeast(.95f))
}
