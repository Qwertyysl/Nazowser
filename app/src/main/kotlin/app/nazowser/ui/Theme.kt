@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.nazowser.ui

import android.app.Activity
import android.content.Context
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import app.nazowser.core.Bars
import app.nazowser.core.Prefs
import app.nazowser.core.Theme
import app.nazowser.core.tr

/** Accent colours to pick from; the first is the logo's blue. */
val accents get() = listOf(
    "Nazo" to Color(0xFF0B57D0), tr("Orange", "Oren") to Color(0xFFB3541E), tr("Red", "Merah") to Color(0xFFB3261E), tr("Pink", "Merah jambu") to Color(0xFFA8325F),
    tr("Purple", "Ungu") to Color(0xFF6750A4), "Teal" to Color(0xFF006A6A), tr("Green", "Hijau") to Color(0xFF2E6B27), tr("Grey", "Kelabu") to Color(0xFF4A6267),
)

/** The colour all others are mixed from: the wallpaper's, or the chosen accent. */
fun seed(p: Prefs, context: Context): Color =
    if (p.dynamicColor && Build.VERSION.SDK_INT >= 31) dynamicLightColorScheme(context).primary else accents.getOrElse(p.accent) { accents[0] }.second

/** A tonal scheme mixed from one colour, down to the paper and the cards. */
private fun scheme(accent: Color, dark: Boolean): ColorScheme {
    val black = Color.Black
    val white = Color.White
    fun tint(base: Color, amount: Float) = lerp(base, accent, amount)
    val warm = lerp(accent, Color(0xFFF57C00), .6f)
    return if (dark) darkColorScheme(
        primary = lerp(accent, white, .62f), onPrimary = lerp(accent, black, .6f), primaryContainer = lerp(accent, black, .35f), onPrimaryContainer = lerp(accent, white, .85f),
        secondary = lerp(accent, Color(0xFFC4C7CF), .75f), onSecondary = lerp(accent, black, .75f),
        secondaryContainer = tint(Color(0xFF34373F), .42f), onSecondaryContainer = lerp(accent, white, .85f),
        tertiary = lerp(warm, white, .6f), onTertiary = lerp(warm, black, .65f), tertiaryContainer = lerp(warm, black, .5f), onTertiaryContainer = lerp(warm, white, .85f),
        background = tint(Color(0xFF111317), .11f), surface = tint(Color(0xFF111317), .11f), onBackground = Color(0xFFE3E3E8), onSurface = Color(0xFFE3E3E8),
        surfaceVariant = tint(Color(0xFF42454D), .2f), onSurfaceVariant = Color(0xFFC4C6CF), outline = Color(0xFF8E9099), outlineVariant = tint(Color(0xFF44474E), .2f),
        surfaceContainerLowest = tint(Color(0xFF0C0E12), .08f), surfaceContainerLow = tint(Color(0xFF191C20), .15f), surfaceContainer = tint(Color(0xFF1D2024), .2f),
        surfaceContainerHigh = tint(Color(0xFF25282D), .2f), surfaceContainerHighest = tint(Color(0xFF30333A), .2f), surfaceTint = lerp(accent, white, .62f),
        inverseSurface = lerp(accent, white, .85f), inverseOnSurface = lerp(accent, black, .7f), inversePrimary = lerp(accent, black, .15f),
    ) else lightColorScheme(
        primary = accent, onPrimary = white, primaryContainer = lerp(accent, white, .74f), onPrimaryContainer = lerp(accent, black, .6f),
        secondary = lerp(accent, Color(0xFF565E71), .7f), onSecondary = white, secondaryContainer = lerp(accent, white, .76f), onSecondaryContainer = lerp(accent, black, .65f),
        tertiary = lerp(warm, black, .3f), onTertiary = white, tertiaryContainer = lerp(warm, white, .8f), onTertiaryContainer = lerp(warm, black, .7f),
        background = tint(white, .045f), surface = tint(white, .045f), onBackground = Color(0xFF1A1B20), onSurface = Color(0xFF1A1B20),
        surfaceVariant = tint(white, .16f), onSurfaceVariant = Color(0xFF44474F), outline = Color(0xFF6B6E77), outlineVariant = tint(Color(0xFFC4C6D0), .15f),
        surfaceContainerLowest = white, surfaceContainerLow = tint(white, .075f), surfaceContainer = tint(white, .105f),
        surfaceContainerHigh = tint(white, .125f), surfaceContainerHighest = tint(white, .16f), surfaceTint = accent,
        inverseSurface = lerp(accent, black, .66f), inverseOnSurface = lerp(accent, white, .92f), inversePrimary = lerp(accent, white, .7f),
    )
}

internal fun contrast(a: Color, b: Color): Float { val x = a.luminance() + .05f; val y = b.luminance() + .05f; return if (x > y) x / y else y / x }

/** This colour, or as much nearer to `text` as it takes to be seen on `ground`. */
private fun Color.seenOn(ground: Color, text: Color, least: Float): Color {
    var c = this
    repeat(8) { if (contrast(c, ground) >= least) return c; c = lerp(c, text, .2f) }
    return text
}

/** As paint on paper; [lerp] would turn dark mixtures almost black. */
private fun mix(a: Color, b: Color, t: Float) = Color(a.red + (b.red - a.red) * t, a.green + (b.green - a.green) * t, a.blue + (b.blue - a.blue) * t)

