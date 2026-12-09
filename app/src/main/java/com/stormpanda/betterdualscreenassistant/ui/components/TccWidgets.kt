package com.stormpanda.betterdualscreenassistant.ui.components

import android.view.KeyEvent
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import com.stormpanda.betterdualscreenassistant.R
import com.stormpanda.betterdualscreenassistant.ui.theme.LocalOverlayBackdropSpec
import com.stormpanda.betterdualscreenassistant.ui.theme.LocalOverlayViewport
import com.stormpanda.betterdualscreenassistant.ui.theme.LocalTccColors
import com.stormpanda.betterdualscreenassistant.ui.theme.LocalTccLookSpec
import com.stormpanda.betterdualscreenassistant.ui.theme.TccColorPalette
import com.stormpanda.betterdualscreenassistant.ui.theme.TccLookSpec
import com.stormpanda.betterdualscreenassistant.ui.theme.aynDp
import com.stormpanda.betterdualscreenassistant.ui.theme.lerpDp
import com.stormpanda.betterdualscreenassistant.ui.theme.resolveResponsiveDialogWidthDp
import com.stormpanda.betterdualscreenassistant.ui.theme.retroidContentOnAccent
import com.stormpanda.betterdualscreenassistant.ui.theme.tccDisplayTextStyle
import com.stormpanda.betterdualscreenassistant.ui.theme.tccDrawable
import com.stormpanda.betterdualscreenassistant.ui.theme.tccTextStyle
import kotlin.math.min as mathMin
import kotlin.math.roundToInt

/**
 * Crisp 1-step 90-degree inward corner cutout [Shape] matching Stock Retroid's `O0/a.java`
 * (`TccButtonView`, `120 FPS MODE` badge, and dialog checkboxes).
 */
class PixelCornerCutShape(private val cutSize: Dp) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        val w = size.width
        val h = size.height
        val rawCut = with(density) { cutSize.toPx() }
        val cut = rawCut.coerceIn(0f, mathMin(w, h) * 0.35f).roundToInt().toFloat()
        if (cut < 1f) {
            return Outline.Rectangle(Rect(0f, 0f, w, h))
        }
        val path = Path().apply {
            moveTo(cut, 0f)
            lineTo(w - cut, 0f)
            lineTo(w - cut, cut)
            lineTo(w, cut)
            lineTo(w, h - cut)
            lineTo(w - cut, h - cut)
            lineTo(w - cut, h)
            lineTo(cut, h)
            lineTo(cut, h - cut)
            lineTo(0f, h - cut)
            lineTo(0f, cut)
            lineTo(cut, cut)
            close()
        }
        return Outline.Generic(path)
    }
}

/**
 * Crisp 2-step pixel-notched corner [Shape] matching Retroid's `PIXEL_NOTCHED` (`sliding/h.java`,
 * `P0/c.java`) geometry so `.clip(...)` and `.border(...)` render sharp stepped pixel corners
 * across every theme palette.
 */
class PixelNotchedShape(private val notchSize: Dp) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        val w = size.width
        val h = size.height
        val rawNotch = with(density) { notchSize.toPx() }
        val n = rawNotch.coerceIn(0f, mathMin(w, h) * 0.35f)
        if (n < 1f) {
            return Outline.Rectangle(Rect(0f, 0f, w, h))
        }
        val step = (n * 0.5f).roundToInt().coerceAtLeast(1).toFloat()
        val inset = step * 2f
        val path = Path().apply {
            // Top edge (left -> right)
            moveTo(inset, 0f)
            lineTo(w - inset, 0f)
            // Top-right 2-step pixel notch
            lineTo(w - inset, step)
            lineTo(w - step, step)
            lineTo(w - step, inset)
            lineTo(w, inset)
            // Right edge
            lineTo(w, h - inset)
            // Bottom-right 2-step pixel notch
            lineTo(w - step, h - inset)
            lineTo(w - step, h - step)
            lineTo(w - inset, h - step)
            lineTo(w - inset, h)
            // Bottom edge
            lineTo(inset, h)
            // Bottom-left 2-step pixel notch
            lineTo(inset, h - step)
            lineTo(step, h - step)
            lineTo(step, h - inset)
            lineTo(0f, h - inset)
            // Left edge
            lineTo(0f, inset)
            // Top-left 2-step pixel notch
            lineTo(step, inset)
            lineTo(step, step)
            lineTo(inset, step)
            close()
        }
        return Outline.Generic(path)
    }
}

fun tccTileIconTint(
    colors: TccColorPalette,
    isRetroidLook: Boolean,
    selected: Boolean,
    highlighted: Boolean = false
): Color = when {
    selected -> when {
        isRetroidLook -> colors.retroidContentOnAccent()
        colors.isMegingiardStyle -> colors.onAccent
        colors.isDark -> Color.White
        else -> colors.primary
    }
    highlighted -> colors.primary
    else -> colors.secondary
}

fun Modifier.tccTileBackground(
    colors: TccColorPalette,
    isRetroidLook: Boolean,
    selected: Boolean
): Modifier = when {
    isRetroidLook -> background(if (selected) colors.accent else colors.fifth)
    selected && colors.isMegingiardStyle -> background(colors.accent)
    selected && colors.isDark -> background(Color(0xFF272727)).background(
        Brush.verticalGradient(
            0.0f to Color.Transparent,
            0.5f to Color(0x1A9E21BE),
            1.0f to Color(0x66AB24CE)
        )
    )
    selected -> background(Color(0xFFD0D0D0))
    else -> background(colors.fifth)
}

internal fun TccLookSpec.dialogDividerPadding(): Dp =
    if (isRetroid) 28.dp else aynDp(16f)

enum class TccTileVariant {
    MODE,
    QUICK_SETTING,
    NAV_BAR
}

