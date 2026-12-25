package io.entisgls.launcher.sdl

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastCoerceAtMost
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.fastRoundToInt
import androidx.compose.ui.util.lerp
import io.entisgls.launcher.sdl.glass.Backdrop
import io.entisgls.launcher.sdl.glass.layerBackdrop
import io.entisgls.launcher.sdl.glass.rememberBackdrop
import io.entisgls.launcher.sdl.glass.rememberCombinedBackdrop
import io.entisgls.launcher.sdl.glass.rememberLayerBackdrop
import io.entisgls.launcher.sdl.glass.drawBackdrop



import io.entisgls.launcher.sdl.glass.Highlight
import io.entisgls.launcher.sdl.glass.InnerShadow
import io.entisgls.launcher.sdl.glass.Shadow
import io.entisgls.launcher.sdl.glass.Capsule
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.tanh

// ---------------------------------------------------------------------------
// Typography
// ---------------------------------------------------------------------------

/** Text primitive used everywhere so every screen shares one type style. */
@Composable
fun Txt(
    text: String,
    modifier: Modifier = Modifier,
    size: TextUnit = 15.sp,
    weight: FontWeight = FontWeight.Normal,
    color: Color = Egls.palette.ink,
    lineHeight: TextUnit = TextUnit.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    textAlign: TextAlign = TextAlign.Start,
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = TextStyle(
            color = color,
            fontSize = size,
            fontWeight = weight,
            lineHeight = lineHeight,
            letterSpacing = 0.2.sp,
            textAlign = textAlign,
        ),
        maxLines = maxLines,
    )
}

// ---------------------------------------------------------------------------
// Liquid Glass surfaces
// ---------------------------------------------------------------------------

/**
 * Frosted glass container.
 *
 * [lensLift] / [lensCurvature] are the refraction parameters of
 * AndroidLiquidGlass; callers animate them to make the material feel like a
 * liquid rather than a static blur.
 */
@Composable
fun GlassSurface(
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(28.dp),
    tint: Color = Egls.palette.glassTint,
    border: Color = Egls.palette.glassBorder,
    contentPadding: Dp = 16.dp,
    lensLift: Dp = 18.dp,
    lensCurvature: Dp = 36.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = Egls.palette
    if (!palette.useGlass) {
        // Material 3 Expressive / Mochi UI / Miuix：普通卡片，无液态玻璃。
        Column(
            modifier.clip(shape).background(palette.bubble).border(1.dp, border, shape).padding(contentPadding),
            content = content,
        )
        return
    }
    Column(
        modifier
            .drawBackdrop(
                backdrop = backdrop,
                shape = { shape },
                effects = {
                    // 高斯：只有模糊，没有玻璃折射。
                    vibrancy()
                    blur(32.dp.toPx())
                },
                // 液态玻璃的厚度感：顶部亮边高光 + 柔和投影 + 内阴影压出凹面。
                highlight = { Highlight(width = 1.dp, blurRadius = 2.dp, alpha = 0.9f) },
                shadow = {
                    Shadow(
                        radius = 32.dp,
                        offset = DpOffset(0.dp, 8.dp),
                        color = Color.Black.copy(alpha = if (palette.dark) 0.35f else 0.12f),
                    )
                },
                innerShadow = {
                    InnerShadow(
                        radius = 24.dp,
                        offset = DpOffset(0.dp, 12.dp),
                        color = Color.White.copy(alpha = if (palette.dark) 0.10f else 0.35f),
                    )
                },
                onDrawSurface = {
                    drawRect(tint)
                    // 表面光泽：上亮下透的斜向 sheen，滚动时像光在玻璃上滑。
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = if (palette.dark) 0.14f else 0.38f),
                                Color.Transparent,
                                Color.White.copy(alpha = if (palette.dark) 0.05f else 0.14f),
                            ),
                            start = Offset(0f, 0f),
                            end = Offset(size.width, size.height),
                        )
                    )
                },
            )
            .border(1.dp, border, shape)
            .padding(contentPadding),
        content = content,
    )
}

