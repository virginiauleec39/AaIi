package io.entisgls.launcher.sdl.glass

// AaIi 自研液态玻璃：不依赖任何第三方库。
// 实现思路：半透明表面 + 顶部高光边 + 内阴影渐变 + 外投影，
// 用 Compose 自带绘制完成；背景层只作标记，不做像素捕获。

import android.graphics.RuntimeShader as AndroidRuntimeShader
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** 背景标记：自研玻璃不捕获背景像素，只保留组合结构。 */
class Backdrop

@Composable
fun rememberLayerBackdrop(): Backdrop = remember { Backdrop() }

@Composable
fun rememberCombinedBackdrop(vararg backdrops: Backdrop): Backdrop = remember { Backdrop() }

@Composable
fun rememberBackdrop(
    backdrop: Backdrop,
    draw: DrawScope.(drawBackdrop: DrawScope.() -> Unit) -> Unit,
): Backdrop = backdrop

fun Modifier.layerBackdrop(backdrop: Backdrop): Modifier = this

/** 胶囊形（自研）。 */
class Capsule : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val radius = size.minDimension / 2f
        return Outline.Rounded(RoundRect(0f, 0f, size.width, size.height, CornerRadius(radius, radius)))
    }
}

data class Highlight(
    val width: Dp = 1.dp,
    val blurRadius: Dp = 2.dp,
    val alpha: Float = 1f,
) {
    companion object {
        val Default = Highlight(width = 1.dp, blurRadius = 2.dp, alpha = 0.9f)
        val Ambient = Highlight(width = 1.dp, blurRadius = 2.dp, alpha = 0.6f)
    }
}

data class Shadow(
    val radius: Dp = 16.dp,
    val offset: DpOffset = DpOffset(0.dp, 4.dp),
    val color: Color = Color.Black.copy(alpha = 0.15f),
    val alpha: Float = 1f,
)

data class InnerShadow(
    val radius: Dp = 16.dp,
    val offset: DpOffset = DpOffset(0.dp, 8.dp),
    val color: Color = Color.White.copy(alpha = 0.25f),
    val alpha: Float = 1f,
)

/** 玻璃效果参数收集（自研：记录模糊/折射强度，绘制时转成渐变强度）。 */
class GlassEffects(density: Density) : Density by density {
    var blurPx: Float = 0f
    var lensPx: Float = 0f
    fun vibrancy() {}
    fun blur(radius: Float) {
        blurPx = radius
    }
    fun lens(height: Float, curvature: Float, chromaticAberration: Boolean = false) {
        lensPx = height
    }
}

@Composable
fun Modifier.drawBackdrop(
    backdrop: Backdrop,
    shape: () -> Shape,
    effects: GlassEffects.() -> Unit = {},
    highlight: (() -> Highlight)? = null,
    shadow: (() -> Shadow)? = null,
    innerShadow: (() -> InnerShadow)? = null,
    layerBlock: (androidx.compose.ui.graphics.GraphicsLayerScope.() -> Unit)? = null,
    onDrawSurface: (DrawScope.() -> Unit)? = null,
): Modifier {
    val glassShape = shape()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val fx = GlassEffects(density).apply(effects)
    var modifier: Modifier = this
    shadow?.invoke()?.let { s ->
        modifier = modifier.shadow(
            elevation = s.radius / 2,
            shape = glassShape,
            ambientColor = s.color,
            spotColor = s.color,
        )
    }
    if (layerBlock != null) {
        modifier = modifier.graphicsLayer(layerBlock)
    }
    return modifier
        .clip(glassShape)
        .drawBehind {
            // 表面
            onDrawSurface?.invoke(this)
            // 内阴影：底部渐变压暗/提亮，模拟玻璃厚度
            innerShadow?.invoke()?.let { inner ->
                val h = inner.radius.toPx().coerceAtLeast(1f)
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(Color.Transparent, inner.color.copy(alpha = inner.color.alpha * inner.alpha)),
                        startY = size.height - h,
                        endY = size.height,
                    ),
                )
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(inner.color.copy(alpha = inner.color.alpha * inner.alpha * 0.7f), Color.Transparent),
                        startY = 0f,
                        endY = h,
                    ),
                )
            }
            // 折射边缘：四边微光，强度随 lens 参数
            if (fx.lensPx > 0f) {
                val edge = (fx.lensPx / 64f).coerceIn(0.04f, 0.22f)
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = edge),
                            Color.Transparent,
                            Color.Transparent,
                            Color.White.copy(alpha = edge * 0.7f),
                        ),
                    ),
                )
            }
            // 顶部高光边
            highlight?.invoke()?.let { hl ->
                val w = hl.width.toPx().coerceAtLeast(1f)
                val outline = glassShape.createOutline(size, layoutDirection, this@drawBehind)
                val path = Path().apply {
                    when (outline) {
                        is Outline.Rounded -> addRoundRect(outline.roundRect)
                        is Outline.Rectangle -> addRect(outline.rect)
                        is Outline.Generic -> addPath(outline.path)
                    }
                }
                clipPath(path) {
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.75f * hl.alpha),
                                Color.Transparent,
                            ),
                            startY = 0f,
                            endY = (hl.blurRadius.toPx() * 4f).coerceAtLeast(4f),
                        ),
                    )
                }
                drawPath(
                    path = path,
                    color = Color.White.copy(alpha = 0.35f * hl.alpha),
                    style = Stroke(width = w),
                )
            }
        }
}

// ---- RuntimeShader（Android 系统 API 的薄封装，自研） ----

fun isRuntimeShaderSupported(): Boolean = Build.VERSION.SDK_INT >= 33

class RuntimeShader(source: String) {
    private val shader = AndroidRuntimeShader(source)
    fun setFloatUniform(name: String, vararg values: Float) {
        shader.setFloatUniform(name, values)
    }
    fun setColorUniform(name: String, color: Color) {
        shader.setColorUniform(
            name,
            android.graphics.Color.valueOf(color.red, color.green, color.blue, color.alpha),
        )
    }
    fun asComposeBrush(): Brush =
        androidx.compose.ui.graphics.ShaderBrush(shader)
}