/**
 * Unified, look-driven tile button replicating `TCCButtonView` across both AYN Smooth and
 * Retroid Pixel UI looks in the shared `720dp` canonical coordinate space.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TccButton(
    label: String,
    @DrawableRes iconRes: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: TccTileVariant = TccTileVariant.QUICK_SETTING,
    maxLabelWidth: Dp? = null,
    onLongClick: (() -> Unit)? = null,
    iconBitmap: ImageBitmap? = null,
    enabled: Boolean = true
) {
    val colors = LocalTccColors.current
    val lookSpec = LocalTccLookSpec.current
    val isRetroid = lookSpec.isRetroid
    val tileSpec = lookSpec.tile
    val labelStyle = tccTextStyle()
    var isFocused by remember { mutableStateOf(false) }
    var longPressConsumed by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }

    val iconTint = tccTileIconTint(colors, isRetroid, selected)
    val textColor = if (selected) colors.primary else colors.secondary

    val isCompact = variant == TccTileVariant.NAV_BAR
    val tileBoxSize = when (variant) {
        TccTileVariant.MODE -> tileSpec.modeTileSize
        TccTileVariant.QUICK_SETTING -> tileSpec.qsTileSize
        TccTileVariant.NAV_BAR -> tileSpec.navTileSize
    }
    val defaultLabelWidth = when (variant) {
        TccTileVariant.MODE -> tileSpec.modeLabelWidth
        TccTileVariant.QUICK_SETTING -> tileSpec.qsLabelWidth
        TccTileVariant.NAV_BAR -> tileSpec.navLabelWidth
    }
    val columnWidth = if (maxLabelWidth != null) {
        min(defaultLabelWidth, maxLabelWidth)
    } else {
        defaultLabelWidth
    }
    val iconBoxSize = tileBoxSize * tileSpec.iconSizeRatio
    val topGap = when (variant) {
        TccTileVariant.MODE -> tileSpec.modeTopGap
        TccTileVariant.QUICK_SETTING -> tileSpec.topGap
        TccTileVariant.NAV_BAR -> tileSpec.compactTopGap
    }
    val labelTopGap = when (variant) {
        TccTileVariant.MODE -> tileSpec.modeLabelTopGap
        TccTileVariant.QUICK_SETTING -> tileSpec.qsLabelTopGap
        TccTileVariant.NAV_BAR -> tileSpec.compactLabelTopGap
    }
    val titleBoxHeight = when (variant) {
        TccTileVariant.MODE -> tileSpec.modeTitleHeight
        TccTileVariant.QUICK_SETTING -> tileSpec.qsTitleHeight
        TccTileVariant.NAV_BAR -> tileSpec.compactTitleHeight
    }
    val labelFontSize = if (variant == TccTileVariant.MODE) {
        tileSpec.modeLabelFontSize
    } else {
        tileSpec.qsLabelFontSize
    }
    val labelLineHeight = if (variant == TccTileVariant.MODE) {
        tileSpec.modeLabelLineHeight
    } else {
        tileSpec.qsLabelLineHeight
    }
    val outerFocusShape = RoundedCornerShape(if (isRetroid) 10.dp else aynDp(10f))

    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.45f)
            .clip(outerFocusShape)
            .background(if (isFocused) colors.panelBackgroundSelected else Color.Transparent)
            .onFocusChanged { isFocused = it.isFocused }
            .onKeyEvent { event ->
                if (!enabled) return@onKeyEvent false
                val native = event.nativeKeyEvent
                val isConfirmKey = native.keyCode == KeyEvent.KEYCODE_BUTTON_A ||
                    native.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                    native.keyCode == KeyEvent.KEYCODE_ENTER
                if (!isConfirmKey) return@onKeyEvent false
                when (native.action) {
                    KeyEvent.ACTION_DOWN -> {
                        if (onLongClick != null && !longPressConsumed &&
                            (native.isLongPress || native.repeatCount > 0)
                        ) {
                            longPressConsumed = true
                            onLongClick()
                            true
                        } else {
                            false
                        }
                    }
                    KeyEvent.ACTION_UP -> {
                        if (longPressConsumed) {
                            longPressConsumed = false
                        } else {
                            onClick()
                        }
                        true
                    }
                    else -> false
                }
            }
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(
                        enabled = enabled,
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = onClick,
                        onLongClick = onLongClick
                    )
                } else {
                    Modifier.clickable(
                        enabled = enabled,
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = onClick
                    )
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.width(columnWidth),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(topGap))

            Box(
                modifier = Modifier
                    .size(tileBoxSize)
                    .clip(tileSpec.buttonShape)
                    .tccTileBackground(colors, isRetroid, selected),
                contentAlignment = Alignment.Center
            ) {
                val iconPainter = if (iconBitmap != null) {
                    remember(iconBitmap) { BitmapPainter(iconBitmap) }
                } else {
                    painterResource(id = tccDrawable(iconRes))
                }
                Image(
                    painter = iconPainter,
                    contentDescription = label,
                    colorFilter = ColorFilter.tint(iconTint),
                    modifier = Modifier.size(iconBoxSize),
                    contentScale = ContentScale.Fit
                )
            }

            if (labelTopGap > 0.dp) {
                Spacer(modifier = Modifier.height(labelTopGap))
            }

            Box(
                modifier = Modifier
                    .width(columnWidth)
                    .height(titleBoxHeight)
                    .padding(horizontal = if (isRetroid) 2.dp else 1.dp),
                contentAlignment = if (isRetroid && variant == TccTileVariant.QUICK_SETTING) {
                    Alignment.TopCenter
                } else {
                    Alignment.Center
                }
            ) {
                Text(
                    text = label,
                    color = textColor,
                    fontSize = labelFontSize,
                    lineHeight = labelLineHeight,
                    style = labelStyle,
                    fontWeight = FontWeight.Normal,
                    textAlign = TextAlign.Center,
                    maxLines = if (isRetroid && isCompact) 1 else 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

enum class SliderKind {
    BRIGHTNESS,
    VOLUME,
    LED_BRIGHTNESS
}

/**
 * Responsive brightness/volume/LED slider bar driven by [LocalTccLookSpec].
 * Scales vertical track padding proportionally to row height so 3-slider and 4-slider cards
 * maintain balanced track thickness across all screen sizes and UI looks.
 */