/** A full-width glass button: one label, optional leading icon. */
@Composable
fun GlassButton(
    label: String,
    onClick: () -> Unit,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    glyph: EglsGlyph? = null,
    enabled: Boolean = true,
    accent: Boolean = false,
) {
    val palette = Egls.palette
    val animationScope = rememberCoroutineScope()
    // Upstream LiquidButton's interactive highlight: a radial glow that follows
    // the finger, also used to drive the squash-and-stretch of the capsule.
    val interactiveHighlight = remember(animationScope) { InteractiveHighlight(animationScope) }
    val tint = if (accent) palette.accent.copy(alpha = if (palette.dark) 0.26f else 0.20f)
    else palette.glassTint
    val interactive = enabled

    Row(
        modifier
            .graphicsLayer { alpha = if (enabled) 1f else 0.42f }
            .drawBackdrop(
                backdrop = backdrop,
                shape = { Capsule() },
                effects = {
                    // AndroidLiquidGlass LiquidButton 配方，再加厚一点：
                    // 更强的模糊与折射 + 色散，按钮边缘有液态玻璃的彩边。
                    vibrancy()
                    blur(24.dp.toPx())
                    lens(16.dp.toPx(), 32.dp.toPx(), chromaticAberration = true)
                },
                highlight = { Highlight(width = 1.dp, blurRadius = 2.dp, alpha = 0.9f) },
                innerShadow = {
                    InnerShadow(
                        radius = 16.dp,
                        offset = DpOffset(0.dp, 8.dp),
                        color = Color.White.copy(alpha = if (palette.dark) 0.12f else 0.40f),
                    )
                },
                layerBlock = if (interactive) {
                    {
                        // Pressed: grow slightly; dragged: the capsule is pulled
                        // toward the finger with a tanh falloff and stretches
                        // along the drag direction.
                        val progress = interactiveHighlight.pressProgress
                        val scale = lerp(1f, 1f + 4f.dp.toPx() / size.height, progress)

                        val maxOffset = size.minDimension
                        val initialDerivative = 0.05f
                        val offset = interactiveHighlight.offset
                        translationX = maxOffset * tanh(initialDerivative * offset.x / maxOffset)
                        translationY = maxOffset * tanh(initialDerivative * offset.y / maxOffset)

                        val maxDragScale = 4f.dp.toPx() / size.height
                        val offsetAngle = atan2(offset.y, offset.x)
                        scaleX = scale +
                            maxDragScale * abs(cos(offsetAngle) * offset.x / size.maxDimension) *
                            (size.width / size.height).fastCoerceAtMost(1f)
                        scaleY = scale +
                            maxDragScale * abs(sin(offsetAngle) * offset.y / size.maxDimension) *
                            (size.height / size.width).fastCoerceAtMost(1f)
                    }
                } else {
                    null
                },
                onDrawSurface = {
                    drawRect(tint)
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = if (palette.dark) 0.16f else 0.42f),
                                Color.Transparent,
                            ),
                            startY = 0f,
                            endY = size.height,
                        )
                    )
                },
            )
            .clickable(
                interactionSource = null,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .then(
                if (interactive) {
                    Modifier
                        .then(interactiveHighlight.modifier)
                        .then(interactiveHighlight.gestureModifier)
                } else {
                    Modifier
                }
            )
            .height(48.dp)
            .padding(horizontal = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (glyph != null) Glyph(glyph, if (accent) palette.accent else palette.ink, side = 18.dp)
        Txt(
            label,
            size = 14.sp,
            weight = FontWeight.SemiBold,
            color = if (accent) palette.accent else palette.ink,
        )
    }
}

