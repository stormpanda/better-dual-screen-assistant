package com.stormpanda.megingiard.ui

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stormpanda.megingiard.AppLog
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

private const val TAG = "GamepadScaffold"

private val GS_SIDEBAR_WIDTH = 168.dp
private val GS_SIDEBAR_ITEM_HEIGHT = 36.dp
private val GS_SIDEBAR_CORNER = 9.dp
private val GS_SIDEBAR_SHAPE = RoundedCornerShape(GS_SIDEBAR_CORNER)
private val GS_SIDEBAR_ICON_SIZE = 18.dp
private val GS_FOCUS_STROKE_WIDTH = 1.5.dp
private val GS_ZERO_BORDER_WIDTH = 0.dp
private val GS_SIDEBAR_ITEM_PADDING_H = 10.dp
private val GS_SIDEBAR_ITEM_SPACING = 8.dp
private val GS_SIDEBAR_PADDING = 6.dp
private val GS_SIDEBAR_SPACING = 3.dp
private val GS_DECK_PADDING_H = 12.dp
private val GS_DECK_PADDING_V = 8.dp
private val GS_BREADCRUMB_PADDING_TOP = 8.dp
private val GS_BREADCRUMB_PADDING_BOTTOM = 4.dp
private val GS_DECK_TOP_CLEARANCE = 2.dp
private val GS_DECK_SPACING = 8.dp
private val GS_DECK_SCROLL_EXTRA_PADDING = 48.dp
private const val GS_SIDEBAR_SELECTED_FOCUSED_ALPHA = 0.35f
private const val GS_SIDEBAR_SELECTED_ALPHA = 0.2f
private const val GS_CARD_FOCUSED_BG_ALPHA = 0.95f
private const val GS_SIDEBAR_BG_ALPHA = 0.5f
private const val GS_INITIAL_FOCUS_DELAY_MS = 50L
private const val GS_BREADCRUMB_FADE_DURATION_MS = 150

val LocalActiveCategoryRequester = compositionLocalOf<FocusRequester?> { null }
val LocalFirstContentRequester = compositionLocalOf<FocusRequester?> { null }
val LocalTransferFocusToDeck = compositionLocalOf<(() -> Unit)?> { null }
val LocalLastFocusedDeckTracker = compositionLocalOf<((key: Any, requester: FocusRequester) -> Unit)?> { null }
val LocalDeckCardRegistry = compositionLocalOf<((key: Any, requester: FocusRequester?) -> Unit)?> { null }
val LocalResetLastFocusedTracker = compositionLocalOf<(() -> Unit)?> { null }
val LocalDeckBackInterceptor = compositionLocalOf<((interceptor: () -> Boolean, active: Boolean) -> Unit)?> { null }
val LocalBreadcrumbConsumer = compositionLocalOf<((List<String>) -> Unit)?> { null }
internal val LocalSidebarFocusEnabled = compositionLocalOf { true }
internal val LocalSuppressCategoryAutoSelect = compositionLocalOf<() -> Boolean> { { false } }

private class SuppressFlagRef(
    var value: Boolean = false,
)

/**
 * Modifier extension to mark a composable card as the primary focus target when entering the right deck from the sidebar.
 */
@Composable
fun Modifier.firstDeckItem(isFirst: Boolean = true): Modifier {
    val requester = LocalFirstContentRequester.current
    return if (requester != null && isFirst) this.focusRequester(requester) else this
}

/**
 * Creates a custom [BringIntoViewSpec] that scrolls with extra top/bottom padding
 * so adjacent menu items or deck headers remain visible during gamepad D-pad navigation.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberGamepadBringIntoViewSpec(extraPadding: Dp = GS_DECK_SCROLL_EXTRA_PADDING): BringIntoViewSpec {
    val density = LocalDensity.current
    val extraPaddingPx = with(density) { extraPadding.toPx() }
    return remember(extraPaddingPx) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(
                offset: Float,
                size: Float,
                containerSize: Float,
            ): Float {
                val topThreshold = extraPaddingPx
                val bottomThreshold = (containerSize - extraPaddingPx).coerceAtLeast(topThreshold)

                return when {
                    offset < topThreshold -> offset - topThreshold
                    offset + size > bottomThreshold -> (offset + size) - bottomThreshold
                    else -> 0f
                }
            }
        }
    }
}

/**
 * Pinned breadcrumb header with subtle in-place crossfade transition when navigating sub-menus.
 */