@Composable
fun HorizontalSlidingBar(
    label: String,
    progress: Int,
    kind: SliderKind,
    onProgressChange: (newProgress: Int, temporary: Boolean) -> Unit,
    isFillDimmed: Boolean = false,
    isMuted: Boolean = false,
    storedProgress: Int? = null,
    onToggleMute: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = LocalTccColors.current
    val lookSpec = LocalTccLookSpec.current
    val isRetroid = lookSpec.isRetroid
    val sliderSpec = lookSpec.slider
    val labelStyle = tccTextStyle()
    var isFocused by remember { mutableStateOf(false) }
    var dragProgress by remember(progress) { mutableFloatStateOf(progress.toFloat()) }
    var isDragging by remember { mutableStateOf(false) }
    var isPressingMuteZone by remember { mutableStateOf(false) }
    val currentOnProgressChange by rememberUpdatedState(onProgressChange)
    val currentOnToggleMute by rememberUpdatedState(onToggleMute)

    val displayProgress = if (isDragging) dragProgress.roundToInt() else progress
    val effectiveFillDimmed = isFillDimmed && !isDragging
    val effectiveMuted = isMuted && !isDragging

    @DrawableRes
    val rawIconRes = when (kind) {
        SliderKind.BRIGHTNESS -> when {
            effectiveMuted || displayProgress <= 0 -> R.drawable.ic_brightness_muted
            displayProgress > 50 -> R.drawable.ic_brightness_2
            else -> R.drawable.ic_brightness_1
        }
        SliderKind.VOLUME -> when {
            effectiveMuted || displayProgress <= 0 -> R.drawable.ic_volume_0
            displayProgress <= 33 -> R.drawable.ic_volume_1
            displayProgress <= 66 -> R.drawable.ic_volume_2
            else -> R.drawable.ic_volume_3
        }
        SliderKind.LED_BRIGHTNESS -> R.drawable.ic_qs_ambient_light
    }

    val trackBackground = if (isRetroid && !colors.isMegingiardStyle && colors.isDark) {
        Color(0xFF161616)
    } else {
        colors.fifth
    }

    Row(
        modifier = modifier
            .clip(sliderSpec.controlShape)
            .background(if (isFocused) colors.panelBackgroundSelected else Color.Transparent)
            .onFocusChanged { isFocused = it.isFocused }
            .onKeyEvent { event ->
                if (event.nativeKeyEvent.action == KeyEvent.ACTION_UP) {
                    when (event.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BUTTON_L1 -> {
                            val next = (displayProgress - 10).coerceIn(0, 100)
                            currentOnProgressChange(next, false)
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_R1 -> {
                            val next = (displayProgress + 10).coerceIn(0, 100)
                            currentOnProgressChange(next, false)
                            true
                        }
                        KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                            val toggle = currentOnToggleMute
                            if (toggle != null) {
                                toggle()
                                true
                            } else {
                                false
                            }
                        }
                        else -> false
                    }
                } else {
                    false
                }
            }
            .focusable(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .padding(start = sliderSpec.labelStartPadding)
                .width(sliderSpec.labelWidth)
                .then(
                    if (onToggleMute != null) {
                        Modifier.pointerInput(Unit) {
                            detectTapGestures { currentOnToggleMute?.invoke() }
                        }
                    } else {
                        Modifier
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = colors.primary,
                fontSize = sliderSpec.labelFontSize,
                lineHeight = sliderSpec.labelLineHeight,
                style = labelStyle,
                fontWeight = FontWeight.Normal,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            contentAlignment = Alignment.Center
        ) {
            val verticalTrackPad = maxHeight * sliderSpec.trackVerticalPaddingRatio

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        horizontal = sliderSpec.trackHorizontalPadding,
                        vertical = verticalTrackPad
                    )
                    .clip(sliderSpec.trackShape)
                    .background(trackBackground)
            ) {
                val trackWidth = maxWidth
                val trackHeight = maxHeight
                val iconSize = trackHeight * sliderSpec.iconHeightRatio
                val iconZoneWidth = iconSize + sliderSpec.iconStartPadding * 2
                val dividerWidth = 2.dp
                val sliderStartOffset = iconZoneWidth + dividerWidth
                val sliderTrackWidth = (trackWidth - sliderStartOffset).coerceAtLeast(1.dp)
                val density = LocalDensity.current
                val iconZoneWidthPx = with(density) { iconZoneWidth.toPx() }
                val sliderStartOffsetPx = with(density) { sliderStartOffset.toPx() }
                val currentIconZoneWidthPx by rememberUpdatedState(iconZoneWidthPx)
                val currentSliderStartPx by rememberUpdatedState(sliderStartOffsetPx)

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onPress = { offset ->
                                    if (currentOnToggleMute != null && offset.x <= currentIconZoneWidthPx) {
                                        isPressingMuteZone = true
                                        try {
                                            tryAwaitRelease()
                                        } finally {
                                            isPressingMuteZone = false
                                        }
                                    }
                                },
                                onTap = { offset ->
                                    if (size.width <= 0) return@detectTapGestures
                                    val toggle = currentOnToggleMute
                                    if (toggle != null && offset.x <= currentIconZoneWidthPx) {
                                        toggle()
                                        return@detectTapGestures
                                    }
                                    val ratio = if (toggle != null) {
                                        val usableWidth = (size.width.toFloat() - currentSliderStartPx).coerceAtLeast(1f)
                                        ((offset.x - currentSliderStartPx) / usableWidth).coerceIn(0f, 1f)
                                    } else {
                                        (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                    }
                                    val pct = (ratio * 100f).roundToInt()
                                    dragProgress = pct.toFloat()
                                    currentOnProgressChange(pct, false)
                                }
                            )
                        }
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures(
                                onDragStart = { offset ->
                                    if (size.width <= 0) return@detectHorizontalDragGestures
                                    isPressingMuteZone = false
                                    isDragging = true
                                    val ratio = if (currentOnToggleMute != null) {
                                        val usableWidth = (size.width.toFloat() - currentSliderStartPx).coerceAtLeast(1f)
                                        ((offset.x - currentSliderStartPx) / usableWidth).coerceIn(0f, 1f)
                                    } else {
                                        (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                    }
                                    dragProgress = ratio * 100f
                                    currentOnProgressChange(dragProgress.roundToInt(), true)
                                },
                                onHorizontalDrag = { change, _ ->
                                    if (size.width <= 0) return@detectHorizontalDragGestures
                                    change.consume()
                                    val ratio = if (currentOnToggleMute != null) {
                                        val usableWidth = (size.width.toFloat() - currentSliderStartPx).coerceAtLeast(1f)
                                        ((change.position.x - currentSliderStartPx) / usableWidth).coerceIn(0f, 1f)
                                    } else {
                                        (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                                    }
                                    dragProgress = ratio * 100f
                                    currentOnProgressChange(dragProgress.roundToInt(), true)
                                },
                                onDragEnd = {
                                    isDragging = false
                                    currentOnProgressChange(dragProgress.roundToInt(), false)
                                },
                                onDragCancel = {
                                    isDragging = false
                                    currentOnProgressChange(dragProgress.roundToInt(), false)
                                }
                            )
                        }
                ) {
                    val dimmedFillColor = if (isRetroid && !colors.isMegingiardStyle && colors.isDark) {
                        Color(0xFF242424)
                    } else if (colors.isDark) {
                        Color.White.copy(alpha = 0.18f)
                    } else {
                        Color.Black.copy(alpha = 0.10f)
                    }
                    val showStoredBar = !isDragging && effectiveMuted && storedProgress != null && storedProgress > 0
                    val effectiveBarProgress = if (showStoredBar) storedProgress else displayProgress
                    val effectiveBarFraction = (effectiveBarProgress / 100f).coerceIn(0f, 1f)
                    val fillColor = if (effectiveFillDimmed || showStoredBar) dimmedFillColor else colors.sliderFill

                    if (onToggleMute != null) {
                        val isActiveCap = !effectiveMuted && displayProgress > 0
                        Box(
                            modifier = Modifier
                                .padding(start = sliderStartOffset)
                                .width(sliderTrackWidth * effectiveBarFraction)
                                .fillMaxHeight()
                                .background(fillColor)
                        )

                        val sliderIconTint = when {
                            effectiveMuted -> colors.accent
                            isActiveCap && !effectiveFillDimmed && colors.isMegingiardStyle -> {
                                if (isRetroid) colors.retroidContentOnAccent() else colors.onAccent
                            }
                            else -> colors.primary
                        }
                        val capBaseColor = if (isActiveCap) fillColor else Color.Transparent
                        val capOverlayColor = when {
                            isPressingMuteZone -> if (colors.isDark) {
                                Color.White.copy(alpha = 0.14f)
                            } else {
                                Color.Black.copy(alpha = 0.11f)
                            }
                            effectiveMuted -> if (colors.isDark) {
                                Color.White.copy(alpha = 0.06f)
                            } else {
                                Color.Black.copy(alpha = 0.05f)
                            }
                            else -> Color.Transparent
                        }
                        Box(
                            modifier = Modifier
                                .width(iconZoneWidth)
                                .fillMaxHeight()
                                .background(capBaseColor)
                                .background(capOverlayColor),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                painter = painterResource(id = tccDrawable(rawIconRes)),
                                contentDescription = label,
                                colorFilter = ColorFilter.tint(sliderIconTint),
                                modifier = Modifier
                                    .size(iconSize)
                                    .graphicsLayer {
                                        val s = if (isPressingMuteZone) 0.90f else 1f
                                        scaleX = s
                                        scaleY = s
                                    },
                                contentScale = ContentScale.Fit
                            )
                        }

                        val dividerColor = if (isActiveCap && !effectiveFillDimmed) {
                            if (!colors.isDark && !colors.isMegingiardStyle && !isRetroid) {
                                trackBackground
                            } else {
                                colors.panelBackground
                            }
                        } else if (colors.isDark) {
                            colors.primary.copy(alpha = 0.40f).compositeOver(trackBackground)
                        } else {
                            colors.primary.copy(alpha = 0.50f).compositeOver(trackBackground)
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .padding(start = iconZoneWidth)
                                .width(dividerWidth)
                                .fillMaxHeight()
                                .background(dividerColor)
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .width(trackWidth * effectiveBarFraction)
                                .fillMaxHeight()
                                .then(if (isRetroid) Modifier.clip(sliderSpec.trackShape) else Modifier)
                                .background(fillColor)
                        )

                        val sliderIconTint = when {
                            !effectiveFillDimmed && colors.isMegingiardStyle && displayProgress >= 12 -> {
                                if (isRetroid) colors.retroidContentOnAccent() else colors.onAccent
                            }
                            isRetroid && displayProgress <= 0 -> colors.secondary.copy(alpha = 0.75f)
                            else -> colors.primary
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .padding(start = sliderSpec.iconStartPadding),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Image(
                                painter = painterResource(id = tccDrawable(rawIconRes)),
                                contentDescription = label,
                                colorFilter = ColorFilter.tint(sliderIconTint),
                                modifier = Modifier.size(iconSize),
                                contentScale = ContentScale.Fit
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Replicates `CpuTempInfoComponent` & `FanInfoComponent` (`TEMP` / `FAN` telemetry cards),
 * sizing internal typography and icon bounds proportionally to `min(maxWidth, maxHeight)`.
 */
@Composable
fun HardwareInfoComponentCard(
    title: String,
    valueWithUnit: String,
    @DrawableRes iconRes: Int,
    iconTint: Color,
    iconSizeRate: Float = 0.17f,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = LocalTccColors.current
    val lookSpec = LocalTccLookSpec.current
    val backdrop = LocalOverlayBackdropSpec.current
    val isRetroid = lookSpec.isRetroid
    val settingsSpec = lookSpec.settingsTab
    val labelStyle = tccTextStyle()
    val displayStyle = tccDisplayTextStyle()
    val textWeight = if (isRetroid) FontWeight.Normal else FontWeight.Medium
    var isFocused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }

    BoxWithConstraints(
        modifier = modifier
            .clip(lookSpec.panelCardShape)
            .background(
                if (onClick != null && isFocused) {
                    colors.panelBackgroundSelected
                } else {
                    colors.panelBackground.copy(alpha = backdrop.cardAlpha)
                }
            )
            .then(
                if (onClick != null) {
                    Modifier
                        .onFocusChanged { isFocused = it.isFocused }
                        .onKeyEvent { event ->
                            if (event.nativeKeyEvent.action == KeyEvent.ACTION_UP &&
                                (event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_BUTTON_A ||
                                    event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                                    event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_ENTER)
                            ) {
                                onClick()
                                true
                            } else {
                                false
                            }
                        }
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            onClick = onClick
                        )
                } else {
                    Modifier
                }
            )
    ) {
        val density = LocalDensity.current
        val minDim = min(maxWidth, maxHeight)
        val iconSize = minDim * (iconSizeRate * (if (isRetroid) 1.15f else 1.0f))
        val titleSp = with(density) { (minDim * settingsSpec.tempFanTitleScale).toSp() }
        val valueSp = with(density) { (minDim * settingsSpec.tempFanValueScale).toSp() }
        val sideInset = maxWidth * (if (isRetroid) 0.16f else 0.20f)
        val iconTopY = maxHeight * 0.20f

        Image(
            painter = painterResource(id = tccDrawable(iconRes)),
            contentDescription = title,
            colorFilter = ColorFilter.tint(iconTint),
            modifier = Modifier
                .offset(x = sideInset, y = iconTopY)
                .size(iconSize),
            contentScale = ContentScale.Fit
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(maxHeight * 0.60f)
                .padding(end = sideInset),
            contentAlignment = Alignment.CenterEnd
        ) {
            Text(
                text = title,
                color = colors.tertiary,
                fontSize = titleSp,
                style = labelStyle,
                fontWeight = textWeight,
                maxLines = 1
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(maxHeight * 0.60f)
                .align(Alignment.BottomStart)
                .padding(start = sideInset),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(
                text = valueWithUnit,
                color = colors.primary,
                fontSize = valueSp,
                style = displayStyle,
                fontWeight = textWeight,
                maxLines = 1
            )
        }
    }
}

private val RingDecelerateEasing = Easing { fraction ->
    1f - (1f - fraction) * (1f - fraction)
}

internal enum class RingUpdateAction {
    SKIP,
    SNAP,
    ANIMATE
}

/**
 * Decides how [HardwareRingGauge] should transition from [currentFraction] to [targetFraction].
 * Animates on initial ring fill or substantial load steps (`>= 5%`), snaps in a single frame for
 * modest fluctuations (`0.5%..5%`), and skips sub-pixel jitter (`< 0.5%`) to avoid committing
 * continuous 60 Hz animation frames on the secondary display during 120 Hz top-screen gameplay.
 */
internal fun resolveRingUpdateAction(
    currentFraction: Float,
    targetFraction: Float
): RingUpdateAction {
    val delta = kotlin.math.abs(targetFraction - currentFraction)
    if (delta == 0f) return RingUpdateAction.SKIP
    if (delta < 0.005f && kotlin.math.abs(targetFraction) > 0.001f) return RingUpdateAction.SKIP
    val isInitialFill = kotlin.math.abs(currentFraction) < 0.001f && kotlin.math.abs(targetFraction) >= 0.005f
    return if (isInitialFill || delta >= 0.05f) {
        RingUpdateAction.ANIMATE
    } else {
        RingUpdateAction.SNAP
    }
}

/**
 * Replicates `HardwareInfoRingView` (`CPU`, `GPU`, `PWR`, `RAM` circular telemetry gauges),
 * scaling diameter and typography dynamically from `min(maxWidth, maxHeight)`.
 */
@Composable
fun HardwareRingGauge(
    title: String,
    valueText: String,
    unitText: String,
    value: Float,
    minValue: Float,
    maxValue: Float,
    ringColor: Color,
    bidirectional: Boolean = false,
    modifier: Modifier = Modifier
) {
    val colors = LocalTccColors.current
    val lookSpec = LocalTccLookSpec.current
    val isRetroid = lookSpec.isRetroid
    val settingsSpec = lookSpec.settingsTab
    val labelStyle = tccTextStyle()
    val displayStyle = tccDisplayTextStyle()
    val clampedTarget = value.coerceIn(minValue, maxValue)
    val targetFraction = if (!bidirectional) {
        val denom = (maxValue - minValue).coerceAtLeast(0.001f)
        ((clampedTarget - minValue) / denom).coerceIn(0f, 1f)
    } else {
        val median = 0f
        if (clampedTarget > median) {
            ((clampedTarget - median) / (maxValue - median).coerceAtLeast(0.001f)).coerceIn(0f, 1f)
        } else if (clampedTarget < median) {
            -((median - clampedTarget) / (median - minValue).coerceAtLeast(0.001f)).coerceIn(0f, 1f)
        } else {
            0f
        }
    }
    val animatedRingProgress = remember { Animatable(0f) }

    LaunchedEffect(targetFraction) {
        when (resolveRingUpdateAction(animatedRingProgress.value, targetFraction)) {
            RingUpdateAction.ANIMATE -> {
                animatedRingProgress.animateTo(
                    targetValue = targetFraction,
                    animationSpec = tween(
                        durationMillis = 300,
                        easing = RingDecelerateEasing
                    )
                )
            }
            RingUpdateAction.SNAP -> {
                animatedRingProgress.snapTo(targetFraction)
            }
            RingUpdateAction.SKIP -> Unit
        }
    }

    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        val rawSizeDp = min(maxWidth, maxHeight)
        val sizeDp = rawSizeDp * settingsSpec.ringDiameterRatio
        val density = LocalDensity.current
        val titleSp = with(density) { (sizeDp * settingsSpec.ringTitleScale).toSp() }
        val valueSp = with(density) { (sizeDp * settingsSpec.ringValueScale).toSp() }
        val unitSp = with(density) { (sizeDp * settingsSpec.ringUnitScale).toSp() }

        Box(
            modifier = Modifier.size(sizeDp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokeWidth = size.minDimension * 0.055f
                val halfStroke = strokeWidth * 0.5f
                val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
                val topLeft = Offset(halfStroke, halfStroke)

                drawArc(
                    color = colors.fourth,
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )

                val minFraction = if (bidirectional) -1f else 0f
                val sweepAngle = animatedRingProgress.value.coerceIn(minFraction, 1f) * 360f

                if (sweepAngle != 0f) {
                    drawArc(
                        color = ringColor.copy(
                            alpha = if (isRetroid && !colors.isMegingiardStyle) {
                                215f / 255f
                            } else {
                                150f / 255f
                            }
                        ),
                        startAngle = -90f,
                        sweepAngle = sweepAngle,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                    )
                }

                val dotColor = if (colors.isDark && !colors.isMegingiardStyle) Color.White else colors.primary
                drawCircle(
                    color = dotColor,
                    radius = (strokeWidth * 0.85f) * 0.5f,
                    center = Offset(size.width * 0.5f, halfStroke)
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(sizeDp * (if (isRetroid) 0.46f else 0.44f))
                    .align(Alignment.TopCenter),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = title,
                    color = colors.tertiary,
                    fontSize = titleSp,
                    style = labelStyle,
                    fontWeight = FontWeight.Normal,
                    maxLines = 1
                )
            }

            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = valueText,
                    color = colors.primary,
                    fontSize = valueSp,
                    style = displayStyle,
                    fontWeight = FontWeight.Normal,
                    maxLines = 1
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(sizeDp * (if (isRetroid) 0.48f else 0.52f))
                    .align(Alignment.BottomCenter),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = unitText,
                    color = colors.tertiary,
                    fontSize = unitSp,
                    style = labelStyle,
                    fontWeight = FontWeight.Normal,
                    maxLines = 1
                )
            }
        }
    }
}

data class TccDialogOption(
    val id: Int,
    val label: String,
    @param:DrawableRes val iconRes: Int,
    val preserveIconColors: Boolean = false,
    val swatchColors: Pair<Color, Color>? = null,
    val subtitle: String? = null,
    val iconBitmap: ImageBitmap? = null
)

@Composable
fun TccRadioCheckIndicator(
    selected: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalTccColors.current
    val lookSpec = LocalTccLookSpec.current
    if (lookSpec.isRetroid) {
        val boxShape = PixelCornerCutShape(3.dp)
        val uncheckedBg = when {
            colors.isMegingiardStyle -> colors.primaryBackground
            colors.isDark -> Color.Black
            else -> colors.fourth
        }
        Box(
            modifier = modifier
                .clip(boxShape)
                .background(if (selected) colors.accent else uncheckedBg)
                .then(
                    if (!selected && !colors.isDark) {
                        Modifier.border(1.dp, colors.tertiary, boxShape)
                    } else {
                        Modifier
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Image(
                    painter = painterResource(id = R.drawable.rp_ic_dialog_option_check),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(colors.retroidContentOnAccent()),
                    modifier = Modifier.fillMaxSize(0.54f),
                    contentScale = ContentScale.Fit
                )
            }
        }
        return
    }
    Canvas(modifier = modifier) {
        val radius = size.minDimension / 2f
        if (selected) {
            drawCircle(
                color = colors.accent,
                radius = radius
            )
            val path = Path().apply {
                moveTo(size.width * 0.28f, size.height * 0.52f)
                lineTo(size.width * 0.44f, size.height * 0.68f)
                lineTo(size.width * 0.74f, size.height * 0.34f)
            }
            val checkColor = if (colors.isMegingiardStyle) {
                colors.onAccent
            } else {
                Color.White
            }
            drawPath(
                path = path,
                color = checkColor,
                style = Stroke(
                    width = size.minDimension * 0.11f,
                    cap = StrokeCap.Round
                )
            )
        } else {
            drawCircle(
                color = colors.primary,
                radius = radius * 0.9f,
                style = Stroke(width = size.minDimension * 0.08f)
            )
        }
    }
}

/**
 * Responsive modal selection dialog consuming [LocalTccLookSpec] and [LocalOverlayViewport].
 */
@Composable
fun TccOptionDialog(
    title: String,
    options: List<TccDialogOption>,
    selectedId: Int,
    onSelectOption: (Int) -> Unit,
    onDismiss: () -> Unit,
    @DrawableRes titleIconRes: Int? = null,
    titleIconBitmap: ImageBitmap? = null,
    showCustomFanSlider: Boolean = false,
    customFanSpeed: Int = 50,
    onCustomFanSpeedChange: ((Int) -> Unit)? = null,
    accentPresets: List<Color> = emptyList(),
    selectedAccentArgb: Int? = null,
    onSelectAccentColor: ((Color) -> Unit)? = null,
    showOsThemeToggle: Boolean = false,
    injectOsThemeEnabled: Boolean = false,
    onToggleInjectOsTheme: ((Boolean) -> Unit)? = null,
    footerContent: (@Composable () -> Unit)? = null
) {
    val colors = LocalTccColors.current
    val lookSpec = LocalTccLookSpec.current
    val isRetroid = lookSpec.isRetroid
    val dialogSpec = lookSpec.dialog
    val viewport = LocalOverlayViewport.current
    val labelStyle = tccTextStyle()
    val optionFocusRequesters = remember(options.size) {
        List(options.size) { FocusRequester() }
    }

    LaunchedEffect(options.size) {
        val initialIdx = options.indexOfFirst { it.id == selectedId }.takeIf { it >= 0 } ?: 0
        runCatching { optionFocusRequesters.getOrNull(initialIdx)?.requestFocus() }
    }

    val preferredWidth = lerpDp(
        start = dialogSpec.narrowPreferredWidth,
        stop = dialogSpec.widePreferredWidth,
        fraction = viewport.aspectFraction()
    )
    val dialogWidth = resolveResponsiveDialogWidthDp(
        preferredWidth = preferredWidth,
        viewportWidth = viewport.widthDp,
        maxViewportWidthFraction = dialogSpec.maxViewportWidthFraction
    )
    val widthScale = (dialogWidth / preferredWidth.coerceAtLeast(1.dp)).coerceIn(0.65f, 1f)
    val rowHorizontalPad = dialogSpec.rowHorizontalPadding * widthScale
    val dividerHorizontalPad = lookSpec.dialogDividerPadding()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = dialogSpec.backdropDimAlpha))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .width(dialogWidth)
                .heightIn(max = viewport.heightDp * 0.90f)
                .clip(dialogSpec.dialogShape)
                .background(colors.dialogBackground)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .padding(vertical = dialogSpec.verticalPadding),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (isRetroid) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(
                        start = rowHorizontalPad,
                        end = rowHorizontalPad,
                        bottom = dialogSpec.headerBottomPadding
                    )
                ) {
                    if (titleIconBitmap != null || titleIconRes != null) {
                        val headerPainter = if (titleIconBitmap != null) {
                            remember(titleIconBitmap) { BitmapPainter(titleIconBitmap) }
                        } else {
                            painterResource(id = tccDrawable(titleIconRes!!))
                        }
                        Image(
                            painter = headerPainter,
                            contentDescription = null,
                            colorFilter = ColorFilter.tint(colors.primary),
                            modifier = Modifier.size(dialogSpec.headerIconSize)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                    }
                    Text(
                        text = title,
                        color = colors.primary,
                        fontSize = dialogSpec.titleFontSize,
                        style = labelStyle,
                        fontWeight = FontWeight.Normal,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 44.dp * widthScale)
                        .height(1.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    Color.Transparent,
                                    colors.secondary.copy(alpha = 0.45f),
                                    Color.Transparent
                                )
                            )
                        )
                )
                Spacer(modifier = Modifier.height(8.dp))
            } else {
                Text(
                    text = title,
                    color = colors.primary,
                    fontSize = dialogSpec.titleFontSize,
                    style = labelStyle,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(
                        start = rowHorizontalPad,
                        end = rowHorizontalPad,
                        bottom = dialogSpec.headerBottomPadding
                    )
                )
            }

            val optionEndPad = if (isRetroid) 12.dp else aynDp(12f)
            val swatchBorderWidth = if (isRetroid) 1.5.dp else aynDp(1.5f)
            val swatchInnerSize = if (isRetroid) 14.dp else aynDp(9f)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(weight = 1f, fill = false)
                    .heightIn(max = dialogSpec.maxScrollHeight)
                    .verticalScroll(rememberScrollState())
            ) {
                options.forEachIndexed { index, option ->
                    val isSelected = option.id == selectedId
                    var isRowFocused by remember { mutableStateOf(false) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = dialogSpec.rowHeight)
                            .background(if (isRowFocused) colors.panelBackgroundSelected else Color.Transparent)
                            .focusRequester(optionFocusRequesters[index])
                            .onFocusChanged { isRowFocused = it.isFocused }
                            .onKeyEvent { event ->
                                if (event.nativeKeyEvent.action == KeyEvent.ACTION_UP &&
                                    event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_BUTTON_A
                                ) {
                                    onSelectOption(option.id)
                                    true
                                } else {
                                    false
                                }
                            }
                            .clickable { onSelectOption(option.id) }
                            .padding(
                                horizontal = rowHorizontalPad,
                                vertical = if (!option.subtitle.isNullOrBlank()) 6.dp else 0.dp
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = optionEndPad)
                        ) {
                            if (option.swatchColors != null) {
                                val (surfaceSwatch, accentSwatch) = option.swatchColors
                                Box(
                                    modifier = Modifier
                                        .size(dialogSpec.swatchOuterSize)
                                        .clip(dialogSpec.swatchShape)
                                        .background(surfaceSwatch)
                                        .border(swatchBorderWidth, accentSwatch, dialogSpec.swatchShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(swatchInnerSize)
                                            .clip(dialogSpec.swatchShape)
                                            .background(accentSwatch)
                                    )
                                }
                            } else if (option.iconBitmap != null) {
                                Image(
                                    painter = remember(option.iconBitmap) { BitmapPainter(option.iconBitmap) },
                                    contentDescription = option.label,
                                    colorFilter = ColorFilter.tint(colors.primary),
                                    modifier = Modifier.size(dialogSpec.optionIconSize)
                                )
                            } else if (option.iconRes != 0) {
                                val resolvedIcon = if (option.preserveIconColors && !isRetroid) {
                                    option.iconRes
                                } else {
                                    tccDrawable(option.iconRes)
                                }
                                Image(
                                    painter = painterResource(id = resolvedIcon),
                                    contentDescription = option.label,
                                    colorFilter = if (option.preserveIconColors && !isRetroid && colors.isDark) {
                                        null
                                    } else {
                                        ColorFilter.tint(colors.primary)
                                    },
                                    modifier = Modifier.size(dialogSpec.optionIconSize)
                                )
                            }
                            if (option.swatchColors != null || option.iconBitmap != null || option.iconRes != 0) {
                                Spacer(modifier = Modifier.width(dialogSpec.optionIconGap * widthScale))
                            }
                            Column(modifier = Modifier.weight(1f, fill = false)) {
                                Text(
                                    text = option.label,
                                    color = colors.primary,
                                    fontSize = dialogSpec.optionFontSize,
                                    style = labelStyle,
                                    fontWeight = FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (!option.subtitle.isNullOrBlank()) {
                                    Text(
                                        text = option.subtitle,
                                        color = colors.secondary,
                                        fontSize = dialogSpec.optionFontSize * 0.78f,
                                        style = labelStyle,
                                        fontWeight = FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        TccRadioCheckIndicator(
                            selected = isSelected,
                            modifier = Modifier.size(dialogSpec.checkIndicatorSize)
                        )
                    }

                    val hasBelowFooter = (showCustomFanSlider && selectedId == 6) ||
                        accentPresets.isNotEmpty() ||
                        showOsThemeToggle ||
                        footerContent != null
                    val showRowDivider = if (!isRetroid) {
                        index < options.lastIndex || hasBelowFooter
                    } else {
                        index == options.lastIndex && hasBelowFooter
                    }
                    if (showRowDivider) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = dividerHorizontalPad)
                                .height(1.dp)
                                .background(colors.fourth)
                        )
                    }
                }
            }

            if (accentPresets.isNotEmpty() && onSelectAccentColor != null) {
                val accentHorizPad = if (isRetroid) 28.dp else aynDp(18f)
                val accentVertPad = if (isRetroid) 12.dp else aynDp(10f)
                val accentSpacing = if (isRetroid) 12.dp else aynDp(10f)
                val accentSwatchSize = if (isRetroid) 32.dp else aynDp(26f)
                val accentBorderW = if (isRetroid) 2.dp else aynDp(2f)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = accentHorizPad, vertical = accentVertPad)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(accentSpacing),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    accentPresets.forEach { preset ->
                        val isSelectedSwatch = selectedAccentArgb != null &&
                            Color(selectedAccentArgb) == preset
                        var isSwatchFocused by remember { mutableStateOf(false) }
                        Box(
                            modifier = Modifier
                                .size(accentSwatchSize)
                                .clip(dialogSpec.swatchShape)
                                .background(preset)
                                .then(
                                    if (isSelectedSwatch || isSwatchFocused) {
                                        Modifier.border(
                                            accentBorderW,
                                            if (isSwatchFocused) colors.accent else colors.primary,
                                            dialogSpec.swatchShape
                                        )
                                    } else {
                                        Modifier
                                    }
                                )
                                .onFocusChanged { isSwatchFocused = it.isFocused }
                                .onKeyEvent { event ->
                                    if (event.nativeKeyEvent.action == KeyEvent.ACTION_UP &&
                                        event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_BUTTON_A
                                    ) {
                                        onSelectAccentColor(preset)
                                        true
                                    } else {
                                        false
                                    }
                                }
                                .clickable { onSelectAccentColor(preset) }
                        )
                    }
                }
                if (showOsThemeToggle) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = dividerHorizontalPad)
                            .height(1.dp)
                            .background(colors.fourth)
                    )
                }
            }

            if (showOsThemeToggle && onToggleInjectOsTheme != null) {
                TccDialogToggleRow(
                    label = stringResource(R.string.dialog_theme_inject_os_colors),
                    checked = injectOsThemeEnabled,
                    onCheckedChange = onToggleInjectOsTheme
                )
            }

            if (showCustomFanSlider && selectedId == 6) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (isRetroid) 60.dp else aynDp(50f))
                        .padding(horizontal = dialogSpec.toggleRowHorizontalPadding),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Image(
                        painter = painterResource(id = tccDrawable(R.drawable.ic_fan_custom_progress)),
                        contentDescription = stringResource(R.string.dialog_fan_speed_cd),
                        colorFilter = ColorFilter.tint(colors.primary),
                        modifier = Modifier.size(if (isRetroid) 26.dp else aynDp(20f))
                    )
                    Spacer(modifier = Modifier.width(if (isRetroid) 16.dp else aynDp(12f)))
                    Slider(
                        value = customFanSpeed.coerceIn(35, 100).toFloat(),
                        onValueChange = { onCustomFanSpeedChange?.invoke(it.roundToInt()) },
                        valueRange = 35f..100f,
                        modifier = Modifier.weight(1f),
                        colors = SliderDefaults.colors(
                            thumbColor = colors.accent,
                            activeTrackColor = colors.accent,
                            inactiveTrackColor = colors.tertiary
                        )
                    )
                    Spacer(modifier = Modifier.width(if (isRetroid) 10.dp else aynDp(8f)))
                    Text(
                        text = "${customFanSpeed.coerceIn(35, 100)}%",
                        color = colors.primary,
                        fontSize = dialogSpec.toggleFontSize,
                        style = labelStyle,
                        fontWeight = if (isRetroid) FontWeight.Normal else FontWeight.Bold
                    )
                }
            }

            if (footerContent != null) {
                footerContent()
            }
        }
    }
}