/** A tappable settings row: label on the left, optional value text and chevron on the right. */
@Composable
fun GlassLinkRow(
    label: String,
    onClick: () -> Unit,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    glyph: EglsGlyph? = null,
    enabled: Boolean = true,
    value: String? = null,
) {
    val palette = Egls.palette
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Row(
        modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = if (enabled) 1f else 0.42f }
            .clip(RoundedCornerShape(16.dp))
            .background(if (pressed) palette.accent.copy(alpha = 0.10f) else Color.Transparent)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (glyph != null) {
            Glyph(glyph, palette.dim, side = 18.dp)
            Spacer(Modifier.width(12.dp))
        }
        Txt(label, Modifier.weight(1f), size = 15.sp, weight = FontWeight.Medium)
        if (value != null) {
            Txt(value, size = 13.sp, weight = FontWeight.SemiBold, color = palette.accent, maxLines = 1)
            Spacer(Modifier.width(8.dp))
        }
        Glyph(EglsGlyph.PLAY, palette.dim.copy(alpha = 0.55f), side = 13.dp)
    }
}

// ---------------------------------------------------------------------------
// Controls
// ---------------------------------------------------------------------------

/** Label + switch row, one line, no description. */
@Composable
fun GlassSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Txt(label, Modifier.weight(1f), size = 15.sp, weight = FontWeight.Medium)
        GlassSwitch(checked = checked, onCheckedChange = onCheckedChange, backdrop = backdrop)
    }
}

/**
 * Liquid glass switch, ported from AndroidLiquidGlass' `LiquidToggle`:
 * a 64x28 track with a 40x24 glass thumb. Pressing the thumb inflates it
 * (1.5x) and shows a chromatic-aberration lens plus ambient highlight and
 * inner shadow; dragging it stretches the liquid through the track.
 */
