@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.nazowser.ui

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import app.nazowser.core.Prefs
import app.nazowser.core.Theme
import app.nazowser.core.tr

/** Accent colours to pick from; the first is the logo's blue. */
val accents get() = listOf(
    "Nazo" to Color(0xFF0B57D0), tr("Orange", "Oren") to Color(0xFFB3541E), tr("Red", "Merah") to Color(0xFFB3261E), tr("Pink", "Merah jambu") to Color(0xFFA8325F),
    tr("Purple", "Ungu") to Color(0xFF6750A4), "Teal" to Color(0xFF006A6A), tr("Green", "Hijau") to Color(0xFF2E6B27), tr("Grey", "Kelabu") to Color(0xFF4A6267),
)

/** A tonal scheme mixed from one accent; `dynamic*ColorScheme` covers the rest. */
private fun scheme(accent: Color, dark: Boolean): ColorScheme {
    val black = Color.Black
    val white = Color.White
    fun tint(base: Color, amount: Float) = lerp(base, accent, amount)
    val warm = lerp(accent, Color(0xFFF57C00), .6f)
    return if (dark) darkColorScheme(
        primary = lerp(accent, white, .62f), onPrimary = lerp(accent, black, .6f), primaryContainer = lerp(accent, black, .35f), onPrimaryContainer = lerp(accent, white, .85f),
        secondary = lerp(accent, Color(0xFFC4C7CF), .75f), onSecondary = lerp(accent, black, .75f),
        secondaryContainer = lerp(tint(Color(0xFF3A3D45), .25f), black, .05f), onSecondaryContainer = lerp(accent, white, .85f),
        tertiary = lerp(warm, white, .6f), onTertiary = lerp(warm, black, .65f), tertiaryContainer = lerp(warm, black, .5f), onTertiaryContainer = lerp(warm, white, .85f),
        background = tint(Color(0xFF111317), .04f), surface = tint(Color(0xFF111317), .04f), onBackground = Color(0xFFE3E3E8), onSurface = Color(0xFFE3E3E8),
        surfaceVariant = tint(Color(0xFF42454D), .1f), onSurfaceVariant = Color(0xFFC4C6CF), outline = Color(0xFF8E9099), outlineVariant = Color(0xFF44474E),
        surfaceContainerLowest = Color(0xFF0C0E12), surfaceContainerLow = tint(Color(0xFF191C20), .05f), surfaceContainer = tint(Color(0xFF1D2024), .06f),
        surfaceContainerHigh = tint(Color(0xFF282A2F), .07f), surfaceContainerHighest = tint(Color(0xFF33353A), .08f), surfaceTint = lerp(accent, white, .62f),
    ) else lightColorScheme(
        primary = accent, onPrimary = white, primaryContainer = lerp(accent, white, .82f), onPrimaryContainer = lerp(accent, black, .6f),
        secondary = lerp(accent, Color(0xFF565E71), .7f), onSecondary = white, secondaryContainer = lerp(accent, white, .85f), onSecondaryContainer = lerp(accent, black, .65f),
        tertiary = lerp(warm, black, .3f), onTertiary = white, tertiaryContainer = lerp(warm, white, .8f), onTertiaryContainer = lerp(warm, black, .7f),
        background = tint(Color(0xFFFAF9FD), .02f), surface = tint(Color(0xFFFAF9FD), .02f), onBackground = Color(0xFF1A1B20), onSurface = Color(0xFF1A1B20),
        surfaceVariant = tint(Color(0xFFE1E2EC), .05f), onSurfaceVariant = Color(0xFF44474F), outline = Color(0xFF74777F), outlineVariant = Color(0xFFC4C6D0),
        surfaceContainerLowest = white, surfaceContainerLow = tint(Color(0xFFF4F3F8), .03f), surfaceContainer = tint(Color(0xFFEEEDF3), .04f),
        surfaceContainerHigh = tint(Color(0xFFE8E7ED), .05f), surfaceContainerHighest = tint(Color(0xFFE2E2E9), .06f), surfaceTint = accent,
    )
}

private fun ColorScheme.black() = copy(
    background = Color.Black, surface = Color.Black, surfaceContainerLowest = Color.Black, surfaceContainerLow = Color(0xFF0A0A0C),
    surfaceContainer = Color(0xFF101013), surfaceContainerHigh = Color(0xFF18181C), surfaceContainerHighest = Color(0xFF202025),
)

@Composable
fun Prefs.isDark() = when (theme) { Theme.SYSTEM -> isSystemInDarkTheme(); Theme.LIGHT -> false; else -> true }

/** Data saving, like the leaf that stands for it. */
val ColorScheme.eco get() = if (surface.luminance() < .5f) Color(0xFF81C784) else Color(0xFF2E7D32)
/** What the booster adds, orange like the ring in the logo. */
val ColorScheme.boost get() = if (surface.luminance() < .5f) Color(0xFFFFA94D) else Color(0xFFC24E00)

@Composable
fun NazoTheme(p: Prefs, content: @Composable () -> Unit) {
    val dark = p.isDark()
    val context = LocalContext.current
    val dynamic = p.dynamicColor && Build.VERSION.SDK_INT >= 31
    val colors = remember(dark, dynamic, p.accent, p.theme) {
        val base = when {
            dynamic && dark -> dynamicDarkColorScheme(context)
            dynamic -> dynamicLightColorScheme(context)
            else -> scheme(accents.getOrElse(p.accent) { accents[0] }.second, dark)
        }
        if (p.theme == Theme.BLACK) base.black() else base
    }
    val view = LocalView.current
    SideEffect {
        (view.context as? Activity)?.window?.let {
            WindowCompat.getInsetsController(it, view).run { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
        }
    }
    MaterialExpressiveTheme(colorScheme = colors, motionScheme = MotionScheme.expressive(), content = content)
}