@Composable
fun TccDialogToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalTccColors.current
    val lookSpec = LocalTccLookSpec.current
    val isRetroid = lookSpec.isRetroid
    val dialogSpec = lookSpec.dialog
    val labelStyle = tccTextStyle()
    var isFocused by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(dialogSpec.toggleRowHeight)
            .background(if (isFocused) colors.panelBackgroundSelected else Color.Transparent)
            .onFocusChanged { isFocused = it.isFocused }
            .onKeyEvent { event ->
                if (event.nativeKeyEvent.action == KeyEvent.ACTION_UP &&
                    event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_BUTTON_A
                ) {
                    onCheckedChange(!checked)
                    true
                } else {
                    false
                }
            }
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = dialogSpec.toggleRowHorizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            color = colors.primary,
            fontSize = dialogSpec.toggleFontSize,
            style = labelStyle,
            fontWeight = if (isRetroid) FontWeight.Normal else FontWeight.Medium
        )

        val trackColor = if (checked) colors.accent else colors.fourth
        val thumbColor = if (checked) {
            when {
                isRetroid -> colors.retroidContentOnAccent()
                colors.isMegingiardStyle -> colors.onAccent
                else -> Color.White
            }
        } else {
            colors.secondary
        }
        val switchInset = if (isRetroid) 2.dp else aynDp(2f)
        val switchThumbSize = dialogSpec.switchHeight - (switchInset * 2)

        Box(
            modifier = Modifier
                .width(dialogSpec.switchWidth)
                .height(dialogSpec.switchHeight)
                .clip(dialogSpec.switchShape)
                .background(trackColor)
                .then(
                    if (!checked) {
                        Modifier.border(1.dp, colors.tertiary, dialogSpec.switchShape)
                    } else {
                        Modifier
                    }
                )
                .padding(horizontal = switchInset),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .size(switchThumbSize)
                    .clip(dialogSpec.switchThumbShape)
                    .background(thumbColor)
            )
        }
    }
}