@Composable
fun GlassSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
) {
    val palette = Egls.palette
    val isLightTheme = !palette.dark
    // 开关沿用上游 LiquidToggle 的 iOS 绿（浅色 #34C759 / 深色 #30D158）。
    val accentColor = if (isLightTheme) Color(0xFF34C759) else Color(0xFF30D158)
    // 关闭态不再用灰漆，改成一层薄薄的玻璃：白色 12% / 黑色 8%，下面能看到气泡背景。
    val trackColor = if (isLightTheme) Color(0xFF0B1220).copy(0.10f) else Color.White.copy(0.12f)
    val trackBorder = if (isLightTheme) Color(0x1F0B1220) else Color(0x26FFFFFF)

    val density = LocalDensity.current
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val dragWidth = with(density) { 20.dp.toPx() }
    val animationScope = rememberCoroutineScope()
    var didDrag by remember { mutableStateOf(false) }
    var fraction by remember { mutableFloatStateOf(if (checked) 1f else 0f) }
    val dampedDragAnimation = remember(animationScope) {
        DampedDragAnimation(
            animationScope = animationScope,
            initialValue = fraction,
            valueRange = 0f..1f,
            visibilityThreshold = 0.001f,
            initialScale = 1f,
            pressedScale = 1.5f,
            onDragStarted = {},
            onDragStopped = {
                if (didDrag) {
                    fraction = if (targetValue >= 0.5f) 1f else 0f
                    onCheckedChange(fraction == 1f)
                    didDrag = false
                } else {
                    fraction = if (checked) 0f else 1f
                    onCheckedChange(fraction == 1f)
                }
            },
            onDrag = { _, dragAmount ->
                if (!didDrag) {
                    didDrag = dragAmount.x != 0f
                }
                val delta = dragAmount.x / dragWidth
                fraction = if (isLtr) {
                    (fraction + delta).fastCoerceIn(0f, 1f)
                } else {
                    (fraction - delta).fastCoerceIn(0f, 1f)
                }
            },
        )
    }
    LaunchedEffect(dampedDragAnimation) {
        snapshotFlow { fraction }.collectLatest { value ->
            dampedDragAnimation.updateValue(value)
        }
    }
    LaunchedEffect(checked) {
        snapshotFlow { checked }.collectLatest { isSelected ->
            val target = if (isSelected) 1f else 0f
            if (target != fraction) {
                fraction = target
                dampedDragAnimation.animateToValue(target)
            }
        }
    }

    val trackBackdrop = rememberLayerBackdrop()

    Box(modifier, contentAlignment = Alignment.CenterStart) {
        // Track: the pill that fills with the theme accent when on.
        Box(
            Modifier
                .layerBackdrop(trackBackdrop)
                .clip(Capsule())
                .clickable(
                    interactionSource = null,
                    indication = null,
                    role = Role.Switch,
                ) { onCheckedChange(!checked) }
                .drawBehind {
                    val value = dampedDragAnimation.value
                    drawRect(lerp(trackColor, accentColor, value))
                    // Hairline edge keeps the glass track readable on any wallpaper.
                    if (value < 1f) {
                        drawRect(trackBorder, style = Stroke(width = 1.dp.toPx()))
                    }
                }
                .size(64.dp, 28.dp),
        )
        // Thumb: refracts the track layer underneath so it looks like a drop
        // of liquid sitting on the switch.
        Box(
            Modifier
                .graphicsLayer {
                    val value = dampedDragAnimation.value
                    val padding = 2.dp.toPx()
                    translationX = if (isLtr) {
                        lerp(padding, padding + dragWidth, value)
                    } else {
                        lerp(-padding, -(padding + dragWidth), value)
                    }
                }
                .semantics { role = Role.Switch }
                .then(dampedDragAnimation.modifier)
                .drawBackdrop(
                    backdrop = rememberCombinedBackdrop(
                        backdrop,
                        rememberBackdrop(trackBackdrop) { drawBackdrop ->
                            val progress = dampedDragAnimation.pressProgress
                            val scaleX = lerp(2f / 3f, 0.75f, progress)
                            val scaleY = lerp(0f, 0.75f, progress)
                            scale(scaleX, scaleY) {
                                drawBackdrop()
                            }
                        },
                    ),
                    shape = { Capsule() },
                    effects = {
                        val progress = dampedDragAnimation.pressProgress
                        blur(8.dp.toPx() * (1f - progress))
                        lens(
                            5.dp.toPx() * progress,
                            10.dp.toPx() * progress,
                            chromaticAberration = true,
                        )
                    },
                    highlight = {
                        val progress = dampedDragAnimation.pressProgress
                        Highlight.Ambient.copy(
                            width = Highlight.Ambient.width / 1.5f,
                            blurRadius = Highlight.Ambient.blurRadius / 1.5f,
                            alpha = progress,
                        )
                    },
                    shadow = {
                        Shadow(
                            radius = 4.dp,
                            color = Color.Black.copy(alpha = 0.05f),
                        )
                    },
                    innerShadow = {
                        val progress = dampedDragAnimation.pressProgress
                        InnerShadow(
                            radius = 4.dp * progress,
                            alpha = progress,
                        )
                    },
                    layerBlock = {
                        scaleX = dampedDragAnimation.scaleX
                        scaleY = dampedDragAnimation.scaleY
                        val velocity = dampedDragAnimation.velocity / 50f
                        scaleX /= 1f - (velocity * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                        scaleY *= 1f - (velocity * 0.25f).fastCoerceIn(-0.2f, 0.2f)
                    },
                    onDrawSurface = {
                        val progress = dampedDragAnimation.pressProgress
                        drawRect(Color.White.copy(alpha = 1f - progress))
                    },
                )
                .size(40.dp, 24.dp),
        )
    }
}

/** Label + slider + current value, one line group, no description. */
@Composable
fun GlassSliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    backdrop: Backdrop,
    valueText: String,
    modifier: Modifier = Modifier,
) {
    val palette = Egls.palette
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt(label, Modifier.weight(1f), size = 15.sp, weight = FontWeight.Medium)
            Txt(valueText, size = 14.sp, weight = FontWeight.Bold, color = palette.accent)
        }
        Spacer(Modifier.height(4.dp))
        GlassSlider(value = value, onValueChange = onValueChange, range = range, backdrop = backdrop)
    }
}