@Composable
fun GamepadBreadcrumbHeader(
    breadcrumbs: List<String>,
    modifier: Modifier = Modifier,
) {
    val accentColor = LocalAppColors.current.accent
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: Locale.getDefault()
    AnimatedContent(
        targetState = breadcrumbs,
        transitionSpec = {
            fadeIn(animationSpec = tween(GS_BREADCRUMB_FADE_DURATION_MS)) togetherWith
                fadeOut(animationSpec = tween(GS_BREADCRUMB_FADE_DURATION_MS))
        },
        label = "BreadcrumbFade",
        modifier = modifier,
    ) { crumbs ->
        if (crumbs.isNotEmpty()) {
            GamepadSectionHeader(
                text = crumbs.joinToString("  ›  ") { it.uppercase(activeLocale) },
                color = accentColor,
                contentPadding = PaddingValues(horizontal = GC_SPACING_4, vertical = 0.dp),
            )
        }
    }
}

/**
 * Unified right-pane deck container used across root sidebar categories and nested subpages.
 *
 * Automatically manages:
 * - Top breadcrumb / category header trail formatted with ' › ' in uppercase (when rendered inside standalone deck).
 * - Standardized 12.dp horizontal padding and 8.dp vertical spacing.
 * - Gamepad [BringIntoViewSpec] focus scrolling behavior.
 * - Optional vertical scrolling container vs non-scrollable fill (e.g. for LazyLists or custom canvas).
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
fun GamepadDeck(
    breadcrumbs: List<String> = emptyList(),
    modifier: Modifier = Modifier,
    scrollable: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val breadcrumbConsumer = LocalBreadcrumbConsumer.current
    if (breadcrumbConsumer != null && breadcrumbs.isNotEmpty()) {
        DisposableEffect(breadcrumbs) {
            breadcrumbConsumer(breadcrumbs)
            onDispose { }
        }
    }
    val showLocalHeader = breadcrumbConsumer == null && breadcrumbs.isNotEmpty()

    val bringIntoViewSpec = rememberGamepadBringIntoViewSpec()
    val parentRequester = LocalFirstContentRequester.current
    val localRequester = remember { FocusRequester() }
    val effectiveRequester = parentRequester ?: localRequester
    val inputModeManager = LocalInputModeManager.current

    if (parentRequester == null) {
        LaunchedEffect(Unit) {
            inputModeManager.requestInputMode(InputMode.Keyboard)
            try {
                effectiveRequester.requestFocus()
                AppLog.d(TAG, "GamepadDeck: standalone deck initial focus requested")
            } catch (_: IllegalStateException) {
                delay(GS_INITIAL_FOCUS_DELAY_MS)
                try {
                    effectiveRequester.requestFocus()
                    AppLog.d(TAG, "GamepadDeck: standalone deck initial focus retry succeeded")
                } catch (_: IllegalStateException) {
                    AppLog.d(TAG, "GamepadDeck: focus requester unattached on standalone deck initial focus")
                }
            }
        }

        LaunchedEffect(Unit) {
            PrimaryOverlayInputBridge.focusRecoveryEvents.collect { keyCode ->
                inputModeManager.requestInputMode(InputMode.Keyboard)
                try {
                    effectiveRequester.requestFocus()
                    AppLog.d(TAG, "GamepadDeck: focus recovered on standalone deck")
                } catch (_: IllegalStateException) {
                    AppLog.d(TAG, "GamepadDeck: effectiveRequester unattached on standalone focus recovery")
                }
            }
        }
    }

    CompositionLocalProvider(
        LocalBringIntoViewSpec provides bringIntoViewSpec,
        LocalFirstContentRequester provides effectiveRequester,
    ) {
        Column(
            modifier =
                modifier
                    .fillMaxSize()
                    .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                    .padding(
                        start = GS_DECK_PADDING_H,
                        end = GS_DECK_PADDING_H,
                        top = if (showLocalHeader) GS_DECK_PADDING_V else GS_DECK_TOP_CLEARANCE,
                        bottom = GS_DECK_PADDING_V,
                    ),
            verticalArrangement = Arrangement.spacedBy(GS_DECK_SPACING),
        ) {
            if (showLocalHeader) {
                val activeLocale = LocalConfiguration.current.locales.get(0) ?: Locale.getDefault()
                GamepadSectionHeader(
                    text = breadcrumbs.joinToString("  ›  ") { it.uppercase(activeLocale) },
                    color = LocalAppColors.current.accent,
                )
            }

            content()
        }
    }
}

/**
 * Convenience overload of [GamepadDeck] for root sidebar categories with a single title.
 */
