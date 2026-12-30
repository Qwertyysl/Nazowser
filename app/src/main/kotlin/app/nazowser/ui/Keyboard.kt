package app.nazowser.ui

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity

/**
 * Room for the keyboard as it will be once it stands still. `WindowInsets.ime`
 * changes with every frame of its way, and a web page would be laid out anew
 * for each.
 */
@OptIn(ExperimentalLayoutApi::class)
val WindowInsets.Companion.keyboard: WindowInsets @Composable get() = imeAnimationTarget

/** The foot of the screen, without what the keyboard will cover. */
@Composable
fun Modifier.aboveKeyboard() = windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.keyboard))

/** For what stands on the keyboard: moves along with it, by drawing alone. */
@Composable
fun Modifier.ridesKeyboard(): Modifier {
    val density = LocalDensity.current
    val now = WindowInsets.navigationBars.union(WindowInsets.ime)
    val then = WindowInsets.navigationBars.union(WindowInsets.keyboard)
    return graphicsLayer { translationY = (then.getBottom(density) - now.getBottom(density)).toFloat() }
}