/**
 * Liquid glass slider, ported from AndroidLiquidGlass' `LiquidSlider`.
 *
 * The thumb is a 40x24 glass pill that inflates to 1.5x while pressed, picks
 * up a chromatic aberration lens and stretches with its velocity. The whole
 * 44dp lane accepts a tap (touch friendly), a drag starts from the thumb.
 */
@Composable
fun GlassSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    range: ClosedFloatingPointRange<Float>,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
) {
    val palette = Egls.palette
    val isLightTheme = !palette.dark
    val accentColor = palette.accent // 中性强调色（EGLS 1.2.2 起不再使用蓝色）
    val trackColor = if (isLightTheme) Color(0xFF787878).copy(0.2f) else Color(0xFF787880).copy(0.36f)

    val trackBackdrop = rememberLayerBackdrop()
    // States read inside snapshotFlow / gesture lambdas.
    val valueState = rememberUpdatedState(value)
    val onValueChangeState = rememberUpdatedState(onValueChange)

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(44.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        val trackWidth = constraints.maxWidth
        val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
        val animationScope = rememberCoroutineScope()
        var didDrag by remember { mutableStateOf(false) }
        val dampedDragAnimation = remember(animationScope) {
            DampedDragAnimation(
                animationScope = animationScope,
                initialValue = value,
                valueRange = range,
                visibilityThreshold = 0.01f,
                initialScale = 1f,
                pressedScale = 1.5f,
                onDragStarted = {},
                onDragStopped = {
                    if (didDrag) {
                        onValueChangeState.value(targetValue)
                    }
                },
                onDrag = { _, dragAmount ->
                    if (!didDrag) {
                        didDrag = dragAmount.x != 0f
                    }
                    val delta = (range.endInclusive - range.start) * (dragAmount.x / trackWidth)
                    onValueChangeState.value(
                        if (isLtr) (targetValue + delta).coerceIn(range)
                        else (targetValue - delta).coerceIn(range),
                    )
                },
            )
        }
        LaunchedEffect(dampedDragAnimation) {
            snapshotFlow { valueState.value }
                .collectLatest { latest ->
                    if (dampedDragAnimation.targetValue != latest) {
                        dampedDragAnimation.updateValue(latest)
                    }
                }
        }

        // Touch-friendly tap lane: a tap anywhere on the slider jumps there.
        Box(
            Modifier
                .matchParentSize()
                .pointerInput(animationScope, range) {
                    detectTapGestures { position ->
                        val fraction = (position.x / size.width).coerceIn(0f, 1f)
                        val delta = (range.endInclusive - range.start) * fraction
                        val target = (if (isLtr) range.start + delta else range.endInclusive - delta)
                            .coerceIn(range)
                        dampedDragAnimation.animateToValue(target)
                        onValueChangeState.value(target)
                    }
                },
        )

        // Track and the accent fill (the fill is a layer backdrop for the thumb).
        Box(Modifier.layerBackdrop(trackBackdrop)) {
            Box(
                Modifier
                    .clip(Capsule())
                    .background(trackColor)
                    .height(6.dp)
                    .fillMaxWidth(),
            )
            Box(
                Modifier
                    .clip(Capsule())
                    .background(accentColor)
                    .height(6.dp)
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        val width = (constraints.maxWidth * dampedDragAnimation.progress).fastRoundToInt()
                        layout(width, placeable.height) {
                            placeable.place(0, 0)
                        }
                    },
            )
        }

        // Thumb: inflated glass pill that refracts the accent fill below it.
        Box(
            Modifier
                .graphicsLayer {
                    translationX = (-size.width / 2f + trackWidth * dampedDragAnimation.progress)
                        .fastCoerceIn(-size.width / 4f, trackWidth - size.width * 3f / 4f) *
                        if (isLtr) 1f else -1f
                }
                .then(dampedDragAnimation.modifier)
                .drawBackdrop(
                    backdrop = rememberCombinedBackdrop(
                        backdrop,
                        rememberBackdrop(trackBackdrop) { drawBackdrop ->
                            val progress = dampedDragAnimation.pressProgress
                            val scaleX = lerp(2f / 3f, 1f, progress)
                            val scaleY = lerp(0f, 1f, progress)
                            scale(scaleX, scaleY) {
                                drawBackdrop()
                            }
                        },
                    ),
                    shape = { Capsule() },
                    effects = {
                        val progress = dampedDragAnimation.pressProgress
                        blur(8.dp.toPx() * (1f - progress))
                        lens(
                            10.dp.toPx() * progress,
                            14.dp.toPx() * progress,
                            chromaticAberration = true,
                        )
                    },
                    highlight = {
                        val progress = dampedDragAnimation.pressProgress
                        Highlight.Ambient.copy(
                            width = Highlight.Ambient.width / 1.5f,
                            blurRadius = Highlight.Ambient.blurRadius / 1.5f,
                            alpha = progress,
                        )
                    },
                    shadow = {
                        Shadow(
                            radius = 4.dp,
                            color = Color.Black.copy(alpha = 0.05f),
                        )
                    },
                    innerShadow = {
                        val progress = dampedDragAnimation.pressProgress
                        InnerShadow(
                            radius = 4.dp * progress,
                            alpha = progress,
                        )
                    },
                    layerBlock = {
                        scaleX = dampedDragAnimation.scaleX
                        scaleY = dampedDragAnimation.scaleY
                        val velocity = dampedDragAnimation.velocity / 10f
                        scaleX /= 1f - (velocity * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                        scaleY *= 1f - (velocity * 0.25f).fastCoerceIn(-0.2f, 0.2f)
                    },
                    onDrawSurface = {
                        val progress = dampedDragAnimation.pressProgress
                        drawRect(Color.White.copy(alpha = 1f - progress))
                    },
                )
                .size(40.dp, 24.dp),
        )
    }
}