/** What is said on a bar, and the field that lies in it. */
private fun ColorScheme.bar(bar: Color, field: Color, text: Color, strong: Color) = copy(
    surface = bar, background = bar, onSurface = text, onBackground = text, onSurfaceVariant = mix(text, field, .2f).seenOn(field, text, 4.5f),
    outline = mix(text, field, .4f).seenOn(field, text, 3f), primary = strong.seenOn(field, text, 3f), onPrimary = field, error = error.seenOn(field, text, 3f),
    secondaryContainer = field, onSecondaryContainer = text, surfaceVariant = field, surfaceContainerLowest = field, surfaceContainerLow = field,
    surfaceContainer = field, surfaceContainerHigh = field, surfaceContainerHighest = field,
)

/** The colours of the whole app, and those of its bars. */
class Paint(val plain: ColorScheme, private val seed: Color, private val dark: Boolean, private val bars: Bars) {
    private val soft = if (dark) plain.bar(mix(seed, Color.Black, .55f), mix(seed, Color.Black, .72f), mix(seed, Color.White, .85f), plain.primary)
        else plain.bar(mix(seed, Color.White, .8f), mix(seed, Color.White, .93f), mix(seed, Color.Black, .6f), seed)
    private val own = if (bars == Bars.FULL) solid(if (dark) mix(seed, Color.Black, .22f) else seed) else soft

    /** `page`: the colour the page in front asks for. */
    fun bar(page: Color? = null): ColorScheme = when {
        bars != Bars.PAGE || page == null -> own
        // A bright bar over a dark app would dazzle.
        dark && page.luminance() > .3f -> own
        else -> solid(page)
    }

    /** Any colour at all, with a text on it that can be read. */
    private fun solid(c: Color): ColorScheme {
        val white = contrast(c, Color.White) >= 4.5f || contrast(c, Color.White) >= contrast(c, Color.Black)
        val text = if (white) Color.White else mix(c, Color.Black, .8f).seenOn(c, Color.Black, 7f)
        val field = if (white) listOf(.2f, .14f, .08f).map { mix(c, Color.White, it) }.find { contrast(it, text) >= 4.5f } ?: mix(c, Color.Black, .2f)
            else if (c.luminance() > .85f) mix(c, Color.Black, .07f) else mix(c, Color.White, .6f)
        return plain.bar(c, field, text, if (white) mix(c, Color.White, .62f) else mix(c, Color.Black, .45f))
    }
}

internal fun paint(seed: Color, dark: Boolean, black: Boolean, bars: Bars) = Paint(scheme(seed, dark).let { if (black) it.black() else it }, seed, dark, bars)

val LocalPaint = staticCompositionLocalOf<Paint> { error("Outside the theme") }

@Composable
private fun In(colors: ColorScheme, content: @Composable () -> Unit) = MaterialTheme(colors, MaterialTheme.motionScheme, MaterialTheme.shapes, MaterialTheme.typography) {
    CompositionLocalProvider(LocalContentColor provides colors.onSurface, content = content)
}

/** A bar and all that is in it. */
@Composable
fun Painted(page: Color? = null, content: @Composable () -> Unit) {
    val paint = LocalPaint.current
    In(remember(paint, page) { paint.bar(page) }, content)
}

/** What opens from a bar, and is none itself. */
@Composable
fun Plain(content: @Composable () -> Unit) = In(LocalPaint.current.plain, content)

/** The bars' colour behind the clock and behind the phone's own buttons. */
@Composable
fun BoxScope.Edges(page: Color? = null) = Painted(page) {
    val c = MaterialTheme.colorScheme.surface
    Spacer(Modifier.align(Alignment.TopCenter).fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(c))
    Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth().windowInsetsBottomHeight(WindowInsets.navigationBars).background(c))
}

/** The same below a screen that has a [Bar]. */
@Composable
fun Foot() = Painted { Spacer(Modifier.fillMaxWidth().windowInsetsBottomHeight(WindowInsets.navigationBars).background(MaterialTheme.colorScheme.surface)) }

/** The clock and the phone's buttons, light or dark as the bars need them. */
@Composable
fun ClockColour(page: Color? = null) {
    val pale = LocalPaint.current.bar(page).pale
    val view = LocalView.current
    SideEffect {
        (view.context as? Activity)?.window?.let {
            WindowCompat.getInsetsController(it, view).run { isAppearanceLightStatusBars = pale; isAppearanceLightNavigationBars = pale }
        }
    }
}

private fun ColorScheme.black() = copy(
    background = Color.Black, surface = Color.Black, surfaceContainerLowest = Color.Black, surfaceContainerLow = Color(0xFF0A0A0C),
    surfaceContainer = Color(0xFF101013), surfaceContainerHigh = Color(0xFF18181C), surfaceContainerHighest = Color(0xFF202025),
)

@Composable
fun Prefs.isDark() = when (theme) { Theme.SYSTEM -> isSystemInDarkTheme(); Theme.LIGHT -> false; else -> true }

private val ColorScheme.pale get() = surface.luminance() > onSurface.luminance()
/** Data saving, like the leaf that stands for it. */
val ColorScheme.eco get() = (if (pale) Color(0xFF2E7D32) else Color(0xFF81C784)).seenOn(surfaceContainerHigh, onSurface, 3f)
/** What the booster adds, orange like the ring in the logo. */
val ColorScheme.boost get() = (if (pale) Color(0xFFC24E00) else Color(0xFFFFA94D)).seenOn(surfaceContainerHigh, onSurface, 3f)

@Composable
fun NazoTheme(p: Prefs, content: @Composable () -> Unit) {
    val dark = p.isDark()
    val context = LocalContext.current
    val paint = remember(dark, p.dynamicColor, p.accent, p.theme, p.bars) {
        paint(seed(p, context), dark, p.theme == Theme.BLACK, p.bars)
    }
    CompositionLocalProvider(LocalPaint provides paint) {
        MaterialExpressiveTheme(colorScheme = paint.plain, motionScheme = MotionScheme.expressive(), content = content)
    }
}
