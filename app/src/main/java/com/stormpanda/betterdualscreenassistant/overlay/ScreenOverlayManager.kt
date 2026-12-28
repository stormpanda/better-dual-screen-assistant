package com.stormpanda.betterdualscreenassistant.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.stormpanda.betterdualscreenassistant.MainActivity
import com.stormpanda.betterdualscreenassistant.R
import com.stormpanda.betterdualscreenassistant.plugin.PluginIconLoader
import com.stormpanda.betterdualscreenassistant.plugin.PluginRegistry
import com.stormpanda.betterdualscreenassistant.privileged.PServerClient
import com.stormpanda.betterdualscreenassistant.privileged.PrivilegedBridge
import com.stormpanda.betterdualscreenassistant.system.ClusterTuneLaunchResult
import com.stormpanda.betterdualscreenassistant.system.DeviceProfile
import com.stormpanda.betterdualscreenassistant.system.OverviewProxyClient
import com.stormpanda.betterdualscreenassistant.system.SystemSettingsRepository
import com.stormpanda.betterdualscreenassistant.system.TelemetryMonitor
import com.stormpanda.betterdualscreenassistant.ui.overlay.AssistantOverlayScreen
import com.stormpanda.betterdualscreenassistant.ui.theme.AppThemeOption
import com.stormpanda.betterdualscreenassistant.ui.theme.computeOverlayNormalizedDensity
import com.stormpanda.betterdualscreenassistant.ui.theme.resolveTccPalette
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

private class OverlayLifecycleOwner : LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore get() = store
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    fun onCreate() {
        savedStateController.performRestore(Bundle())
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    fun onResume() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    fun onPause() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
    }

    fun onDestroy() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
    }
}

/**
 * Fullscreen black blanking view modeled after stock `T0.c`:
 * - Applies `systemUiVisibility = 4102` (`IMMERSIVE_STICKY | FULLSCREEN | HIDE_NAVIGATION`) and
 *   [WindowInsetsController.hide] for status/navigation/gesture bars on attach and focus change.
 * - Excludes system gesture rects across the entire view bounds (`T0.c.setSystemGestureExclusion`).
 */
private class BlankOverlayView(context: Context) : View(context) {
    init {
        setBackgroundColor(Color.BLACK)
        setOnTouchListener { _, _ -> true }
        isFocusable = true
        isFocusableInTouchMode = true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        applySystemBarsHidden()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) {
            applySystemBarsHidden()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            systemGestureExclusionRects = listOf(Rect(-w, -h, w, h))
        }
    }

    fun applySystemBarsHidden() {
        @Suppress("DEPRECATION")
        systemUiVisibility = 4102 or
            SYSTEM_UI_FLAG_LAYOUT_STABLE or
            SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        val controller = windowInsetsController
        if (controller != null) {
            controller.systemBarsBehavior =
                WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(
                WindowInsets.Type.statusBars() or
                    WindowInsets.Type.navigationBars() or
                    WindowInsets.Type.systemBars()
            )
        }
    }
}

/**
 * Manages the multi-display overlays on the AYN Thor:
 * - Main Assistant Compose overlay on Display 4 (bottom screen, 1240x1080)
 * - Top screen (Display 0, 1920x1080) 200ms fade-in/out black blanking overlay
 * - Bottom screen (Display 4, 1240x1080) 200ms fade-in/out black blanking overlay
 * - Custom rounded toast on Display 4
 */