@Composable
fun GamepadDeck(
    title: String,
    modifier: Modifier = Modifier,
    scrollable: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) = GamepadDeck(
    breadcrumbs = if (title.isNotBlank()) listOf(title) else emptyList(),
    modifier = modifier,
    scrollable = scrollable,
    content = content,
)

/**
 * Lazy-loading right-pane deck container backed by [LazyColumn] for long settings lists,
 * composing only visible cards to eliminate initial-open and tab-switch frame stalls.
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
fun GamepadLazyDeck(
    breadcrumbs: List<String> = emptyList(),
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    content: LazyListScope.() -> Unit,
) {
    val breadcrumbConsumer = LocalBreadcrumbConsumer.current
    if (breadcrumbConsumer != null && breadcrumbs.isNotEmpty()) {
        DisposableEffect(breadcrumbs) {
            breadcrumbConsumer(breadcrumbs)
            onDispose { }
        }
    }
    val showLocalHeader = breadcrumbConsumer == null && breadcrumbs.isNotEmpty()

    val bringIntoViewSpec = rememberGamepadBringIntoViewSpec()
    val parentRequester = LocalFirstContentRequester.current
    val localRequester = remember { FocusRequester() }
    val effectiveRequester = parentRequester ?: localRequester
    val inputModeManager = LocalInputModeManager.current

    if (parentRequester == null) {
        LaunchedEffect(Unit) {
            inputModeManager.requestInputMode(InputMode.Keyboard)
            try {
                effectiveRequester.requestFocus()
                AppLog.d(TAG, "GamepadLazyDeck: standalone deck initial focus requested")
            } catch (_: IllegalStateException) {
                delay(GS_INITIAL_FOCUS_DELAY_MS)
                try {
                    effectiveRequester.requestFocus()
                    AppLog.d(TAG, "GamepadLazyDeck: standalone deck initial focus retry succeeded")
                } catch (_: IllegalStateException) {
                    AppLog.d(TAG, "GamepadLazyDeck: focus requester unattached on standalone deck initial focus")
                }
            }
        }

        LaunchedEffect(Unit) {
            PrimaryOverlayInputBridge.focusRecoveryEvents.collect {
                inputModeManager.requestInputMode(InputMode.Keyboard)
                try {
                    effectiveRequester.requestFocus()
                    AppLog.d(TAG, "GamepadLazyDeck: focus recovered on standalone deck")
                } catch (_: IllegalStateException) {
                    AppLog.d(TAG, "GamepadLazyDeck: effectiveRequester unattached on standalone focus recovery")
                }
            }
        }
    }

    CompositionLocalProvider(
        LocalBringIntoViewSpec provides bringIntoViewSpec,
        LocalFirstContentRequester provides effectiveRequester,
    ) {
        LazyColumn(
            state = listState,
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = GS_DECK_PADDING_H,
                end = GS_DECK_PADDING_H,
                top = if (showLocalHeader) GS_DECK_PADDING_V else GS_DECK_TOP_CLEARANCE,
                bottom = GS_DECK_PADDING_V,
            ),
            verticalArrangement = Arrangement.spacedBy(GS_DECK_SPACING),
        ) {
            if (showLocalHeader) {
                item(key = "__local_deck_header__") {
                    val activeLocale = LocalConfiguration.current.locales.get(0) ?: Locale.getDefault()
                    GamepadSectionHeader(
                        text = breadcrumbs.joinToString("  ›  ") { it.uppercase(activeLocale) },
                        color = LocalAppColors.current.accent,
                    )
                }
            }

            content()
        }
    }
}

/**
 * Convenience overload of [GamepadLazyDeck] for root sidebar categories with a single title.
 */
@Composable
fun GamepadLazyDeck(
    title: String,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    content: LazyListScope.() -> Unit,
) = GamepadLazyDeck(
    breadcrumbs = if (title.isNotBlank()) listOf(title) else emptyList(),
    modifier = modifier,
    listState = listState,
    content = content,
)

/**
 * Unified gamepad-first category sidebar item tile used across split-screen dialogs and editors.
 */
