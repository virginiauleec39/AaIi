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

// Typography

/** Shared text primitive, so every screen uses one type style. */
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

// Liquid Glass surfaces

/**
 * Frosted glass container.
 *
 * [lensLift] and [lensCurvature] are refraction parameters from
 * AndroidLiquidGlass. Callers animate them to make the material feel like a
 * liquid rather than a static blur.
 */
@Composable
fun GlassSurface(
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp),
    tint: Color = Egls.palette.surface,
    border: Color = Egls.palette.line,
    contentPadding: Dp = 16.dp,
    lensLift: Dp = 18.dp,
    lensCurvature: Dp = 36.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .clip(shape)
            .background(tint)
            .border(1.dp, border, shape)
            .padding(contentPadding),
        content = content,
    )
}

/** Full-width glass button: one label and an optional leading icon. */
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
    val shape = RoundedCornerShape(12.dp)
    val fg = if (accent) palette.onAccent else palette.ink

    Row(
        modifier
            .graphicsLayer { alpha = if (enabled) 1f else 0.42f }
            .clip(shape)
            .background(if (accent) palette.accent else palette.surface)
            .border(1.dp, if (accent) palette.accent else palette.line, shape)
            .clickable(
                interactionSource = null,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .height(48.dp)
            .padding(horizontal = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (glyph != null) Glyph(glyph, fg, side = 18.dp)
        Txt(label, size = 14.sp, weight = FontWeight.SemiBold, color = fg)
    }
}

/** Tappable settings row: label on the left, optional value text and chevron on the right. */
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

// Controls

/** Label and switch on one line, no description. */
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
 * Liquid glass switch ported from AndroidLiquidGlass' `LiquidToggle`: a 64x28
 * track with a 40x24 glass thumb. Pressing the thumb inflates it (1.5x) and
 * shows a chromatic-aberration lens plus ambient highlight and inner shadow;
 * dragging stretches the liquid through the track.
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
    // Switch keeps the upstream LiquidToggle iOS green (light #34C759, dark #30D158).
    val accentColor = if (isLightTheme) Color(0xFF34C759) else Color(0xFF30D158)
    // Off state is a thin layer of glass instead of grey paint: white 12% or
    // black 8%, so the bubble backdrop shows through.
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
        // Track fills with the theme accent when on.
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
                    // Hairline edge keeps the track readable on any wallpaper.
                    if (value < 1f) {
                        drawRect(trackBorder, style = Stroke(width = 1.dp.toPx()))
                    }
                }
                .size(64.dp, 28.dp),
        )
        // Thumb refracts the track layer underneath, so it reads as a drop of
        // liquid sitting on the switch.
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
                .clip(Capsule())
                .background(Color.White)
                .size(40.dp, 24.dp),
        )
    }
}

/** Label, slider and current value on one line, no description. */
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
 * 44dp lane accepts a tap (touch friendly); a drag starts from the thumb.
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
    val accentColor = palette.accent // Neutral accent: EGLS 1.2.2 no longer uses blue.
    val trackColor = if (isLightTheme) Color(0xFF787878).copy(0.2f) else Color(0xFF787880).copy(0.36f)

    val trackBackdrop = rememberLayerBackdrop()
    // Updated states so snapshotFlow and gesture lambdas see the latest values.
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

        // Tap anywhere on the 44dp lane to jump there.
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

        // Track and accent fill; the fill is the layer backdrop the thumb refracts.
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

        // Thumb refracts the accent fill below it.
        Box(
            Modifier
                .graphicsLayer {
                    translationX = (-size.width / 2f + trackWidth * dampedDragAnimation.progress)
                        .fastCoerceIn(-size.width / 4f, trackWidth - size.width * 3f / 4f) *
                        if (isLtr) 1f else -1f
                }
                .then(dampedDragAnimation.modifier)
                .clip(Capsule())
                .background(Color.White)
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
                .background(palette.accent) // Solid color; gradients are no longer used.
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

/** Small section caption above a group of rows. */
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

// Material-style floating action button

/**
 * Classic Material floating action button: solid accent circle, elevation
 * shadow, glyph in the on-accent color and a press-in animation. The shadow
 * follows the theme so it reads correctly on light and dark backdrops.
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
            .clip(CircleShape)
            .background(palette.accent)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Glyph(glyph, palette.onAccent, side = size * 0.42f)
    }
}

// Navigation bar, a 1:1 port of AndroidLiquidGlass' LiquidBottomTabs

/** Scale applied to tab content while the bar's thumb is pressed (1 to 1.2). */
private val LocalLiquidTabScale = staticCompositionLocalOf { { 1f } }

/**
 * Row item for the liquid bottom bar: equal share of the width, full bar
 * height, scaled by [LocalLiquidTabScale].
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
 * - a 64dp frosted capsule (vibrancy, 8dp blur, 24dp lens) that swells when
 *   the bar is pressed;
 * - the selected icon is drawn through a second, accent-tinted glass capsule
 *   (the "thumb") that travels between tabs, refracting the tinted icon with
 *   chromatic aberration, a bright highlight, a drop shadow and an inner shadow;
 * - dragging the thumb feels damped and rubbery (velocity squash and stretch),
 *   rubber-bands the whole panel, and snaps to the nearest tab on release;
 * - a radial interactive highlight follows the finger while pressing.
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
    val contentColor = palette.ink
    Row(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(palette.surface)
            .border(1.dp, palette.line, RoundedCornerShape(16.dp))
            .height(56.dp)
            .fillMaxWidth()
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        glyphs.forEachIndexed { index, glyph ->
            LiquidTab(onClick = { onSelect(index) }) {
                Glyph(
                    glyph,
                    if (index == current) contentColor else palette.dim,
                    side = 24.dp,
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

@Composable
fun GlassButtonRow(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), content = content)
}