class ScreenOverlayManager(
    private val context: Context,
    private val repository: SystemSettingsRepository,
    private val telemetryMonitor: TelemetryMonitor,
    private val overviewProxyClient: OverviewProxyClient
) {
    companion object {
        private const val TAG = "ScreenOverlayManager"
        const val TOP_DISPLAY_ID = 0
        /**
         * Privileged system window type `2021` (`WindowManager.LayoutParams.TYPE_BOOT_PROGRESS`,
         * matching stock `TccServices.u()` / `ScreenUtil.c()` / `ScreenUtil.d()`).
         * Exempt from `PRIVATE_FLAG_HIDE_NON_SYSTEM_OVERLAY_WINDOWS` when added via
         * [PrivilegedBridge.installPrivilegedWindowSession].
         */
        const val PRIVILEGED_OVERLAY_WINDOW_TYPE = PrivilegedBridge.PRIVILEGED_OVERLAY_WINDOW_TYPE
        private const val FADE_DURATION_MS = 200L
        /**
         * Minimal non-zero `dimAmount` (~1/255, visually imperceptible) paired with
         * `FLAG_DIM_BEHIND` whenever `FLAG_BLUR_BEHIND` is active so Android 15/16's
         * `SmoothDimmer` keeps the SurfaceFlinger `Dim Layer` visibly attached during live
         * `updateViewLayout` blur-radius updates instead of marking `alpha == 0` replacements invisible.
         */
        internal const val BLUR_KEEP_ALIVE_DIM_AMOUNT = 0.004f

        internal fun applyAssistantBlurLayoutParams(
            lp: WindowManager.LayoutParams,
            blurBehindRadiusPx: Int,
            keepBlurLayerAttachedWhenZero: Boolean = false
        ): Boolean {
            val clampedBlurPx = blurBehindRadiusPx.coerceAtLeast(0)
            val enableBlurLayer = clampedBlurPx > 0 || keepBlurLayerAttachedWhenZero
            val blurFlags = WindowManager.LayoutParams.FLAG_BLUR_BEHIND or
                WindowManager.LayoutParams.FLAG_DIM_BEHIND
            val desiredFlags = if (enableBlurLayer) {
                lp.flags or blurFlags
            } else {
                lp.flags and blurFlags.inv()
            }
            val desiredDimAmount = if (enableBlurLayer) BLUR_KEEP_ALIVE_DIM_AMOUNT else 0f
            if (lp.flags == desiredFlags &&
                lp.blurBehindRadius == clampedBlurPx &&
                lp.dimAmount == desiredDimAmount
            ) {
                return false
            }
            lp.flags = desiredFlags
            lp.blurBehindRadius = clampedBlurPx
            lp.dimAmount = desiredDimAmount
            return true
        }

        internal fun resolveCastSettingsTargetDisplayId(
            dualScreenMode: Int,
            bottomDisplayId: Int
        ): Int = if (dualScreenMode == 2) bottomDisplayId else TOP_DISPLAY_ID

        internal fun computeEffectiveBlurBehindRadiusPx(
            transparencyPercent: Int,
            blurPercent: Int,
            widthPx: Int,
            heightPx: Int
        ): Int {
            val clampedTransparency = transparencyPercent.coerceIn(
                SystemSettingsRepository.OVERLAY_TRANSPARENCY_MIN_PERCENT,
                SystemSettingsRepository.OVERLAY_TRANSPARENCY_MAX_PERCENT
            )
            if (clampedTransparency <= 0) return 0
            val internalRadius = SystemSettingsRepository
                .resolveOverlayBlurInternalRadius(blurPercent)
            if (internalRadius <= 0f) return 0
            val scale = computeOverlayNormalizedDensity(widthPx, heightPx)
            return (internalRadius * scale).roundToInt().coerceAtLeast(1)
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val displayManager = context.getSystemService(DisplayManager::class.java)
    private val profile: DeviceProfile
        get() = DeviceProfile.current(context)
    private val bottomDisplayId: Int
        get() = profile.bottomDisplayId

    private var assistantView: ComposeView? = null
    private var assistantLifecycle: OverlayLifecycleOwner? = null
    private var assistantLayoutParams: WindowManager.LayoutParams? = null
    private var assistantBlurAnimator: ValueAnimator? = null
    private var exitingAssistantView: ComposeView? = null
    private var exitingAssistantLifecycle: OverlayLifecycleOwner? = null
    private var exitingBlurAnimator: ValueAnimator? = null
    @Volatile
    var isAssistantShowing: Boolean = false
        private set

    private val activeTabState = MutableStateFlow(0)

    private var topBlankView: View? = null
    private var bottomBlankView: View? = null
    private var hasSyncedInitialTopBacklight: Boolean = false
    private var hasSyncedInitialBottomBacklight: Boolean = false
    private var activeToastView: View? = null
    private var activeToastDisplayId: Int = -1
    private val dismissToastRunnable = Runnable { dismissActiveToast() }
    private val screenshotInFlight = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile
    var isTopScreenBlanked: Boolean = false
        private set
    @Volatile
    var isBottomScreenBlanked: Boolean = false
        private set

    var isTemporaryBottomClosed: Boolean = false
        private set

    private var savedTopBrightnessLinear: Float? = null
    private var savedBottomBrightnessLinear: Float? = null
    private var topBrightnessRestoredForSleep: Boolean = false
    private var bottomBrightnessRestoredForSleep: Boolean = false
    private val displayContextCache = mutableMapOf<Int, Context>()
    private val windowManagerCache = mutableMapOf<Int, WindowManager>()
    private var cachedLocaleTags: String = ""
    internal var trimHwuiMemoryOverride: ((Int) -> Unit)? = null

    internal fun trimUiMemory(level: Int = ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
        if (!isAssistantShowing || level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            PluginIconLoader.clearCache()
        }
        if (!isAssistantShowing) {
            trimHwuiMemory(level)
        }
    }

    private fun trimHwuiMemory(level: Int) {
        trimHwuiMemoryOverride?.let {
            it(level)
            return
        }
        try {
            val wmgClass = Class.forName("android.view.WindowManagerGlobal")
            val instance = wmgClass.getMethod("getInstance").invoke(null) ?: return
            wmgClass.getMethod("trimMemory", Int::class.javaPrimitiveType).invoke(instance, level)
        } catch (_: Throwable) {
        }
    }

    fun toggleAssistantOverlay() {
        mainHandler.post {
            if (isAssistantShowing) {
                hideAssistantOverlay()
            } else {
                showAssistantOverlay()
            }
        }
    }

    /**
     * Recreates the assistant overlay view when the app locale changes while the overlay is open
     * so all bottom-screen labels immediately reflect the updated locale resources without
     * resetting the active tab/quick-toggle page or replaying the slide-up animation.
     */
    fun onLocaleChanged() {
        mainHandler.post {
            displayContextCache.clear()
            windowManagerCache.clear()
            cachedLocaleTags = ""
            if (!isAssistantShowing) return@post
            val currentTab = activeTabState.value
            hideAssistantOverlay(immediate = true)
            showAssistantOverlay(
                initialTab = currentTab,
                preserveQuickTogglePage = true,
                animateEnter = false
            )
        }
    }

    private fun cleanupExitingAssistant(trimWhenIdle: Boolean = true) {
        exitingBlurAnimator?.cancel()
        exitingBlurAnimator = null
        val oldView = exitingAssistantView
        val oldLifecycle = exitingAssistantLifecycle
        exitingAssistantView = null
        exitingAssistantLifecycle = null
        if (oldView != null) {
            try {
                oldView.animate().cancel()
                getWindowManagerForDisplay(bottomDisplayId)?.removeViewImmediate(oldView)
            } catch (_: Throwable) {
            }
        }
        oldLifecycle?.onPause()
        oldLifecycle?.onDestroy()
        if (trimWhenIdle && oldView != null && !isAssistantShowing) {
            trimUiMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        }
    }

    fun showAssistantOverlay(
        initialTab: Int? = null,
        preserveQuickTogglePage: Boolean = false,
        animateEnter: Boolean = true
    ) {
        mainHandler.post {
            if (initialTab != null) {
                activeTabState.value = initialTab.coerceIn(0, 1)
            } else if (!isAssistantShowing && !repository.rememberLastTab.value) {
                activeTabState.value = 0
            }
            if (!isAssistantShowing && !preserveQuickTogglePage && !repository.rememberLastQuickTogglePage.value) {
                repository.setLastQuickTogglePage(0)
            }
            if (isAssistantShowing) return@post
            cleanupExitingAssistant(trimWhenIdle = false)
            PrivilegedBridge.warmJavaWorkerAsync(context)

            repository.refreshAll()
            if (repository.dualScreenDisplayMode.value == 0 && repository.touchLockEnabled.value) {
                // Temporarily allow bottom-screen touch while the Assistant Overlay is open
                PrivilegedBridge.setSystemProperty("sys.temp.disabled.touch", "0,0")
            }
            val currentProfile = profile
            val targetDisplayId = currentProfile.bottomDisplayId
            val wm = getWindowManagerForDisplay(targetDisplayId) ?: return@post
            val displayContext = getDisplayContext(targetDisplayId)
            val realSize = getDisplayRealSize(
                targetDisplayId,
                fallbackWidth = currentProfile.bottomFallbackWidth,
                fallbackHeight = currentProfile.bottomFallbackHeight
            )

            val lifecycleOwner = OverlayLifecycleOwner().apply {
                onCreate()
                onResume()
            }
            val composeView = ComposeView(displayContext).apply {
                isFocusable = true
                isFocusableInTouchMode = true
                setOnKeyListener { _, keyCode, event ->
                    if ((keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_BUTTON_B) &&
                        event.action == KeyEvent.ACTION_UP
                    ) {
                        hideAssistantOverlay()
                        true
                    } else {
                        false
                    }
                }
                setViewTreeLifecycleOwner(lifecycleOwner)
                setViewTreeViewModelStoreOwner(lifecycleOwner)
                setViewTreeSavedStateRegistryOwner(lifecycleOwner)
                // Start at 90%p Y offset & 0 alpha to match pop_win_enter_anim.xml
                if (animateEnter) {
                    translationY = realSize.y * 0.90f
                    alpha = 0f
                } else {
                    translationY = 0f
                    alpha = 1f
                }
                setContent {
                    AssistantOverlayScreen(
                        repository = repository,
                        telemetryMonitor = telemetryMonitor,
                        activeTabFlow = activeTabState.asStateFlow(),
                        onSelectTab = { tab -> activeTabState.value = tab.coerceIn(0, 1) },
                        onOpenRecentsRequest = {
                            hideAssistantOverlay()
                            overviewProxyClient.toggleRecentAppsOnBottomScreen()
                        },
                        onCleanMemoryRequest = {
                            performCleanMemoryWithToast()
                        },
                        onClearAllTasksRequest = {
                            performClearAllTasksWithToast()
                        },
                        onSwapScreensRequest = {
                            performSwapScreensWithToast()
                        },
                        onToggleTouchLockRequest = {
                            performToggleTouchLockWithToast()
                        },
                        onCaptureScreenshotRequest = { targetMode ->
                            performScreenshotWithToast(targetMode)
                        },
                        onStartScreenRecordingRequest = { targetMode ->
                            performStartScreenRecording(targetMode)
                        },
                        onStopScreenRecordingRequest = {
                            performStopScreenRecordingWithToast()
                        },
                        onOpenScreenCastRequest = {
                            openCastSettingsOnTopScreen()
                        },
                        onDisconnectScreenCastRequest = {
                            performDisconnectScreenCastWithToast()
                        },
                        onOpenClusterTuneRequest = {
                            openClusterTuneProfilePickerOnTopScreen()
                        },
                        onOpenEditRequest = {
                            openMainActivityOnTopScreen()
                        },
                        onDismissOverlayRequest = {
                            hideAssistantOverlay()
                        }
                    )
                }
            }

            // Replicate TccServices.u(): exact pixel dimensions of bottom display (Display 4 on AYN Thor,
            // Display 2 on Retroid Pocket Duo), Gravity.CENTER, FLAG_FULLSCREEN, SOFT_INPUT_ADJUST_NOTHING,
            // and no FLAG_LAYOUT_NO_LIMITS so it never overflows onto the secondary display.
            assistantBlurAnimator?.cancel()
            assistantBlurAnimator = null
            val targetBlurPx = computeEffectiveBlurBehindRadiusPx(
                transparencyPercent = repository.overlayTransparencyPercent.value,
                blurPercent = repository.overlayBlurPercent.value,
                widthPx = realSize.x,
                heightPx = realSize.y
            )
            val shouldAnimateBlurIn = animateEnter && targetBlurPx > 0
            val lp = createAssistantOverlayLayoutParams(
                width = realSize.x,
                height = realSize.y,
                useLocalFocusMode = currentProfile.useLocalFocusMode,
                blurBehindRadiusPx = if (shouldAnimateBlurIn) 0 else targetBlurPx,
                keepBlurLayerAttachedWhenZero = shouldAnimateBlurIn
            )

            try {
                if (!android.provider.Settings.canDrawOverlays(context)) {
                    PServerClient.ensurePermissionsGranted(context)
                }
                addOverlayViewWithPrivilegeFallback(wm, composeView, lp)
                composeView.requestFocus()
                if (animateEnter) {
                    composeView.animate()
                        .withLayer()
                        .translationY(0f)
                        .alpha(1f)
                        .setDuration(FADE_DURATION_MS)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                }
                assistantView = composeView
                assistantLifecycle = lifecycleOwner
                assistantLayoutParams = lp
                isAssistantShowing = true
                if (shouldAnimateBlurIn) {
                    val animator = ValueAnimator.ofInt(0, targetBlurPx).apply {
                        duration = FADE_DURATION_MS
                        interpolator = DecelerateInterpolator()
                        addUpdateListener { anim ->
                            if (assistantView !== composeView || assistantLayoutParams !== lp) {
                                return@addUpdateListener
                            }
                            val animatedPx = anim.animatedValue as Int
                            if (applyAssistantBlurLayoutParams(
                                    lp = lp,
                                    blurBehindRadiusPx = animatedPx,
                                    keepBlurLayerAttachedWhenZero = true
                                )
                            ) {
                                try {
                                    wm.updateViewLayout(composeView, lp)
                                } catch (t: Throwable) {
                                    Log.w(TAG, "Failed to animate assistant overlay blur in", t)
                                }
                            }
                        }
                        addListener(object : AnimatorListenerAdapter() {
                            override fun onAnimationEnd(animation: Animator) {
                                if (assistantBlurAnimator === animation) {
                                    assistantBlurAnimator = null
                                }
                            }
                        })
                    }
                    assistantBlurAnimator = animator
                    animator.start()
                }
                PrivilegedBridge.setFpsTrackingActive(true)
                val pluginRegistry = PluginRegistry.getInstance(context)
                pluginRegistry.setOverlayShowing(true)
                val systemNight = (context.resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                    android.content.res.Configuration.UI_MODE_NIGHT_YES
                val isDark = resolveTccPalette(
                    option = AppThemeOption.fromId(repository.themeMode.value),
                    systemDark = systemNight,
                    customAccentArgb = repository.customAccentArgb.value,
                    syncedOption = repository.syncedMegingiardOption.value,
                    syncedAccentArgb = repository.syncedMegingiardAccentArgb.value
                ).isDark
                pluginRegistry.dispatchRefreshAllEnabledTiles(currentProfile, isDark)
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to add assistant overlay on display $targetDisplayId", t)
                lifecycleOwner.onDestroy()
            }
        }
    }

    fun hideAssistantOverlay(immediate: Boolean = false) {
        val action = Runnable {
            if (immediate) {
                cleanupExitingAssistant()
            }
            val view = assistantView ?: return@Runnable
            val lifecycle = assistantLifecycle
            val lp = assistantLayoutParams
            assistantBlurAnimator?.cancel()
            assistantBlurAnimator = null
            assistantView = null
            assistantLifecycle = null
            assistantLayoutParams = null
            isAssistantShowing = false
            PluginRegistry.getInstance(context).setOverlayShowing(false)
            telemetryMonitor.stop()
            PrivilegedBridge.setFpsTrackingActive(false)
            repository.reapplyTouchDisableForCurrentMode()

            if (immediate) {
                try {
                    view.animate().cancel()
                    getWindowManagerForDisplay(bottomDisplayId)?.removeViewImmediate(view)
                } catch (_: Throwable) {
                }
                lifecycle?.onPause()
                lifecycle?.onDestroy()
                trimUiMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
                return@Runnable
            }

            cleanupExitingAssistant(trimWhenIdle = false)
            exitingAssistantView = view
            exitingAssistantLifecycle = lifecycle

            if (lp != null && lp.blurBehindRadius > 0) {
                val startBlurPx = lp.blurBehindRadius
                val exitWm = getWindowManagerForDisplay(bottomDisplayId)
                val animator = ValueAnimator.ofInt(startBlurPx, 0).apply {
                    duration = FADE_DURATION_MS
                    interpolator = AccelerateInterpolator()
                    addUpdateListener { anim ->
                        if (exitingAssistantView !== view) return@addUpdateListener
                        val animatedPx = anim.animatedValue as Int
                        if (applyAssistantBlurLayoutParams(
                                lp = lp,
                                blurBehindRadiusPx = animatedPx,
                                keepBlurLayerAttachedWhenZero = false
                            )
                        ) {
                            try {
                                exitWm?.updateViewLayout(view, lp)
                            } catch (_: Throwable) {
                            }
                        }
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            if (exitingBlurAnimator === animation) {
                                exitingBlurAnimator = null
                            }
                        }
                    })
                }
                exitingBlurAnimator = animator
                animator.start()
            } else if (
                lp != null &&
                applyAssistantBlurLayoutParams(
                    lp = lp,
                    blurBehindRadiusPx = 0,
                    keepBlurLayerAttachedWhenZero = false
                )
            ) {
                try {
                    getWindowManagerForDisplay(bottomDisplayId)?.updateViewLayout(view, lp)
                } catch (_: Throwable) {
                }
            }

            val slideOutDistance =
                (view.height.takeIf { it > 0 } ?: profile.bottomFallbackHeight) * 0.90f
            view.animate()
                .withLayer()
                .translationY(slideOutDistance)
                .alpha(0f)
                .setDuration(FADE_DURATION_MS)
                .setInterpolator(AccelerateInterpolator())
                .withEndAction {
                    if (exitingAssistantView === view) {
                        cleanupExitingAssistant()
                    } else {
                        try {
                            getWindowManagerForDisplay(bottomDisplayId)?.removeViewImmediate(view)
                        } catch (_: Throwable) {
                        }
                        lifecycle?.onPause()
                        lifecycle?.onDestroy()
                    }
                }
                .start()
        }
        if (immediate && Looper.myLooper() == Looper.getMainLooper()) {
            action.run()
        } else {
            mainHandler.post(action)
        }
    }

    /**
     * Synchronizes the top and bottom black blanking overlays with `dual_screen_display_mode`:
     * - 0: Dual-Screen (unblank both unless temporary bottom close is active)
     * - 1: Upper Screen Display Only (blank bottom screen, unblank top screen)
     * - 2: Lower Screen Display Only (blank top screen, unblank bottom screen)
     */
    fun applyDisplayModeOverlays(mode: Int) {
        mainHandler.post {
            when (mode) {
                0 -> {
                    isTemporaryBottomClosed = false
                    setTopScreenBlanked(false)
                    setBottomScreenBlanked(false)
                }
                1 -> {
                    isTemporaryBottomClosed = false
                    hideAssistantOverlay()
                    setTopScreenBlanked(false)
                    setBottomScreenBlanked(true)
                }
                2 -> {
                    isTemporaryBottomClosed = false
                    setBottomScreenBlanked(false)
                    setTopScreenBlanked(true)
                }
            }
        }
    }

    /**
     * Wakes the bottom screen from either temporary close or Mode 1 (Upper Screen Display Only).
     */
    fun wakeBottomScreen() {
        mainHandler.post {
            if (repository.dualScreenDisplayMode.value == 1) {
                repository.setDualScreenDisplayMode(0)
            } else if (isTemporaryBottomClosed || isBottomScreenBlanked) {
                isTemporaryBottomClosed = false
                PrivilegedBridge.setSystemProperty("sys.temp.disabled.touch", "0,0")
                repository.restoreDualScreenFocusLock()
                setBottomScreenBlanked(false)
            }
        }
    }

    fun showRecentAppsOnDisplay(displayId: Int) {
        overviewProxyClient.showOverviewOnDisplay(displayId)
    }

    /**
     * Called when the device screen turns off or wakes up so brightness is restored prior to sleep
     * (on AYN Thor) or backlight power is re-asserted on wake (on Retroid Pocket Duo).
     */
    fun onDeviceScreenInteractiveChanged(interactive: Boolean) {
        mainHandler.post {
            val currentProfile = profile
            if (currentProfile.blankViaBacklightSysfs) {
                if (!interactive) {
                    hideAssistantOverlay(immediate = true)
                    trimUiMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
                } else {
                    repository.reapplyTouchDisableForCurrentMode()
                    PrivilegedBridge.setBacklightPower(context, panelIndex = 0, blanked = isTopScreenBlanked)
                    PrivilegedBridge.setBacklightPower(context, panelIndex = 1, blanked = isBottomScreenBlanked)
                }
                return@post
            }

            val targetBottomDisplayId = currentProfile.bottomDisplayId
            if (!interactive) {
                hideAssistantOverlay(immediate = true)
                trimUiMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
                if (isTopScreenBlanked && !topBrightnessRestoredForSleep) {
                    repository.consumePendingBlankedTopLinear()?.takeIf { it > 0f }?.also {
                        savedTopBrightnessLinear = it
                    }
                    savedTopBrightnessLinear?.let {
                        PrivilegedBridge.setDisplayBrightness(context, TOP_DISPLAY_ID, it, false)
                    }
                    topBrightnessRestoredForSleep = true
                }
                if (isBottomScreenBlanked && !bottomBrightnessRestoredForSleep) {
                    repository.consumePendingBlankedBottomLinear()?.takeIf { it > 0f }?.also {
                        savedBottomBrightnessLinear = it
                    }
                    savedBottomBrightnessLinear?.let {
                        PrivilegedBridge.setDisplayBrightness(context, targetBottomDisplayId, it, false)
                    }
                    bottomBrightnessRestoredForSleep = true
                }
            } else {
                topBrightnessRestoredForSleep = false
                bottomBrightnessRestoredForSleep = false
                repository.reapplyTouchDisableForCurrentMode()
                if (isTopScreenBlanked) {
                    topBlankView?.let { applyImmersiveFullscreen(it) }
                    PrivilegedBridge.setTopScreenBlanked(context, blank = true, showCoverWindow = true)
                    PrivilegedBridge.setDisplayBrightness(context, TOP_DISPLAY_ID, -1.0f, false)
                }
                if (isBottomScreenBlanked) {
                    bottomBlankView?.let { applyImmersiveFullscreen(it) }
                    PrivilegedBridge.setBottomScreenBlanked(context, blank = true, showCoverWindow = true)
                    PrivilegedBridge.setDisplayBrightness(context, targetBottomDisplayId, -1.0f, false)
                }
            }
        }
    }

    fun reassertBlankedHardwareStateIfNeeded() {
        mainHandler.post {
            repository.reapplyTouchDisableForCurrentMode()
            if (profile.blankViaBacklightSysfs) {
                PrivilegedBridge.setBacklightPower(context, panelIndex = 0, blanked = isTopScreenBlanked)
                PrivilegedBridge.setBacklightPower(context, panelIndex = 1, blanked = isBottomScreenBlanked)
            }
        }
    }

    fun performCleanMemoryWithToast() {
        mainHandler.post {
            val (killedCount, availMemStr) = repository.cleanMemory()
            val message = if (killedCount > 0) {
                context.resources.getQuantityString(
                    R.plurals.toast_clean_process_result,
                    killedCount,
                    killedCount,
                    availMemStr
                )
            } else {
                context.getString(R.string.toast_clean_process_successful)
            }
            showBottomToast(message)
        }
    }

    fun performClearAllTasksWithToast() {
        hideAssistantOverlay()
        mainHandler.postDelayed({
            Thread {
                val clearedCount = repository.clearAllRecentTasks()
                mainHandler.post {
                    val message = when {
                        clearedCount > 0 -> context.resources.getQuantityString(
                            R.plurals.toast_cleared_recent_apps,
                            clearedCount,
                            clearedCount
                        )
                        clearedCount == 0 -> context.getString(R.string.toast_cleared_recent_apps_zero)
                        else -> context.getString(R.string.toast_clear_recent_apps_failed)
                    }
                    showBottomToast(message)
                }
            }.start()
        }, 220L)
    }

    fun performSwapScreensWithToast(showToast: Boolean = true) {
        val delayMs = if (isAssistantShowing) {
            hideAssistantOverlay()
            220L
        } else {
            0L
        }
        val runSwap = Runnable {
            Thread {
                val swapped = repository.swapScreens()
                if (showToast) {
                    mainHandler.post {
                        if (swapped) {
                            showBottomToast(context.getString(R.string.toast_swapped_screens))
                        } else {
                            showBottomToast(context.getString(R.string.toast_swap_screens_none))
                        }
                    }
                }
            }.start()
        }
        if (delayMs > 0L) {
            mainHandler.postDelayed(runSwap, delayMs)
        } else {
            runSwap.run()
        }
    }

    fun performToggleTouchLockWithToast() {
        mainHandler.post {
            val locked = repository.toggleTouchLock()
            if (locked) {
                hideAssistantOverlay()
                val msgRes = if (repository.promotedToManager.value) {
                    R.string.toast_touch_lock_enabled_manager
                } else {
                    R.string.toast_touch_lock_enabled_assistant
                }
                showBottomToast(context.getString(msgRes))
            } else {
                PrivilegedBridge.setSystemProperty("sys.temp.disabled.touch", "0,0")
                showBottomToast(context.getString(R.string.toast_touch_lock_disabled))
            }
        }
    }

    fun performScreenshotWithToast(
        targetMode: Int,
        combineBothOverride: Boolean? = null
    ) {
        if (!screenshotInFlight.compareAndSet(false, true)) return
        val delayMs = if (isAssistantShowing) {
            hideAssistantOverlay()
            280L
        } else {
            0L
        }
        val combineBoth = targetMode == SystemSettingsRepository.SCREENSHOT_TARGET_BOTH &&
            (combineBothOverride ?: repository.screenshotCombineBoth.value)
        val runCapture = Runnable {
            Thread {
                try {
                    val ok = PrivilegedBridge.captureScreenshot(
                        context = context,
                        targetMode = targetMode,
                        combineBoth = combineBoth
                    )
                    val msgRes = if (ok) {
                        when (targetMode) {
                            0 -> R.string.toast_screenshot_top_saved
                            1 -> R.string.toast_screenshot_bottom_saved
                            else -> R.string.toast_screenshot_both_saved
                        }
                    } else {
                        when (targetMode) {
                            0 -> R.string.toast_screenshot_top_failed
                            1 -> R.string.toast_screenshot_bottom_failed
                            else -> R.string.toast_screenshot_both_failed
                        }
                    }
                    mainHandler.post {
                        showBottomToast(context.getString(msgRes))
                    }
                } finally {
                    screenshotInFlight.set(false)
                }
            }.start()
        }
        if (delayMs > 0L) {
            mainHandler.postDelayed(runCapture, delayMs)
        } else {
            runCapture.run()
        }
    }

    fun performStartScreenRecording(
        targetMode: Int,
        showStartToast: Boolean = false
    ) {
        val delayMs = if (isAssistantShowing) {
            hideAssistantOverlay()
            280L
        } else {
            0L
        }
        val runStart = Runnable {
            Thread {
                val ok = repository.startScreenRecording(targetMode)
                if (!ok) {
                    val stopReason = repository.screenRecordingState.value.lastStopReason
                    mainHandler.post {
                        val msgRes = if (stopReason == "low_storage") {
                            R.string.toast_recording_low_storage_start
                        } else {
                            R.string.toast_recording_start_failed
                        }
                        showBottomToast(context.getString(msgRes))
                    }
                } else if (showStartToast) {
                    val msgRes = when (targetMode) {
                        0 -> R.string.toast_recording_top_started
                        1 -> R.string.toast_recording_bottom_started
                        else -> R.string.toast_recording_both_started
                    }
                    mainHandler.post {
                        showBottomToast(context.getString(msgRes))
                    }
                }
            }.start()
        }
        if (delayMs > 0L) {
            mainHandler.postDelayed(runStart, delayMs)
        } else {
            runStart.run()
        }
    }

    fun performStopScreenRecordingWithToast(reason: String = "user") {
        Thread {
            val state = repository.stopScreenRecording(reason)
            mainHandler.post {
                val msgRes = if (state.lastCompletedPath.isNotEmpty()) {
                    R.string.toast_recording_saved_to_movies
                } else {
                    R.string.toast_recording_stopped
                }
                showBottomToast(context.getString(msgRes))
            }
        }.start()
    }

    fun openMainActivityOnTopScreen() {
        mainHandler.post {
            try {
                val intent = Intent(context, MainActivity::class.java).apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                    )
                }
                val options = ActivityOptions.makeBasic().apply {
                    launchDisplayId = TOP_DISPLAY_ID
                }
                context.startActivity(intent, options.toBundle())
            } catch (t: Throwable) {
                Log.w(TAG, "Direct startActivity on display 0 failed, using root fallback", t)
                PServerClient.exec(
                    "am start --display 0 --activity-single-top --activity-exclude-from-recents -n ${context.packageName}/.MainActivity",
                    wait = false
                )
            }
        }
    }

    fun openCastSettingsOnTopScreen() {
        val targetDisplayId = resolveCastSettingsTargetDisplayId(
            dualScreenMode = repository.dualScreenDisplayMode.value,
            bottomDisplayId = bottomDisplayId
        )
        hideAssistantOverlay()
        mainHandler.postDelayed({
            val candidateActions = listOf(
                Settings.ACTION_CAST_SETTINGS,
                "android.settings.WIFI_DISPLAY_SETTINGS",
                "android.settings.CONNECTED_DEVICE_SETTINGS"
            )
            var launchedAction: String? = null
            val options = ActivityOptions.makeBasic().apply {
                launchDisplayId = targetDisplayId
            }.toBundle()
            for (action in candidateActions) {
                try {
                    val intent = Intent(action).apply {
                        addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP
                        )
                    }
                    context.startActivity(intent, options)
                    launchedAction = action
                    break
                } catch (_: Throwable) {
                }
            }
            val rootAction = launchedAction ?: Settings.ACTION_CAST_SETTINGS
            val execResult = PServerClient.exec(
                "am start --display $targetDisplayId --activity-clear-top --activity-single-top -a $rootAction",
                wait = false
            )
            if (launchedAction == null && execResult.isFailure) {
                showBottomToast(context.getString(R.string.toast_cast_settings_unavailable))
            } else if (targetDisplayId == TOP_DISPLAY_ID) {
                showBottomToast(context.getString(R.string.toast_cast_choose_on_top))
            }
        }, FADE_DURATION_MS)
    }

    fun performDisconnectScreenCastWithToast() {
        val previousDeviceName = repository.screenCastState.value.deviceName
        Thread {
            val disconnected = repository.disconnectScreenCast()
            mainHandler.post {
                val message = when {
                    !disconnected -> context.getString(R.string.toast_screen_cast_disconnect_failed)
                    previousDeviceName.isNotBlank() ->
                        context.getString(R.string.toast_screen_cast_disconnected_device, previousDeviceName)
                    else -> context.getString(R.string.toast_screen_cast_disconnected)
                }
                showBottomToast(message)
            }
        }.start()
    }

    fun openClusterTuneProfilePickerOnTopScreen() {
        if (!repository.refreshClusterTuneInstalled()) {
            showBottomToast(context.getString(R.string.toast_clustertune_not_installed))
            return
        }
        if (repository.dualScreenDisplayMode.value == 2) {
            showBottomToast(context.getString(R.string.toast_clustertune_top_screen_off))
            return
        }
        Thread {
            val result = repository.openClusterTuneProfilePicker()
            val errorMessage = when (result) {
                ClusterTuneLaunchResult.OPENED -> null
                ClusterTuneLaunchResult.NOT_INSTALLED ->
                    context.getString(R.string.toast_clustertune_not_installed)
                ClusterTuneLaunchResult.TOP_SCREEN_OFF ->
                    context.getString(R.string.toast_clustertune_top_screen_off)
                ClusterTuneLaunchResult.OVERLAY_PERMISSION_DENIED ->
                    context.getString(R.string.toast_clustertune_overlay_permission_denied)
                ClusterTuneLaunchResult.FAILED ->
                    context.getString(R.string.toast_clustertune_open_failed)
            }
            if (errorMessage != null) {
                mainHandler.post { showBottomToast(errorMessage) }
            }
        }.start()
    }

    private fun dismissActiveToast() {
        mainHandler.removeCallbacks(dismissToastRunnable)
        val oldToast = activeToastView ?: return
        val oldDisplayId = activeToastDisplayId
        activeToastView = null
        activeToastDisplayId = -1
        try {
            val targetId = if (oldDisplayId >= 0) oldDisplayId else bottomDisplayId
            getWindowManagerForDisplay(targetId)?.removeViewImmediate(oldToast)
        } catch (_: Throwable) {
        }
    }

    fun showBottomToast(message: String) {
        mainHandler.post {
            dismissActiveToast()
            val currentProfile = profile
            val useTopDisplay = isBottomScreenBlanked ||
                runCatching { repository.dualScreenDisplayMode.value == 1 }.getOrDefault(false)
            val targetDisplayId = if (useTopDisplay) TOP_DISPLAY_ID else currentProfile.bottomDisplayId
            val wm = getWindowManagerForDisplay(targetDisplayId) ?: return@post
            val displayContext = getDisplayContext(targetDisplayId)
            val realSize = if (useTopDisplay) {
                getDisplayRealSize(
                    TOP_DISPLAY_ID,
                    fallbackWidth = 1920,
                    fallbackHeight = 1080
                )
            } else {
                getDisplayRealSize(
                    targetDisplayId,
                    fallbackWidth = currentProfile.bottomFallbackWidth,
                    fallbackHeight = currentProfile.bottomFallbackHeight
                )
            }
            val scale = computeOverlayNormalizedDensity(realSize.x, realSize.y)

            val container = FrameLayout(displayContext)
            val bg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 30.75f * scale
                setColor(Color.parseColor("#CC272727"))
            }
            val textView = TextView(displayContext).apply {
                text = message
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 21.5f * scale)
                background = bg
                val hPad = (30.75f * scale).roundToInt()
                val vPad = (15.4f * scale).roundToInt()
                setPadding(hPad, vPad, hPad, vPad)
            }
            container.addView(
                textView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
            )

            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                y = (123f * scale).roundToInt()
            }

            try {
                addOverlayViewWithPrivilegeFallback(wm, container, lp)
                activeToastView = container
                activeToastDisplayId = targetDisplayId
                mainHandler.postDelayed(dismissToastRunnable, 2200L)
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to show bottom toast", t)
            }
        }
    }

    private fun setTopScreenBlanked(blank: Boolean) {
        if (profile.blankViaBacklightSysfs) {
            if (blank == isTopScreenBlanked && hasSyncedInitialTopBacklight) return
            hasSyncedInitialTopBacklight = true
            isTopScreenBlanked = blank
            PrivilegedBridge.setBacklightPower(context, panelIndex = 0, blanked = blank)
            return
        }
        if (blank == isTopScreenBlanked) return
        topBrightnessRestoredForSleep = false
        val wm = getWindowManagerForDisplay(TOP_DISPLAY_ID) ?: return
        if (blank) {
            isTopScreenBlanked = true
            repository.consumePendingBlankedTopLinear()
            val info = PrivilegedBridge.getDisplayBrightnessInfo(context, TOP_DISPLAY_ID)
            val cur = info.getOrElse(0) { 0.4f }
            if (cur >= 0f) {
                savedTopBrightnessLinear = cur
                PrivilegedBridge.updateSavedBrightness(top = cur)
            }
            PrivilegedBridge.setTopScreenBlanked(context, blank = true, showCoverWindow = false)
            topBlankView?.let { stale ->
                try {
                    wm.removeViewImmediate(stale)
                } catch (_: Throwable) {
                }
                topBlankView = null
            }
            val view = BlankOverlayView(getDisplayContext(TOP_DISPLAY_ID)).apply {
                alpha = 0f
            }
            val lp = createBlankOverlayLayoutParams(TOP_DISPLAY_ID, 1920, 1080)
            try {
                addOverlayViewWithPrivilegeFallback(wm, view, lp)
                applyImmersiveFullscreen(view)
                view.requestFocus()
                topBlankView = view
                ObjectAnimator.ofFloat(view, "alpha", 0f, 1f).apply {
                    duration = FADE_DURATION_MS
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            if (isTopScreenBlanked) {
                                PrivilegedBridge.setTopScreenBlanked(
                                    context,
                                    blank = true,
                                    showCoverWindow = true
                                )
                                PrivilegedBridge.setDisplayBrightness(context, TOP_DISPLAY_ID, -1.0f, false)
                            }
                        }
                    })
                    start()
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to add top blank overlay", t)
            }
        } else {
            isTopScreenBlanked = false
            PrivilegedBridge.setTopScreenBlanked(context, blank = false, showCoverWindow = false)
            val restore = repository.consumePendingBlankedTopLinear()?.takeIf { it > 0f }
                ?: savedTopBrightnessLinear
                ?: (repository.topBrightness.value / 100f).coerceIn(0.01f, 1f)
            savedTopBrightnessLinear = null
            PrivilegedBridge.setDisplayBrightness(context, TOP_DISPLAY_ID, restore, false)
            val view = topBlankView ?: return
            topBlankView = null
            ObjectAnimator.ofFloat(view, "alpha", view.alpha, 0f).apply {
                duration = FADE_DURATION_MS
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        try {
                            wm.removeViewImmediate(view)
                        } catch (_: Throwable) {
                        }
                    }
                })
                start()
            }
        }
    }

    private fun setBottomScreenBlanked(blank: Boolean) {
        val currentProfile = profile
        if (currentProfile.blankViaBacklightSysfs) {
            if (blank == isBottomScreenBlanked && hasSyncedInitialBottomBacklight) return
            hasSyncedInitialBottomBacklight = true
            isBottomScreenBlanked = blank
            PrivilegedBridge.setBacklightPower(context, panelIndex = 1, blanked = blank)
            return
        }
        if (blank == isBottomScreenBlanked) return
        bottomBrightnessRestoredForSleep = false
        val targetBottomDisplayId = currentProfile.bottomDisplayId
        val wm = getWindowManagerForDisplay(targetBottomDisplayId) ?: return
        if (blank) {
            isBottomScreenBlanked = true
            repository.consumePendingBlankedBottomLinear()
            val info = PrivilegedBridge.getDisplayBrightnessInfo(context, targetBottomDisplayId)
            val cur = info.getOrElse(0) { 0.4f }
            if (cur >= 0f) {
                savedBottomBrightnessLinear = cur
                PrivilegedBridge.updateSavedBrightness(bottom = cur)
            }
            PrivilegedBridge.setBottomScreenBlanked(context, blank = true, showCoverWindow = false)
            bottomBlankView?.let { stale ->
                try {
                    wm.removeViewImmediate(stale)
                } catch (_: Throwable) {
                }
                bottomBlankView = null
            }
            val view = BlankOverlayView(getDisplayContext(targetBottomDisplayId)).apply {
                alpha = 0f
            }
            val lp = createBlankOverlayLayoutParams(
                targetBottomDisplayId,
                currentProfile.bottomFallbackWidth,
                currentProfile.bottomFallbackHeight
            )
            try {
                addOverlayViewWithPrivilegeFallback(wm, view, lp)
                applyImmersiveFullscreen(view)
                view.requestFocus()
                bottomBlankView = view
                ObjectAnimator.ofFloat(view, "alpha", 0f, 1f).apply {
                    duration = FADE_DURATION_MS
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            if (isBottomScreenBlanked) {
                                PrivilegedBridge.setBottomScreenBlanked(
                                    context,
                                    blank = true,
                                    showCoverWindow = true
                                )
                                PrivilegedBridge.setDisplayBrightness(
                                    context,
                                    targetBottomDisplayId,
                                    -1.0f,
                                    false
                                )
                            }
                        }
                    })
                    start()
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to add bottom blank overlay", t)
                if (isBottomScreenBlanked) {
                    PrivilegedBridge.setBottomScreenBlanked(
                        context,
                        blank = true,
                        showCoverWindow = true
                    )
                    PrivilegedBridge.setDisplayBrightness(
                        context,
                        targetBottomDisplayId,
                        -1.0f,
                        false
                    )
                }
            }
        } else {
            isBottomScreenBlanked = false
            PrivilegedBridge.setBottomScreenBlanked(context, blank = false, showCoverWindow = false)
            val restore = repository.consumePendingBlankedBottomLinear()?.takeIf { it > 0f }
                ?: savedBottomBrightnessLinear
                ?: (repository.bottomBrightness.value / 100f).coerceIn(0.01f, 1f)
            savedBottomBrightnessLinear = null
            PrivilegedBridge.setDisplayBrightness(context, targetBottomDisplayId, restore, false)
            val view = bottomBlankView ?: return
            bottomBlankView = null
            ObjectAnimator.ofFloat(view, "alpha", view.alpha, 0f).apply {
                duration = FADE_DURATION_MS
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        try {
                            wm.removeViewImmediate(view)
                        } catch (_: Throwable) {
                        }
                    }
                })
                start()
            }
        }
    }

    fun updateAssistantOverlayBackdrop(transparencyPercent: Int, blurPercent: Int) {
        mainHandler.post {
            if (!isAssistantShowing) return@post
            val view = assistantView ?: return@post
            val lp = assistantLayoutParams ?: return@post
            assistantBlurAnimator?.cancel()
            assistantBlurAnimator = null
            val nextBlurPx = computeEffectiveBlurBehindRadiusPx(
                transparencyPercent = transparencyPercent,
                blurPercent = blurPercent,
                widthPx = lp.width,
                heightPx = lp.height
            )
            if (!applyAssistantBlurLayoutParams(
                    lp = lp,
                    blurBehindRadiusPx = nextBlurPx,
                    keepBlurLayerAttachedWhenZero = false
                )
            ) {
                return@post
            }
            try {
                getWindowManagerForDisplay(bottomDisplayId)?.updateViewLayout(view, lp)
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to update assistant overlay blur", t)
            }
        }
    }

    internal fun createAssistantOverlayLayoutParams(
        width: Int,
        height: Int,
        useLocalFocusMode: Boolean,
        blurBehindRadiusPx: Int = 0,
        keepBlurLayerAttachedWhenZero: Boolean = false
    ): WindowManager.LayoutParams {
        @Suppress("DEPRECATION")
        var overlayFlags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_FULLSCREEN or
            WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS or
            WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
        if (useLocalFocusMode) {
            overlayFlags = overlayFlags or WindowManager.LayoutParams.FLAG_LOCAL_FOCUS_MODE
        }
        return WindowManager.LayoutParams(
            width,
            height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            overlayFlags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            windowAnimations = R.style.tcc_anim
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            applyAssistantBlurLayoutParams(
                lp = this,
                blurBehindRadiusPx = blurBehindRadiusPx,
                keepBlurLayerAttachedWhenZero = keepBlurLayerAttachedWhenZero
            )
        }
    }

    private fun createBlankOverlayLayoutParams(
        displayId: Int,
        fallbackWidth: Int,
        fallbackHeight: Int
    ): WindowManager.LayoutParams {
        val size = getDisplayRealSize(displayId, fallbackWidth, fallbackHeight)
        // Replicate stock ScreenUtil.c()/d() flags (132608 = FLAG_ALT_FOCUSABLE_IM | FLAG_FULLSCREEN |
        // FLAG_LAYOUT_NO_LIMITS) without FLAG_NOT_FOCUSABLE so DisplayPolicy/InsetsPolicy allows this
        // fullscreen window to hide the Status Bar and Gesture Bar on Display 0.
        // Never include FLAG_LAYOUT_NO_LIMITS on the secondary bottom display.
        var flags = WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or
            WindowManager.LayoutParams.FLAG_FULLSCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR or
            WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS
        if (profile.useLocalFocusMode) {
            flags = flags or WindowManager.LayoutParams.FLAG_LOCAL_FOCUS_MODE
        }
        if (displayId == TOP_DISPLAY_ID) {
            flags = flags or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        }
        return WindowManager.LayoutParams(
            if (displayId == TOP_DISPLAY_ID) WindowManager.LayoutParams.MATCH_PARENT else size.x,
            if (displayId == TOP_DISPLAY_ID) WindowManager.LayoutParams.MATCH_PARENT else size.y,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
            title = if (displayId == TOP_DISPLAY_ID) "primaryScreenTopLayout" else "secondaryScreenBottomLayout"
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private fun getDisplayRealSize(displayId: Int, fallbackWidth: Int, fallbackHeight: Int): Point {
        val point = Point(fallbackWidth, fallbackHeight)
        val display = displayManager?.getDisplay(displayId)
        if (display != null) {
            @Suppress("DEPRECATION")
            display.getRealSize(point)
        }
        return point
    }

    private fun applyImmersiveFullscreen(view: View) {
        if (view is BlankOverlayView) {
            view.applySystemBarsHidden()
        }
        view.post {
            @Suppress("DEPRECATION")
            view.systemUiVisibility = 4102 or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            val controller = view.windowInsetsController
            if (controller != null) {
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(
                    WindowInsets.Type.statusBars() or
                        WindowInsets.Type.navigationBars() or
                        WindowInsets.Type.systemBars()
                )
            }
        }
    }

    private fun syncDisplayCachesWithLocale() {
        val currentLocaleTags = context.resources.configuration.locales.toLanguageTags()
        if (currentLocaleTags != cachedLocaleTags) {
            displayContextCache.clear()
            windowManagerCache.clear()
            cachedLocaleTags = currentLocaleTags
        }
    }

    private fun getDisplayContext(displayId: Int): Context {
        syncDisplayCachesWithLocale()
        val display = displayManager?.getDisplay(displayId)
            ?: displayManager?.getDisplay(TOP_DISPLAY_ID)
            ?: return context
        val cached = displayContextCache[displayId]
        if (cached != null && cached.display?.displayId == display.displayId) {
            return cached
        }
        return context.createDisplayContext(display).also {
            displayContextCache[displayId] = it
        }
    }

    private fun getWindowManagerForDisplay(displayId: Int): WindowManager? {
        syncDisplayCachesWithLocale()
        windowManagerCache[displayId]?.let { return it }
        return getDisplayContext(displayId).getSystemService(WindowManager::class.java)?.also {
            windowManagerCache[displayId] = it
        }
    }

    /**
     * Attaches [view] using privileged window type [PRIVILEGED_OVERLAY_WINDOW_TYPE] (`2021` /
     * `TYPE_BOOT_PROGRESS`, matching stock `TccServices.u()`) when the root-backed
     * `IWindowSession` proxy is active so the overlay is never force-hidden by
     * `PRIVATE_FLAG_HIDE_NON_SYSTEM_OVERLAY_WINDOWS` (e.g. `com.android.documentsui`),
     * automatically falling back to `TYPE_APPLICATION_OVERLAY` (`2038`) if unavailable.
     */
    @SuppressLint("WrongConstant")
    private fun addOverlayViewWithPrivilegeFallback(
        wm: WindowManager,
        view: View,
        lp: WindowManager.LayoutParams
    ) {
        if (PrivilegedBridge.installPrivilegedWindowSession()) {
            lp.type = PRIVILEGED_OVERLAY_WINDOW_TYPE
            try {
                wm.addView(view, lp)
                return
            } catch (t: Throwable) {
                Log.w(
                    TAG,
                    "Privileged window type ${lp.type} addView failed; falling back to TYPE_APPLICATION_OVERLAY",
                    t
                )
            }
        }
        lp.type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        wm.addView(view, lp)
    }
}