@Composable
fun GamepadCategoryTile(
    title: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAppColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val activeCategoryRequester = LocalActiveCategoryRequester.current
    val resetLastFocused = LocalResetLastFocusedTracker.current
    val isSidebarFocusEnabled = LocalSidebarFocusEnabled.current
    val isAutoSelectSuppressed = LocalSuppressCategoryAutoSelect.current
    val inputModeManager = LocalInputModeManager.current

    val focusProgressState = animateFloatAsState(
        targetValue = if (isFocused) 1f else 0f,
        animationSpec = tween(GC_ANIM_DURATION_MS),
        label = "catFocusProgress",
    )
    val unfocusedBg = if (selected) colors.accent.copy(alpha = GS_SIDEBAR_SELECTED_ALPHA) else Color.Transparent
    val focusedBg =
        if (selected) {
            colors.accent.copy(alpha = GS_SIDEBAR_SELECTED_FOCUSED_ALPHA)
        } else {
            colors.surface.copy(alpha = GS_CARD_FOCUSED_BG_ALPHA)
        }

    val requesterModifier =
        if (activeCategoryRequester != null && selected) {
            Modifier.focusRequester(activeCategoryRequester)
        } else {
            Modifier
        }

    val transferFocusToDeck = LocalTransferFocusToDeck.current

    val onGamepadClick: () -> Unit = {
        if (!selected) {
            resetLastFocused?.invoke()
        }
        onClick()
        transferFocusToDeck?.invoke()
    }

    val onTouchCategoryClick: () -> Unit = {
        if (!selected) {
            resetLastFocused?.invoke()
        }
        onClick()
    }

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(GS_SIDEBAR_ITEM_HEIGHT)
                .drawBehind {
                    val progress = focusProgressState.value
                    val cornerRadius = CornerRadius(GS_SIDEBAR_CORNER.toPx())
                    drawRoundRect(
                        color = lerp(unfocusedBg, focusedBg, progress),
                        cornerRadius = cornerRadius,
                    )
                    if (isFocused || progress > 0f) {
                        val stroke = GS_FOCUS_STROKE_WIDTH.toPx()
                        val half = stroke / 2f
                        drawRoundRect(
                            color = lerp(Color.Transparent, colors.accent, progress),
                            topLeft = Offset(half, half),
                            size = Size(size.width - stroke, size.height - stroke),
                            cornerRadius = cornerRadius,
                            style = Stroke(width = stroke),
                        )
                    }
                }.onFocusChanged { focusState ->
                    if (
                        focusState.isFocused &&
                        !selected &&
                        isSidebarFocusEnabled &&
                        !isAutoSelectSuppressed() &&
                        PrimaryOverlayInputBridge.isGamepadInputActive
                    ) {
                        resetLastFocused?.invoke()
                        onClick()
                    }
                }.then(requesterModifier)
                .onKeyEvent { keyEvent ->
                    val keyCode = keyEvent.nativeKeyEvent.keyCode
                    if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                        if (keyEvent.type == KeyEventType.KeyDown) {
                            PrimaryOverlayInputBridge.notifyKeyInput()
                            transferFocusToDeck?.invoke()
                        }
                        true
                    } else {
                        false
                    }
                }.focusProperties {
                    canFocus = isSidebarFocusEnabled
                }.primaryOverlayFocusable(
                    onClick = onGamepadClick,
                    onTouchClick = onTouchCategoryClick,
                    shape = GS_SIDEBAR_SHAPE,
                    borderWidth = GS_ZERO_BORDER_WIDTH,
                    interactionSource = interactionSource,
                ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = GS_SIDEBAR_ITEM_PADDING_H),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(GS_SIDEBAR_ITEM_SPACING),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected || isFocused) colors.accent else colors.onSurfaceSecondary,
                modifier = Modifier.size(GS_SIDEBAR_ICON_SIZE),
            )
            Text(
                text = title,
                color = if (selected || isFocused) colors.onSurface else colors.onSurfaceSecondary,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected || isFocused) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun resolveNavigationDepth(
    navigationKey: Any?,
    isCustomBackActive: Boolean,
): Int =
    when (navigationKey) {
        is Collection<*> -> navigationKey.size
        is Boolean -> if (navigationKey) 1 else 0
        else -> if (isCustomBackActive) 1 else 0
    }

