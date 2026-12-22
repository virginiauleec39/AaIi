package io.entisgls.launcher.sdl

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** One drifting bubble of the themed particle background. */
private data class Bubble(
    val x: Float,        // horizontal centre, 0..1 of the width
    val radius: Float,   // radius as a fraction of the width
    val speed: Float,    // laps per background cycle
    val phase: Float,    // 0..1 starting offset
    val sway: Float,     // horizontal wobble amplitude, 0..1 of the width
    val alpha: Float,
)

private val bubbles: List<Bubble> = run {
    val random = Random(20261221)
    List(18) { index ->
        Bubble(
            x = random.nextFloat(),
            radius = 0.035f + random.nextFloat() * 0.085f,
            speed = 0.55f + random.nextFloat() * 0.75f + index * 0.01f,
            phase = random.nextFloat(),
            sway = 0.008f + random.nextFloat() * 0.022f,
            alpha = 0.16f + random.nextFloat() * 0.30f,
        )
    }
}

/**
 * Themed particle background: a flat solid backdrop with slow bubbles rising from
 * the bottom edge, lit from the top-left like real soap bubbles.
 *
 * The canvas is the Liquid Glass backdrop layer, so every glass surface above
 * it blurs, tints and refracts these bubbles while the pages scroll. Colours
 * come from [EglsPalette], which follows the system dark / light setting.
 */
@Composable
fun EglsBubbleBackdrop(modifier: Modifier = Modifier) {
    val palette = Egls.palette
    // One shared clock drives every bubble, so the animation costs a single
    // float state read per frame instead of one transition per bubble.
    val clock by rememberInfiniteTransition(label = "egls-bubbles").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 26_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "egls-bubble-clock",
    )

    Canvas(modifier) {
        val w = size.width
        val h = size.height

        // 纯色底色（EGLS 1.2 起不再使用任何渐变色）。
        drawRect(color = palette.backdropBottom, size = size)

        val strokeWidth = 1.dp.toPx()
        for (bubble in bubbles) {
            // Bubbles travel from below the bottom edge to above the top edge.
            val progress = (bubble.phase + clock * bubble.speed) % 1f
            val y = h * (1.08f - progress * 1.24f)
            val wobble = sin((clock * bubble.speed * 2f + bubble.phase) * 2f * PI.toFloat())
            val x = w * (bubble.x + wobble * bubble.sway)
            val radius = w * bubble.radius
            if (y + radius < 0f || y - radius > h) continue

            // 气泡本体：半透明纯色圆 + 描边 + 高光点（无渐变）。
            drawCircle(
                color = palette.bubble.copy(alpha = bubble.alpha * 0.35f),
                radius = radius,
                center = Offset(x, y),
            )
            drawCircle(
                color = palette.bubbleEdge.copy(alpha = bubble.alpha),
                radius = radius,
                center = Offset(x, y),
                style = Stroke(width = strokeWidth),
            )
            drawCircle(
                color = Color.White.copy(alpha = bubble.alpha * 0.55f),
                radius = radius * 0.22f,
                center = Offset(x - radius * 0.34f, y - radius * 0.36f),
            )
        }
    }
}