/** Slim progress bar; pass permille 0..1000 or `indeterminate = true`. */
@Composable
fun GlassProgress(permille: Int, indeterminate: Boolean, modifier: Modifier = Modifier) {
    val palette = Egls.palette
    val transition = rememberInfiniteTransition(label = "glass-progress")
    val animated by transition.animateFloat(
        initialValue = 0.12f,
        targetValue = 0.86f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "glass-progress-value",
    )
    val fraction = if (indeterminate) animated else (permille / 1000f).coerceIn(0.02f, 1f)
    Box(
        modifier
            .fillMaxWidth()
            .height(7.dp)
            .clip(Capsule())
            .background(palette.track)
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction)
                .fillMaxHeight()
                .clip(Capsule())
                .background(palette.accent) // 纯色（不再使用渐变色）
        )
    }
}

/** Hairline separator inside glass groups. */
@Composable
fun GlassDivider(modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp)
            .height(1.dp)
            .background(Egls.palette.glassBorder)
    )
}

/** Small uppercase section caption. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Txt(
        text,
        modifier.padding(start = 6.dp, bottom = 8.dp),
        size = 12.sp,
        weight = FontWeight.SemiBold,
        color = Egls.palette.dim,
    )
}

// ---------------------------------------------------------------------------
// Material-style floating action button
// ---------------------------------------------------------------------------

/**
 * Classic Material floating action button: solid accent circle, elevation
 * shadow, white glyph and a press-in animation. The shadow follows the theme
 * so it reads correctly on both light and dark backdrops.
 */