/**
 * Standardized split-screen two-pane scaffold for primary screen settings and editors.
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
fun GamepadTwoPaneScaffold(
    sidebarContent: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
    modifier: Modifier = Modifier,
    breadcrumbs: List<String> = emptyList(),
    isCustomBackActive: Boolean = false,
    onCustomBack: (() -> Unit)? = null,
    navigationKey: Any? = null,
    categoryKey: Any? = null,
    savedFocusKeys: Map<Int, Any>? = null,
    onRecordFocusedKey: ((depth: Int, key: Any) -> Unit)? = null,
    onRemoveFocusedKey: ((depth: Int) -> Unit)? = null,
    scrollableDeck: Boolean = true,
) {
    val colors = LocalAppColors.current
    val coroutineScope = rememberCoroutineScope()
    val inputModeManager = LocalInputModeManager.current
    val activeCategoryRequester = remember { FocusRequester() }
    val firstContentRequester = remember { FocusRequester() }
    val suppressAutoSelectRef = remember { SuppressFlagRef() }
    val activeDeckCardRequesters = remember { mutableMapOf<Any, FocusRequester>() }
    val savedFocusKeyByDepth = remember { mutableMapOf<Int, Any>().apply { if (savedFocusKeys != null) putAll(savedFocusKeys) } }
    val initialDepth = resolveNavigationDepth(navigationKey, isCustomBackActive)
    var currentDepth by remember { mutableIntStateOf(initialDepth) }
    var isDeckFocused by remember { mutableStateOf(false) }
    var isSidebarFocused by remember { mutableStateOf(false) }
    var lastActivePaneIsDeck by rememberSaveable { mutableStateOf(false) }
    var hasInitializedFocus by remember { mutableStateOf(false) }
    var registeredBreadcrumbs by remember { mutableStateOf<List<String>>(emptyList()) }
    val effectiveBreadcrumbs = if (breadcrumbs.isNotEmpty()) breadcrumbs else registeredBreadcrumbs

    fun ensureKeyboardMode() {
        suppressAutoSelectRef.value = true
        try {
            inputModeManager.requestInputMode(InputMode.Keyboard)
        } finally {
            suppressAutoSelectRef.value = false
        }
    }

    fun tryRequestFocus(requester: FocusRequester): Boolean =
        try {
            requester.requestFocus()
            true
        } catch (_: IllegalStateException) {
            false
        }

    fun focusDeck(
        depth: Int,
        restoreSaved: Boolean,
        allowCardFallback: Boolean,
        allowSidebarFallback: Boolean,
    ): Boolean {
        ensureKeyboardMode()
        if (restoreSaved) {
            val savedKey = savedFocusKeyByDepth[depth]
            if (savedKey != null) {
                val savedRequester = activeDeckCardRequesters[savedKey]
                if (savedRequester != null) {
                    if (tryRequestFocus(savedRequester) && isDeckFocused) {
                        AppLog.d(TAG, "GamepadTwoPaneScaffold: restored focus to card '$savedKey' at depth $depth")
                        return true
                    }
                    if (allowCardFallback) {
                        savedFocusKeyByDepth.remove(depth)
                        onRemoveFocusedKey?.invoke(depth)
                    }
                } else if (allowCardFallback) {
                    savedFocusKeyByDepth.remove(depth)
                    onRemoveFocusedKey?.invoke(depth)
                }
                if (!allowCardFallback) {
                    return false
                }
            }
        }
        if (tryRequestFocus(firstContentRequester) && isDeckFocused) {
            AppLog.d(TAG, "GamepadTwoPaneScaffold: focused first content item at depth $depth")
            return true
        }
        if (allowCardFallback) {
            val fallbackRequester = activeDeckCardRequesters.values.firstOrNull { candidate ->
                tryRequestFocus(candidate) && isDeckFocused
            }
            if (fallbackRequester != null) {
                AppLog.d(TAG, "GamepadTwoPaneScaffold: fallback focus on active deck card at depth $depth")
                return true
            }
        }
        if (allowSidebarFallback && depth == 0 && tryRequestFocus(activeCategoryRequester)) {
            AppLog.d(TAG, "GamepadTwoPaneScaffold: fallback focus on sidebar category at depth 0")
            return true
        }
        return false
    }

    val transferFocusToDeck: () -> Unit = {
        if (!focusDeck(depth = currentDepth, restoreSaved = true, allowCardFallback = true, allowSidebarFallback = false)) {
            coroutineScope.launch {
                delay(GS_INITIAL_FOCUS_DELAY_MS)
                focusDeck(depth = currentDepth, restoreSaved = true, allowCardFallback = true, allowSidebarFallback = false)
            }
        }
    }

    val backInterceptors = remember { mutableStateListOf<() -> Boolean>() }

    val handleBackNavigation: () -> Boolean = {
        val intercepted = backInterceptors.lastOrNull()?.invoke() ?: false
        if (intercepted) {
            true
        } else if (isCustomBackActive && onCustomBack != null) {
            onCustomBack()
            true
        } else if (isDeckFocused && tryRequestFocus(activeCategoryRequester)) {
            AppLog.d(TAG, "GamepadTwoPaneScaffold: back navigated from deck to sidebar category")
            true
        } else {
            false
        }
    }

    BackHandler(enabled = isCustomBackActive || isDeckFocused) {
        handleBackNavigation()
    }

    val bringIntoViewSpec = rememberGamepadBringIntoViewSpec()
    val currentTransferFocusToDeck by rememberUpdatedState(transferFocusToDeck)
    val currentOnRecordFocusedKey by rememberUpdatedState(onRecordFocusedKey)
    val currentOnRemoveFocusedKey by rememberUpdatedState(onRemoveFocusedKey)

    val stableTransferFocusToDeck: () -> Unit = remember {
        { currentTransferFocusToDeck() }
    }
    val deckBackInterceptor: ((() -> Boolean, Boolean) -> Unit) = remember(backInterceptors) {
        { interceptor, active ->
            if (active) {
                if (!backInterceptors.contains(interceptor)) {
                    backInterceptors.add(interceptor)
                }
            } else {
                backInterceptors.remove(interceptor)
            }
        }
    }
    val breadcrumbConsumer: ((List<String>) -> Unit) = remember {
        { newCrumbs ->
            if (registeredBreadcrumbs != newCrumbs) {
                registeredBreadcrumbs = newCrumbs
            }
        }
    }
    val lastFocusedDeckTracker: ((Any, FocusRequester) -> Unit) = remember(activeDeckCardRequesters, savedFocusKeyByDepth) {
        { key, req ->
            activeDeckCardRequesters[key] = req
            if (hasInitializedFocus) {
                savedFocusKeyByDepth[currentDepth] = key
                currentOnRecordFocusedKey?.invoke(currentDepth, key)
            }
        }
    }
    val deckCardRegistry: ((Any, FocusRequester?) -> Unit) = remember(activeDeckCardRequesters) {
        { key, req ->
            if (req != null) {
                activeDeckCardRequesters[key] = req
            } else {
                activeDeckCardRequesters.remove(key)
            }
        }
    }
    val resetLastFocusedTracker: () -> Unit = remember(savedFocusKeyByDepth) {
        {
            savedFocusKeyByDepth.remove(currentDepth)
            currentOnRemoveFocusedKey?.invoke(currentDepth)
        }
    }
    val suppressCategoryAutoSelect: () -> Boolean = remember(suppressAutoSelectRef) {
        { suppressAutoSelectRef.value }
    }

    CompositionLocalProvider(
        LocalActiveCategoryRequester provides activeCategoryRequester,
        LocalFirstContentRequester provides firstContentRequester,
        LocalTransferFocusToDeck provides stableTransferFocusToDeck,
        LocalDeckBackInterceptor provides deckBackInterceptor,
        LocalBreadcrumbConsumer provides breadcrumbConsumer,
        LocalLastFocusedDeckTracker provides lastFocusedDeckTracker,
        LocalDeckCardRegistry provides deckCardRegistry,
        LocalResetLastFocusedTracker provides resetLastFocusedTracker,
        LocalSidebarFocusEnabled provides !isCustomBackActive,
        LocalSuppressCategoryAutoSelect provides suppressCategoryAutoSelect,
        LocalBringIntoViewSpec provides bringIntoViewSpec,
    ) {
        val effectiveNavKey = navigationKey ?: isCustomBackActive
        var previousNavKey by remember { mutableStateOf(effectiveNavKey) }
        var previousCategoryKey by remember { mutableStateOf(categoryKey) }

        if (categoryKey != previousCategoryKey) {
            suppressAutoSelectRef.value = true
        }

        LaunchedEffect(categoryKey) {
            if (categoryKey != previousCategoryKey) {
                val wasInDeck = lastActivePaneIsDeck && !isCustomBackActive
                previousCategoryKey = categoryKey
                savedFocusKeyByDepth.keys.toList().forEach { depth ->
                    savedFocusKeyByDepth.remove(depth)
                    onRemoveFocusedKey?.invoke(depth)
                }
                try {
                    if (hasInitializedFocus && PrimaryOverlayInputBridge.isGamepadInputActive) {
                        if (wasInDeck) {
                            if (!focusDeck(
                                    depth = 0,
                                    restoreSaved = false,
                                    allowCardFallback = true,
                                    allowSidebarFallback = false,
                                )
                            ) {
                                delay(GS_INITIAL_FOCUS_DELAY_MS)
                                focusDeck(
                                    depth = 0,
                                    restoreSaved = false,
                                    allowCardFallback = true,
                                    allowSidebarFallback = true,
                                )
                            }
                        } else if (!isCustomBackActive) {
                            ensureKeyboardMode()
                            if (!tryRequestFocus(activeCategoryRequester)) {
                                delay(GS_INITIAL_FOCUS_DELAY_MS)
                                tryRequestFocus(activeCategoryRequester)
                            }
                        }
                    }
                } finally {
                    suppressAutoSelectRef.value = false
                }
            }
        }

        LaunchedEffect(effectiveNavKey) {
            if (!hasInitializedFocus) {
                try {
                    if (PrimaryOverlayInputBridge.isGamepadInputActive) {
                        ensureKeyboardMode()
                        if (isCustomBackActive || lastActivePaneIsDeck) {
                            if (!focusDeck(
                                    depth = currentDepth,
                                    restoreSaved = true,
                                    allowCardFallback = false,
                                    allowSidebarFallback = false,
                                )
                            ) {
                                delay(GS_INITIAL_FOCUS_DELAY_MS)
                                focusDeck(
                                    depth = currentDepth,
                                    restoreSaved = true,
                                    allowCardFallback = true,
                                    allowSidebarFallback = !isCustomBackActive,
                                )
                            }
                        } else if (!tryRequestFocus(activeCategoryRequester)) {
                            delay(GS_INITIAL_FOCUS_DELAY_MS)
                            if (tryRequestFocus(activeCategoryRequester)) {
                                AppLog.d(TAG, "GamepadTwoPaneScaffold: initial focus requested on active category")
                            } else {
                                AppLog.d(TAG, "GamepadTwoPaneScaffold: focus requester unattached on initial focus")
                            }
                        } else {
                            AppLog.d(TAG, "GamepadTwoPaneScaffold: initial focus requested on active category")
                        }
                    }
                } finally {
                    hasInitializedFocus = true
                }
            } else if (effectiveNavKey != previousNavKey) {
                previousNavKey = effectiveNavKey
                val newDepth = resolveNavigationDepth(effectiveNavKey, isCustomBackActive)
                val isBackTransition = newDepth < currentDepth
                currentDepth = newDepth

                // Clean up deeper depth key references when backing out
                savedFocusKeyByDepth.keys.filter { it > newDepth }.forEach { deeperDepth ->
                    savedFocusKeyByDepth.remove(deeperDepth)
                    onRemoveFocusedKey?.invoke(deeperDepth)
                }

                // Preserve Touch mode during touch sub-page transitions; only manage keyboard focus for gamepad navigation.
                if (PrimaryOverlayInputBridge.isGamepadInputActive) {
                    if (!focusDeck(
                            depth = newDepth,
                            restoreSaved = isBackTransition,
                            allowCardFallback = false,
                            allowSidebarFallback = false,
                        )
                    ) {
                        delay(GS_INITIAL_FOCUS_DELAY_MS)
                        focusDeck(
                            depth = newDepth,
                            restoreSaved = isBackTransition,
                            allowCardFallback = true,
                            allowSidebarFallback = isBackTransition,
                        )
                    }
                }
            }
        }

        val currentIsCustomBackActive by rememberUpdatedState(isCustomBackActive)

        LaunchedEffect(Unit) {
            PrimaryOverlayInputBridge.focusRecoveryEvents.collect { keyCode ->
                AppLog.d(
                    TAG,
                    "GamepadTwoPaneScaffold: focusRecoveryEvent keyCode=$keyCode, isDeckFocused=$isDeckFocused, isSidebarFocused=$isSidebarFocused",
                )
                val needsSubPageFocus = currentIsCustomBackActive && !isDeckFocused
                val wasUnfocused = !isDeckFocused && !isSidebarFocused
                ensureKeyboardMode()
                // Recover focus if focus was lost before switching to Keyboard mode or sub-page deck lacks focus
                if (needsSubPageFocus || wasUnfocused || (!isDeckFocused && !isSidebarFocused)) {
                    if (currentIsCustomBackActive) {
                        currentTransferFocusToDeck()
                        AppLog.d(TAG, "GamepadTwoPaneScaffold: focus recovered to sub-page deck")
                    } else if (tryRequestFocus(activeCategoryRequester)) {
                        AppLog.d(TAG, "GamepadTwoPaneScaffold: focus recovered to active category")
                    } else {
                        AppLog.d(TAG, "GamepadTwoPaneScaffold: activeCategoryRequester unattached on focus recovery")
                    }
                }
            }
        }

        var consumedBackDownKeyCode by remember { mutableIntStateOf(0) }

        Column(
            modifier =
                modifier
                    .fillMaxSize()
                    .background(colors.appBackground)
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.type == PointerEventType.Press) {
                                    PrimaryOverlayInputBridge.notifyTouchInput()
                                }
                            }
                        }
                    }.onPreviewKeyEvent {
                        PrimaryOverlayInputBridge.notifyKeyInput()
                        false
                    }.onKeyEvent { keyEvent ->
                        val keyCode = keyEvent.nativeKeyEvent.keyCode
                        if (keyEvent.isBackKeyDown()) {
                            if (keyEvent.nativeKeyEvent.repeatCount > 0) {
                                consumedBackDownKeyCode == keyCode
                            } else {
                                val handled = handleBackNavigation()
                                consumedBackDownKeyCode = if (handled) keyCode else 0
                                handled
                            }
                        } else if (
                            keyEvent.type == KeyEventType.KeyUp &&
                            isBackKey(keyCode) &&
                            consumedBackDownKeyCode == keyCode
                        ) {
                            consumedBackDownKeyCode = 0
                            true
                        } else {
                            false
                        }
                    },
        ) {
            Row(
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                // Left Category Sidebar Rail
                Column(
                    modifier =
                        Modifier
                            .width(GS_SIDEBAR_WIDTH)
                            .fillMaxHeight()
                            .background(colors.surfaceVariant.copy(alpha = GS_SIDEBAR_BG_ALPHA))
                            .padding(GS_SIDEBAR_PADDING)
                            .onFocusChanged { focusState ->
                                isSidebarFocused = focusState.hasFocus
                                if (focusState.hasFocus && hasInitializedFocus && !suppressAutoSelectRef.value) {
                                    lastActivePaneIsDeck = false
                                }
                            }.focusProperties {
                                canFocus = false
                                enter = {
                                    if (isCustomBackActive || (!hasInitializedFocus && lastActivePaneIsDeck)) {
                                        FocusRequester.Cancel
                                    } else {
                                        activeCategoryRequester
                                    }
                                }
                                exit = { direction ->
                                    if (direction == FocusDirection.Right || direction == FocusDirection.Left) {
                                        FocusRequester.Cancel
                                    } else {
                                        FocusRequester.Default
                                    }
                                }
                            }.focusGroup(),
                ) {
                    Column(
                        modifier =
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(GS_SIDEBAR_SPACING),
                    ) {
                        sidebarContent()
                    }
                }

                // Right Content Deck
                Column(
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                ) {
                    if (effectiveBreadcrumbs.isNotEmpty()) {
                        val breadcrumbInteraction = remember { MutableInteractionSource() }
                        val breadcrumbClickModifier =
                            if (isCustomBackActive && onCustomBack != null) {
                                Modifier
                                    .focusProperties {
                                        canFocus = false
                                    }.clickable(
                                        interactionSource = breadcrumbInteraction,
                                        indication = null,
                                        onClick = onCustomBack,
                                    )
                            } else {
                                Modifier
                            }
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .then(breadcrumbClickModifier)
                                    .padding(
                                        start = GS_DECK_PADDING_H,
                                        end = GS_DECK_PADDING_H,
                                        top = GS_BREADCRUMB_PADDING_TOP,
                                        bottom = GS_BREADCRUMB_PADDING_BOTTOM,
                                    ),
                        ) {
                            GamepadBreadcrumbHeader(
                                breadcrumbs = effectiveBreadcrumbs,
                            )
                        }
                    }

                    Column(
                        modifier =
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(
                                    horizontal = if (scrollableDeck) GS_DECK_PADDING_H else 0.dp,
                                    vertical =
                                        if (scrollableDeck) {
                                            (if (effectiveBreadcrumbs.isNotEmpty()) 0.dp else GS_DECK_PADDING_V)
                                        } else {
                                            0
                                                .dp
                                        },
                                ).onFocusChanged { focusState ->
                                    isDeckFocused = focusState.hasFocus
                                    if (focusState.hasFocus) {
                                        lastActivePaneIsDeck = true
                                    }
                                }.focusProperties {
                                    exit = { direction ->
                                        if (direction == FocusDirection.Left) {
                                            if (!isCustomBackActive) {
                                                activeCategoryRequester
                                            } else {
                                                FocusRequester.Cancel
                                            }
                                        } else if (direction == FocusDirection.Right ||
                                            direction == FocusDirection.Up || direction == FocusDirection.Down
                                        ) {
                                            FocusRequester.Cancel
                                        } else {
                                            FocusRequester.Default
                                        }
                                    }
                                }.focusGroup()
                                .then(
                                    if (scrollableDeck) {
                                        Modifier.verticalScroll(rememberScrollState())
                                    } else {
                                        Modifier
                                    },
                                ),
                        verticalArrangement = if (scrollableDeck) Arrangement.spacedBy(GS_DECK_SPACING) else Arrangement.Top,
                    ) {
                        content()
                    }
                }
            }
        }
    }
}