@Composable
fun TccDialogCheckboxRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val colors = LocalTccColors.current
    val lookSpec = LocalTccLookSpec.current
    val isRetroid = lookSpec.isRetroid
    val dialogSpec = lookSpec.dialog
    val labelStyle = tccTextStyle()
    val contentAlpha = if (enabled) 1f else 0.42f
    val indicatorSize = if (isRetroid) 26.dp else dialogSpec.checkIndicatorSize
    var isFocused by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(dialogSpec.toggleRowHeight)
            .background(if (enabled && isFocused) colors.panelBackgroundSelected else Color.Transparent)
            .then(
                if (enabled) {
                    Modifier
                        .onFocusChanged { isFocused = it.isFocused }
                        .onKeyEvent { event ->
                            if (event.nativeKeyEvent.action == KeyEvent.ACTION_UP &&
                                event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_BUTTON_A
                            ) {
                                onCheckedChange(!checked)
                                true
                            } else {
                                false
                            }
                        }
                        .clickable { onCheckedChange(!checked) }
                } else {
                    Modifier
                }
            )
            .padding(horizontal = dialogSpec.toggleRowHorizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            color = colors.primary.copy(alpha = contentAlpha),
            fontSize = dialogSpec.toggleFontSize,
            style = labelStyle,
            fontWeight = if (isRetroid) FontWeight.Normal else FontWeight.Medium
        )

        Box(modifier = Modifier.graphicsLayer { alpha = contentAlpha }) {
            TccRadioCheckIndicator(
                selected = checked,
                modifier = Modifier.size(indicatorSize)
            )
        }
    }
}