@Composable
fun EglsFab(
    glyph: EglsGlyph,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 62.dp,
    enabled: Boolean = true,
) {
    val palette = Egls.palette
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
        label = "fab-scale",
    )
    val elevation by animateDpAsState(
        targetValue = if (pressed) 4.dp else 12.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "fab-elevation",
    )
    Box(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.40f
            }
            .size(size)
            .shadow(elevation, CircleShape, clip = false)
            .clip(CircleShape)
            .background(palette.accent) // 经典 MD FAB：纯色强调色（去渐变）
            .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        // 中性强调色：深色模式下 FAB 是浅灰白，图标要用深色才看得清。
        val onAccent = if (palette.dark) Color(0xFF0C0C0E) else Color.White
        Glyph(glyph, onAccent, side = size * 0.42f)
    }
}

// ---------------------------------------------------------------------------
// Navigation bar — 1:1 port of AndroidLiquidGlass' LiquidBottomTabs
// ---------------------------------------------------------------------------

/** Scale applied to the tab content while the bar's thumb is pressed (1 → 1.2). */
private val LocalLiquidTabScale = staticCompositionLocalOf { { 1f } }

/**
 * Row item for the liquid bottom bar: takes an equal share of the width,
 * fills the bar height and scales with [LocalLiquidTabScale].
 */
@Composable
private fun RowScope.LiquidTab(
    onClick: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scale = LocalLiquidTabScale.current
    Column(
        Modifier
            .clip(Capsule())
            .clickable(
                interactionSource = null,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .fillMaxHeight()
            .weight(1f)
            .graphicsLayer {
                val current = scale()
                scaleX = current
                scaleY = current
            },
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

/**
 * Icon-only liquid glass navigation bar.
 *
 * A faithful port of AndroidLiquidGlass' `LiquidBottomTabs` catalog component:
 *
 *  - a 64dp frosted capsule (vibrancy + 8dp blur + 24dp lens) that swells when
 *    the bar is pressed;
 *  - the selected icon is drawn through a second, accent-tinted glass capsule
 *    (the "thumb") that travels between tabs, refracting the tinted icon with
 *    chromatic aberration, a bright highlight, a drop shadow and an inner shadow;
 *  - dragging the thumb feels damped and rubbery (velocity squash & stretch),
 *    rubber-bands the whole panel, and snaps to the nearest tab on release;
 *  - a radial interactive highlight follows the finger while pressing.
 *
 * Tapping a tab still selects it immediately (accessibility: Role.Tab).
 */
@Composable
fun GlassNavBar(
    backdrop: Backdrop,
    glyphs: List<EglsGlyph>,
    current: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = Egls.palette
    val containerColor = if (!palette.dark) Color(0xFFFFFFFF).copy(0.72f) else Color(0xFF23232B).copy(0.72f)
    val contentColor = if (!palette.dark) Color.Black else Color.White
    var dragX by remember { mutableFloatStateOf(0f) }
    Row(
        modifier
            .pointerInput(glyphs.size) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        val step = size.width / glyphs.size
                        val target = (current + if (dragX > step / 2) 1 else if (dragX < -step / 2) -1 else 0)
                            .coerceIn(0, glyphs.lastIndex)
                        dragX = 0f
                        onSelect(target)
                    },
                ) { _, amount -> dragX += amount }
            }
            .drawBackdrop(
                backdrop = backdrop,
                shape = { Capsule() },
                effects = { vibrancy(); blur(32f.dp.toPx()) },
                onDrawSurface = { drawRect(containerColor) },
            )
            .height(64.dp)
            .fillMaxWidth()
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        glyphs.forEachIndexed { index, glyph ->
            LiquidTab(onClick = { onSelect(index) }) {
                Glyph(
                    glyph,
                    if (index == current) contentColor else contentColor.copy(alpha = 0.45f),
                    side = 25.dp,
                )
            }
        }
    }
}
@Composable
fun StatusPill(text: String, modifier: Modifier = Modifier, emphasize: Boolean = false) {
    val palette = Egls.palette
    val color = if (emphasize) palette.accent else palette.dim
    Row(
        modifier
            .clip(Capsule())
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Txt(text, size = 11.sp, weight = FontWeight.SemiBold, color = color)
    }
}

/** Row of two equal-weight buttons. */
@Composable
fun GlassButtonRow(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), content = content)
}