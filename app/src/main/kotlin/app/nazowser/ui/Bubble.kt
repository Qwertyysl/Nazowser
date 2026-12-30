package app.nazowser.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

private val beak = 10.dp

/**
 * What an icon has to say, growing out of it. Put it in the icon's own box;
 * `above` for a bar at the foot of the screen.
 *
 * It grows as one finished picture: drawing its texts, its shadow and its
 * outline anew at every size on the way made it stutter.
 */
@Composable
fun Bubble(open: Boolean, above: Boolean, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val out = remember { Animatable(0f) }
    var there by remember { mutableStateOf(false) }
    LaunchedEffect(open) {
        if (open) {
            there = true
            // Building it takes a frame or two; those must not be part of the movement.
            repeat(2) { withFrameNanos {} }
            out.animateTo(1f, spring(dampingRatio = .82f, stiffness = 520f))
        } else if (there) {
            out.animateTo(0f, tween(130))
            there = false
        }
    }
    if (!there) return
    // Where the beak is, 0..1 of the width. Read only while drawing.
    var at by remember { mutableFloatStateOf(.5f) }
    val place = remember(above) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                val x = (anchorBounds.center.x - popupContentSize.width / 2).coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
                at = (anchorBounds.center.x - x).toFloat() / popupContentSize.width.coerceAtLeast(1)
                return IntOffset(x, if (above) anchorBounds.top - popupContentSize.height else anchorBounds.bottom)
            }
        }
    }
    Plain { val color = MaterialTheme.colorScheme.surfaceContainerHigh; Popup(place, onClose, PopupProperties(focusable = true)) {
        Surface(
            Modifier.graphicsLayer {
                compositingStrategy = CompositingStrategy.Offscreen
                val size = .4f + .6f * out.value
                scaleX = size; scaleY = size
                alpha = (out.value * 2.5f).coerceIn(0f, 1f)
                transformOrigin = TransformOrigin(at, if (above) 1f else 0f)
            }.drawBehind {
                val h = beak.toPx()
                val x = (this.size.width * at).coerceIn(36.dp.toPx() + h, this.size.width - 36.dp.toPx() - h)
                val foot = if (above) this.size.height - h - 1 else h + 1
                drawPath(Path().apply { moveTo(x - h * 1.2f, foot); lineTo(x, if (above) this@drawBehind.size.height else 0f); lineTo(x + h * 1.2f, foot); close() }, color)
            }.padding(8.dp, if (above) 12.dp else beak, 8.dp, if (above) beak else 12.dp).widthIn(max = 340.dp),
            RoundedCornerShape(28.dp), color, shadowElevation = 6.dp,
        ) { Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 16.dp), content = content) }
    } }
}