@Composable
fun TccDialogSegmentedRow(
    label: String,
    segments: List<Pair<Int, String>>,
    selectedId: Int,
    onSelectId: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalTccColors.current
    val lookSpec = LocalTccLookSpec.current
    val isRetroid = lookSpec.isRetroid
    val dialogSpec = lookSpec.dialog
    val labelStyle = tccTextStyle()
    val containerPad = if (isRetroid) 3.dp else aynDp(2f)
    val pillHorizPad = if (isRetroid) 12.dp else aynDp(9f)
    val pillVertPad = if (isRetroid) 5.dp else aynDp(4f)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(dialogSpec.toggleRowHeight)
            .padding(horizontal = dialogSpec.toggleRowHorizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            color = colors.primary,
            fontSize = dialogSpec.toggleFontSize,
            style = labelStyle,
            fontWeight = if (isRetroid) FontWeight.Normal else FontWeight.Medium
        )

        Row(
            modifier = Modifier
                .clip(dialogSpec.segmentedOuterShape)
                .background(colors.fourth)
                .padding(containerPad),
            horizontalArrangement = Arrangement.spacedBy(containerPad),
            verticalAlignment = Alignment.CenterVertically
        ) {
            segments.forEach { (id, segLabel) ->
                val isSelected = selectedId == id
                var isSegFocused by remember { mutableStateOf(false) }
                val pillBg = when {
                    isSelected -> colors.accent
                    isSegFocused -> colors.panelBackgroundSelected
                    else -> Color.Transparent
                }
                val pillFg = if (isSelected) {
                    when {
                        isRetroid -> colors.retroidContentOnAccent()
                        colors.isMegingiardStyle -> colors.onAccent
                        else -> Color.White
                    }
                } else {
                    colors.secondary
                }
                Box(
                    modifier = Modifier
                        .clip(dialogSpec.segmentedInnerShape)
                        .background(pillBg)
                        .then(
                            if (isSegFocused) {
                                Modifier.border(1.dp, colors.accent, dialogSpec.segmentedInnerShape)
                            } else {
                                Modifier
                            }
                        )
                        .onFocusChanged { isSegFocused = it.isFocused }
                        .onKeyEvent { event ->
                            if (event.nativeKeyEvent.action == KeyEvent.ACTION_UP &&
                                event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_BUTTON_A
                            ) {
                                onSelectId(id)
                                true
                            } else {
                                false
                            }
                        }
                        .clickable { onSelectId(id) }
                        .padding(horizontal = pillHorizPad, vertical = pillVertPad),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = segLabel,
                        color = pillFg,
                        fontSize = dialogSpec.segmentedPillFontSize,
                        style = labelStyle,
                        fontWeight = if (isRetroid) FontWeight.Normal else FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
fun TccDialogFpsSelectorRow(
    selectedFps: Int,
    onSelectFps: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val normalized = if (selectedFps <= 30) 30 else 60
    TccDialogSegmentedRow(
        label = stringResource(R.string.dialog_screen_record_frame_rate),
        segments = listOf(
            30 to stringResource(R.string.dialog_screen_record_fps_option, 30),
            60 to stringResource(R.string.dialog_screen_record_fps_option, 60)
        ),
        selectedId = normalized,
        onSelectId = onSelectFps,
        modifier = modifier
    )
}
