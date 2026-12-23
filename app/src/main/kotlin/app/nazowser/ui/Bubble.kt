package app.nazowser.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

private val beak = 10.dp

/** A card with a beak at `at` (0..1 of its width), at its top or its foot. */
private class Speech(private val at: Float, private val below: Boolean) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) {
        val h = beak.toPx()
        val r = 28.dp.toPx()
        val x = (size.width * at).coerceIn(r + h, size.width - r - h)
        val top = if (below) h else 0f
        val card = Path().apply { addRoundRect(RoundRect(Rect(Offset(0f, top), Size(size.width, size.height - h)), CornerRadius(r))) }
        val base = if (below) h + 1 else size.height - h - 1
        val tip = if (below) 0f else size.height
        val point = Path().apply { moveTo(x - h * 1.2f, base); lineTo(x, tip); lineTo(x + h * 1.2f, base); close() }
        Outline.Generic(Path().apply { op(card, point, PathOperation.Union) })
    }
}

/**
 * What an icon has to say, growing out of it. Put it in the icon's own box;
 * `above` for a bar at the foot of the screen.
 */
@Composable
fun Bubble(open: Boolean, above: Boolean, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val state = remember { MutableTransitionState(false) }
    LaunchedEffect(open) { state.targetState = open }
    if (!state.currentState && !state.targetState) return
    var at by remember { mutableFloatStateOf(.5f) }
    var over by remember { mutableStateOf(above) }
    val margin = with(LocalDensity.current) { 8.dp.roundToPx() }
    val place = remember(above, margin) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                val x = (anchorBounds.center.x - popupContentSize.width / 2).coerceIn(margin, (windowSize.width - popupContentSize.width - margin).coerceAtLeast(margin))
                at = (anchorBounds.center.x - x).toFloat() / popupContentSize.width.coerceAtLeast(1)
                over = above
                return IntOffset(x, if (above) anchorBounds.top - popupContentSize.height else anchorBounds.bottom)
            }
        }
    }
    Popup(place, onClose, PopupProperties(focusable = true)) {
        val from = TransformOrigin(at, if (over) 1f else 0f)
        AnimatedVisibility(
            state, enter = scaleIn(spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow), .2f, from) + fadeIn(tween(120)),
            exit = scaleOut(tween(140), .2f, from) + fadeOut(tween(140)),
        ) {
            Surface(Modifier.padding(bottom = if (over) 0.dp else 12.dp).widthIn(max = 340.dp), Speech(at, !over), MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 8.dp) {
                Column(Modifier.padding(top = if (over) 0.dp else beak, bottom = if (over) beak else 0.dp).verticalScroll(rememberScrollState()).padding(vertical = 16.dp), content = content)
            }
        }
    }
}
