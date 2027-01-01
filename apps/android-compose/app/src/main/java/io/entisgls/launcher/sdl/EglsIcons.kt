package io.entisgls.launcher.sdl

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The few icons EGLS needs, drawn as vector paths on a 24x24 grid.
 *
 * They are hand-drawn rather than pulled from an icon library: the launcher
 * only uses a handful, and keeping them local avoids another dependency and
 * its R8 keep rules in the release build.
 */
enum class EglsGlyph { LIBRARY, SLIDERS, PLAY, PLUS, RESET, TERMINAL, FOLDER, DRIVER, BACK, EDIT, TRASH, SHIELD, SDCARD, CHAT, INFO }

@Composable
fun Glyph(glyph: EglsGlyph, tint: Color, side: Dp = 22.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(side)) {
        // 24x24 design grid, scaled to the requested side length.
        val unit = size.minDimension / 24f
        val stroke = Stroke(width = 1.9f * unit, cap = StrokeCap.Round)
        fun p(x: Float, y: Float) = Offset(x * unit, y * unit)
        when (glyph) {
            // Two columns of stacked cards: the game library.
            EglsGlyph.LIBRARY -> {
                drawRoundRect(tint, topLeft = p(3.5f, 7f), size = Size(7f * unit, 13f * unit),
                    cornerRadius = CornerRadius(2.2f * unit), style = stroke)
                drawRoundRect(tint, topLeft = p(13.5f, 7f), size = Size(7f * unit, 13f * unit),
                    cornerRadius = CornerRadius(2.2f * unit), style = stroke)
                drawLine(tint, p(3.5f, 4.2f), p(10.5f, 4.2f), strokeWidth = 1.9f * unit, cap = StrokeCap.Round)
                drawLine(tint, p(13.5f, 4.2f), p(20.5f, 4.2f), strokeWidth = 1.9f * unit, cap = StrokeCap.Round)
            }
            // Three sliders: the settings tab.
            EglsGlyph.SLIDERS -> {
                for ((index, y) in listOf(6.5f, 12f, 17.5f).withIndex()) {
                    drawLine(tint, p(3.5f, y), p(20.5f, y), strokeWidth = 1.9f * unit, cap = StrokeCap.Round)
                    val knobX = if (index == 1) 15f else 9f
                    drawCircle(tint, radius = 2.6f * unit, center = p(knobX, y))
                }
            }
            EglsGlyph.PLAY -> {
                val path = Path().apply {
                    moveTo(8f * unit, 5f * unit)
                    lineTo(19f * unit, 12f * unit)
                    lineTo(8f * unit, 19f * unit)
                    close()
                }
                drawPath(path, tint)
            }
            EglsGlyph.PLUS -> {
                drawLine(tint, p(12f, 5f), p(12f, 19f), strokeWidth = 2.2f * unit, cap = StrokeCap.Round)
                drawLine(tint, p(5f, 12f), p(19f, 12f), strokeWidth = 2.2f * unit, cap = StrokeCap.Round)
            }
            EglsGlyph.RESET -> {
                drawArc(tint, startAngle = -55f, sweepAngle = 285f, useCenter = false,
                    topLeft = p(4.5f, 4.5f), size = Size(15f * unit, 15f * unit), style = stroke)
                val head = Path().apply {
                    moveTo(16.2f * unit, 3.4f * unit)
                    lineTo(19.2f * unit, 6.6f * unit)
                    lineTo(14.6f * unit, 6.9f * unit)
                    close()
                }
                drawPath(head, tint)
            }
            EglsGlyph.TERMINAL -> {
                drawRoundRect(tint, topLeft = p(3f, 4.5f), size = Size(18f * unit, 15f * unit),
                    cornerRadius = CornerRadius(3f * unit), style = stroke)
                drawLine(tint, p(6.5f, 9.5f), p(9.5f, 12f), strokeWidth = 1.9f * unit, cap = StrokeCap.Round)
                drawLine(tint, p(9.5f, 12f), p(6.5f, 14.5f), strokeWidth = 1.9f * unit, cap = StrokeCap.Round)
                drawLine(tint, p(11.5f, 15f), p(16.5f, 15f), strokeWidth = 1.9f * unit, cap = StrokeCap.Round)
            }
            EglsGlyph.FOLDER -> {
                val path = Path().apply {
                    moveTo(3.5f * unit, 8f * unit)
                    lineTo(9.5f * unit, 8f * unit)
                    lineTo(11f * unit, 5.5f * unit)
                    lineTo(20.5f * unit, 5.5f * unit)
                    lineTo(20.5f * unit, 18.5f * unit)
                    lineTo(3.5f * unit, 18.5f * unit)
                    close()
                }
                drawPath(path, tint, style = stroke)
            }
            EglsGlyph.DRIVER -> {
                drawRoundRect(tint, topLeft = p(5.5f, 5.5f), size = Size(13f * unit, 13f * unit),
                    cornerRadius = CornerRadius(2.5f * unit), style = stroke)
                drawCircle(tint, radius = 2.4f * unit, center = p(12f, 12f))
            }
            // Left-pointing chevron: back to the library.
            EglsGlyph.BACK -> {
                drawLine(tint, p(14.5f, 5f), p(8f, 12f), strokeWidth = 2.1f * unit, cap = StrokeCap.Round)
                drawLine(tint, p(8f, 12f), p(14.5f, 19f), strokeWidth = 2.1f * unit, cap = StrokeCap.Round)
            }
            // Pencil: edit name or cover.
            EglsGlyph.EDIT -> {
                drawLine(tint, p(5f, 19f), p(8.5f, 18.2f), strokeWidth = 1.9f * unit, cap = StrokeCap.Round)
                drawLine(tint, p(6f, 17.8f), p(16.6f, 7.2f), strokeWidth = 2.1f * unit, cap = StrokeCap.Round)
                drawLine(tint, p(15f, 5.6f), p(18.4f, 9f), strokeWidth = 2.1f * unit, cap = StrokeCap.Round)
                drawLine(tint, p(16.6f, 7.2f), p(18.4f, 9f), strokeWidth = 2.1f * unit, cap = StrokeCap.Round)
            }
            // Shield with a check: permission check.
            EglsGlyph.SHIELD -> {
                val shield = Path().apply {
                    moveTo(12f * unit, 3.6f * unit)
                    lineTo(19.4f * unit, 6.4f * unit)
                    lineTo(19.4f * unit, 12.2f * unit)
                    lineTo(12f * unit, 20.4f * unit)
                    lineTo(4.6f * unit, 12.2f * unit)
                    lineTo(4.6f * unit, 6.4f * unit)
                    close()
                }
                drawPath(shield, tint, style = stroke)
                drawLine(tint, p(9f, 12f), p(11.2f, 14.2f), strokeWidth = 1.9f * unit, cap = StrokeCap.Round)
                drawLine(tint, p(11.2f, 14.2f), p(15.2f, 9.8f), strokeWidth = 1.9f * unit, cap = StrokeCap.Round)
            }
            // SD card outline with contacts: external volume support.
            EglsGlyph.SDCARD -> {
                val card = Path().apply {
                    moveTo(6.5f * unit, 3.6f * unit)
                    lineTo(14f * unit, 3.6f * unit)
                    lineTo(18.5f * unit, 8f * unit)
                    lineTo(18.5f * unit, 20.4f * unit)
                    lineTo(6.5f * unit, 20.4f * unit)
                    close()
                }
                drawPath(card, tint, style = stroke)
                for (x in listOf(9.4f, 12f, 14.6f)) {
                    drawLine(tint, p(x, 5.4f), p(x, 8.6f), strokeWidth = 1.5f * unit, cap = StrokeCap.Round)
                }
            }
            // Speech bubble: user group or community.
            EglsGlyph.CHAT -> {
                val bubble = Path().apply {
                    moveTo(4.5f * unit, 6.5f * unit)
                    lineTo(19.5f * unit, 6.5f * unit)
                    lineTo(19.5f * unit, 15.5f * unit)
                    lineTo(11.5f * unit, 15.5f * unit)
                    lineTo(7.5f * unit, 19f * unit)
                    lineTo(7.5f * unit, 15.5f * unit)
                    lineTo(4.5f * unit, 15.5f * unit)
                    close()
                }
                drawPath(bubble, tint, style = stroke)
                drawLine(tint, p(8.5f, 11f), p(15.5f, 11f), strokeWidth = 1.7f * unit, cap = StrokeCap.Round)
            }
            // Circled "i": disclaimer or about.
            EglsGlyph.INFO -> {
                drawCircle(tint, radius = 8.4f * unit, center = p(12f, 12f), style = stroke)
                drawLine(tint, p(12f, 10.6f), p(12f, 16.4f), strokeWidth = 1.9f * unit, cap = StrokeCap.Round)
                drawCircle(tint, radius = 1.15f * unit, center = p(12f, 7.8f))
            }
            // Waste bin: remove from library.
            EglsGlyph.TRASH -> {
                drawLine(tint, p(4.5f, 7f), p(19.5f, 7f), strokeWidth = 1.9f * unit, cap = StrokeCap.Round)
                drawLine(tint, p(9.5f, 7f), p(9.5f, 4.5f), strokeWidth = 1.9f * unit, cap = StrokeCap.Round)
                drawLine(tint, p(9.5f, 4.5f), p(14.5f, 4.5f), strokeWidth = 1.9f * unit, cap = StrokeCap.Round)
                drawLine(tint, p(14.5f, 4.5f), p(14.5f, 7f), strokeWidth = 1.9f * unit, cap = StrokeCap.Round)
                val body = Path().apply {
                    moveTo(6.5f * unit, 7f * unit)
                    lineTo(7.6f * unit, 19.5f * unit)
                    lineTo(16.4f * unit, 19.5f * unit)
                    lineTo(17.5f * unit, 7f * unit)
                }
                drawPath(body, tint, style = stroke)
                drawLine(tint, p(10.3f, 10.2f), p(10.7f, 16.6f), strokeWidth = 1.6f * unit, cap = StrokeCap.Round)
                drawLine(tint, p(13.7f, 10.2f), p(13.3f, 16.6f), strokeWidth = 1.6f * unit, cap = StrokeCap.Round)
            }
        }
    }
}
