package com.stormpanda.betterdualscreenassistant.system

import android.app.ActivityManager
import android.app.KeyguardManager
import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.media.MediaRouter
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PatternMatcher
import android.os.PowerManager
import android.os.SystemClock
import android.app.UiModeManager
import android.content.SharedPreferences
import android.provider.Settings
import androidx.compose.ui.graphics.toArgb
import com.stormpanda.betterdualscreenassistant.plugin.BdsaPluginContract
import com.stormpanda.betterdualscreenassistant.plugin.PluginRegistry
import com.stormpanda.betterdualscreenassistant.privileged.PServerClient
import com.stormpanda.betterdualscreenassistant.privileged.PrivilegedBridge
import com.stormpanda.betterdualscreenassistant.privileged.PrivilegedHelperMain
import com.stormpanda.betterdualscreenassistant.privileged.ScreenRecorderEngine
import com.stormpanda.betterdualscreenassistant.ui.theme.AppThemeOption
import com.stormpanda.betterdualscreenassistant.ui.theme.DEFAULT_MEGINGIARD_ACCENT_ARGB
import com.stormpanda.betterdualscreenassistant.ui.theme.TccColorPalette
import com.stormpanda.betterdualscreenassistant.ui.theme.buildOsDynamicColorOverlayEntries
import com.stormpanda.betterdualscreenassistant.ui.theme.resolveTccPalette
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

data class ScreenRecordingState(
    val isRecording: Boolean = false,
    val targetMode: Int = 0,
    val startedElapsedRealtimeMs: Long = 0L,
    val outputPath: String = "",
    val lastCompletedPath: String = "",
    val lastStopReason: String = ""
)

data class ScreenCastState(
    val isCasting: Boolean = false,
    val isConnecting: Boolean = false,
    val deviceName: String = ""
) {
    val isActiveOrConnecting: Boolean
        get() = isCasting || isConnecting
}

enum class ClusterTuneLaunchResult {
    OPENED,
    NOT_INSTALLED,
    TOP_SCREEN_OFF,
    OVERLAY_PERMISSION_DENIED,
    FAILED
}

/**
 * Reactive repository for all AYN Thor dual-screen, performance, fan, controller,
 * brightness, volume, and system settings.
 */
class SystemSettingsRepository(private val context: Context) {

    companion object {
        const val KEY_DUAL_SCREEN_DISPLAY_MODE = "dual_screen_display_mode"
        const val KEY_DUAL_SCREEN_BRIGHTNESS_LEVEL = "dual_screen_brightness_level"
        const val KEY_SCREEN_FOCUS_LOCK = "screen_focus_lock"
        const val KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK = "enable_system_key_focus_lock"
        const val KEY_SECONDARY_SCREEN_VOLUME_LEVEL = "secondary_screen_volume_level"
        const val KEY_SECONDARY_SCREEN_VOLUME_HEADPHONES = "secondary_screen_volume_level_for_headphones"
        const val KEY_PERFORMANCE_MODE = "performance_mode"
        const val KEY_FAN_MODE = "fan_mode"
        const val KEY_FAN_SPEED = "fan_speed"
        const val KEY_TEMP_ABXY_LAYOUT_MODE = "temp_abxy_layout_mode"
        const val KEY_FLIP_BUTTON_LAYOUT = "flip_button_layout"
        const val KEY_NO_CREATE_GAMEPAD_LAYOUT = "no_create_gamepad_button_layout"
        const val KEY_CHARGING_SEPARATION = "is_charging_separation"
        const val KEY_CHARGING_LIMIT_POWER_LIMIT = "charging_limit_power_limit"
        const val CHARGING_POWER_LIMIT_9V = 0
        const val CHARGING_POWER_LIMIT_5V = 1
        const val KEY_VIBRATE_ON = "vibrate_on"
        const val KEY_JOYSTICK_LIGHT_ENABLED = "joystick_light_enabled"
        const val KEY_FORCE_LANDSCAPE = "force_landscape"
        const val KEY_TCC_THEME_MODE = "tcc_theme_mode"
        const val KEY_PEAK_REFRESH_RATE = "peak_refresh_rate"
        const val KEY_MIN_REFRESH_RATE = "min_refresh_rate"
        const val KEY_LED_BRIGHTNESS_PERCENT = "led_light_brightness_percent"
        const val KEY_TRIGGER_INPUT_MODE = "trigger_input_mode"
        const val TRIGGER_MODE_ANALOG = 0
        const val TRIGGER_MODE_DIGITAL = 1
        const val TRIGGER_MODE_BOTH = 2
        const val KEY_CHARGE_LIMIT_80 = "percent_80_charge_limit"
        const val KEY_GAMEPAD_MOUSE_MODE = "global_gamepad_to_mouse_mode"
        const val KEY_ADAPTER_ENABLE = "key_adapter_enable"
        const val KEY_SHOW_FLOATING_ICON = "is_show_floatingIcon"
        const val KEY_KEEP_SCREEN_ON = "keep_screen_on"
        const val KEY_PREVENT_ACCIDENTAL_HOME = "prevent_press_home_accidentally"

        const val PREFS_NAME = "better_dsa_prefs"
        const val PREF_NO_MORE_CLOSE_TIP = "no_more_close_tip"
        const val PREF_REMEMBER_LAST_TAB = "remember_last_tab"
        const val PREF_REMEMBER_LAST_QUICK_TOGGLE_PAGE = "remember_last_quick_toggle_page"
        const val PREF_SHOW_LED_BRIGHTNESS_SLIDER = "show_led_brightness_slider"
        const val PREF_SHOW_SWAP_SCREENS_BUTTON = "show_swap_screens_button"
        const val PREF_SHOW_EDIT_BUTTON = "show_edit_button"
        const val PREF_SHOW_TASKS_BUTTON = "show_tasks_button"
        const val PREF_ACCURATE_GAME_FPS = "accurate_game_fps"
        const val PREF_CPU_FREQ_SCALING_MODE = "cpu_freq_scaling_mode"
        const val PREF_TEMP_FAHRENHEIT = "temp_fahrenheit"
        const val PREF_PROMOTED_TO_MANAGER = "promoted_to_manager"
        const val LAUNCHER_ALIAS_ASSISTANT =
            "com.stormpanda.betterdualscreenassistant.MainActivityAssistantAlias"
        const val LAUNCHER_ALIAS_MANAGER =
            "com.stormpanda.betterdualscreenassistant.MainActivityManagerAlias"
        const val PREF_APP_THEME_MODE = "app_theme_mode"
        const val PREF_UI_LOOK_MODE = "ui_look_mode"
        const val PREF_RETROID_READABILITY_BOOST = "retroid_readability_boost"
        const val PREF_OVERLAY_TRANSPARENCY_PERCENT = "overlay_transparency_percent"
        const val PREF_OVERLAY_CARD_TRANSPARENCY_PERCENT = "overlay_card_transparency_percent"
        const val PREF_OVERLAY_BLUR_PERCENT = "overlay_blur_percent"
        const val OVERLAY_TRANSPARENCY_MIN_PERCENT = 0
        const val OVERLAY_TRANSPARENCY_MAX_PERCENT = 100
        const val OVERLAY_CARD_TRANSPARENCY_MIN_PERCENT = 0
        const val OVERLAY_CARD_TRANSPARENCY_MAX_PERCENT = 100
        const val OVERLAY_BLUR_MIN_PERCENT = 0
        const val OVERLAY_BLUR_MAX_PERCENT = 100
        const val OVERLAY_BLUR_DEFAULT_PERCENT = 30
        const val OVERLAY_BLUR_MIN_INTERNAL_RADIUS = 0
        const val OVERLAY_BLUR_MAX_INTERNAL_RADIUS = 100

        fun resolveOverlayBlurInternalRadius(blurPercent: Int): Float {
            val clamped = blurPercent.coerceIn(OVERLAY_BLUR_MIN_PERCENT, OVERLAY_BLUR_MAX_PERCENT)
            val span = (OVERLAY_BLUR_MAX_INTERNAL_RADIUS - OVERLAY_BLUR_MIN_INTERNAL_RADIUS).toFloat()
            return OVERLAY_BLUR_MIN_INTERNAL_RADIUS + (clamped / 100f) * span
        }
        const val PREF_CUSTOM_ACCENT_ARGB = "custom_accent_argb"
        const val PREF_SYNCED_MEGINGIARD_OPTION_ID = "synced_megingiard_option_id"
        const val PREF_SYNCED_MEGINGIARD_ACCENT_ARGB = "synced_megingiard_accent_argb"
        const val ACTION_DUAL_SCREEN_VOLUME_KEY_EVENT = "dual_screen_action.volume.key.event"
        const val ACTION_WIFI_DISPLAY_STATUS_CHANGED =
            "android.hardware.display.action.WIFI_DISPLAY_STATUS_CHANGED"
        const val CLUSTER_TUNE_PACKAGE = "com.aure.clustertune"
        const val CLUSTER_TUNE_OVERLAY_SERVICE = "com.aure.clustertune/.overlay.OverlayHostService"
        const val ACTION_CLUSTER_TUNE_SHOW_PROFILE_PICKER =
            "com.aure.clustertune.overlay.SHOW_PROFILE_PICKER"
        private const val MEDIA_ROUTER_TYPE_REMOTE_DISPLAY = 4
        const val PREF_INJECT_OS_THEME = "inject_os_theme"
        const val PREF_SAVED_OS_NIGHT_MODE = "saved_os_night_mode"
        const val PREF_SAVED_OS_THEME_JSON = "saved_os_theme_json"
        const val PREF_DUAL_VOLUME_PERCENT = "dual_volume_percent"
        const val PREF_DUAL_BRIGHTNESS_ACTIVE = "dual_brightness_active"
        const val PREF_DUAL_VOLUME_ACTIVE = "dual_volume_active"
        const val DEFAULT_UNMUTE_VOLUME_PERCENT = 50
        const val DEFAULT_UNMUTE_BRIGHTNESS_PERCENT = 50
        const val PREF_QUICK_TILE_ORDER = "quick_tile_order"
        const val PREF_DISABLED_QUICK_TILES = "disabled_quick_tiles"
        const val PREF_KNOWN_QUICK_TILES = "known_quick_tiles"
        const val PREF_SAVED_DUAL_SCREEN_FOCUS_LOCK = "saved_dual_screen_focus_lock"
        const val PREF_SAVED_ENABLE_SYSTEM_KEY_FOCUS_LOCK = "saved_enable_system_key_focus_lock"
        const val PREF_SINGLE_SCREEN_FOCUS_OVERRIDE_ACTIVE = "single_screen_focus_override_active"
        const val PREF_CHARGING_SEPARATION_9V_OVERRIDE_ACTIVE = "charging_separation_9v_override_active"
        const val PREF_SAVED_CHARGING_POWER_LIMIT = "saved_charging_power_limit"
        const val PREF_SAVED_DUAL_SCREEN_IME_PIN_MODE = "saved_dual_screen_ime_pin_mode"
        const val PREF_KEYGUARD_SAVED_IME_PIN_MODE = "keyguard_saved_ime_pin_mode"
        const val PREF_LAST_UNLOCKED_IME_PIN_MODE = "last_unlocked_ime_pin_mode"
        const val PREF_LAST_IME_PIN_BOOT_COUNT = "last_ime_pin_boot_count"
        const val PREF_SCREEN_RECORD_INTERNAL_AUDIO = "screen_record_internal_audio"
        const val PREF_SCREEN_RECORD_MIC_AUDIO = "screen_record_mic_audio"
        const val PREF_SCREEN_RECORD_FPS = "screen_record_fps"
        const val PREF_SCREENSHOT_TARGET_MODE = "screenshot_target_mode"
        const val PREF_SCREENSHOT_COMBINE_BOTH = "screenshot_combine_both"
        const val PREF_BROADCAST_INTENTS_ENABLED = "broadcast_intents_enabled"
        const val PREF_BROADCAST_INTENTS_TOAST_ENABLED = "broadcast_intents_toast_enabled"
        const val PREF_HW_SHORT_PRESS_ENABLED = "hw_short_press_enabled"
        const val PREF_HW_LONG_PRESS_ENABLED = "hw_long_press_enabled"

        const val SCREENSHOT_TARGET_ASK = -1
        const val SCREENSHOT_TARGET_TOP = 0
        const val SCREENSHOT_TARGET_BOTTOM = 1
        const val SCREENSHOT_TARGET_BOTH = 2

        @Volatile
        private var lastAppliedOsThemeSignature: String = ""

        @Volatile
        private var instance: SystemSettingsRepository? = null

        fun getInstance(context: Context): SystemSettingsRepository {
            return instance ?: synchronized(this) {
                instance ?: SystemSettingsRepository(context.applicationContext).also {
                    instance = it
                }
            }
        }

        fun getInstanceIfInitialized(): SystemSettingsRepository? = instance

        fun invalidateOsThemeSignature() {
            lastAppliedOsThemeSignature = ""
        }

        private const val ACTION_OVERLAY_CHANGED = "android.intent.action.OVERLAY_CHANGED"
        private const val OS_THEME_SYNC_DEBOUNCE_MS = 650L
        private const val OS_THEME_OVERLAY_REASSERT_DEBOUNCE_MS = 120L
        internal const val REFRESH_RATE_WRITE_SETTLE_DELAY_MS = 220L
        private const val MIC_STATE_SETTLE_MS = 600L

        private val MEGINGIARD_RELEASE_THEME_URI: Uri =
            Uri.parse("content://com.stormpanda.megingiard.provider/theme")
        private val MEGINGIARD_DEBUG_THEME_URI: Uri =
            Uri.parse("content://com.stormpanda.megingiard.debug.provider/theme")
    }

    private val contentResolver = context.contentResolver
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val displayManager = context.getSystemService(DisplayManager::class.java)
    private val mediaRouter = context.getSystemService(MediaRouter::class.java)
    private val powerManager = context.getSystemService(PowerManager::class.java)
    private val keyguardManager = context.getSystemService(KeyguardManager::class.java)
    private val wifiManager = context.applicationContext.getSystemService(WifiManager::class.java)
    private val bluetoothManager = context.getSystemService(BluetoothManager::class.java)
    private val notificationManager = context.getSystemService(NotificationManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val prefs = DirectBootPrefs.open(context, PREFS_NAME)
    private val bottomDisplayId: Int
        get() = DeviceProfile.current(context).bottomDisplayId
    private val themeSyncExecutor = newExpiringSingleThreadExecutor("BDSA-ThemeSync")
    private val castStateExecutor = newExpiringSingleThreadExecutor("BDSA-CastState")
    private val volumeWriteExecutor = newExpiringSingleThreadExecutor("BDSA-VolumeWrite")

    private fun newExpiringSingleThreadExecutor(threadName: String): ThreadPoolExecutor =
        ThreadPoolExecutor(
            1,
            1,
            30L,
            TimeUnit.SECONDS,
            LinkedBlockingQueue()
        ) { runnable ->
            Thread(runnable, threadName).apply { isDaemon = true }
        }.apply {
            allowCoreThreadTimeOut(true)
        }
    private val castStateEpoch = java.util.concurrent.atomic.AtomicInteger(0)
    private val micStateEpoch = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile
    private var micSettleUntilElapsedMs: Long = 0L

    @Volatile
    private var castDisconnectSettleUntilElapsedMs: Long = 0L
    private val refreshRateWriteLock = Any()

    @Volatile
    private var pendingRefreshRateTarget: Float? = null

    @Volatile
    private var preferredMegingiardThemeUri: Uri? = null

    @Volatile
    private var isSelfDraggingBrightness: Boolean = false

    @Volatile
    private var lastSelfBrightnessChangeElapsedMs: Long = 0L

    @Volatile
    private var isSelfDraggingVolume: Boolean = false

    @Volatile
    private var lastSelfVolumeChangeElapsedMs: Long = 0L

    private var cachedPrimaryMinVol: Int = -1
    private var cachedPrimaryMaxVol: Int = -1

    @Volatile
    private var lastAppliedPrimaryStep: Int = -1

    @Volatile
    private var lastRequestedSecondaryStep: Int = -1

    private val secondaryVolumeWriteLock = Any()
    private var pendingSecondaryVolumeStep: Int = -1
    private var secondaryVolumeWriteScheduled: Boolean = false
    private var debouncedSecondaryStepTarget: Int = -1
    private val debouncedSecondaryVolumeWriteRunnable = Runnable {
        val target = debouncedSecondaryStepTarget
        if (target >= 0) {
            debouncedSecondaryStepTarget = -1
            enqueueSecondaryVolumeStepWrite(target)
        }
    }

    private val displayModeFocusLock = Any()

    @Volatile
    private var isTransitioningDisplayMode: Boolean = false

    @Volatile
    private var pendingBlankedTopLinear: Float? = null

    @Volatile
    private var pendingBlankedBottomLinear: Float? = null

    internal var isDeviceInteractiveOverride: (() -> Boolean)? = null

    @Volatile
    private var pendingSettingsRefreshOnWake: Boolean = false

    @Volatile
    private var pendingBrightnessRefreshOnWake: Boolean = false

    @Volatile
    private var pendingCastRefreshOnWake: Boolean = false

    @Volatile
    private var pendingOsThemeCheckOnWake: Boolean = false

    @Volatile
    private var pendingMegingiardRefreshOnWake: Boolean = false

    @Volatile
    private var pendingClusterTuneRefreshOnWake: Boolean = false

    internal fun consumePendingBlankedTopLinear(): Float? {
        val v = pendingBlankedTopLinear
        pendingBlankedTopLinear = null
        return v
    }

    internal fun consumePendingBlankedBottomLinear(): Float? {
        val v = pendingBlankedBottomLinear
        pendingBlankedBottomLinear = null
        return v
    }

    private fun isInSelfBrightnessGraceWindow(): Boolean {
        if (isSelfDraggingBrightness) return true
        val elapsed = SystemClock.elapsedRealtime() - lastSelfBrightnessChangeElapsedMs
        return elapsed in 0L..250L
    }

    private fun isInSelfVolumeGraceWindow(): Boolean {
        if (isSelfDraggingVolume) return true
        val elapsed = SystemClock.elapsedRealtime() - lastSelfVolumeChangeElapsedMs
        return elapsed in 0L..1500L
    }

    private fun enqueueSecondaryVolumeStepWrite(targetStep: Int) {
        val shouldSubmit: Boolean
        synchronized(secondaryVolumeWriteLock) {
            pendingSecondaryVolumeStep = targetStep
            if (secondaryVolumeWriteScheduled) {
                shouldSubmit = false
            } else {
                secondaryVolumeWriteScheduled = true
                shouldSubmit = true
            }
        }
        if (!shouldSubmit) return
        volumeWriteExecutor.execute {
            while (true) {
                val stepToWrite = synchronized(secondaryVolumeWriteLock) {
                    val next = pendingSecondaryVolumeStep
                    if (next < 0) {
                        secondaryVolumeWriteScheduled = false
                        return@execute
                    }
                    pendingSecondaryVolumeStep = -1
                    next
                }
                PrivilegedBridge.putSystemSettingInt(
                    context,
                    KEY_SECONDARY_SCREEN_VOLUME_LEVEL,
                    stepToWrite
                )
            }
        }
    }

    private val osThemeDeferLock = Any()
    private val activeSettingsUiTokens = LinkedHashSet<Int>()
    private var pendingDeferredOsThemeSync = false
    private var pendingDeferredOsThemeForce = false

    private val launcherAliasDeferLock = Any()
    private val startedMainActivityTokens = LinkedHashSet<Int>()
    private var pendingDeferredLauncherAliasSync = false

    private val debouncedOsThemeSyncRunnable = Runnable {
        val force = synchronized(osThemeDeferLock) {
            val f = pendingDeferredOsThemeForce
            if (activeSettingsUiTokens.isEmpty()) {
                pendingDeferredOsThemeForce = false
            }
            f
        }
        dispatchOrDeferOsThemeSync(force = force)
    }

    private val osThemeIntegrityCheckRunnable = Runnable {
        if (!_injectOsTheme.value) return@Runnable
        val option = AppThemeOption.fromId(_themeMode.value)
        if (option == AppThemeOption.STOCK_SYSTEM ||
            option == AppThemeOption.STOCK_LIGHT ||
            option == AppThemeOption.STOCK_DARK
        ) {
            return@Runnable
        }
        val deferred = synchronized(osThemeDeferLock) {
            if (activeSettingsUiTokens.isNotEmpty()) {
                pendingDeferredOsThemeSync = true
                pendingDeferredOsThemeForce = true
                true
            } else {
                false
            }
        }
        if (deferred) return@Runnable
        if (!PrivilegedBridge.hasActiveOsThemeRequest()) {
            syncOsThemeIfNeeded(force = true)
        } else {
            PrivilegedBridge.reassertOsThemeIfNeeded(context) {
                mainHandler.post { scheduleFloatingIconGestureGuardResync() }
            }
        }
    }

    private val debouncedRefreshRateWriteRunnable = Runnable {
        commitPendingRefreshRate()
    }

    private val floatingIconEarlyResyncRunnable = Runnable {
        resyncFloatingIconGestureGuard()
    }

    private val floatingIconLateResyncRunnable = Runnable {
        resyncFloatingIconGestureGuard()
    }

    // Display Mode: 0 = Dual, 1 = Top Only, 2 = Bottom Only
    private val _dualScreenDisplayMode = MutableStateFlow(getInt(KEY_DUAL_SCREEN_DISPLAY_MODE, 0))
    val dualScreenDisplayMode: StateFlow<Int> = _dualScreenDisplayMode.asStateFlow()

    // Focus Lock: 0 = Auto, 1 = Top, 2 = Bottom
    private val _screenFocusLock = MutableStateFlow(getInt(KEY_SCREEN_FOCUS_LOCK, 0))
    val screenFocusLock: StateFlow<Int> = _screenFocusLock.asStateFlow()

    // Performance Mode: 0 = Normal, 1 = Performance, 2 = High Performance
    private val _performanceMode = MutableStateFlow(getInt(KEY_PERFORMANCE_MODE, 0))
    val performanceMode: StateFlow<Int> = _performanceMode.asStateFlow()

    // Fan Mode: 0 = Off, 1 = Quiet, 4 = Smart, 5 = Sports, 6 = Custom
    private val _fanMode = MutableStateFlow(getInt(KEY_FAN_MODE, 4))
    val fanMode: StateFlow<Int> = _fanMode.asStateFlow()

    // Custom Fan Speed
    private val _fanSpeed = MutableStateFlow(getInt(KEY_FAN_SPEED, 50))
    val fanSpeed: StateFlow<Int> = _fanSpeed.asStateFlow()

    // Controller Style: 0 = Xbox, 1 = Odin/Standard, 2 = Disabled
    private val _controllerStyle = MutableStateFlow(getInt(KEY_TEMP_ABXY_LAYOUT_MODE, 1))
    val controllerStyle: StateFlow<Int> = _controllerStyle.asStateFlow()

    // Charging Separation (Direct Power Supply): false = 0, true = 1
    private val _chargingSeparation = MutableStateFlow(getInt(KEY_CHARGING_SEPARATION, 0) == 1)
    val chargingSeparation: StateFlow<Boolean> = _chargingSeparation.asStateFlow()
    private val chargingPowerLimitLock = Any()
    private var lastObservedChargingSeparation: Boolean = _chargingSeparation.value

    // Vibration: false = 0, true = 1
    private val _vibrateOn = MutableStateFlow(getInt(KEY_VIBRATE_ON, 1) == 1)
    val vibrateOn: StateFlow<Boolean> = _vibrateOn.asStateFlow()

    // Ambient LED
    private val _ambientLightEnabled = MutableStateFlow(readAmbientLightState())
    val ambientLightEnabled: StateFlow<Boolean> = _ambientLightEnabled.asStateFlow()

    // Force Landscape
    private val _forceLandscape = MutableStateFlow(getInt(KEY_FORCE_LANDSCAPE, 1) == 1)
    val forceLandscape: StateFlow<Boolean> = _forceLandscape.asStateFlow()

    // Theme Mode: Stock (1, 3, 4), Sync with Megingiard (100), or Megingiard Theme (101..109)
    private val _themeMode = MutableStateFlow(readSavedThemeMode())
    val themeMode: StateFlow<Int> = _themeMode.asStateFlow()

    // UI Look Mode: 0 = Auto (Device Default), 1 = AYN, 2 = Retroid Pixel
    private val _uiLookMode = MutableStateFlow(prefs.getInt(PREF_UI_LOOK_MODE, 0).coerceIn(0, 2))
    val uiLookMode: StateFlow<Int> = _uiLookMode.asStateFlow()

    private val _retroidReadabilityBoost = MutableStateFlow(
        prefs.getBoolean(PREF_RETROID_READABILITY_BOOST, true)
    )
    val retroidReadabilityBoost: StateFlow<Boolean> = _retroidReadabilityBoost.asStateFlow()

    private val _overlayTransparencyPercent = MutableStateFlow(
        prefs.getInt(PREF_OVERLAY_TRANSPARENCY_PERCENT, OVERLAY_TRANSPARENCY_MIN_PERCENT)
            .coerceIn(OVERLAY_TRANSPARENCY_MIN_PERCENT, OVERLAY_TRANSPARENCY_MAX_PERCENT)
    )
    val overlayTransparencyPercent: StateFlow<Int> = _overlayTransparencyPercent.asStateFlow()

    private val _overlayCardTransparencyPercent = MutableStateFlow(
        prefs.getInt(
            PREF_OVERLAY_CARD_TRANSPARENCY_PERCENT,
            OVERLAY_CARD_TRANSPARENCY_MIN_PERCENT
        ).coerceIn(
            OVERLAY_CARD_TRANSPARENCY_MIN_PERCENT,
            OVERLAY_CARD_TRANSPARENCY_MAX_PERCENT
        )
    )
    val overlayCardTransparencyPercent: StateFlow<Int> = _overlayCardTransparencyPercent.asStateFlow()

    private val _overlayBlurPercent = MutableStateFlow(
        prefs.getInt(PREF_OVERLAY_BLUR_PERCENT, OVERLAY_BLUR_DEFAULT_PERCENT)
            .coerceIn(OVERLAY_BLUR_MIN_PERCENT, OVERLAY_BLUR_MAX_PERCENT)
    )
    val overlayBlurPercent: StateFlow<Int> = _overlayBlurPercent.asStateFlow()

    private val _customAccentArgb = MutableStateFlow(
        prefs.getInt(PREF_CUSTOM_ACCENT_ARGB, DEFAULT_MEGINGIARD_ACCENT_ARGB)
    )
    val customAccentArgb: StateFlow<Int> = _customAccentArgb.asStateFlow()

    private val _syncedMegingiardOption = MutableStateFlow(
        prefs.getInt(PREF_SYNCED_MEGINGIARD_OPTION_ID, AppThemeOption.MEGINGIARD.id)
            .let { savedId ->
                AppThemeOption.entries.firstOrNull { it.id == savedId && it.megingiardIpcName != null }
                    ?: AppThemeOption.MEGINGIARD
            }
    )
    val syncedMegingiardOption: StateFlow<AppThemeOption> = _syncedMegingiardOption.asStateFlow()

    private val _syncedMegingiardAccentArgb = MutableStateFlow<Int?>(
        if (prefs.contains(PREF_SYNCED_MEGINGIARD_ACCENT_ARGB)) {
            prefs.getInt(PREF_SYNCED_MEGINGIARD_ACCENT_ARGB, DEFAULT_MEGINGIARD_ACCENT_ARGB)
        } else {
            null
        }
    )
    val syncedMegingiardAccentArgb: StateFlow<Int?> = _syncedMegingiardAccentArgb.asStateFlow()

    private val _isMegingiardProviderAvailable = MutableStateFlow(isAnyMegingiardInstalled())
    val isMegingiardProviderAvailable: StateFlow<Boolean> = _isMegingiardProviderAvailable.asStateFlow()

    private val _isClusterTuneInstalled = MutableStateFlow(isPackageInstalled(CLUSTER_TUNE_PACKAGE))
    val isClusterTuneInstalled: StateFlow<Boolean> = _isClusterTuneInstalled.asStateFlow()

    private val _injectOsTheme = MutableStateFlow(
        prefs.getBoolean(PREF_INJECT_OS_THEME, false)
    )
    val injectOsTheme: StateFlow<Boolean> = _injectOsTheme.asStateFlow()

    private val _showCloseBottomScreenTip = MutableStateFlow(
        !prefs.getBoolean(PREF_NO_MORE_CLOSE_TIP, false)
    )
    val showCloseBottomScreenTip: StateFlow<Boolean> = _showCloseBottomScreenTip.asStateFlow()

    private val _rememberLastTab = MutableStateFlow(
        prefs.getBoolean(PREF_REMEMBER_LAST_TAB, true)
    )
    val rememberLastTab: StateFlow<Boolean> = _rememberLastTab.asStateFlow()

    private val _rememberLastQuickTogglePage = MutableStateFlow(
        prefs.getBoolean(PREF_REMEMBER_LAST_QUICK_TOGGLE_PAGE, true)
    )
    val rememberLastQuickTogglePage: StateFlow<Boolean> = _rememberLastQuickTogglePage.asStateFlow()

    private val _lastQuickTogglePage = MutableStateFlow(0)
    val lastQuickTogglePage: StateFlow<Int> = _lastQuickTogglePage.asStateFlow()

    private val _showLedBrightnessSlider = MutableStateFlow(
        prefs.getBoolean(PREF_SHOW_LED_BRIGHTNESS_SLIDER, true)
    )
    val showLedBrightnessSlider: StateFlow<Boolean> = _showLedBrightnessSlider.asStateFlow()

    private val _showSwapScreensButton = MutableStateFlow(
        prefs.getBoolean(PREF_SHOW_SWAP_SCREENS_BUTTON, true)
    )
    val showSwapScreensButton: StateFlow<Boolean> = _showSwapScreensButton.asStateFlow()

    private val _showEditButton = MutableStateFlow(
        prefs.getBoolean(PREF_SHOW_EDIT_BUTTON, true)
    )
    val showEditButton: StateFlow<Boolean> = _showEditButton.asStateFlow()

    private val _showTasksButton = MutableStateFlow(
        prefs.getBoolean(PREF_SHOW_TASKS_BUTTON, true)
    )
    val showTasksButton: StateFlow<Boolean> = _showTasksButton.asStateFlow()

    private val _accurateGameFps = MutableStateFlow(
        prefs.getBoolean(PREF_ACCURATE_GAME_FPS, true)
    )
    val accurateGameFps: StateFlow<Boolean> = _accurateGameFps.asStateFlow()

    private val _cpuFreqScalingMode = MutableStateFlow(
        prefs.getBoolean(PREF_CPU_FREQ_SCALING_MODE, false)
    )
    val cpuFreqScalingMode: StateFlow<Boolean> = _cpuFreqScalingMode.asStateFlow()

    private val _tempFahrenheit = MutableStateFlow(
        prefs.getBoolean(PREF_TEMP_FAHRENHEIT, false)
    )
    val tempFahrenheit: StateFlow<Boolean> = _tempFahrenheit.asStateFlow()

    private val _screenshotTargetMode = MutableStateFlow(
        prefs.getInt(PREF_SCREENSHOT_TARGET_MODE, SCREENSHOT_TARGET_ASK)
            .coerceIn(SCREENSHOT_TARGET_ASK, SCREENSHOT_TARGET_BOTH)
    )
    val screenshotTargetMode: StateFlow<Int> = _screenshotTargetMode.asStateFlow()

    private val _screenshotCombineBoth = MutableStateFlow(
        prefs.getBoolean(PREF_SCREENSHOT_COMBINE_BOTH, false)
    )
    val screenshotCombineBoth: StateFlow<Boolean> = _screenshotCombineBoth.asStateFlow()

    private val _broadcastIntentsEnabled = MutableStateFlow(
        prefs.getBoolean(PREF_BROADCAST_INTENTS_ENABLED, false)
    )
    val broadcastIntentsEnabled: StateFlow<Boolean> = _broadcastIntentsEnabled.asStateFlow()

    private val _broadcastIntentsToastEnabled = MutableStateFlow(
        prefs.getBoolean(PREF_BROADCAST_INTENTS_TOAST_ENABLED, true)
    )
    val broadcastIntentsToastEnabled: StateFlow<Boolean> = _broadcastIntentsToastEnabled.asStateFlow()

    private val _hardwareButtonShortPressEnabled = MutableStateFlow(
        prefs.getBoolean(PREF_HW_SHORT_PRESS_ENABLED, true)
    )
    val hardwareButtonShortPressEnabled: StateFlow<Boolean> =
        _hardwareButtonShortPressEnabled.asStateFlow()

    private val _hardwareButtonLongPressEnabled = MutableStateFlow(
        prefs.getBoolean(PREF_HW_LONG_PRESS_ENABLED, true)
    )
    val hardwareButtonLongPressEnabled: StateFlow<Boolean> =
        _hardwareButtonLongPressEnabled.asStateFlow()

    private val _promotedToManager = MutableStateFlow(
        prefs.getBoolean(PREF_PROMOTED_TO_MANAGER, false)
    )
    val promotedToManager: StateFlow<Boolean> = _promotedToManager.asStateFlow()

    private val _ledBrightnessPercent = MutableStateFlow(readLedBrightnessPercent())
    val ledBrightnessPercent: StateFlow<Int> = _ledBrightnessPercent.asStateFlow()

    // Android System Toggles
    private val _wifiEnabled = MutableStateFlow(readWifiEnabled())
    val wifiEnabled: StateFlow<Boolean> = _wifiEnabled.asStateFlow()

    private val _bluetoothEnabled = MutableStateFlow(readBluetoothEnabled())
    val bluetoothEnabled: StateFlow<Boolean> = _bluetoothEnabled.asStateFlow()

    private val _dndEnabled = MutableStateFlow(readDndEnabled())
    val dndEnabled: StateFlow<Boolean> = _dndEnabled.asStateFlow()

    private val _airplaneModeEnabled = MutableStateFlow(readAirplaneModeEnabled())
    val airplaneModeEnabled: StateFlow<Boolean> = _airplaneModeEnabled.asStateFlow()

    private val _screenCastState = MutableStateFlow(ScreenCastState())
    val screenCastState: StateFlow<ScreenCastState> = _screenCastState.asStateFlow()

    private val _microphoneEnabled = MutableStateFlow(true)
    val microphoneEnabled: StateFlow<Boolean> = _microphoneEnabled.asStateFlow()

    // Tools Toggles
    private val _touchLockEnabled = MutableStateFlow(false)
    val touchLockEnabled: StateFlow<Boolean> = _touchLockEnabled.asStateFlow()

    // Trigger Mode: 0 = Analog, 1 = Digital, 2 = Both
    private val _triggerMode = MutableStateFlow(getInt(KEY_TRIGGER_INPUT_MODE, TRIGGER_MODE_BOTH))
    val triggerMode: StateFlow<Int> = _triggerMode.asStateFlow()

    private val _chargeLimit80 = MutableStateFlow(getInt(KEY_CHARGE_LIMIT_80, 0) == 1)
    val chargeLimit80: StateFlow<Boolean> = _chargeLimit80.asStateFlow()

    private val _gamepadMouseMode = MutableStateFlow(getInt(KEY_GAMEPAD_MOUSE_MODE, 0) == 1)
    val gamepadMouseMode: StateFlow<Boolean> = _gamepadMouseMode.asStateFlow()

    private val _keyMapperEnabled = MutableStateFlow(getInt(KEY_ADAPTER_ENABLE, 1) == 1)
    val keyMapperEnabled: StateFlow<Boolean> = _keyMapperEnabled.asStateFlow()

    private val _keepScreenOn = MutableStateFlow(getInt(KEY_KEEP_SCREEN_ON, 0) == 1)
    val keepScreenOn: StateFlow<Boolean> = _keepScreenOn.asStateFlow()

    private val _preventAccidentalHome = MutableStateFlow(readPreventAccidentalHome())
    val preventAccidentalHome: StateFlow<Boolean> = _preventAccidentalHome.asStateFlow()

    private val _unifiedQuickTileOrder = MutableStateFlow(readSavedUnifiedQuickTileOrder())
    val unifiedQuickTileOrder: StateFlow<List<String>> = _unifiedQuickTileOrder.asStateFlow()

    private val _quickTileOrder = MutableStateFlow(extractBuiltInTileOrder(_unifiedQuickTileOrder.value))
    val quickTileOrder: StateFlow<List<QuickSettingTileId>> = _quickTileOrder.asStateFlow()

    private val _disabledQuickTiles = MutableStateFlow(readSavedDisabledQuickTiles())
    val disabledQuickTiles: StateFlow<Set<QuickSettingTileId>> = _disabledQuickTiles.asStateFlow()

    private val _screenRecordInternalAudio = MutableStateFlow(
        prefs.getBoolean(PREF_SCREEN_RECORD_INTERNAL_AUDIO, true)
    )
    val screenRecordInternalAudio: StateFlow<Boolean> = _screenRecordInternalAudio.asStateFlow()

    private val _screenRecordMicAudio = MutableStateFlow(
        prefs.getBoolean(PREF_SCREEN_RECORD_MIC_AUDIO, false)
    )
    val screenRecordMicAudio: StateFlow<Boolean> = _screenRecordMicAudio.asStateFlow()

    private val _screenRecordFps = MutableStateFlow(
        if (prefs.getInt(PREF_SCREEN_RECORD_FPS, 60) <= 30) 30 else 60
    )
    val screenRecordFps: StateFlow<Int> = _screenRecordFps.asStateFlow()

    private val _screenRecordingState = MutableStateFlow(ScreenRecordingState())
    val screenRecordingState: StateFlow<ScreenRecordingState> = _screenRecordingState.asStateFlow()

    @Volatile
    private var lastScannedRecordingPath: String = ""

    // Refresh Rate: 60 or 120
    private val _refreshRate = MutableStateFlow(readRefreshRate())
    val refreshRate: StateFlow<Int> = _refreshRate.asStateFlow()

    // Brightness (0..100%)
    private val _dualBrightness = MutableStateFlow(getInt(KEY_DUAL_SCREEN_BRIGHTNESS_LEVEL, 55))
    val dualBrightness: StateFlow<Int> = _dualBrightness.asStateFlow()

    private val _topBrightness = MutableStateFlow(readDisplayBrightnessPercent(0))
    val topBrightness: StateFlow<Int> = _topBrightness.asStateFlow()

    private val _bottomBrightness = MutableStateFlow(readDisplayBrightnessPercent(bottomDisplayId))
    val bottomBrightness: StateFlow<Int> = _bottomBrightness.asStateFlow()

    private val _isDualBrightnessActive = MutableStateFlow(
        prefs.getBoolean(
            PREF_DUAL_BRIGHTNESS_ACTIVE,
            _dualBrightness.value == _topBrightness.value && _dualBrightness.value == _bottomBrightness.value
        )
    )
    val isDualBrightnessActive: StateFlow<Boolean> = _isDualBrightnessActive.asStateFlow()

    private val _dualBrightnessBeforeMute = MutableStateFlow<Int?>(null)
    val dualBrightnessBeforeMute: StateFlow<Int?> = _dualBrightnessBeforeMute.asStateFlow()

    private val _topBrightnessBeforeMute = MutableStateFlow<Int?>(null)
    val topBrightnessBeforeMute: StateFlow<Int?> = _topBrightnessBeforeMute.asStateFlow()

    private val _bottomBrightnessBeforeMute = MutableStateFlow<Int?>(null)
    val bottomBrightnessBeforeMute: StateFlow<Int?> = _bottomBrightnessBeforeMute.asStateFlow()

    // Volume (0..100% for slider UI)
    private val _dualVolumePercent = MutableStateFlow(readDualVolumePercent())
    val dualVolumePercent: StateFlow<Int> = _dualVolumePercent.asStateFlow()

    private val _primaryVolumePercent = MutableStateFlow(readPrimaryVolumePercent())
    val primaryVolumePercent: StateFlow<Int> = _primaryVolumePercent.asStateFlow()

    private val _secondaryVolumePercent = MutableStateFlow(readSecondaryVolumePercent())
    val secondaryVolumePercent: StateFlow<Int> = _secondaryVolumePercent.asStateFlow()

    private val _isDualVolumeActive = MutableStateFlow(
        prefs.getBoolean(
            PREF_DUAL_VOLUME_ACTIVE,
            _dualVolumePercent.value == _primaryVolumePercent.value && _dualVolumePercent.value == _secondaryVolumePercent.value
        )
    )
    val isDualVolumeActive: StateFlow<Boolean> = _isDualVolumeActive.asStateFlow()

    private val _dualVolumeBeforeMute = MutableStateFlow<Int?>(null)
    val dualVolumeBeforeMute: StateFlow<Int?> = _dualVolumeBeforeMute.asStateFlow()

    private val _primaryVolumeBeforeMute = MutableStateFlow<Int?>(null)
    val primaryVolumeBeforeMute: StateFlow<Int?> = _primaryVolumeBeforeMute.asStateFlow()

    private val _secondaryVolumeBeforeMute = MutableStateFlow<Int?>(null)
    val secondaryVolumeBeforeMute: StateFlow<Int?> = _secondaryVolumeBeforeMute.asStateFlow()

    private val settingsObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            val lastSegment = uri?.lastPathSegment
            if (lastSegment == KEY_CHARGING_LIMIT_POWER_LIMIT) {
                onChargingPowerLimitSettingChanged()
                return
            }
            if (!isDeviceInteractive()) {
                if (lastSegment == KEY_DUAL_SCREEN_DISPLAY_MODE) {
                    refreshAll(
                        refreshDisplayBrightness = false,
                        refreshMegingiardTheme = false
                    )
                    return
                }
                if (lastSegment == KEY_CHARGING_SEPARATION) {
                    val enabled = getInt(KEY_CHARGING_SEPARATION, 0) == 1
                    _chargingSeparation.value = enabled
                    syncChargingPowerLimitForSeparation(enabled)
                    return
                }
                pendingSettingsRefreshOnWake = true
                if (uri == null ||
                    lastSegment == "screen_brightness" ||
                    lastSegment == KEY_DUAL_SCREEN_BRIGHTNESS_LEVEL
                ) {
                    pendingBrightnessRefreshOnWake = true
                }
                return
            }
            if (lastSegment == "screen_brightness") {
                if (!isInSelfBrightnessGraceWindow()) {
                    onExternalDisplayBrightnessChanged(0, fromDisplayListener = false)
                }
                return
            }
            if (lastSegment == KEY_SECONDARY_SCREEN_VOLUME_LEVEL ||
                lastSegment == KEY_SECONDARY_SCREEN_VOLUME_HEADPHONES
            ) {
                if (!isInSelfVolumeGraceWindow()) {
                    val updated = readSecondaryVolumePercent(_secondaryVolumePercent.value)
                    if (updated != _secondaryVolumePercent.value) {
                        _secondaryVolumePercent.value = updated
                        _secondaryVolumeBeforeMute.value = null
                        _dualVolumeBeforeMute.value = null
                        _isDualVolumeActive.value = false
                        lastRequestedSecondaryStep = -1
                        prefs.edit().putBoolean(PREF_DUAL_VOLUME_ACTIVE, false).apply()
                    }
                }
                return
            }
            val refreshBrightness = uri == null || lastSegment == KEY_DUAL_SCREEN_BRIGHTNESS_LEVEL
            refreshAll(
                refreshDisplayBrightness = refreshBrightness && !isInSelfBrightnessGraceWindow(),
                refreshMegingiardTheme = false
            )
        }
    }

    private val displayBrightnessListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != 0 && displayId != bottomDisplayId) return
            if (isInSelfBrightnessGraceWindow()) return
            onExternalDisplayBrightnessChanged(displayId, fromDisplayListener = true)
        }
    }

    private val castRefreshRunnable = Runnable {
        refreshScreenCastStateAsync()
    }

    private val castPostDisconnectRefreshRunnable = Runnable {
        castDisconnectSettleUntilElapsedMs = 0L
        refreshScreenCastStateAsync()
    }

    private val castDisplayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            if (displayId == 0 || displayId == bottomDisplayId) return
            scheduleScreenCastStateRefresh()
        }

        override fun onDisplayRemoved(displayId: Int) {
            if (displayId == 0 || displayId == bottomDisplayId) return
            scheduleScreenCastStateRefresh()
        }

        override fun onDisplayChanged(displayId: Int) {
            if (displayId == 0 || displayId == bottomDisplayId) return
            if (!_screenCastState.value.isActiveOrConnecting && !isWifiDisplayId(displayId)) return
            scheduleScreenCastStateRefresh()
        }
    }

    private val mediaRouterCastCallback = object : MediaRouter.SimpleCallback() {
        override fun onRouteSelected(router: MediaRouter?, type: Int, info: MediaRouter.RouteInfo?) {
            scheduleScreenCastStateRefresh()
        }

        override fun onRouteUnselected(router: MediaRouter?, type: Int, info: MediaRouter.RouteInfo?) {
            scheduleScreenCastStateRefresh()
        }

        override fun onRouteChanged(router: MediaRouter?, info: MediaRouter.RouteInfo?) {
            scheduleScreenCastStateRefresh()
        }

        override fun onRoutePresentationDisplayChanged(
            router: MediaRouter?,
            info: MediaRouter.RouteInfo?
        ) {
            scheduleScreenCastStateRefresh()
        }
    }

    private val megingiardThemeObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            refreshMegingiardSyncedThemeAsync(
                changedUri = uri,
                debounceOsSyncMs = OS_THEME_SYNC_DEBOUNCE_MS
            )
        }
    }

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            PREF_APP_THEME_MODE -> {
                val saved = readSavedThemeMode()
                if (_themeMode.value != saved) {
                    _themeMode.value = saved
                    scheduleOsThemeSync(OS_THEME_SYNC_DEBOUNCE_MS)
                    if (saved == AppThemeOption.SYNC_MEGINGIARD.id) {
                        refreshMegingiardSyncedThemeAsync(
                            changedUri = null,
                            debounceOsSyncMs = OS_THEME_SYNC_DEBOUNCE_MS,
                            forceScheduleOsSync = true
                        )
                    }
                }
            }
            PREF_UI_LOOK_MODE -> {
                _uiLookMode.value = prefs.getInt(PREF_UI_LOOK_MODE, 0).coerceIn(0, 2)
            }
            PREF_RETROID_READABILITY_BOOST -> {
                _retroidReadabilityBoost.value = prefs.getBoolean(PREF_RETROID_READABILITY_BOOST, true)
            }
            PREF_OVERLAY_TRANSPARENCY_PERCENT -> {
                _overlayTransparencyPercent.value = prefs.getInt(
                    PREF_OVERLAY_TRANSPARENCY_PERCENT,
                    OVERLAY_TRANSPARENCY_MIN_PERCENT
                ).coerceIn(
                    OVERLAY_TRANSPARENCY_MIN_PERCENT,
                    OVERLAY_TRANSPARENCY_MAX_PERCENT
                )
            }
            PREF_OVERLAY_CARD_TRANSPARENCY_PERCENT -> {
                _overlayCardTransparencyPercent.value = prefs.getInt(
                    PREF_OVERLAY_CARD_TRANSPARENCY_PERCENT,
                    OVERLAY_CARD_TRANSPARENCY_MIN_PERCENT
                ).coerceIn(
                    OVERLAY_CARD_TRANSPARENCY_MIN_PERCENT,
                    OVERLAY_CARD_TRANSPARENCY_MAX_PERCENT
                )
            }
            PREF_OVERLAY_BLUR_PERCENT -> {
                _overlayBlurPercent.value = prefs.getInt(
                    PREF_OVERLAY_BLUR_PERCENT,
                    OVERLAY_BLUR_DEFAULT_PERCENT
                ).coerceIn(
                    OVERLAY_BLUR_MIN_PERCENT,
                    OVERLAY_BLUR_MAX_PERCENT
                )
            }
            PREF_CUSTOM_ACCENT_ARGB -> {
                val saved = prefs.getInt(
                    PREF_CUSTOM_ACCENT_ARGB,
                    DEFAULT_MEGINGIARD_ACCENT_ARGB
                )
                if (_customAccentArgb.value != saved) {
                    _customAccentArgb.value = saved
                    scheduleOsThemeSync(OS_THEME_SYNC_DEBOUNCE_MS)
                }
            }
            PREF_INJECT_OS_THEME -> {
                val saved = prefs.getBoolean(PREF_INJECT_OS_THEME, false)
                if (_injectOsTheme.value != saved) {
                    _injectOsTheme.value = saved
                    scheduleOsThemeSync(0L)
                }
            }
            PREF_DUAL_VOLUME_PERCENT -> {
                _dualVolumePercent.value = readDualVolumePercent()
            }
            PREF_DUAL_BRIGHTNESS_ACTIVE -> {
                _isDualBrightnessActive.value = prefs.getBoolean(PREF_DUAL_BRIGHTNESS_ACTIVE, false)
            }
            PREF_DUAL_VOLUME_ACTIVE -> {
                _isDualVolumeActive.value = prefs.getBoolean(PREF_DUAL_VOLUME_ACTIVE, false)
            }
            PREF_NO_MORE_CLOSE_TIP -> {
                _showCloseBottomScreenTip.value = !prefs.getBoolean(PREF_NO_MORE_CLOSE_TIP, false)
            }
            PREF_REMEMBER_LAST_TAB -> {
                _rememberLastTab.value = prefs.getBoolean(PREF_REMEMBER_LAST_TAB, true)
            }
            PREF_REMEMBER_LAST_QUICK_TOGGLE_PAGE -> {
                val enabled = prefs.getBoolean(PREF_REMEMBER_LAST_QUICK_TOGGLE_PAGE, true)
                _rememberLastQuickTogglePage.value = enabled
                if (!enabled) {
                    _lastQuickTogglePage.value = 0
                }
            }
            PREF_SHOW_LED_BRIGHTNESS_SLIDER -> {
                _showLedBrightnessSlider.value =
                    prefs.getBoolean(PREF_SHOW_LED_BRIGHTNESS_SLIDER, true)
            }
            PREF_SHOW_SWAP_SCREENS_BUTTON -> {
                _showSwapScreensButton.value =
                    prefs.getBoolean(PREF_SHOW_SWAP_SCREENS_BUTTON, true)
            }
            PREF_SHOW_EDIT_BUTTON -> {
                _showEditButton.value =
                    prefs.getBoolean(PREF_SHOW_EDIT_BUTTON, true)
            }
            PREF_SHOW_TASKS_BUTTON -> {
                _showTasksButton.value =
                    prefs.getBoolean(PREF_SHOW_TASKS_BUTTON, true)
            }
            PREF_ACCURATE_GAME_FPS -> {
                _accurateGameFps.value =
                    prefs.getBoolean(PREF_ACCURATE_GAME_FPS, true)
            }
            PREF_CPU_FREQ_SCALING_MODE -> {
                _cpuFreqScalingMode.value =
                    prefs.getBoolean(PREF_CPU_FREQ_SCALING_MODE, false)
            }
            PREF_TEMP_FAHRENHEIT -> {
                _tempFahrenheit.value =
                    prefs.getBoolean(PREF_TEMP_FAHRENHEIT, false)
            }
            PREF_SCREENSHOT_TARGET_MODE -> {
                _screenshotTargetMode.value =
                    prefs.getInt(PREF_SCREENSHOT_TARGET_MODE, SCREENSHOT_TARGET_ASK)
                        .coerceIn(SCREENSHOT_TARGET_ASK, SCREENSHOT_TARGET_BOTH)
            }
            PREF_SCREENSHOT_COMBINE_BOTH -> {
                _screenshotCombineBoth.value =
                    prefs.getBoolean(PREF_SCREENSHOT_COMBINE_BOTH, false)
            }
            PREF_BROADCAST_INTENTS_ENABLED -> {
                _broadcastIntentsEnabled.value =
                    prefs.getBoolean(PREF_BROADCAST_INTENTS_ENABLED, false)
            }
            PREF_BROADCAST_INTENTS_TOAST_ENABLED -> {
                _broadcastIntentsToastEnabled.value =
                    prefs.getBoolean(PREF_BROADCAST_INTENTS_TOAST_ENABLED, true)
            }
            PREF_HW_SHORT_PRESS_ENABLED -> {
                _hardwareButtonShortPressEnabled.value =
                    prefs.getBoolean(PREF_HW_SHORT_PRESS_ENABLED, true)
            }
            PREF_HW_LONG_PRESS_ENABLED -> {
                _hardwareButtonLongPressEnabled.value =
                    prefs.getBoolean(PREF_HW_LONG_PRESS_ENABLED, true)
            }
            PREF_PROMOTED_TO_MANAGER -> {
                val saved = prefs.getBoolean(PREF_PROMOTED_TO_MANAGER, false)
                if (_promotedToManager.value != saved) {
                    _promotedToManager.value = saved
                    dispatchOrDeferLauncherAliasSync()
                }
            }
            PREF_QUICK_TILE_ORDER -> {
                val unified = readSavedUnifiedQuickTileOrder()
                _unifiedQuickTileOrder.value = unified
                _quickTileOrder.value = extractBuiltInTileOrder(unified)
            }
            PREF_DISABLED_QUICK_TILES -> {
                _disabledQuickTiles.value = readSavedDisabledQuickTiles()
            }
            PREF_SCREEN_RECORD_INTERNAL_AUDIO -> {
                _screenRecordInternalAudio.value =
                    prefs.getBoolean(PREF_SCREEN_RECORD_INTERNAL_AUDIO, true)
            }
            PREF_SCREEN_RECORD_MIC_AUDIO -> {
                _screenRecordMicAudio.value =
                    prefs.getBoolean(PREF_SCREEN_RECORD_MIC_AUDIO, false)
            }
            PREF_SCREEN_RECORD_FPS -> {
                _screenRecordFps.value =
                    if (prefs.getInt(PREF_SCREEN_RECORD_FPS, 60) <= 30) 30 else 60
            }
        }
    }

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                "android.media.VOLUME_CHANGED_ACTION" -> {
                    val updated = readPrimaryVolumePercent(_primaryVolumePercent.value)
                    if (updated != _primaryVolumePercent.value) {
                        _primaryVolumePercent.value = updated
                        lastAppliedPrimaryStep = -1
                        _primaryVolumeBeforeMute.value = null
                        _dualVolumeBeforeMute.value = null
                        _isDualVolumeActive.value = false
                        prefs.edit().putBoolean(PREF_DUAL_VOLUME_ACTIVE, false).apply()
                    }
                }
                WifiManager.WIFI_STATE_CHANGED_ACTION -> {
                    _wifiEnabled.value = readWifiEnabled()
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    _bluetoothEnabled.value = readBluetoothEnabled()
                }
                NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED -> {
                    _dndEnabled.value = readDndEnabled()
                }
                Intent.ACTION_AIRPLANE_MODE_CHANGED -> {
                    _airplaneModeEnabled.value = readAirplaneModeEnabled()
                }
                ACTION_WIFI_DISPLAY_STATUS_CHANGED -> {
                    scheduleScreenCastStateRefresh()
                }
                Intent.ACTION_USER_UNLOCKED -> {
                    _themeMode.value = readSavedThemeMode()
                    _customAccentArgb.value = prefs.getInt(
                        PREF_CUSTOM_ACCENT_ARGB,
                        DEFAULT_MEGINGIARD_ACCENT_ARGB
                    )
                    _injectOsTheme.value = prefs.getBoolean(PREF_INJECT_OS_THEME, false)
                    registerMegingiardContentObservers()
                    refreshMegingiardSyncedThemeAsync(
                        changedUri = null,
                        debounceOsSyncMs = 0L,
                        forceScheduleOsSync = true,
                        forceApplyOsTheme = true
                    )
                }
            }
        }
    }

    private val overlayChangedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ACTION_OVERLAY_CHANGED) return
            val pkg = intent.data?.schemeSpecificPart
            if (pkg == null || pkg == "android") {
                if (!isDeviceInteractive()) {
                    pendingOsThemeCheckOnWake = true
                    return
                }
                requestOsThemeIntegrityCheck()
            }
        }
    }

    private val megingiardPackageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val pkg = intent?.data?.schemeSpecificPart ?: return
            if (pkg == "com.stormpanda.megingiard" || pkg == "com.stormpanda.megingiard.debug") {
                if (!isDeviceInteractive()) {
                    pendingMegingiardRefreshOnWake = true
                    return
                }
                registerMegingiardContentObservers()
                refreshMegingiardSyncedThemeAsync(changedUri = null, debounceOsSyncMs = 0L)
            } else if (pkg == CLUSTER_TUNE_PACKAGE) {
                if (!isDeviceInteractive()) {
                    pendingClusterTuneRefreshOnWake = true
                    return
                }
                refreshClusterTuneInstalled()
            }
        }
    }

    private val dualScreenVolumeKeyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ACTION_DUAL_SCREEN_VOLUME_KEY_EVENT) return
            val keyType = intent.getStringExtra("key_type") ?: return
            val maxVol = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15
            val minVol = audioManager?.getStreamMinVolume(AudioManager.STREAM_MUSIC) ?: 0
            val curPrimary = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: -1
            val curSecondary = getInt(KEY_SECONDARY_SCREEN_VOLUME_LEVEL, 7).coerceIn(0, 15)
            when (keyType) {
                "KEYCODE_VOLUME_UP" -> {
                    if (curPrimary >= maxVol && curSecondary < 15) {
                        val next = (curSecondary + 1).coerceIn(0, 15)
                        PrivilegedBridge.putSystemSettingInt(
                            this@SystemSettingsRepository.context,
                            KEY_SECONDARY_SCREEN_VOLUME_LEVEL,
                            next
                        )
                        _secondaryVolumePercent.value =
                            ((next / 15f) * 100f).roundToInt().coerceIn(0, 100)
                        _secondaryVolumeBeforeMute.value = null
                        _dualVolumeBeforeMute.value = null
                        _isDualVolumeActive.value = false
                        prefs.edit().putBoolean(PREF_DUAL_VOLUME_ACTIVE, false).apply()
                    }
                }
                "KEYCODE_VOLUME_DOWN" -> {
                    if (curPrimary in 0..minVol && curSecondary > 0) {
                        val next = (curSecondary - 1).coerceIn(0, 15)
                        PrivilegedBridge.putSystemSettingInt(
                            this@SystemSettingsRepository.context,
                            KEY_SECONDARY_SCREEN_VOLUME_LEVEL,
                            next
                        )
                        _secondaryVolumePercent.value =
                            ((next / 15f) * 100f).roundToInt().coerceIn(0, 100)
                        _secondaryVolumeBeforeMute.value = null
                        _dualVolumeBeforeMute.value = null
                        _isDualVolumeActive.value = false
                        prefs.edit().putBoolean(PREF_DUAL_VOLUME_ACTIVE, false).apply()
                    }
                }
            }
        }
    }

    private var isDualScreenVolumeKeyReceiverRegistered = false

    private var isRegistered = false

    private fun registerMegingiardContentObservers() {
        try {
            contentResolver.unregisterContentObserver(megingiardThemeObserver)
        } catch (_: Throwable) {
        }
        if (isProviderAuthorityInstalled(MEGINGIARD_RELEASE_THEME_URI)) {
            try {
                contentResolver.registerContentObserver(
                    MEGINGIARD_RELEASE_THEME_URI,
                    true,
                    megingiardThemeObserver
                )
            } catch (_: Throwable) {
            }
        }
        if (isProviderAuthorityInstalled(MEGINGIARD_DEBUG_THEME_URI)) {
            try {
                contentResolver.registerContentObserver(
                    MEGINGIARD_DEBUG_THEME_URI,
                    true,
                    megingiardThemeObserver
                )
            } catch (_: Throwable) {
            }
        }
    }

    fun register() {
        if (isRegistered) return
        isRegistered = true
        val profile = DeviceProfile.current(context)
        val keys = buildList {
            add(KEY_DUAL_SCREEN_DISPLAY_MODE)
            add(KEY_DUAL_SCREEN_BRIGHTNESS_LEVEL)
            add(KEY_SCREEN_FOCUS_LOCK)
            add(KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK)
            add(KEY_SECONDARY_SCREEN_VOLUME_LEVEL)
            add(KEY_SECONDARY_SCREEN_VOLUME_HEADPHONES)
            add(KEY_PERFORMANCE_MODE)
            add(KEY_FAN_MODE)
            add(KEY_FAN_SPEED)
            add(KEY_TEMP_ABXY_LAYOUT_MODE)
            add(KEY_CHARGING_SEPARATION)
            add(KEY_CHARGING_LIMIT_POWER_LIMIT)
            add(KEY_VIBRATE_ON)
            add(KEY_JOYSTICK_LIGHT_ENABLED)
            add(KEY_FORCE_LANDSCAPE)
            add(KEY_TCC_THEME_MODE)
            add(KEY_PEAK_REFRESH_RATE)
            add(KEY_LED_BRIGHTNESS_PERCENT)
            add(KEY_TRIGGER_INPUT_MODE)
            add(KEY_CHARGE_LIMIT_80)
            add(KEY_GAMEPAD_MOUSE_MODE)
            add(KEY_ADAPTER_ENABLE)
            add(KEY_KEEP_SCREEN_ON)
            if (profile.supportsPreventAccidentalHome) {
                add(KEY_PREVENT_ACCIDENTAL_HOME)
            }
            add("screen_brightness")
        }
        for (key in keys) {
            contentResolver.registerContentObserver(
                Settings.System.getUriFor(key),
                false,
                settingsObserver
            )
        }
        val globalKeys = listOf(
            Settings.Global.WIFI_ON,
            Settings.Global.BLUETOOTH_ON,
            Settings.Global.AIRPLANE_MODE_ON,
            "zen_mode"
        )
        for (gKey in globalKeys) {
            contentResolver.registerContentObserver(
                Settings.Global.getUriFor(gKey),
                false,
                settingsObserver
            )
        }
        registerMegingiardContentObservers()
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        val filter = IntentFilter().apply {
            addAction("android.media.VOLUME_CHANGED_ACTION")
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
            addAction(ACTION_WIFI_DISPLAY_STATUS_CHANGED)
            addAction(Intent.ACTION_USER_UNLOCKED)
        }
        context.registerReceiver(volumeReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        val pkgFilter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        context.registerReceiver(megingiardPackageReceiver, pkgFilter, Context.RECEIVER_NOT_EXPORTED)
        val overlayFilter = IntentFilter(ACTION_OVERLAY_CHANGED).apply {
            addDataScheme("package")
            addDataSchemeSpecificPart("android", PatternMatcher.PATTERN_LITERAL)
        }
        context.registerReceiver(overlayChangedReceiver, overlayFilter, Context.RECEIVER_NOT_EXPORTED)
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.TIRAMISU) {
            try {
                context.registerReceiver(
                    dualScreenVolumeKeyReceiver,
                    IntentFilter(ACTION_DUAL_SCREEN_VOLUME_KEY_EVENT),
                    android.Manifest.permission.DUMP,
                    null,
                    Context.RECEIVER_EXPORTED
                )
                isDualScreenVolumeKeyReceiverRegistered = true
            } catch (_: Throwable) {
                isDualScreenVolumeKeyReceiverRegistered = false
            }
        }
        registerDisplayBrightnessListener()
        try {
            displayManager?.registerDisplayListener(castDisplayListener, mainHandler)
        } catch (_: Throwable) {
        }
        try {
            mediaRouter?.addCallback(MEDIA_ROUTER_TYPE_REMOTE_DISPLAY, mediaRouterCastCallback, 0)
        } catch (_: Throwable) {
        }
        refreshAll()
        dispatchOrDeferLauncherAliasSync()
        resyncFloatingIconGestureGuard()
        if (!profile.supportsPreventAccidentalHome) {
            themeSyncExecutor.execute {
                resetUnsupportedPreventAccidentalHomeIfNeeded()
            }
        }
    }

    fun unregister() {
        mainHandler.removeCallbacks(debouncedOsThemeSyncRunnable)
        mainHandler.removeCallbacks(osThemeIntegrityCheckRunnable)
        mainHandler.removeCallbacks(debouncedRefreshRateWriteRunnable)
        mainHandler.removeCallbacks(debouncedSecondaryVolumeWriteRunnable)
        mainHandler.removeCallbacks(floatingIconEarlyResyncRunnable)
        mainHandler.removeCallbacks(floatingIconLateResyncRunnable)
        mainHandler.removeCallbacks(castRefreshRunnable)
        mainHandler.removeCallbacks(castPostDisconnectRefreshRunnable)
        pendingSettingsRefreshOnWake = false
        pendingBrightnessRefreshOnWake = false
        pendingCastRefreshOnWake = false
        pendingOsThemeCheckOnWake = false
        pendingMegingiardRefreshOnWake = false
        pendingClusterTuneRefreshOnWake = false
        if (pendingRefreshRateTarget != null) {
            commitPendingRefreshRate()
        }
        if (!isRegistered) return
        isRegistered = false
        try {
            displayManager?.unregisterDisplayListener(displayBrightnessListener)
        } catch (_: Throwable) {
        }
        try {
            displayManager?.unregisterDisplayListener(castDisplayListener)
        } catch (_: Throwable) {
        }
        try {
            mediaRouter?.removeCallback(mediaRouterCastCallback)
        } catch (_: Throwable) {
        }
        try {
            contentResolver.unregisterContentObserver(settingsObserver)
        } catch (_: Throwable) {
        }
        try {
            contentResolver.unregisterContentObserver(megingiardThemeObserver)
        } catch (_: Throwable) {
        }
        try {
            prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        } catch (_: Throwable) {
        }
        try {
            context.unregisterReceiver(volumeReceiver)
        } catch (_: Throwable) {
        }
        try {
            context.unregisterReceiver(megingiardPackageReceiver)
        } catch (_: Throwable) {
        }
        try {
            context.unregisterReceiver(overlayChangedReceiver)
        } catch (_: Throwable) {
        }
        if (isDualScreenVolumeKeyReceiverRegistered) {
            isDualScreenVolumeKeyReceiverRegistered = false
            try {
                context.unregisterReceiver(dualScreenVolumeKeyReceiver)
            } catch (_: Throwable) {
            }
        }
    }

    private fun registerDisplayBrightnessListener() {
        val dm = displayManager ?: return
        try {
            // Register with EVENT_FLAG_DISPLAY_BRIGHTNESS (1L << 3 = 8L), matching SystemUI
            // DisplayTrackerImpl and stock DualScreenAssistant Z0.a.b
            val method = DisplayManager::class.java.getMethod(
                "registerDisplayListener",
                DisplayManager.DisplayListener::class.java,
                Handler::class.java,
                Long::class.javaPrimitiveType
            )
            method.invoke(dm, displayBrightnessListener, mainHandler, 8L)
        } catch (_: Throwable) {
            try {
                dm.registerDisplayListener(displayBrightnessListener, mainHandler)
            } catch (_: Throwable) {
            }
        }
    }

    fun refreshAll(
        refreshDisplayBrightness: Boolean = true,
        refreshMegingiardTheme: Boolean = true
    ) {
        synchronized(displayModeFocusLock) {
            val currentDisplayMode = getInt(KEY_DUAL_SCREEN_DISPLAY_MODE, 0)
            var currentFocusLock = getInt(KEY_SCREEN_FOCUS_LOCK, 0)
            _dualScreenDisplayMode.value = currentDisplayMode
            if (!isTransitioningDisplayMode && currentDisplayMode == 0) {
                val overrideActive = prefs.getBoolean(PREF_SINGLE_SCREEN_FOCUS_OVERRIDE_ACTIVE, false)
                if (overrideActive) {
                    restoreDualScreenFocusLockLocked()
                    currentFocusLock = _screenFocusLock.value
                } else {
                    val currentEnableKeyFocus = getInt(KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, 0).coerceIn(0, 1)
                    prefs.edit()
                        .putInt(PREF_SAVED_DUAL_SCREEN_FOCUS_LOCK, currentFocusLock.coerceIn(0, 2))
                        .putInt(PREF_SAVED_ENABLE_SYSTEM_KEY_FOCUS_LOCK, currentEnableKeyFocus)
                        .apply()
                }
            }
            _screenFocusLock.value = currentFocusLock
        }
        _performanceMode.value = getInt(KEY_PERFORMANCE_MODE, 0)
        _fanMode.value = getInt(KEY_FAN_MODE, 4)
        _fanSpeed.value = getInt(KEY_FAN_SPEED, 50)
        _controllerStyle.value = getInt(KEY_TEMP_ABXY_LAYOUT_MODE, 1)
        val currentChargingSeparation = getInt(KEY_CHARGING_SEPARATION, 0) == 1
        _chargingSeparation.value = currentChargingSeparation
        syncChargingPowerLimitForSeparation(currentChargingSeparation)
        _vibrateOn.value = getInt(KEY_VIBRATE_ON, 1) == 1
        _ambientLightEnabled.value = readAmbientLightState()
        _forceLandscape.value = getInt(KEY_FORCE_LANDSCAPE, 1) == 1
        _themeMode.value = readSavedThemeMode()
        _uiLookMode.value = prefs.getInt(PREF_UI_LOOK_MODE, 0).coerceIn(0, 2)
        _retroidReadabilityBoost.value = prefs.getBoolean(PREF_RETROID_READABILITY_BOOST, true)
        _overlayTransparencyPercent.value = prefs.getInt(
            PREF_OVERLAY_TRANSPARENCY_PERCENT,
            OVERLAY_TRANSPARENCY_MIN_PERCENT
        ).coerceIn(
            OVERLAY_TRANSPARENCY_MIN_PERCENT,
            OVERLAY_TRANSPARENCY_MAX_PERCENT
        )
        _overlayCardTransparencyPercent.value = prefs.getInt(
            PREF_OVERLAY_CARD_TRANSPARENCY_PERCENT,
            OVERLAY_CARD_TRANSPARENCY_MIN_PERCENT
        ).coerceIn(
            OVERLAY_CARD_TRANSPARENCY_MIN_PERCENT,
            OVERLAY_CARD_TRANSPARENCY_MAX_PERCENT
        )
        _overlayBlurPercent.value = prefs.getInt(
            PREF_OVERLAY_BLUR_PERCENT,
            OVERLAY_BLUR_DEFAULT_PERCENT
        ).coerceIn(
            OVERLAY_BLUR_MIN_PERCENT,
            OVERLAY_BLUR_MAX_PERCENT
        )
        _customAccentArgb.value = prefs.getInt(
            PREF_CUSTOM_ACCENT_ARGB,
            DEFAULT_MEGINGIARD_ACCENT_ARGB
        )
        _injectOsTheme.value = prefs.getBoolean(PREF_INJECT_OS_THEME, false)
        _showCloseBottomScreenTip.value = !prefs.getBoolean(PREF_NO_MORE_CLOSE_TIP, false)
        _rememberLastTab.value = prefs.getBoolean(PREF_REMEMBER_LAST_TAB, true)
        _rememberLastQuickTogglePage.value = prefs.getBoolean(PREF_REMEMBER_LAST_QUICK_TOGGLE_PAGE, true)
        _showLedBrightnessSlider.value = prefs.getBoolean(PREF_SHOW_LED_BRIGHTNESS_SLIDER, true)
        _showSwapScreensButton.value = prefs.getBoolean(PREF_SHOW_SWAP_SCREENS_BUTTON, true)
        _showEditButton.value = prefs.getBoolean(PREF_SHOW_EDIT_BUTTON, true)
        _showTasksButton.value = prefs.getBoolean(PREF_SHOW_TASKS_BUTTON, true)
        _accurateGameFps.value = prefs.getBoolean(PREF_ACCURATE_GAME_FPS, true)
        _cpuFreqScalingMode.value = prefs.getBoolean(PREF_CPU_FREQ_SCALING_MODE, false)
        _tempFahrenheit.value = prefs.getBoolean(PREF_TEMP_FAHRENHEIT, false)
        _screenshotTargetMode.value =
            prefs.getInt(PREF_SCREENSHOT_TARGET_MODE, SCREENSHOT_TARGET_ASK)
                .coerceIn(SCREENSHOT_TARGET_ASK, SCREENSHOT_TARGET_BOTH)
        _screenshotCombineBoth.value = prefs.getBoolean(PREF_SCREENSHOT_COMBINE_BOTH, false)
        _broadcastIntentsEnabled.value = prefs.getBoolean(PREF_BROADCAST_INTENTS_ENABLED, false)
        _broadcastIntentsToastEnabled.value =
            prefs.getBoolean(PREF_BROADCAST_INTENTS_TOAST_ENABLED, true)
        _hardwareButtonShortPressEnabled.value =
            prefs.getBoolean(PREF_HW_SHORT_PRESS_ENABLED, true)
        _hardwareButtonLongPressEnabled.value =
            prefs.getBoolean(PREF_HW_LONG_PRESS_ENABLED, true)
        _promotedToManager.value = prefs.getBoolean(PREF_PROMOTED_TO_MANAGER, false)
        _ledBrightnessPercent.value = readLedBrightnessPercent(_ledBrightnessPercent.value)
        _wifiEnabled.value = readWifiEnabled()
        _bluetoothEnabled.value = readBluetoothEnabled()
        _dndEnabled.value = readDndEnabled()
        _airplaneModeEnabled.value = readAirplaneModeEnabled()
        refreshScreenCastStateAsync()
        refreshMicrophoneEnabledAsync()
        _triggerMode.value = getInt(KEY_TRIGGER_INPUT_MODE, TRIGGER_MODE_BOTH)
        _chargeLimit80.value = getInt(KEY_CHARGE_LIMIT_80, 0) == 1
        _gamepadMouseMode.value = getInt(KEY_GAMEPAD_MOUSE_MODE, 0) == 1
        _keyMapperEnabled.value = getInt(KEY_ADAPTER_ENABLE, 1) == 1
        _keepScreenOn.value = getInt(KEY_KEEP_SCREEN_ON, 0) == 1
        _preventAccidentalHome.value = readPreventAccidentalHome()
        refreshClusterTuneInstalled()
        val unifiedOrder = readSavedUnifiedQuickTileOrder()
        _unifiedQuickTileOrder.value = unifiedOrder
        _quickTileOrder.value = extractBuiltInTileOrder(unifiedOrder)
        _disabledQuickTiles.value = readSavedDisabledQuickTiles()
        if (refreshMegingiardTheme) {
            refreshMegingiardSyncedThemeAsync(changedUri = null, debounceOsSyncMs = 0L)
        } else {
            syncOsThemeIfNeeded()
        }
        val pendingRefreshRate = synchronized(refreshRateWriteLock) { pendingRefreshRateTarget }
        _refreshRate.value = pendingRefreshRate?.roundToInt() ?: readRefreshRate()
        _dualBrightness.value = getInt(KEY_DUAL_SCREEN_BRIGHTNESS_LEVEL, 55)
        if (refreshDisplayBrightness) {
            _topBrightness.value = readDisplayBrightnessPercent(0, _topBrightness.value)
            _bottomBrightness.value = readDisplayBrightnessPercent(bottomDisplayId, _bottomBrightness.value)
            if (_topBrightness.value > 0) {
                _topBrightnessBeforeMute.value = null
            }
            if (_bottomBrightness.value > 0) {
                _bottomBrightnessBeforeMute.value = null
            }
            if (_topBrightness.value > 0 || _bottomBrightness.value > 0) {
                _dualBrightnessBeforeMute.value = null
            }
            if (!isInSelfBrightnessGraceWindow()) {
                syncDualBrightnessActiveState(persistToPrefs = true)
            }
        }
        _dualVolumePercent.value = readDualVolumePercent()
        _primaryVolumePercent.value = readPrimaryVolumePercent(_primaryVolumePercent.value)
        _secondaryVolumePercent.value = readSecondaryVolumePercent(_secondaryVolumePercent.value)
        lastAppliedPrimaryStep = -1
        lastRequestedSecondaryStep = -1
        if (_primaryVolumePercent.value > 0) {
            _primaryVolumeBeforeMute.value = null
        }
        if (_secondaryVolumePercent.value > 0) {
            _secondaryVolumeBeforeMute.value = null
        }
        if (_primaryVolumePercent.value > 0 || _secondaryVolumePercent.value > 0) {
            _dualVolumeBeforeMute.value = null
        }
    }

    fun refreshDisplayBrightness() {
        _dualBrightness.value = getInt(KEY_DUAL_SCREEN_BRIGHTNESS_LEVEL, _dualBrightness.value)
        _topBrightness.value = readDisplayBrightnessPercent(0, _topBrightness.value)
        _bottomBrightness.value = readDisplayBrightnessPercent(bottomDisplayId, _bottomBrightness.value)
        if (_topBrightness.value > 0) {
            _topBrightnessBeforeMute.value = null
        }
        if (_bottomBrightness.value > 0) {
            _bottomBrightnessBeforeMute.value = null
        }
        if (_topBrightness.value > 0 || _bottomBrightness.value > 0) {
            _dualBrightnessBeforeMute.value = null
        }
        if (!isInSelfBrightnessGraceWindow()) {
            syncDualBrightnessActiveState(persistToPrefs = true)
        }
    }

    private fun isDisplayBlanked(displayId: Int): Boolean {
        val mode = _dualScreenDisplayMode.value
        return (displayId == 0 && mode == 2) || (displayId == bottomDisplayId && mode == 1)
    }

    fun flushPendingWakeRefreshes() {
        val settingsDirty = pendingSettingsRefreshOnWake
        val brightnessDirty = pendingBrightnessRefreshOnWake
        val castDirty = pendingCastRefreshOnWake
        val osThemeDirty = pendingOsThemeCheckOnWake
        val megingiardDirty = pendingMegingiardRefreshOnWake
        val clusterTuneDirty = pendingClusterTuneRefreshOnWake

        pendingSettingsRefreshOnWake = false
        pendingBrightnessRefreshOnWake = false
        pendingCastRefreshOnWake = false
        pendingOsThemeCheckOnWake = false
        pendingMegingiardRefreshOnWake = false
        pendingClusterTuneRefreshOnWake = false

        if (settingsDirty || brightnessDirty) {
            refreshAll(
                refreshDisplayBrightness = brightnessDirty && !isInSelfBrightnessGraceWindow(),
                refreshMegingiardTheme = false
            )
        }
        if (castDirty) {
            scheduleScreenCastStateRefresh(delayMs = 0L)
        }
        if (osThemeDirty) {
            requestOsThemeIntegrityCheck()
        }
        if (megingiardDirty) {
            registerMegingiardContentObservers()
            refreshMegingiardSyncedThemeAsync(changedUri = null, debounceOsSyncMs = 0L)
        }
        if (clusterTuneDirty) {
            refreshClusterTuneInstalled()
        }
    }

    private fun isDeviceInteractive(): Boolean {
        isDeviceInteractiveOverride?.let { return it() }
        return try {
            powerManager?.isInteractive != false
        } catch (_: Throwable) {
            true
        }
    }

    private fun onExternalDisplayBrightnessChanged(
        displayId: Int,
        fromDisplayListener: Boolean
    ) {
        if (!isDeviceInteractive() || isDisplayBlanked(displayId)) return
        val info = PrivilegedBridge.getDisplayBrightnessInfo(context, displayId)
        val committed = info.getOrElse(0) { 0.5f }
        val min = info.getOrElse(1) { 0f }
        val max = info.getOrElse(2) { 1f }
        val adjusted = info.getOrElse(3) { committed }
        if (max <= min) return
        if (committed < 0f || committed.isNaN()) return

        // While the user drags the Android SystemUI Quick Settings brightness slider on Display 0,
        // SystemUI calls setTemporaryBrightness(0, val), which updates adjustedBrightness in real time
        // while committed brightness stays at the pre-drag value until finger release.
        val isLiveTemporaryDrag = fromDisplayListener &&
            displayId == 0 &&
            !adjusted.isNaN() &&
            adjusted >= 0f &&
            kotlin.math.abs(adjusted - committed) > 0.005f

        val effectiveLinear = if (isLiveTemporaryDrag) adjusted else committed
        val percent = (((effectiveLinear - min) / (max - min)) * 100f)
            .roundToInt()
            .coerceIn(0, 100)

        if (displayId == 0) {
            if (_topBrightness.value != percent) {
                _topBrightness.value = percent
                if (percent > 0 || !isInSelfBrightnessGraceWindow()) {
                    _topBrightnessBeforeMute.value = null
                    _dualBrightnessBeforeMute.value = null
                }
            }
            if (!isLiveTemporaryDrag && committed > 0f) {
                PrivilegedBridge.updateSavedBrightness(top = committed)
            }
        } else if (displayId == bottomDisplayId) {
            if (_bottomBrightness.value != percent) {
                _bottomBrightness.value = percent
                if (percent > 0 || !isInSelfBrightnessGraceWindow()) {
                    _bottomBrightnessBeforeMute.value = null
                    _dualBrightnessBeforeMute.value = null
                }
            }
            if (!isLiveTemporaryDrag && committed > 0f) {
                PrivilegedBridge.updateSavedBrightness(bottom = committed)
            }
        }

        syncDualBrightnessActiveState(persistToPrefs = !isLiveTemporaryDrag)
    }

    private fun syncDualBrightnessActiveState(persistToPrefs: Boolean) {
        val allMatch = _topBrightness.value == _bottomBrightness.value &&
            _topBrightness.value == _dualBrightness.value
        if (!allMatch) {
            if (_isDualBrightnessActive.value) {
                _isDualBrightnessActive.value = false
            }
            if (persistToPrefs && prefs.getBoolean(PREF_DUAL_BRIGHTNESS_ACTIVE, false)) {
                prefs.edit().putBoolean(PREF_DUAL_BRIGHTNESS_ACTIVE, false).apply()
            }
        } else {
            val savedPref = prefs.getBoolean(PREF_DUAL_BRIGHTNESS_ACTIVE, true)
            if (_isDualBrightnessActive.value != savedPref) {
                _isDualBrightnessActive.value = savedPref
            }
        }
    }

    private val imePinLock = Any()

    @Volatile
    private var preScreenOffImePinMode: Int = -1

    internal var pinScreenModeReaderOverride: (() -> Int)? = null
    internal var pinScreenModeWriterOverride: ((Int) -> Boolean)? = null
    internal var isKeyguardLockedOverride: (() -> Boolean)? = null
    internal var bootCountReaderOverride: (() -> Int)? = null

    private fun readPinScreenMode(): Int =
        pinScreenModeReaderOverride?.invoke() ?: PrivilegedBridge.getPinScreenMode(context)

    private fun writePinScreenMode(mode: Int): Boolean =
        pinScreenModeWriterOverride?.invoke(mode) ?: PrivilegedBridge.setPinScreenMode(context, mode)

    private fun isKeyguardLockedNow(): Boolean =
        isKeyguardLockedOverride?.invoke() ?: (keyguardManager?.isKeyguardLocked == true)

    private fun readBootCount(): Int =
        bootCountReaderOverride?.invoke() ?: try {
            Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, -1)
        } catch (_: Throwable) {
            -1
        }

    /**
     * Reconciles vendor IME pin screen mode (e.g. Gboard pinned to bottom screen on AYN Thor)
     * after service startup or reboot.
     *
     * Stock `DualScreenAssistant`'s `ThisApplication.onCreate()` temporarily clears `pinScreenMode`
     * to `0` when the device boots onto Keyguard, expecting its own `onUnlockedScreen()` to restore
     * it. When BDSA replaces/freezes stock, this method takes ownership of saving and restoring the
     * user's pinned keyboard state across reboots and Keyguard lock/unlock transitions.
     */
    fun reconcileImePinModeOnStartup() {
        synchronized(imePinLock) {
            val livePinMode = readPinScreenMode()
            if (livePinMode < 0) return

            val currentBootCount = readBootCount()
            val lastBootCount = prefs.getInt(PREF_LAST_IME_PIN_BOOT_COUNT, -1)
            val isFreshBoot =
                currentBootCount >= 0 && lastBootCount >= 0 && currentBootCount != lastBootCount
            if (currentBootCount >= 0 && currentBootCount != lastBootCount) {
                prefs.edit().putInt(PREF_LAST_IME_PIN_BOOT_COUNT, currentBootCount).apply()
            }

            val dualMode = getInt(KEY_DUAL_SCREEN_DISPLAY_MODE, _dualScreenDisplayMode.value)
            if (dualMode != 0) return

            val lastUnlocked = prefs.getInt(PREF_LAST_UNLOCKED_IME_PIN_MODE, -1)
            val pendingKeyguard = prefs.getInt(PREF_KEYGUARD_SAVED_IME_PIN_MODE, -1)

            if (isKeyguardLockedNow()) {
                if (pendingKeyguard < 0) {
                    val modeToSave = when {
                        livePinMode > 0 -> livePinMode
                        isFreshBoot && lastUnlocked > 0 -> lastUnlocked
                        else -> 0
                    }
                    val editor = prefs.edit().putInt(PREF_KEYGUARD_SAVED_IME_PIN_MODE, modeToSave)
                    if (livePinMode > 0) {
                        editor.putInt(PREF_LAST_UNLOCKED_IME_PIN_MODE, livePinMode)
                    }
                    editor.apply()
                    if (livePinMode != 0) {
                        writePinScreenMode(0)
                    }
                } else if (livePinMode != 0) {
                    writePinScreenMode(0)
                }
            } else {
                if (pendingKeyguard >= 0) {
                    val restored = if (pendingKeyguard > 0 && livePinMode == 0) {
                        writePinScreenMode(pendingKeyguard)
                    } else {
                        true
                    }
                    if (restored) {
                        prefs.edit().putInt(PREF_KEYGUARD_SAVED_IME_PIN_MODE, -1).apply()
                    }
                } else if (isFreshBoot && livePinMode == 0 && lastUnlocked > 0) {
                    writePinScreenMode(lastUnlocked)
                } else {
                    prefs.edit().putInt(PREF_LAST_UNLOCKED_IME_PIN_MODE, livePinMode).apply()
                }
            }
        }
    }

    /**
     * Captures the user's live IME pin screen mode before `ACTION_SCREEN_OFF`, `ACTION_SHUTDOWN`,
     * or `REBOOT` temporarily unfreezes stock `DualScreenAssistant`.
     */
    fun captureImePinModeBeforePowerTransition(synchronous: Boolean = false) {
        synchronized(imePinLock) {
            val dualMode = getInt(KEY_DUAL_SCREEN_DISPLAY_MODE, _dualScreenDisplayMode.value)
            if (dualMode != 0) return
            if (prefs.getInt(PREF_KEYGUARD_SAVED_IME_PIN_MODE, -1) >= 0) return
            val live = readPinScreenMode()
            if (live < 0) return
            preScreenOffImePinMode = live
            val editor = prefs.edit().putInt(PREF_LAST_UNLOCKED_IME_PIN_MODE, live)
            if (synchronous) {
                editor.commit()
            } else {
                editor.apply()
            }
        }
    }

    /**
     * Re-asserts the pre-sleep IME pin screen mode after `ACTION_SCREEN_OFF` finishes delivering
     * to the unfrozen stock process, preventing a queued stale stock `ACTION_USER_PRESENT`
     * broadcast from resetting `pinScreenMode` to `0`.
     */
    fun reassertImePinModeAfterScreenOffBroadcast() {
        synchronized(imePinLock) {
            val dualMode = getInt(KEY_DUAL_SCREEN_DISPLAY_MODE, _dualScreenDisplayMode.value)
            if (dualMode != 0) return
            if (prefs.getInt(PREF_KEYGUARD_SAVED_IME_PIN_MODE, -1) >= 0) return
            val expected = preScreenOffImePinMode
            if (expected > 0 && readPinScreenMode() == 0) {
                writePinScreenMode(expected)
            }
        }
    }

    /**
     * Runs before stock receives `ACTION_SCREEN_ON`. If Keyguard is active, saves the user's
     * pinned IME mode and temporarily resets `pinScreenMode` to `0` so lockscreen PIN/password
     * entry works on the top screen (matching stock `ThisApplication.onScreenOn()`).
     */
    fun handlePreScreenOnImePinMode() {
        synchronized(imePinLock) {
            val dualMode = getInt(KEY_DUAL_SCREEN_DISPLAY_MODE, _dualScreenDisplayMode.value)
            if (dualMode != 0) return
            if (!isKeyguardLockedNow()) return

            val existingPending = prefs.getInt(PREF_KEYGUARD_SAVED_IME_PIN_MODE, -1)
            val live = readPinScreenMode()
            if (live < 0) return

            if (existingPending >= 0) {
                if (live != 0) {
                    writePinScreenMode(0)
                }
                return
            }

            val modeToSave = when {
                live > 0 -> live
                preScreenOffImePinMode > 0 -> preScreenOffImePinMode
                else -> 0
            }
            val editor = prefs.edit().putInt(PREF_KEYGUARD_SAVED_IME_PIN_MODE, modeToSave)
            if (modeToSave > 0) {
                editor.putInt(PREF_LAST_UNLOCKED_IME_PIN_MODE, modeToSave)
            }
            editor.apply()
            if (live != 0) {
                writePinScreenMode(0)
            }
        }
    }

    /**
     * Runs after stock finishes `ACTION_SCREEN_ON`. If the screen woke without Keyguard (e.g.
     * lockscreen disabled or within the lock timeout grace period), ensures the user's IME pin
     * mode was not cleared while sleeping.
     */
    fun handlePostScreenOnImePinMode() {
        synchronized(imePinLock) {
            val dualMode = getInt(KEY_DUAL_SCREEN_DISPLAY_MODE, _dualScreenDisplayMode.value)
            if (dualMode != 0) return
            if (isKeyguardLockedNow()) return

            val pendingKeyguard = prefs.getInt(PREF_KEYGUARD_SAVED_IME_PIN_MODE, -1)
            if (pendingKeyguard >= 0) {
                val restored = if (pendingKeyguard > 0) {
                    writePinScreenMode(pendingKeyguard)
                } else {
                    true
                }
                if (restored) {
                    prefs.edit().putInt(PREF_KEYGUARD_SAVED_IME_PIN_MODE, -1).apply()
                    preScreenOffImePinMode = -1
                }
                return
            }

            val expected = preScreenOffImePinMode
            if (expected > 0 && readPinScreenMode() == 0) {
                writePinScreenMode(expected)
            }
            preScreenOffImePinMode = -1
        }
    }

    /**
     * Restores the saved IME pin screen mode when the user unlocks the device (`ACTION_USER_PRESENT`).
     */
    fun handleUserPresentImePinMode() {
        synchronized(imePinLock) {
            val dualMode = getInt(KEY_DUAL_SCREEN_DISPLAY_MODE, _dualScreenDisplayMode.value)
            if (dualMode != 0) return

            val pendingKeyguard = prefs.getInt(PREF_KEYGUARD_SAVED_IME_PIN_MODE, -1)
            if (pendingKeyguard >= 0) {
                val restored = if (pendingKeyguard > 0) {
                    writePinScreenMode(pendingKeyguard)
                } else {
                    true
                }
                if (restored) {
                    prefs.edit().putInt(PREF_KEYGUARD_SAVED_IME_PIN_MODE, -1).apply()
                    preScreenOffImePinMode = -1
                }
                return
            }

            val expected = preScreenOffImePinMode
            if (expected > 0 && readPinScreenMode() == 0) {
                writePinScreenMode(expected)
            }
            preScreenOffImePinMode = -1
        }
    }

    /**
     * Lightweight snapshot of the live IME pin screen mode while unlocked in Dual-Screen mode,
     * so the user's current pin choice is preserved even after an abrupt reboot without
     * `ACTION_SHUTDOWN`.
     */
    fun syncUnlockedImePinModeSnapshot() {
        synchronized(imePinLock) {
            val dualMode = getInt(KEY_DUAL_SCREEN_DISPLAY_MODE, _dualScreenDisplayMode.value)
            if (dualMode != 0 || isKeyguardLockedNow()) return
            if (prefs.getInt(PREF_KEYGUARD_SAVED_IME_PIN_MODE, -1) >= 0) return
            val live = readPinScreenMode()
            if (live >= 0) {
                prefs.edit().putInt(PREF_LAST_UNLOCKED_IME_PIN_MODE, live).apply()
            }
        }
    }

    private fun ensureSingleScreenFocusOverrideSavedLocked(
        previousDisplayMode: Int,
        includeImePin: Boolean
    ) {
        val overrideAlreadyActive =
            prefs.getBoolean(PREF_SINGLE_SCREEN_FOCUS_OVERRIDE_ACTIVE, false)
        if (overrideAlreadyActive) return

        val editor = prefs.edit()
            .putBoolean(PREF_SINGLE_SCREEN_FOCUS_OVERRIDE_ACTIVE, true)
        if (previousDisplayMode == 0) {
            val currentFocusLock = getInt(KEY_SCREEN_FOCUS_LOCK, _screenFocusLock.value).coerceIn(0, 2)
            val currentEnableKeyFocus = getInt(KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, 0).coerceIn(0, 1)
            editor
                .putInt(PREF_SAVED_DUAL_SCREEN_FOCUS_LOCK, currentFocusLock)
                .putInt(PREF_SAVED_ENABLE_SYSTEM_KEY_FOCUS_LOCK, currentEnableKeyFocus)
            if (includeImePin) {
                val currentPinMode = synchronized(imePinLock) {
                    val pendingKeyguard = prefs.getInt(PREF_KEYGUARD_SAVED_IME_PIN_MODE, -1)
                    if (pendingKeyguard >= 0) {
                        pendingKeyguard
                    } else {
                        readPinScreenMode()
                    }
                }
                if (currentPinMode >= 0) {
                    editor.putInt(PREF_SAVED_DUAL_SCREEN_IME_PIN_MODE, currentPinMode)
                    if (!isKeyguardLockedNow() &&
                        prefs.getInt(PREF_KEYGUARD_SAVED_IME_PIN_MODE, -1) < 0
                    ) {
                        editor.putInt(PREF_LAST_UNLOCKED_IME_PIN_MODE, currentPinMode)
                    }
                } else {
                    editor.putInt(PREF_SAVED_DUAL_SCREEN_IME_PIN_MODE, -1)
                }
            }
        } else {
            if (!prefs.contains(PREF_SAVED_DUAL_SCREEN_FOCUS_LOCK)) {
                editor.putInt(PREF_SAVED_DUAL_SCREEN_FOCUS_LOCK, 0)
            }
            if (!prefs.contains(PREF_SAVED_ENABLE_SYSTEM_KEY_FOCUS_LOCK)) {
                editor.putInt(PREF_SAVED_ENABLE_SYSTEM_KEY_FOCUS_LOCK, 0)
            }
        }
        editor.commit()
    }

    private fun restoreDualScreenFocusLockLocked() {
        val wasTransitioning = isTransitioningDisplayMode
        isTransitioningDisplayMode = true
        try {
            val restoredFocusLock = prefs.getInt(PREF_SAVED_DUAL_SCREEN_FOCUS_LOCK, 0).coerceIn(0, 2)
            val restoredEnableKeyFocus = prefs.getInt(
                PREF_SAVED_ENABLE_SYSTEM_KEY_FOCUS_LOCK,
                0
            ).coerceIn(0, 1)
            PrivilegedBridge.putSystemSettingInt(context, KEY_SCREEN_FOCUS_LOCK, restoredFocusLock)
            PrivilegedBridge.putSystemSettingInt(
                context,
                KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK,
                restoredEnableKeyFocus
            )
            prefs.edit()
                .putBoolean(PREF_SINGLE_SCREEN_FOCUS_OVERRIDE_ACTIVE, false)
                .commit()
            _screenFocusLock.value = restoredFocusLock
        } finally {
            isTransitioningDisplayMode = wasTransitioning
        }
    }

    private fun applySingleScreenFocusOverrideLocked(
        targetFocusLock: Int,
        previousDisplayMode: Int
    ) {
        ensureSingleScreenFocusOverrideSavedLocked(
            previousDisplayMode = previousDisplayMode,
            includeImePin = false
        )
        val wasTransitioning = isTransitioningDisplayMode
        isTransitioningDisplayMode = true
        try {
            PrivilegedBridge.putSystemSettingInt(context, KEY_SCREEN_FOCUS_LOCK, targetFocusLock)
            PrivilegedBridge.putSystemSettingInt(context, KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, 1)
            _screenFocusLock.value = targetFocusLock
        } finally {
            isTransitioningDisplayMode = wasTransitioning
        }
    }

    fun setDualScreenDisplayMode(mode: Int) {
        synchronized(displayModeFocusLock) {
            val previousMode = getInt(KEY_DUAL_SCREEN_DISPLAY_MODE, _dualScreenDisplayMode.value)
            isTransitioningDisplayMode = true
            try {
                if (mode != 0) {
                    ensureSingleScreenFocusOverrideSavedLocked(
                        previousDisplayMode = previousMode,
                        includeImePin = previousMode == 0
                    )
                }
                when (mode) {
                    0 -> {
                        val overrideWasActive =
                            prefs.getBoolean(PREF_SINGLE_SCREEN_FOCUS_OVERRIDE_ACTIVE, false)
                        val savedDualPinMode = prefs.getInt(PREF_SAVED_DUAL_SCREEN_IME_PIN_MODE, -1)
                        if (overrideWasActive) {
                            restoreDualScreenFocusLockLocked()
                        }
                        prefs.edit().putInt(PREF_SAVED_DUAL_SCREEN_IME_PIN_MODE, -1).apply()
                        PrivilegedBridge.putSystemSettingInt(context, KEY_DUAL_SCREEN_DISPLAY_MODE, 0)
                        _dualScreenDisplayMode.value = 0
                        val touchProp = if (_touchLockEnabled.value) "0,1" else "0,0"
                        PrivilegedBridge.setSystemProperty("sys.temp.disabled.touch", touchProp)
                        if (overrideWasActive && savedDualPinMode >= 0) {
                            synchronized(imePinLock) {
                                if (isKeyguardLockedNow()) {
                                    if (prefs.getInt(PREF_KEYGUARD_SAVED_IME_PIN_MODE, -1) < 0) {
                                        prefs.edit()
                                            .putInt(PREF_KEYGUARD_SAVED_IME_PIN_MODE, savedDualPinMode)
                                            .apply()
                                    }
                                    writePinScreenMode(0)
                                } else {
                                    writePinScreenMode(savedDualPinMode)
                                }
                            }
                        }
                    }
                    1 -> {
                        _touchLockEnabled.value = false
                        PrivilegedBridge.putSystemSettingInt(context, KEY_DUAL_SCREEN_DISPLAY_MODE, 1)
                        _dualScreenDisplayMode.value = 1
                        PrivilegedBridge.putSystemSettingInt(context, KEY_SCREEN_FOCUS_LOCK, 1)
                        PrivilegedBridge.putSystemSettingInt(context, KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, 1)
                        PrivilegedBridge.setSystemProperty("sys.temp.disabled.touch", "0,1")
                        writePinScreenMode(0)
                        _screenFocusLock.value = 1
                    }
                    2 -> {
                        _touchLockEnabled.value = false
                        PrivilegedBridge.putSystemSettingInt(context, KEY_DUAL_SCREEN_DISPLAY_MODE, 2)
                        _dualScreenDisplayMode.value = 2
                        PrivilegedBridge.putSystemSettingInt(context, KEY_SCREEN_FOCUS_LOCK, 2)
                        PrivilegedBridge.putSystemSettingInt(context, KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, 1)
                        PrivilegedBridge.setSystemProperty("sys.temp.disabled.touch", "1,0")
                        writePinScreenMode(0)
                        _screenFocusLock.value = 2
                    }
                }
            } finally {
                isTransitioningDisplayMode = false
            }
        }
    }

    fun restoreDualScreenFocusLock() {
        synchronized(displayModeFocusLock) {
            if (!prefs.getBoolean(PREF_SINGLE_SCREEN_FOCUS_OVERRIDE_ACTIVE, false)) return
            restoreDualScreenFocusLockLocked()
        }
    }

    fun reapplyTouchDisableForCurrentMode() {
        synchronized(displayModeFocusLock) {
            val liveMode = getInt(KEY_DUAL_SCREEN_DISPLAY_MODE, _dualScreenDisplayMode.value)
            if (liveMode != _dualScreenDisplayMode.value) {
                _dualScreenDisplayMode.value = liveMode
            }
            when (liveMode) {
                0 -> {
                    if (prefs.getBoolean(PREF_SINGLE_SCREEN_FOCUS_OVERRIDE_ACTIVE, false)) {
                        restoreDualScreenFocusLockLocked()
                    }
                    val touchProp = if (_touchLockEnabled.value) "0,1" else "0,0"
                    PrivilegedBridge.setSystemProperty("sys.temp.disabled.touch", touchProp)
                }
                1 -> {
                    PrivilegedBridge.setSystemProperty("sys.temp.disabled.touch", "0,1")
                    if (getInt(KEY_SCREEN_FOCUS_LOCK, 1) != 1) {
                        applySingleScreenFocusOverrideLocked(
                            targetFocusLock = 1,
                            previousDisplayMode = liveMode
                        )
                    }
                }
                2 -> {
                    PrivilegedBridge.setSystemProperty("sys.temp.disabled.touch", "1,0")
                    if (getInt(KEY_SCREEN_FOCUS_LOCK, 2) != 2) {
                        applySingleScreenFocusOverrideLocked(
                            targetFocusLock = 2,
                            previousDisplayMode = liveMode
                        )
                    }
                }
            }
        }
    }

    fun setScreenFocusLock(mode: Int) {
        synchronized(displayModeFocusLock) {
            val normalized = mode.coerceIn(0, 2)
            PrivilegedBridge.putSystemSettingInt(context, KEY_SCREEN_FOCUS_LOCK, normalized)
            _screenFocusLock.value = normalized
            if (getInt(KEY_DUAL_SCREEN_DISPLAY_MODE, _dualScreenDisplayMode.value) == 0 &&
                !prefs.getBoolean(PREF_SINGLE_SCREEN_FOCUS_OVERRIDE_ACTIVE, false)
            ) {
                prefs.edit()
                    .putInt(PREF_SAVED_DUAL_SCREEN_FOCUS_LOCK, normalized)
                    .apply()
            }
        }
    }

    fun setPerformanceMode(mode: Int) {
        PrivilegedBridge.putSystemSettingInt(context, KEY_PERFORMANCE_MODE, mode)
        _performanceMode.value = mode
    }

    fun setFanMode(mode: Int) {
        PrivilegedBridge.putSystemSettingInt(context, KEY_FAN_MODE, mode)
        _fanMode.value = mode
    }

    fun setCustomFanSpeed(speed: Int) {
        PrivilegedBridge.putSystemSettingInt(context, KEY_FAN_SPEED, speed)
        _fanSpeed.value = speed
    }

    fun setControllerStyle(mode: Int) {
        when (mode) {
            0 -> {
                // Xbox Style
                PrivilegedBridge.putSystemSettingInt(context, KEY_TEMP_ABXY_LAYOUT_MODE, 0)
                PrivilegedBridge.putSystemSettingInt(context, KEY_FLIP_BUTTON_LAYOUT, 1)
                PrivilegedBridge.putSystemSettingInt(context, KEY_NO_CREATE_GAMEPAD_LAYOUT, 0)
            }
            1 -> {
                // Standard (Odin) Style
                PrivilegedBridge.putSystemSettingInt(context, KEY_TEMP_ABXY_LAYOUT_MODE, 1)
                PrivilegedBridge.putSystemSettingInt(context, KEY_FLIP_BUTTON_LAYOUT, 0)
                PrivilegedBridge.putSystemSettingInt(context, KEY_NO_CREATE_GAMEPAD_LAYOUT, 0)
            }
            2 -> {
                // Ban On Use (Disabled)
                PrivilegedBridge.putSystemSettingInt(context, KEY_TEMP_ABXY_LAYOUT_MODE, 2)
                PrivilegedBridge.putSystemSettingInt(context, KEY_NO_CREATE_GAMEPAD_LAYOUT, 1)
                PrivilegedBridge.putSystemSettingInt(context, KEY_FLIP_BUTTON_LAYOUT, 0)
            }
        }
        _controllerStyle.value = mode
    }

    fun toggleChargingSeparation() {
        val next = !_chargingSeparation.value
        PrivilegedBridge.putSystemSettingInt(context, KEY_CHARGING_SEPARATION, if (next) 1 else 0)
        _chargingSeparation.value = next
        syncChargingPowerLimitForSeparation(next)
    }

    private fun syncChargingPowerLimitForSeparation(enabled: Boolean) {
        synchronized(chargingPowerLimitLock) {
            val previous = lastObservedChargingSeparation
            lastObservedChargingSeparation = enabled
            val overrideActive = prefs.getBoolean(PREF_CHARGING_SEPARATION_9V_OVERRIDE_ACTIVE, false)
            if (enabled) {
                if (!previous && !overrideActive) {
                    val currentLimit = getInt(KEY_CHARGING_LIMIT_POWER_LIMIT, CHARGING_POWER_LIMIT_9V)
                    if (currentLimit != CHARGING_POWER_LIMIT_9V) {
                        prefs.edit()
                            .putInt(PREF_SAVED_CHARGING_POWER_LIMIT, currentLimit)
                            .putBoolean(PREF_CHARGING_SEPARATION_9V_OVERRIDE_ACTIVE, true)
                            .apply()
                        PrivilegedBridge.putSystemSettingInt(
                            context,
                            KEY_CHARGING_LIMIT_POWER_LIMIT,
                            CHARGING_POWER_LIMIT_9V
                        )
                    }
                }
            } else if (overrideActive) {
                val savedLimit = prefs.getInt(PREF_SAVED_CHARGING_POWER_LIMIT, CHARGING_POWER_LIMIT_9V)
                prefs.edit()
                    .putBoolean(PREF_CHARGING_SEPARATION_9V_OVERRIDE_ACTIVE, false)
                    .apply()
                val currentLimit = getInt(KEY_CHARGING_LIMIT_POWER_LIMIT, CHARGING_POWER_LIMIT_9V)
                if (currentLimit != savedLimit) {
                    PrivilegedBridge.putSystemSettingInt(
                        context,
                        KEY_CHARGING_LIMIT_POWER_LIMIT,
                        savedLimit
                    )
                }
            }
        }
    }

    private fun onChargingPowerLimitSettingChanged() {
        synchronized(chargingPowerLimitLock) {
            if (!prefs.getBoolean(PREF_CHARGING_SEPARATION_9V_OVERRIDE_ACTIVE, false)) return
            val isSeparationActive = getInt(KEY_CHARGING_SEPARATION, 0) == 1
            val currentPowerLimit = getInt(KEY_CHARGING_LIMIT_POWER_LIMIT, CHARGING_POWER_LIMIT_9V)
            if (isSeparationActive && currentPowerLimit != CHARGING_POWER_LIMIT_9V) {
                // User manually changed charging mode while Charging Separation is active —
                // respect their manual choice and clear pending restore.
                prefs.edit()
                    .putBoolean(PREF_CHARGING_SEPARATION_9V_OVERRIDE_ACTIVE, false)
                    .apply()
            }
        }
    }

    fun toggleVibrate() {
        val next = !_vibrateOn.value
        PrivilegedBridge.putSystemSettingInt(context, KEY_VIBRATE_ON, if (next) 1 else 0)
        _vibrateOn.value = next
    }

    fun toggleAmbientLight() {
        if (!DeviceProfile.current(context).supportsAmbientLight) return
        val currentProp = PrivilegedBridge.getSystemProperty("sys.light.curr.is.show", "")
        val currentlyShowing = when (currentProp) {
            "true", "1" -> true
            "false", "0" -> false
            else -> _ambientLightEnabled.value
        }
        val next = !currentlyShowing
        val intent = Intent("com.ro.external.request.light.adj.action").apply {
            putExtra("isShow", next)
        }
        context.sendBroadcast(intent)
        _ambientLightEnabled.value = next
    }

    fun toggleForceLandscape() {
        val next = !_forceLandscape.value
        PrivilegedBridge.putSystemSettingInt(context, KEY_FORCE_LANDSCAPE, if (next) 1 else 0)
        _forceLandscape.value = next
    }

    fun setThemeMode(mode: Int) {
        _themeMode.value = mode
        prefs.edit().putInt(PREF_APP_THEME_MODE, mode).apply()
        val stockEquivalent = when (mode) {
            1 -> 1
            3 -> 3
            else -> 4
        }
        PrivilegedBridge.putSystemSettingInt(context, KEY_TCC_THEME_MODE, stockEquivalent)
        scheduleOsThemeSync(OS_THEME_SYNC_DEBOUNCE_MS)
        if (mode == AppThemeOption.SYNC_MEGINGIARD.id) {
            refreshMegingiardSyncedThemeAsync(
                changedUri = null,
                debounceOsSyncMs = OS_THEME_SYNC_DEBOUNCE_MS,
                forceScheduleOsSync = true
            )
        }
    }

    fun setUiLookMode(mode: Int) {
        val normalized = mode.coerceIn(0, 2)
        _uiLookMode.value = normalized
        prefs.edit().putInt(PREF_UI_LOOK_MODE, normalized).apply()
    }

    fun setRetroidReadabilityBoost(enabled: Boolean) {
        _retroidReadabilityBoost.value = enabled
        prefs.edit().putBoolean(PREF_RETROID_READABILITY_BOOST, enabled).apply()
    }

    fun setOverlayTransparencyPercent(percent: Int) {
        val normalized = percent.coerceIn(
            OVERLAY_TRANSPARENCY_MIN_PERCENT,
            OVERLAY_TRANSPARENCY_MAX_PERCENT
        )
        if (_overlayTransparencyPercent.value == normalized) return
        _overlayTransparencyPercent.value = normalized
        prefs.edit().putInt(PREF_OVERLAY_TRANSPARENCY_PERCENT, normalized).apply()
    }

    fun setOverlayCardTransparencyPercent(percent: Int) {
        val normalized = percent.coerceIn(
            OVERLAY_CARD_TRANSPARENCY_MIN_PERCENT,
            OVERLAY_CARD_TRANSPARENCY_MAX_PERCENT
        )
        if (_overlayCardTransparencyPercent.value == normalized) return
        _overlayCardTransparencyPercent.value = normalized
        prefs.edit().putInt(PREF_OVERLAY_CARD_TRANSPARENCY_PERCENT, normalized).apply()
    }

    fun setOverlayBlurPercent(percent: Int) {
        val normalized = percent.coerceIn(
            OVERLAY_BLUR_MIN_PERCENT,
            OVERLAY_BLUR_MAX_PERCENT
        )
        if (_overlayBlurPercent.value == normalized) return
        _overlayBlurPercent.value = normalized
        prefs.edit().putInt(PREF_OVERLAY_BLUR_PERCENT, normalized).apply()
    }

    fun setCustomAccentArgb(argb: Int) {
        _customAccentArgb.value = argb
        prefs.edit().putInt(PREF_CUSTOM_ACCENT_ARGB, argb).apply()
        scheduleOsThemeSync(OS_THEME_SYNC_DEBOUNCE_MS)
    }

    fun setInjectOsTheme(enabled: Boolean) {
        _injectOsTheme.value = enabled
        if (enabled) {
            val editor = prefs.edit().putBoolean(PREF_INJECT_OS_THEME, true)
            if (!prefs.contains(PREF_SAVED_OS_NIGHT_MODE)) {
                editor.putInt(PREF_SAVED_OS_NIGHT_MODE, readCurrentOsNightMode())
            }
            if (!prefs.contains(PREF_SAVED_OS_THEME_JSON)) {
                val curJson = readCurrentOsThemeJson()
                if (curJson.isNotBlank() && !curJson.contains("\"999\"")) {
                    editor.putString(PREF_SAVED_OS_THEME_JSON, curJson)
                }
            }
            editor.apply()
        } else {
            prefs.edit().putBoolean(PREF_INJECT_OS_THEME, false).apply()
        }
        scheduleOsThemeSync(delayMs = 0L, force = true)
    }

    /**
     * Marks a [MainActivity] window as actively focused/resumed so OS-wide `FabricatedOverlay`
     * transactions (`CONFIG_ASSETS_PATHS` / `0x80000000`) are deferred while the user is actively
     * navigating or cycling theme carousels in Settings, then flushed immediately once the window
     * loses focus (e.g. SystemUI notification shade pull-down) or exits.
     */
    fun setSettingsUiActive(
        activityToken: Int,
        active: Boolean,
        flushIfInactive: Boolean = true
    ) {
        var shouldFlush = false
        var flushForce = false
        synchronized(osThemeDeferLock) {
            if (active) {
                activeSettingsUiTokens.add(activityToken)
            } else {
                activeSettingsUiTokens.remove(activityToken)
                if (flushIfInactive && activeSettingsUiTokens.isEmpty() && pendingDeferredOsThemeSync) {
                    pendingDeferredOsThemeSync = false
                    flushForce = pendingDeferredOsThemeForce
                    pendingDeferredOsThemeForce = false
                    shouldFlush = true
                }
            }
        }
        if (shouldFlush) {
            mainHandler.removeCallbacks(debouncedOsThemeSyncRunnable)
            if (Looper.myLooper() == Looper.getMainLooper()) {
                syncOsThemeIfNeeded(force = flushForce)
            } else {
                val forceSnapshot = flushForce
                mainHandler.post { syncOsThemeIfNeeded(force = forceSnapshot) }
            }
        }
    }

    /**
     * Tracks whether any `MainActivity` instance is currently in the `STARTED` lifecycle state so
     * `PackageManager.setComponentEnabledSetting` swaps between launcher `<activity-alias>` entries
     * are deferred until `MainActivity` stops (preventing Android 13 `ActivityTaskManagerService`
     * from finishing a running alias-launched `MainActivity` mid-session).
     */
    fun setMainActivityStarted(
        activityToken: Int,
        started: Boolean,
        flushIfStopped: Boolean = true
    ) {
        val shouldFlush = synchronized(launcherAliasDeferLock) {
            if (started) {
                startedMainActivityTokens.add(activityToken)
                false
            } else {
                startedMainActivityTokens.remove(activityToken)
                if (flushIfStopped && startedMainActivityTokens.isEmpty() && pendingDeferredLauncherAliasSync) {
                    pendingDeferredLauncherAliasSync = false
                    true
                } else {
                    false
                }
            }
        }
        if (shouldFlush) {
            syncLauncherAliasComponentState()
        }
    }

    private fun dispatchOrDeferLauncherAliasSync() {
        val deferred = synchronized(launcherAliasDeferLock) {
            if (startedMainActivityTokens.isNotEmpty()) {
                pendingDeferredLauncherAliasSync = true
                true
            } else {
                pendingDeferredLauncherAliasSync = false
                false
            }
        }
        if (!deferred) {
            syncLauncherAliasComponentState()
        }
    }

    internal fun syncLauncherAliasComponentState() {
        val promoted = _promotedToManager.value
        val pm = context.packageManager ?: return
        val assistantComp = ComponentName(context.packageName, LAUNCHER_ALIAS_ASSISTANT)
        val managerComp = ComponentName(context.packageName, LAUNCHER_ALIAS_MANAGER)
        try {
            // Enable the target alias BEFORE disabling the previous alias so the package
            // always exposes at least one enabled LAUNCHER activity at every instant.
            if (promoted) {
                if (pm.getComponentEnabledSetting(managerComp) != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                    pm.setComponentEnabledSetting(
                        managerComp,
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                        PackageManager.DONT_KILL_APP
                    )
                }
                if (pm.getComponentEnabledSetting(assistantComp) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                    pm.setComponentEnabledSetting(
                        assistantComp,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP
                    )
                }
            } else {
                val currentAssistant = pm.getComponentEnabledSetting(assistantComp)
                if (currentAssistant != PackageManager.COMPONENT_ENABLED_STATE_ENABLED &&
                    currentAssistant != PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                ) {
                    pm.setComponentEnabledSetting(
                        assistantComp,
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                        PackageManager.DONT_KILL_APP
                    )
                }
                val currentManager = pm.getComponentEnabledSetting(managerComp)
                if (currentManager != PackageManager.COMPONENT_ENABLED_STATE_DISABLED &&
                    currentManager != PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                ) {
                    pm.setComponentEnabledSetting(
                        managerComp,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP
                    )
                }
            }
        } catch (_: Throwable) {
        }
    }

    fun refreshMegingiardSyncedTheme() {
        refreshMegingiardSyncedThemeAsync(changedUri = null, debounceOsSyncMs = 0L)
    }

    private fun refreshMegingiardSyncedThemeAsync(
        changedUri: Uri?,
        debounceOsSyncMs: Long,
        forceScheduleOsSync: Boolean = false,
        forceApplyOsTheme: Boolean = false
    ) {
        themeSyncExecutor.execute {
            val candidates = buildMegingiardCandidateUris(changedUri)
            var anyProviderInstalled = false
            for (uri in candidates) {
                if (!isProviderAuthorityInstalled(uri)) continue
                anyProviderInstalled = true
                try {
                    contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val modeIdx = cursor.getColumnIndex("theme_mode")
                            val accentIdx = cursor.getColumnIndex("accent_color")
                            val modeStr = if (modeIdx >= 0) cursor.getString(modeIdx) else null
                            val accentInt = if (accentIdx >= 0 && !cursor.isNull(accentIdx)) {
                                cursor.getInt(accentIdx)
                            } else {
                                null
                            }
                            preferredMegingiardThemeUri = uri
                            val resolvedOption = AppThemeOption.fromMegingiardIpcName(modeStr)
                            val changed = _syncedMegingiardOption.value != resolvedOption ||
                                _syncedMegingiardAccentArgb.value != accentInt ||
                                !_isMegingiardProviderAvailable.value
                            _syncedMegingiardOption.value = resolvedOption
                            _syncedMegingiardAccentArgb.value = accentInt
                            _isMegingiardProviderAvailable.value = true
                            val editor = prefs.edit()
                                .putInt(PREF_SYNCED_MEGINGIARD_OPTION_ID, resolvedOption.id)
                            if (accentInt != null) {
                                editor.putInt(PREF_SYNCED_MEGINGIARD_ACCENT_ARGB, accentInt)
                            } else {
                                editor.remove(PREF_SYNCED_MEGINGIARD_ACCENT_ARGB)
                            }
                            editor.apply()
                            if (forceApplyOsTheme ||
                                debounceOsSyncMs == 0L ||
                                (_themeMode.value == AppThemeOption.SYNC_MEGINGIARD.id &&
                                    (changed || forceScheduleOsSync))
                            ) {
                                scheduleOsThemeSync(debounceOsSyncMs, force = forceApplyOsTheme)
                            }
                            return@execute
                        }
                    }
                } catch (_: Throwable) {
                }
            }
            _isMegingiardProviderAvailable.value = anyProviderInstalled || isAnyMegingiardInstalled()
            if (forceApplyOsTheme ||
                debounceOsSyncMs == 0L ||
                (_themeMode.value == AppThemeOption.SYNC_MEGINGIARD.id && forceScheduleOsSync)
            ) {
                scheduleOsThemeSync(debounceOsSyncMs, force = forceApplyOsTheme)
            }
        }
    }

    private fun buildMegingiardCandidateUris(changedUri: Uri?): List<Uri> {
        val ordered = LinkedHashSet<Uri>(3)
        if (changedUri != null &&
            (changedUri.authority == MEGINGIARD_RELEASE_THEME_URI.authority ||
                changedUri.authority == MEGINGIARD_DEBUG_THEME_URI.authority)
        ) {
            ordered.add(
                if (changedUri.authority == MEGINGIARD_DEBUG_THEME_URI.authority) {
                    MEGINGIARD_DEBUG_THEME_URI
                } else {
                    MEGINGIARD_RELEASE_THEME_URI
                }
            )
        }
        preferredMegingiardThemeUri?.let { ordered.add(it) }
        ordered.add(MEGINGIARD_RELEASE_THEME_URI)
        ordered.add(MEGINGIARD_DEBUG_THEME_URI)
        return ordered.toList()
    }

    private fun isAnyMegingiardInstalled(): Boolean {
        return isProviderAuthorityInstalled(MEGINGIARD_RELEASE_THEME_URI) ||
            isProviderAuthorityInstalled(MEGINGIARD_DEBUG_THEME_URI) ||
            isPackageInstalled("com.stormpanda.megingiard") ||
            isPackageInstalled("com.stormpanda.megingiard.debug")
    }

    private fun isPackageInstalled(pkg: String): Boolean {
        return try {
            @Suppress("DEPRECATION")
            val info = context.packageManager.getPackageInfo(pkg, 0)
            info != null && info.applicationInfo?.enabled != false
        } catch (_: Throwable) {
            false
        }
    }

    fun refreshClusterTuneInstalled(): Boolean {
        val installed = isPackageInstalled(CLUSTER_TUNE_PACKAGE)
        _isClusterTuneInstalled.value = installed
        return installed
    }

    private fun isProviderAuthorityInstalled(uri: Uri): Boolean {
        val authority = uri.authority ?: return false
        val expectedPkg = when (authority) {
            MEGINGIARD_RELEASE_THEME_URI.authority -> "com.stormpanda.megingiard"
            MEGINGIARD_DEBUG_THEME_URI.authority -> "com.stormpanda.megingiard.debug"
            else -> return false
        }
        return try {
            @Suppress("DEPRECATION")
            val providerInfo = context.packageManager.resolveContentProvider(authority, 0)
                ?: return false
            providerInfo.packageName == expectedPkg
        } catch (_: Throwable) {
            false
        }
    }

    fun requestOsThemeIntegrityCheck() {
        if (!_injectOsTheme.value) return
        val option = AppThemeOption.fromId(_themeMode.value)
        if (option == AppThemeOption.STOCK_SYSTEM ||
            option == AppThemeOption.STOCK_LIGHT ||
            option == AppThemeOption.STOCK_DARK
        ) {
            return
        }
        mainHandler.removeCallbacks(osThemeIntegrityCheckRunnable)
        mainHandler.postDelayed(osThemeIntegrityCheckRunnable, OS_THEME_OVERLAY_REASSERT_DEBOUNCE_MS)
    }

    private fun dispatchOrDeferOsThemeSync(force: Boolean = false) {
        val deferred = synchronized(osThemeDeferLock) {
            if (activeSettingsUiTokens.isNotEmpty()) {
                pendingDeferredOsThemeSync = true
                if (force) {
                    pendingDeferredOsThemeForce = true
                }
                true
            } else {
                pendingDeferredOsThemeSync = false
                pendingDeferredOsThemeForce = false
                false
            }
        }
        if (!deferred) {
            syncOsThemeIfNeeded(force = force)
        }
    }

    private fun scheduleOsThemeSync(delayMs: Long, force: Boolean = false) {
        mainHandler.removeCallbacks(debouncedOsThemeSyncRunnable)
        if (delayMs <= 0L) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                dispatchOrDeferOsThemeSync(force = force)
            } else {
                synchronized(osThemeDeferLock) {
                    if (activeSettingsUiTokens.isNotEmpty()) {
                        pendingDeferredOsThemeSync = true
                    }
                    if (force) {
                        pendingDeferredOsThemeForce = true
                    }
                }
                mainHandler.post {
                    val effectiveForce = synchronized(osThemeDeferLock) {
                        val f = pendingDeferredOsThemeForce || force
                        if (activeSettingsUiTokens.isEmpty()) {
                            pendingDeferredOsThemeForce = false
                        }
                        f
                    }
                    dispatchOrDeferOsThemeSync(force = effectiveForce)
                }
            }
        } else {
            synchronized(osThemeDeferLock) {
                if (activeSettingsUiTokens.isNotEmpty()) {
                    pendingDeferredOsThemeSync = true
                }
                if (force) {
                    pendingDeferredOsThemeForce = true
                }
            }
            mainHandler.postDelayed(debouncedOsThemeSyncRunnable, delayMs)
        }
    }

    private fun syncOsThemeIfNeeded(force: Boolean = false) {
        val inject = _injectOsTheme.value
        if (!inject) {
            val hadSavedSnapshot =
                prefs.contains(PREF_SAVED_OS_NIGHT_MODE) || prefs.contains(PREF_SAVED_OS_THEME_JSON)
            if (!force && lastAppliedOsThemeSignature == "OFF" && !hadSavedSnapshot) {
                return
            }
            val savedNight = prefs.getInt(PREF_SAVED_OS_NIGHT_MODE, -1)
            val savedJson = prefs.getString(PREF_SAVED_OS_THEME_JSON, "") ?: ""
            lastAppliedOsThemeSignature = "OFF"
            if (hadSavedSnapshot) {
                prefs.edit()
                    .remove(PREF_SAVED_OS_NIGHT_MODE)
                    .remove(PREF_SAVED_OS_THEME_JSON)
                    .apply()
            }
            if (force || hadSavedSnapshot) {
                PrivilegedBridge.clearOsThemeOverlay(context, savedNight, savedJson)
                scheduleFloatingIconGestureGuardResync()
            }
            return
        }

        if (!prefs.contains(PREF_SAVED_OS_NIGHT_MODE)) {
            prefs.edit().putInt(PREF_SAVED_OS_NIGHT_MODE, readCurrentOsNightMode()).apply()
        }
        if (!prefs.contains(PREF_SAVED_OS_THEME_JSON)) {
            val curJson = readCurrentOsThemeJson()
            if (curJson.isNotBlank() && !curJson.contains("\"999\"")) {
                prefs.edit().putString(PREF_SAVED_OS_THEME_JSON, curJson).apply()
            }
        }
        val savedNight = prefs.getInt(PREF_SAVED_OS_NIGHT_MODE, 2)
        val savedJson = prefs.getString(PREF_SAVED_OS_THEME_JSON, "") ?: ""
        val option = AppThemeOption.fromId(_themeMode.value)

        when (option) {
            AppThemeOption.STOCK_SYSTEM -> {
                val sig = "ON:STOCK_SYSTEM:$savedNight"
                if (!force && lastAppliedOsThemeSignature == sig) return
                lastAppliedOsThemeSignature = sig
                PrivilegedBridge.clearOsThemeOverlay(context, savedNight, savedJson)
                scheduleFloatingIconGestureGuardResync()
            }
            AppThemeOption.STOCK_LIGHT -> {
                val sig = "ON:STOCK_LIGHT:$savedNight"
                if (!force && lastAppliedOsThemeSignature == sig) return
                lastAppliedOsThemeSignature = sig
                PrivilegedBridge.applyOsThemeOverlay(
                    context = context,
                    resourceNames = emptyArray(),
                    colorValues = IntArray(0),
                    targetNightMode = 1,
                    savedNightMode = savedNight,
                    injectedThemeJson = "",
                    savedThemeJson = savedJson
                )
                scheduleFloatingIconGestureGuardResync()
            }
            AppThemeOption.STOCK_DARK -> {
                val sig = "ON:STOCK_DARK:$savedNight"
                if (!force && lastAppliedOsThemeSignature == sig) return
                lastAppliedOsThemeSignature = sig
                PrivilegedBridge.applyOsThemeOverlay(
                    context = context,
                    resourceNames = emptyArray(),
                    colorValues = IntArray(0),
                    targetNightMode = 2,
                    savedNightMode = savedNight,
                    injectedThemeJson = "",
                    savedThemeJson = savedJson
                )
                scheduleFloatingIconGestureGuardResync()
            }
            else -> {
                val sig = if (option == AppThemeOption.SYNC_MEGINGIARD) {
                    "ON:MG:${option.id}:${_customAccentArgb.value}:" +
                        "${_syncedMegingiardOption.value.id}:${_syncedMegingiardAccentArgb.value}:$savedNight"
                } else {
                    "ON:MG:${option.id}:${_customAccentArgb.value}:$savedNight"
                }
                if (!force && lastAppliedOsThemeSignature == sig) return
                lastAppliedOsThemeSignature = sig
                val palette = resolveTccPalette(
                    option = option,
                    systemDark = true,
                    customAccentArgb = _customAccentArgb.value,
                    syncedOption = _syncedMegingiardOption.value,
                    syncedAccentArgb = _syncedMegingiardAccentArgb.value
                )
                val (names, values) = buildOsDynamicColorOverlayEntries(palette)
                val injectedJson = buildInjectedThemeJson(palette)
                PrivilegedBridge.applyOsThemeOverlay(
                    context = context,
                    resourceNames = names,
                    colorValues = values,
                    targetNightMode = 2,
                    savedNightMode = savedNight,
                    injectedThemeJson = injectedJson,
                    savedThemeJson = savedJson
                )
                scheduleFloatingIconGestureGuardResync()
            }
        }
    }

    private fun readCurrentOsThemeJson(): String {
        return try {
            Settings.Secure.getString(contentResolver, "theme_customization_overlay_packages") ?: ""
        } catch (_: Throwable) {
            ""
        }
    }

    private fun buildInjectedThemeJson(palette: TccColorPalette): String {
        val accentHex = String.format("%06X", 0xFFFFFF and palette.accent.toArgb())
        return try {
            val obj = org.json.JSONObject()
            obj.put("_applied_timestamp", System.currentTimeMillis())
            obj.put("android.theme.customization.color_index", "999")
            obj.put("android.theme.customization.system_palette", accentHex)
            obj.put("android.theme.customization.accent_color", accentHex)
            obj.put("android.theme.customization.color_source", "preset")
            obj.put("android.theme.customization.theme_style", "CONTENT")
            obj.toString()
        } catch (_: Throwable) {
            ""
        }
    }

    private fun readCurrentOsNightMode(): Int {
        return try {
            val mode = Settings.Secure.getInt(contentResolver, "ui_night_mode", -1)
            if (mode == 1 || mode == 2) {
                mode
            } else {
                val uim = context.getSystemService(UiModeManager::class.java)
                val nm = uim?.nightMode ?: UiModeManager.MODE_NIGHT_YES
                if (nm == UiModeManager.MODE_NIGHT_NO) 1 else 2
            }
        } catch (_: Throwable) {
            2
        }
    }

    private fun readSavedThemeMode(): Int {
        if (prefs.contains(PREF_APP_THEME_MODE)) {
            return prefs.getInt(PREF_APP_THEME_MODE, AppThemeOption.STOCK_DARK.id)
        }
        val sysMode = getInt(KEY_TCC_THEME_MODE, AppThemeOption.STOCK_DARK.id)
        return if (sysMode == 2) AppThemeOption.STOCK_DARK.id else sysMode
    }

    /**
     * Updates the UI pill state immediately while deferring/coalescing the underlying
     * `min_refresh_rate` / `peak_refresh_rate` Settings.System writes by
     * [REFRESH_RATE_WRITE_SETTLE_DELAY_MS].
     *
     * On AYN Thor firmware, `DisplayModeDirector$SettingsObserver.onChange` holds
     * `DisplayModeDirector.mLock` while calling `updateRefreshRateSettingLockedForX6()` ->
     * `DisplayManagerService.getBrightnessInfo()` (`DisplayManagerService$SyncRoot`), which can
     * AB-BA deadlock with `WindowSurfacePlacer` (`DisplayManagerService$SyncRoot` ->
     * `DisplayModeDirector.mLock`) if fired concurrently with the Display 4 tap / focus-bounce
     * window traversal burst.
     */
    fun toggleRefreshRate() {
        val current = _refreshRate.value
        val maxSupported = getMaxSupportedRefreshRate()
        val next = if (current >= 90) 60f else maxSupported
        synchronized(refreshRateWriteLock) {
            pendingRefreshRateTarget = next
        }
        _refreshRate.value = next.roundToInt()
        mainHandler.removeCallbacks(debouncedRefreshRateWriteRunnable)
        mainHandler.postDelayed(
            debouncedRefreshRateWriteRunnable,
            REFRESH_RATE_WRITE_SETTLE_DELAY_MS
        )
    }

    internal fun commitPendingRefreshRate() {
        val target = synchronized(refreshRateWriteLock) { pendingRefreshRateTarget } ?: return
        val currentMin = try {
            Settings.System.getFloat(contentResolver, KEY_MIN_REFRESH_RATE, -1f)
        } catch (_: Throwable) {
            -1f
        }
        val currentPeak = try {
            Settings.System.getFloat(contentResolver, KEY_PEAK_REFRESH_RATE, -1f)
        } catch (_: Throwable) {
            -1f
        }
        val alreadyMatches = kotlin.math.abs(currentMin - target) < 0.5f &&
            kotlin.math.abs(currentPeak - target) < 0.5f
        if (!alreadyMatches) {
            PrivilegedBridge.putSystemSettingFloat(context, KEY_MIN_REFRESH_RATE, target)
            PrivilegedBridge.putSystemSettingFloat(context, KEY_PEAK_REFRESH_RATE, target)
        }
        synchronized(refreshRateWriteLock) {
            if (pendingRefreshRateTarget == target) {
                pendingRefreshRateTarget = null
            }
        }
    }

    fun setDisplayBrightnessPercent(displayId: Int, percent: Int, temporary: Boolean) {
        val targetBottom = DeviceProfile.current(context).bottomDisplayId
        if (displayId == 0) {
            _topBrightnessBeforeMute.value = null
        } else if (displayId == targetBottom) {
            _bottomBrightnessBeforeMute.value = null
        }
        _dualBrightnessBeforeMute.value = null
        isSelfDraggingBrightness = temporary
        lastSelfBrightnessChangeElapsedMs = SystemClock.elapsedRealtime()
        _isDualBrightnessActive.value = false
        if (!temporary) {
            prefs.edit().putBoolean(PREF_DUAL_BRIGHTNESS_ACTIVE, false).apply()
        }
        applyDisplayBrightnessPercent(displayId, percent, temporary)
    }

    private fun applyDisplayBrightnessPercent(displayId: Int, percent: Int, temporary: Boolean) {
        val p = percent.coerceIn(0, 100)
        val profile = DeviceProfile.current(context)
        val targetBottom = profile.bottomDisplayId
        if (displayId == 0) {
            _topBrightness.value = p
        } else if (displayId == targetBottom) {
            _bottomBrightness.value = p
        }
        val info = PrivilegedBridge.getDisplayBrightnessInfo(context, displayId)
        val min = info.getOrElse(1) { 0f }
        val max = info.getOrElse(2) { 1f }
        val linear = min + (p / 100f) * (max - min)
        val isBlankedOled = !profile.blankViaBacklightSysfs &&
            ((displayId == 0 && _dualScreenDisplayMode.value == 2) ||
                (displayId == targetBottom && _dualScreenDisplayMode.value == 1))
        if (isBlankedOled) {
            if (linear > 0f) {
                if (displayId == 0) {
                    pendingBlankedTopLinear = linear
                    if (!temporary) PrivilegedBridge.updateSavedBrightness(top = linear)
                } else if (displayId == targetBottom) {
                    pendingBlankedBottomLinear = linear
                    if (!temporary) PrivilegedBridge.updateSavedBrightness(bottom = linear)
                }
            }
            return
        }
        if (!temporary && linear > 0f) {
            if (displayId == 0) {
                PrivilegedBridge.updateSavedBrightness(top = linear)
            } else if (displayId == targetBottom) {
                PrivilegedBridge.updateSavedBrightness(bottom = linear)
            }
        }
        PrivilegedBridge.setDisplayBrightness(context, displayId, linear, temporary)
    }

    fun setDualScreenBrightnessPercent(percent: Int, temporary: Boolean) {
        _dualBrightnessBeforeMute.value = null
        _topBrightnessBeforeMute.value = null
        _bottomBrightnessBeforeMute.value = null
        applyDualScreenBrightnessPercent(percent, temporary)
    }

    private fun applyDualScreenBrightnessPercent(percent: Int, temporary: Boolean) {
        isSelfDraggingBrightness = temporary
        lastSelfBrightnessChangeElapsedMs = SystemClock.elapsedRealtime()
        val p = percent.coerceIn(0, 100)
        _isDualBrightnessActive.value = true
        _dualBrightness.value = p
        _topBrightness.value = p
        _bottomBrightness.value = p
        applyDisplayBrightnessPercent(0, p, temporary)
        applyDisplayBrightnessPercent(bottomDisplayId, p, temporary)
        if (!temporary) {
            prefs.edit().putBoolean(PREF_DUAL_BRIGHTNESS_ACTIVE, true).apply()
            PrivilegedBridge.putSystemSettingInt(context, KEY_DUAL_SCREEN_BRIGHTNESS_LEVEL, p)
        }
    }

    fun toggleDisplayBrightnessMute(displayId: Int) {
        val targetBottom = DeviceProfile.current(context).bottomDisplayId
        val isTop = displayId == 0
        val current = if (isTop) _topBrightness.value else _bottomBrightness.value
        if (current > 0) {
            if (isTop) {
                _topBrightnessBeforeMute.value = current
            } else if (displayId == targetBottom) {
                _bottomBrightnessBeforeMute.value = current
            }
            _dualBrightnessBeforeMute.value = null
            isSelfDraggingBrightness = false
            lastSelfBrightnessChangeElapsedMs = SystemClock.elapsedRealtime()
            _isDualBrightnessActive.value = false
            prefs.edit().putBoolean(PREF_DUAL_BRIGHTNESS_ACTIVE, false).apply()
            applyDisplayBrightnessPercent(displayId, 0, temporary = false)
        } else {
            val restore = (if (isTop) _topBrightnessBeforeMute.value else _bottomBrightnessBeforeMute.value)
                ?: DEFAULT_UNMUTE_BRIGHTNESS_PERCENT
            setDisplayBrightnessPercent(displayId, restore, temporary = false)
        }
    }

    fun toggleDualBrightnessMute() {
        val anyLit = _topBrightness.value > 0 || _bottomBrightness.value > 0
        if (anyLit) {
            if (_topBrightness.value > 0 && _topBrightnessBeforeMute.value == null) {
                _topBrightnessBeforeMute.value = _topBrightness.value
            }
            if (_bottomBrightness.value > 0 && _bottomBrightnessBeforeMute.value == null) {
                _bottomBrightnessBeforeMute.value = _bottomBrightness.value
            }
            _dualBrightnessBeforeMute.value = _dualBrightness.value.takeIf { it > 0 }
                ?: maxOf(_topBrightness.value, _bottomBrightness.value)
            applyDualScreenBrightnessPercent(0, temporary = false)
        } else {
            val restore = _dualBrightnessBeforeMute.value
                ?: _dualBrightness.value.takeIf { it > 0 }
                ?: DEFAULT_UNMUTE_BRIGHTNESS_PERCENT
            setDualScreenBrightnessPercent(restore, temporary = false)
        }
    }

    fun setDualVolumePercent(percent: Int, temporary: Boolean = false) {
        _dualVolumeBeforeMute.value = null
        _primaryVolumeBeforeMute.value = null
        _secondaryVolumeBeforeMute.value = null
        applyDualVolumePercent(percent, temporary)
    }

    private fun applyDualVolumePercent(percent: Int, temporary: Boolean = false) {
        isSelfDraggingVolume = temporary
        lastSelfVolumeChangeElapsedMs = SystemClock.elapsedRealtime()
        val p = percent.coerceIn(0, 100)
        _isDualVolumeActive.value = true
        _dualVolumePercent.value = p
        if (!temporary) {
            prefs.edit()
                .putInt(PREF_DUAL_VOLUME_PERCENT, p)
                .putBoolean(PREF_DUAL_VOLUME_ACTIVE, true)
                .apply()
        }
        applyPrimaryVolumePercent(p, temporary)
        applySecondaryVolumePercent(p, temporary)
    }

    fun setPrimaryVolumePercent(percent: Int, temporary: Boolean = false) {
        isSelfDraggingVolume = temporary
        lastSelfVolumeChangeElapsedMs = SystemClock.elapsedRealtime()
        _primaryVolumeBeforeMute.value = null
        _dualVolumeBeforeMute.value = null
        _isDualVolumeActive.value = false
        if (!temporary) {
            prefs.edit().putBoolean(PREF_DUAL_VOLUME_ACTIVE, false).apply()
        }
        applyPrimaryVolumePercent(percent, temporary)
    }

    private fun applyPrimaryVolumePercent(percent: Int, temporary: Boolean = false) {
        val p = percent.coerceIn(0, 100)
        _primaryVolumePercent.value = p
        val am = audioManager ?: return
        val maxVol = cachedPrimaryMaxVol.takeIf { it > 0 }
            ?: am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).also { cachedPrimaryMaxVol = it }
        val minVol = cachedPrimaryMinVol.takeIf { it >= 0 }
            ?: am.getStreamMinVolume(AudioManager.STREAM_MUSIC).also { cachedPrimaryMinVol = it }
        val target = ((p / 100f) * (maxVol - minVol) + minVol).roundToInt().coerceIn(minVol, maxVol)
        val curStep = if (temporary && lastAppliedPrimaryStep >= 0) {
            lastAppliedPrimaryStep
        } else {
            am.getStreamVolume(AudioManager.STREAM_MUSIC)
        }
        if (target == curStep) {
            lastAppliedPrimaryStep = target
            return
        }
        lastAppliedPrimaryStep = target
        am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
    }

    fun setSecondaryVolumePercent(percent: Int, temporary: Boolean = false) {
        isSelfDraggingVolume = temporary
        lastSelfVolumeChangeElapsedMs = SystemClock.elapsedRealtime()
        _secondaryVolumeBeforeMute.value = null
        _dualVolumeBeforeMute.value = null
        _isDualVolumeActive.value = false
        if (!temporary) {
            prefs.edit().putBoolean(PREF_DUAL_VOLUME_ACTIVE, false).apply()
        }
        applySecondaryVolumePercent(percent, temporary)
    }

    private fun applySecondaryVolumePercent(percent: Int, temporary: Boolean = false) {
        val p = percent.coerceIn(0, 100)
        _secondaryVolumePercent.value = p
        val target = ((p / 100f) * 15f).roundToInt().coerceIn(0, 15)
        if (temporary) {
            if (target == lastRequestedSecondaryStep) {
                return
            }
            lastRequestedSecondaryStep = target
            debouncedSecondaryStepTarget = target
            mainHandler.removeCallbacks(debouncedSecondaryVolumeWriteRunnable)
            mainHandler.postDelayed(debouncedSecondaryVolumeWriteRunnable, 120L)
        } else {
            mainHandler.removeCallbacks(debouncedSecondaryVolumeWriteRunnable)
            debouncedSecondaryStepTarget = -1
            val hasPending = synchronized(secondaryVolumeWriteLock) { pendingSecondaryVolumeStep >= 0 }
            if (target != lastRequestedSecondaryStep ||
                hasPending ||
                getInt(KEY_SECONDARY_SCREEN_VOLUME_LEVEL, -1) != target
            ) {
                lastRequestedSecondaryStep = target
                enqueueSecondaryVolumeStepWrite(target)
            }
        }
    }

    fun togglePrimaryVolumeMute() {
        val current = _primaryVolumePercent.value
        if (current > 0) {
            isSelfDraggingVolume = false
            lastSelfVolumeChangeElapsedMs = SystemClock.elapsedRealtime()
            _primaryVolumeBeforeMute.value = current
            _dualVolumeBeforeMute.value = null
            _isDualVolumeActive.value = false
            prefs.edit().putBoolean(PREF_DUAL_VOLUME_ACTIVE, false).apply()
            applyPrimaryVolumePercent(0, temporary = false)
        } else {
            val restore = _primaryVolumeBeforeMute.value ?: DEFAULT_UNMUTE_VOLUME_PERCENT
            setPrimaryVolumePercent(restore, temporary = false)
        }
    }

    fun toggleSecondaryVolumeMute() {
        val current = _secondaryVolumePercent.value
        if (current > 0) {
            isSelfDraggingVolume = false
            lastSelfVolumeChangeElapsedMs = SystemClock.elapsedRealtime()
            _secondaryVolumeBeforeMute.value = current
            _dualVolumeBeforeMute.value = null
            _isDualVolumeActive.value = false
            prefs.edit().putBoolean(PREF_DUAL_VOLUME_ACTIVE, false).apply()
            applySecondaryVolumePercent(0, temporary = false)
        } else {
            val restore = _secondaryVolumeBeforeMute.value ?: DEFAULT_UNMUTE_VOLUME_PERCENT
            setSecondaryVolumePercent(restore, temporary = false)
        }
    }

    fun toggleDualVolumeMute() {
        val anyAudible = _primaryVolumePercent.value > 0 || _secondaryVolumePercent.value > 0
        if (anyAudible) {
            if (_primaryVolumePercent.value > 0 && _primaryVolumeBeforeMute.value == null) {
                _primaryVolumeBeforeMute.value = _primaryVolumePercent.value
            }
            if (_secondaryVolumePercent.value > 0 && _secondaryVolumeBeforeMute.value == null) {
                _secondaryVolumeBeforeMute.value = _secondaryVolumePercent.value
            }
            _dualVolumeBeforeMute.value = _dualVolumePercent.value.takeIf { it > 0 }
                ?: maxOf(_primaryVolumePercent.value, _secondaryVolumePercent.value)
            applyDualVolumePercent(0)
        } else {
            val restore = _dualVolumeBeforeMute.value
                ?: _dualVolumePercent.value.takeIf { it > 0 }
                ?: DEFAULT_UNMUTE_VOLUME_PERCENT
            setDualVolumePercent(restore)
        }
    }

    fun shouldShowCloseBottomScreenTip(): Boolean {
        return !prefs.getBoolean(PREF_NO_MORE_CLOSE_TIP, false)
    }

    fun setNoMoreCloseBottomScreenTip(noMore: Boolean) {
        prefs.edit().putBoolean(PREF_NO_MORE_CLOSE_TIP, noMore).apply()
        _showCloseBottomScreenTip.value = !noMore
    }

    fun setRememberLastTab(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_REMEMBER_LAST_TAB, enabled).apply()
        _rememberLastTab.value = enabled
    }

    fun setRememberLastQuickTogglePage(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_REMEMBER_LAST_QUICK_TOGGLE_PAGE, enabled).apply()
        _rememberLastQuickTogglePage.value = enabled
        if (!enabled) {
            _lastQuickTogglePage.value = 0
        }
    }

    fun setLastQuickTogglePage(page: Int) {
        _lastQuickTogglePage.value = if (_rememberLastQuickTogglePage.value) {
            page.coerceAtLeast(0)
        } else {
            0
        }
    }

    fun setShowLedBrightnessSlider(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_SHOW_LED_BRIGHTNESS_SLIDER, enabled).apply()
        _showLedBrightnessSlider.value = enabled
    }

    fun setShowSwapScreensButton(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_SHOW_SWAP_SCREENS_BUTTON, enabled).apply()
        _showSwapScreensButton.value = enabled
    }

    fun setShowEditButton(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_SHOW_EDIT_BUTTON, enabled).apply()
        _showEditButton.value = enabled
    }

    fun setShowTasksButton(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_SHOW_TASKS_BUTTON, enabled).apply()
        _showTasksButton.value = enabled
    }

    fun setAccurateGameFps(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_ACCURATE_GAME_FPS, enabled).apply()
        _accurateGameFps.value = enabled
    }

    fun setCpuFreqScalingMode(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_CPU_FREQ_SCALING_MODE, enabled).apply()
        _cpuFreqScalingMode.value = enabled
    }

    fun setTempFahrenheit(fahrenheit: Boolean) {
        prefs.edit().putBoolean(PREF_TEMP_FAHRENHEIT, fahrenheit).apply()
        _tempFahrenheit.value = fahrenheit
    }

    fun toggleTempFahrenheit() {
        setTempFahrenheit(!_tempFahrenheit.value)
    }

    fun setScreenshotTargetMode(mode: Int) {
        val clamped = mode.coerceIn(SCREENSHOT_TARGET_ASK, SCREENSHOT_TARGET_BOTH)
        prefs.edit().putInt(PREF_SCREENSHOT_TARGET_MODE, clamped).apply()
        _screenshotTargetMode.value = clamped
    }

    fun setScreenshotCombineBoth(combine: Boolean) {
        prefs.edit().putBoolean(PREF_SCREENSHOT_COMBINE_BOTH, combine).apply()
        _screenshotCombineBoth.value = combine
    }

    fun setBroadcastIntentsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_BROADCAST_INTENTS_ENABLED, enabled).apply()
        _broadcastIntentsEnabled.value = enabled
    }

    fun setBroadcastIntentsToastEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_BROADCAST_INTENTS_TOAST_ENABLED, enabled).apply()
        _broadcastIntentsToastEnabled.value = enabled
    }

    fun setHardwareButtonShortPressEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_HW_SHORT_PRESS_ENABLED, enabled).apply()
        _hardwareButtonShortPressEnabled.value = enabled
    }

    fun setHardwareButtonLongPressEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_HW_LONG_PRESS_ENABLED, enabled).apply()
        _hardwareButtonLongPressEnabled.value = enabled
    }

    fun setPromotedToManager(promoted: Boolean) {
        prefs.edit().putBoolean(PREF_PROMOTED_TO_MANAGER, promoted).apply()
        _promotedToManager.value = promoted
        dispatchOrDeferLauncherAliasSync()
    }

    fun setLedBrightnessPercent(percent: Int) {
        if (!DeviceProfile.current(context).supportsAmbientLight) return
        val p = percent.coerceIn(0, 100)
        _ledBrightnessPercent.value = p
        val linear = (p / 100f).coerceIn(0f, 1f)
        PrivilegedBridge.putSystemSettingFloat(context, KEY_LED_BRIGHTNESS_PERCENT, linear)
    }

    fun toggleWifi() {
        val next = !_wifiEnabled.value
        _wifiEnabled.value = next
        themeSyncExecutor.execute {
            @Suppress("DEPRECATION")
            val handled = try {
                wifiManager?.setWifiEnabled(next) == true
            } catch (_: Throwable) {
                false
            }
            if (!handled) {
                PServerClient.exec("svc wifi ${if (next) "enable" else "disable"}", wait = false)
            }
        }
    }

    fun toggleBluetooth() {
        val next = !_bluetoothEnabled.value
        _bluetoothEnabled.value = next
        themeSyncExecutor.execute {
            @Suppress("DEPRECATION", "MissingPermission")
            val handled = try {
                val adapter = bluetoothManager?.adapter
                if (adapter != null) {
                    if (next) adapter.enable() else adapter.disable()
                } else {
                    false
                }
            } catch (_: Throwable) {
                false
            }
            if (!handled) {
                PServerClient.exec("svc bluetooth ${if (next) "enable" else "disable"}", wait = false)
            }
        }
    }

    fun toggleDnd() {
        val next = !_dndEnabled.value
        _dndEnabled.value = next
        PrivilegedBridge.putGlobalSettingInt(context, "zen_mode", if (next) 1 else 0)
        themeSyncExecutor.execute {
            PServerClient.exec("cmd notification set_dnd ${if (next) "on" else "off"}", wait = false)
        }
    }

    fun toggleAirplaneMode() {
        val next = !_airplaneModeEnabled.value
        _airplaneModeEnabled.value = next
        PrivilegedBridge.putGlobalSettingInt(
            context,
            Settings.Global.AIRPLANE_MODE_ON,
            if (next) 1 else 0
        )
        themeSyncExecutor.execute {
            PServerClient.exec(
                "cmd connectivity airplane-mode ${if (next) "enable" else "disable"}",
                wait = false
            )
        }
    }

    fun refreshMicrophoneEnabledAsync() {
        val epochSnapshot = micStateEpoch.get()
        themeSyncExecutor.execute {
            if (epochSnapshot != micStateEpoch.get()) return@execute
            val muted = PrivilegedBridge.getMicrophonePrivacyEnabled() ?: return@execute
            mainHandler.post {
                if (epochSnapshot != micStateEpoch.get()) return@post
                if (SystemClock.elapsedRealtime() < micSettleUntilElapsedMs) return@post
                _microphoneEnabled.value = !muted
            }
        }
    }

    fun setMicrophoneEnabled(enabled: Boolean) {
        val epochSnapshot = micStateEpoch.incrementAndGet()
        micSettleUntilElapsedMs = SystemClock.elapsedRealtime() + MIC_STATE_SETTLE_MS
        _microphoneEnabled.value = enabled
        themeSyncExecutor.execute {
            val ok = PrivilegedBridge.setMicrophonePrivacyEnabled(!enabled)
            if (!ok) {
                val actualMuted = PrivilegedBridge.getMicrophonePrivacyEnabled() ?: return@execute
                mainHandler.post {
                    if (epochSnapshot == micStateEpoch.get()) {
                        _microphoneEnabled.value = !actualMuted
                    }
                }
            }
        }
    }

    fun toggleMicrophone() {
        setMicrophoneEnabled(!_microphoneEnabled.value)
    }

    fun swapScreens(): Boolean {
        return PrivilegedBridge.swapDisplayTasks(context)
    }

    fun clearAllRecentTasks(): Int {
        return PrivilegedBridge.clearAllRecentTasks(context)
    }

    fun toggleTouchLock(): Boolean {
        val next = !_touchLockEnabled.value
        _touchLockEnabled.value = next
        return next
    }

    fun setTriggerMode(mode: Int) {
        val normalized = mode.coerceIn(TRIGGER_MODE_ANALOG, TRIGGER_MODE_BOTH)
        PrivilegedBridge.putSystemSettingInt(context, KEY_TRIGGER_INPUT_MODE, normalized)
        _triggerMode.value = normalized
    }

    fun toggleChargeLimit80() {
        val next = !_chargeLimit80.value
        PrivilegedBridge.putSystemSettingInt(context, KEY_CHARGE_LIMIT_80, if (next) 1 else 0)
        _chargeLimit80.value = next
    }

    fun setGamepadMouseMode(enabled: Boolean) {
        PrivilegedBridge.putSystemSettingInt(context, KEY_GAMEPAD_MOUSE_MODE, if (enabled) 1 else 0)
        _gamepadMouseMode.value = enabled
    }

    fun toggleGamepadMouseMode() {
        setGamepadMouseMode(!_gamepadMouseMode.value)
    }

    fun toggleKeyMapper() {
        val next = !_keyMapperEnabled.value
        PrivilegedBridge.putSystemSettingInt(context, KEY_ADAPTER_ENABLE, if (next) 1 else 0)
        _keyMapperEnabled.value = next
    }

    /**
     * Non-destructively notifies `ContentObserver`s watching `Settings.System["is_show_floatingIcon"]`
     * when its value is currently non-zero (`1`).
     *
     * On AYN Thor firmware, `SystemUI`'s `EdgeBackGestureHandler.isRightFloatViewShow` defaults to
     * `false` on `SystemUI` startup and only updates inside `ShowFloatingIconObserver.onChange()`.
     * Re-notifying the URI without writing to `Settings.System` preserves `GameAssistant`'s sole
     * ownership of `is_show_floatingIcon` while ensuring `EdgeBackGestureHandler` never steals
     * right-edge `GameAssistant` swipes after a `SystemUI` restart or `FabricatedOverlay` commit.
     */
    fun resyncFloatingIconGestureGuard() {
        try {
            if (getInt(KEY_SHOW_FLOATING_ICON, 0) != 0) {
                contentResolver.notifyChange(
                    Settings.System.getUriFor(KEY_SHOW_FLOATING_ICON),
                    null
                )
            }
        } catch (_: Throwable) {
        }
    }

    private fun scheduleFloatingIconGestureGuardResync() {
        mainHandler.removeCallbacks(floatingIconEarlyResyncRunnable)
        mainHandler.removeCallbacks(floatingIconLateResyncRunnable)
        mainHandler.postDelayed(floatingIconEarlyResyncRunnable, 800L)
        mainHandler.postDelayed(floatingIconLateResyncRunnable, 2200L)
    }

    fun toggleKeepScreenOn() {
        val next = !_keepScreenOn.value
        PrivilegedBridge.putSystemSettingInt(context, KEY_KEEP_SCREEN_ON, if (next) 1 else 0)
        _keepScreenOn.value = next
    }

    private fun readPreventAccidentalHome(): Boolean {
        if (!DeviceProfile.current(context).supportsPreventAccidentalHome) {
            return false
        }
        return getInt(KEY_PREVENT_ACCIDENTAL_HOME, 1) == 1
    }

    internal fun resetUnsupportedPreventAccidentalHomeIfNeeded() {
        if (!DeviceProfile.current(context).supportsPreventAccidentalHome &&
            getInt(KEY_PREVENT_ACCIDENTAL_HOME, 0) != 0
        ) {
            PrivilegedBridge.putSystemSettingInt(context, KEY_PREVENT_ACCIDENTAL_HOME, 0)
        }
    }

    fun togglePreventAccidentalHome() {
        if (!DeviceProfile.current(context).supportsPreventAccidentalHome) return
        val next = !_preventAccidentalHome.value
        PrivilegedBridge.putSystemSettingInt(
            context,
            KEY_PREVENT_ACCIDENTAL_HOME,
            if (next) 1 else 0
        )
        _preventAccidentalHome.value = next
    }

    fun setQuickTileOrder(newOrder: List<QuickSettingTileId>) {
        val normalizedBuiltIn = normalizeQuickTileOrder(newOrder)
        val existingPlugins = _unifiedQuickTileOrder.value.filter { BdsaPluginContract.isPluginTileKey(it) }
        setUnifiedQuickTileOrder(normalizedBuiltIn.map { it.key } + existingPlugins)
    }

    fun setUnifiedQuickTileOrder(newOrder: List<String>) {
        val normalized = normalizeUnifiedQuickTileOrder(newOrder)
        _unifiedQuickTileOrder.value = normalized
        _quickTileOrder.value = extractBuiltInTileOrder(normalized)
        prefs.edit().putString(
            PREF_QUICK_TILE_ORDER,
            normalized.joinToString(",")
        ).apply()
    }

    fun ensureQuickTileKeyInOrder(tileKey: String) {
        if (!BdsaPluginContract.isPluginTileKey(tileKey)) return
        val current = _unifiedQuickTileOrder.value
        if (tileKey !in current) {
            setUnifiedQuickTileOrder(current + tileKey)
        }
    }

    fun prunePluginTilesFromOrder(removedKeys: Set<String>) {
        if (removedKeys.isEmpty()) return
        val current = _unifiedQuickTileOrder.value
        val filtered = current.filterNot { it in removedKeys }
        if (filtered.size != current.size) {
            setUnifiedQuickTileOrder(filtered)
        }
    }

    fun moveActiveQuickTile(fromActiveIndex: Int, toActiveIndex: Int) {
        val profile = DeviceProfile.current(context)
        val currentOrder = _quickTileOrder.value
        val disabled = _disabledQuickTiles.value
        fun isActiveOnDevice(tile: QuickSettingTileId): Boolean =
            tile !in disabled && tile.isSupportedOn(profile, _isClusterTuneInstalled.value)

        val activeList = currentOrder.filter(::isActiveOnDevice).toMutableList()
        if (fromActiveIndex !in activeList.indices || toActiveIndex !in activeList.indices) return
        if (fromActiveIndex == toActiveIndex) return

        val moved = activeList.removeAt(fromActiveIndex)
        activeList.add(toActiveIndex, moved)

        val activeIterator = activeList.iterator()
        val rebuilt = currentOrder.map { item ->
            if (!isActiveOnDevice(item)) item else activeIterator.next()
        }
        setQuickTileOrder(rebuilt)
    }

    fun moveActiveUnifiedQuickTile(
        fromActiveIndex: Int,
        toActiveIndex: Int,
        activeOrderedKeys: List<String>
    ) {
        if (fromActiveIndex !in activeOrderedKeys.indices || toActiveIndex !in activeOrderedKeys.indices) return
        if (fromActiveIndex == toActiveIndex) return

        // Ensure all active keys exist in the unified list before permuting them in-place.
        val baseOrder = _unifiedQuickTileOrder.value.toMutableList()
        for (key in activeOrderedKeys) {
            if (key !in baseOrder) {
                baseOrder.add(key)
            }
        }
        val activeSet = activeOrderedKeys.toSet()
        val reorderedActive = activeOrderedKeys.toMutableList()
        val moved = reorderedActive.removeAt(fromActiveIndex)
        reorderedActive.add(toActiveIndex, moved)

        val activeIterator = reorderedActive.iterator()
        val rebuilt = baseOrder.map { item ->
            if (item !in activeSet) item else activeIterator.next()
        }
        setUnifiedQuickTileOrder(rebuilt)
    }

    fun setQuickTileEnabled(
        tile: QuickSettingTileId,
        enabled: Boolean,
        activePluginTileCount: Int = 0
    ) {
        val current = _disabledQuickTiles.value.toMutableSet()
        if (enabled) {
            current.remove(tile)
        } else {
            val supportedTiles = QuickSettingTileId.supportedEntries(
                DeviceProfile.current(context),
                _isClusterTuneInstalled.value
            )
            val enabledBuiltInCount = supportedTiles.count { it !in current }
            val totalEnabledCount = enabledBuiltInCount + activePluginTileCount.coerceAtLeast(0)
            if (tile !in current && totalEnabledCount <= 1) {
                // Keep at least 1 supported toggle enabled
                return
            }
            current.add(tile)
        }
        val updated = current.toSet()
        _disabledQuickTiles.value = updated
        prefs.edit()
            .putString(
                PREF_DISABLED_QUICK_TILES,
                updated.joinToString(",") { it.key }
            )
            .putString(
                PREF_KNOWN_QUICK_TILES,
                QuickSettingTileId.entries.joinToString(",") { it.key }
            )
            .apply()
    }

    fun ensureAtLeastOneTileEnabled(activePluginTileCount: Int) {
        if (activePluginTileCount > 0) return
        val supportedTiles = QuickSettingTileId.supportedEntries(
            DeviceProfile.current(context),
            _isClusterTuneInstalled.value
        )
        val disabled = _disabledQuickTiles.value
        if (supportedTiles.isNotEmpty() && supportedTiles.all { it in disabled }) {
            setQuickTileEnabled(supportedTiles.first(), enabled = true)
        }
    }

    fun resetQuickTilesToDefault() {
        val defaultDisabled = QuickSettingTileId.defaultDisabled
        val defaultUnified = QuickSettingTileId.defaultOrder.map { it.key }
        _unifiedQuickTileOrder.value = defaultUnified
        _quickTileOrder.value = QuickSettingTileId.defaultOrder
        _disabledQuickTiles.value = defaultDisabled
        prefs.edit()
            .remove(PREF_QUICK_TILE_ORDER)
            .putString(
                PREF_DISABLED_QUICK_TILES,
                defaultDisabled.joinToString(",") { it.key }
            )
            .putString(
                PREF_KNOWN_QUICK_TILES,
                QuickSettingTileId.entries.joinToString(",") { it.key }
            )
            .apply()
        PluginRegistry.getInstance(context).disableAllPluginTiles()
    }

    private fun normalizeQuickTileOrder(order: List<QuickSettingTileId>): List<QuickSettingTileId> {
        val result = mutableListOf<QuickSettingTileId>()
        for (item in order) {
            if (item !in result) {
                result.add(item)
            }
        }
        for (fallback in QuickSettingTileId.defaultOrder) {
            if (fallback !in result) {
                result.add(fallback)
            }
        }
        return result
    }

    private fun normalizeUnifiedQuickTileOrder(order: List<String>): List<String> {
        val result = mutableListOf<String>()
        val seen = HashSet<String>()
        for (raw in order) {
            val token = raw.trim()
            if (token.isEmpty()) continue
            val isValid = QuickSettingTileId.fromKey(token) != null ||
                BdsaPluginContract.parsePluginTileKey(token) != null
            if (isValid && seen.add(token)) {
                result.add(token)
            }
        }
        for (fallback in QuickSettingTileId.defaultOrder) {
            if (seen.add(fallback.key)) {
                result.add(fallback.key)
            }
        }
        return result
    }

    private fun extractBuiltInTileOrder(unified: List<String>): List<QuickSettingTileId> {
        val parsed = unified.mapNotNull { QuickSettingTileId.fromKey(it) }
        return normalizeQuickTileOrder(parsed)
    }

    private fun readSavedUnifiedQuickTileOrder(): List<String> {
        val raw = prefs.getString(PREF_QUICK_TILE_ORDER, null)
        if (raw.isNullOrBlank()) return QuickSettingTileId.defaultOrder.map { it.key }
        val tokens = raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        return normalizeUnifiedQuickTileOrder(tokens)
    }

    private fun readSavedQuickTileOrder(): List<QuickSettingTileId> =
        extractBuiltInTileOrder(readSavedUnifiedQuickTileOrder())

    private fun readSavedDisabledQuickTiles(): Set<QuickSettingTileId> {
        val allKnownKeysStr = QuickSettingTileId.entries.joinToString(",") { it.key }
        if (!prefs.contains(PREF_DISABLED_QUICK_TILES)) {
            val defaultDisabled = QuickSettingTileId.defaultDisabled
            prefs.edit()
                .putString(
                    PREF_DISABLED_QUICK_TILES,
                    defaultDisabled.joinToString(",") { it.key }
                )
                .putString(PREF_KNOWN_QUICK_TILES, allKnownKeysStr)
                .apply()
            return defaultDisabled
        }

        val raw = prefs.getString(PREF_DISABLED_QUICK_TILES, "") ?: ""
        val parsed = raw.split(",")
            .mapNotNull { token -> QuickSettingTileId.fromKey(token.trim()) }
            .toMutableSet()

        val knownRaw = prefs.getString(PREF_KNOWN_QUICK_TILES, null)
        val knownTiles = if (knownRaw == null) {
            // Upgrading from version that only had STOCK_AYN tiles
            QuickSettingTileId.entries
                .filter { it.category == QuickSettingCategory.STOCK_AYN }
                .toSet()
        } else {
            knownRaw.split(",").mapNotNull { QuickSettingTileId.fromKey(it.trim()) }.toSet()
        }

        var migrated = false
        for (tile in QuickSettingTileId.entries) {
            if (tile !in knownTiles) {
                migrated = true
                if (!tile.enabledByDefault) {
                    parsed.add(tile)
                }
            }
        }
        if (migrated) {
            prefs.edit()
                .putString(
                    PREF_DISABLED_QUICK_TILES,
                    parsed.joinToString(",") { it.key }
                )
                .putString(PREF_KNOWN_QUICK_TILES, allKnownKeysStr)
                .apply()
        }

        val supportedTiles = QuickSettingTileId.supportedEntries(
            DeviceProfile.current(context),
            _isClusterTuneInstalled.value
        )
        if (supportedTiles.isNotEmpty() && supportedTiles.all { it in parsed }) {
            parsed.remove(supportedTiles.first())
            prefs.edit()
                .putString(
                    PREF_DISABLED_QUICK_TILES,
                    parsed.joinToString(",") { it.key }
                )
                .putString(PREF_KNOWN_QUICK_TILES, allKnownKeysStr)
                .apply()
        }
        return parsed
    }

    /**
     * Replicates N0.a memory cleanup from the stock app while protecting our own package,
     * system apps, and the current home launcher.
     */
    fun cleanMemory(): Pair<Int, String> {
        val am = context.getSystemService(ActivityManager::class.java)
        val homePkg = resolveHomePackage()
        val protectedPackages = DeviceProfile.allProtectedVendorPackages + setOfNotNull(
            context.packageName,
            "com.android.systemui",
            "com.android.launcher3",
            homePkg
        )
        var killedCount = 0
        val running = am?.runningAppProcesses ?: emptyList()
        for (proc in running) {
            if (proc.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) {
                continue
            }
            for (pkg in proc.pkgList) {
                if (pkg in protectedPackages) continue
                val isSystem = try {
                    val ai = context.packageManager.getApplicationInfo(pkg, 0)
                    (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                        (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0 ||
                        (ai.flags and ApplicationInfo.FLAG_PERSISTENT) != 0
                } catch (_: Throwable) {
                    false
                }
                if (!isSystem) {
                    try {
                        am?.killBackgroundProcesses(pkg)
                        PrivilegedBridge.forceStopPackage(pkg)
                        killedCount++
                    } catch (_: Throwable) {
                    }
                }
            }
        }
        val ramSnapshot = TelemetryMonitor.readRamUsageSnapshot(am)
        val availGb = ramSnapshot.availableBytes / 1_000_000_000.0
        val activeLocale = context.resources.configuration.locales.get(0) ?: java.util.Locale.getDefault()
        val formattedMem = String.format(activeLocale, "%.2f GB", availGb)
        return killedCount to formattedMem
    }

    private fun resolveHomePackage(): String {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val res = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        return res?.activityInfo?.packageName ?: ""
    }

    private fun getMaxSupportedRefreshRate(): Float {
        val display = displayManager?.getDisplay(0) ?: return 120f
        var maxRate = 60f
        for (mode in display.supportedModes) {
            if (mode.refreshRate > maxRate) {
                maxRate = mode.refreshRate
            }
        }
        return maxRate
    }

    private fun readRefreshRate(): Int {
        val defaultRate = displayManager?.getDisplay(0)?.refreshRate ?: 60f
        val rate = try {
            Settings.System.getFloat(contentResolver, KEY_PEAK_REFRESH_RATE, defaultRate)
        } catch (_: Throwable) {
            defaultRate
        }
        return rate.roundToInt()
    }

    private fun readAmbientLightState(): Boolean {
        if (!DeviceProfile.current(context).supportsAmbientLight) return false
        val raw = try {
            Settings.System.getString(contentResolver, KEY_JOYSTICK_LIGHT_ENABLED) ?: "1,1"
        } catch (_: Throwable) {
            "1,1"
        }
        return raw.split(",").any { it.trim() == "1" }
    }

    private fun readLedBrightnessPercent(currentPercent: Int = -1): Int {
        val rawFloat = try {
            Settings.System.getFloat(contentResolver, KEY_LED_BRIGHTNESS_PERCENT, 0.5f)
        } catch (_: Throwable) {
            0.5f
        }
        val computed = (rawFloat.coerceIn(0f, 1f) * 100f).roundToInt().coerceIn(0, 100)
        if (currentPercent in 0..100 && kotlin.math.abs(computed - currentPercent) <= 1) {
            return currentPercent
        }
        return computed
    }

    private fun readWifiEnabled(): Boolean {
        return try {
            wifiManager?.isWifiEnabled
                ?: (Settings.Global.getInt(contentResolver, Settings.Global.WIFI_ON, 0) != 0)
        } catch (_: Throwable) {
            false
        }
    }

    private fun readBluetoothEnabled(): Boolean {
        return try {
            bluetoothManager?.adapter?.isEnabled
                ?: (Settings.Global.getInt(contentResolver, Settings.Global.BLUETOOTH_ON, 0) != 0)
        } catch (_: Throwable) {
            false
        }
    }

    private fun readDndEnabled(): Boolean {
        return try {
            val filter = notificationManager?.currentInterruptionFilter
            if (filter != null && filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN) {
                filter != NotificationManager.INTERRUPTION_FILTER_ALL
            } else {
                Settings.Global.getInt(contentResolver, "zen_mode", 0) != 0
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun readAirplaneModeEnabled(): Boolean {
        return try {
            Settings.Global.getInt(contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        } catch (_: Throwable) {
            false
        }
    }

    private fun readDisplayBrightnessPercent(displayId: Int, currentPercent: Int = -1): Int {
        if (!isDeviceInteractive() || isDisplayBlanked(displayId)) {
            return if (currentPercent in 0..100) currentPercent else 50
        }
        val info = PrivilegedBridge.getDisplayBrightnessInfo(context, displayId)
        val b = info.getOrElse(0) { 0.5f }
        val min = info.getOrElse(1) { 0f }
        val max = info.getOrElse(2) { 1f }
        if (max <= min) return if (currentPercent in 0..100) currentPercent else 50
        if (b < 0f || b.isNaN()) {
            return if (currentPercent in 0..100) currentPercent else 50
        }
        return (((b - min) / (max - min)) * 100f).roundToInt().coerceIn(0, 100)
    }

    private fun readDualVolumePercent(): Int {
        if (prefs.contains(PREF_DUAL_VOLUME_PERCENT)) {
            return prefs.getInt(PREF_DUAL_VOLUME_PERCENT, 50).coerceIn(0, 100)
        }
        return readPrimaryVolumePercent()
    }

    private fun readPrimaryVolumePercent(currentPercent: Int = -1): Int {
        val maxVol = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15
        val minVol = audioManager?.getStreamMinVolume(AudioManager.STREAM_MUSIC) ?: 0
        val curVol = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 5
        if (maxVol <= minVol) return 0
        if (currentPercent in 0..100) {
            val expectedStep = ((currentPercent / 100f) * (maxVol - minVol) + minVol).roundToInt()
            if (expectedStep == curVol) {
                return currentPercent
            }
        }
        return (((curVol - minVol).toFloat() / (maxVol - minVol)) * 100f).roundToInt().coerceIn(0, 100)
    }

    private fun readSecondaryVolumePercent(currentPercent: Int = -1): Int {
        val cur = getInt(KEY_SECONDARY_SCREEN_VOLUME_LEVEL, 7).coerceIn(0, 15)
        if (currentPercent in 0..100) {
            val expectedStep = ((currentPercent / 100f) * 15f).roundToInt().coerceIn(0, 15)
            if (expectedStep == cur) {
                return currentPercent
            }
        }
        return ((cur / 15f) * 100f).roundToInt().coerceIn(0, 100)
    }

    private fun getInt(key: String, defaultValue: Int): Int {
        return try {
            Settings.System.getInt(contentResolver, key, defaultValue)
        } catch (_: Throwable) {
            defaultValue
        }
    }

    fun setScreenRecordInternalAudio(enabled: Boolean) {
        _screenRecordInternalAudio.value = enabled
        prefs.edit().putBoolean(PREF_SCREEN_RECORD_INTERNAL_AUDIO, enabled).apply()
    }

    fun setScreenRecordMicAudio(enabled: Boolean) {
        _screenRecordMicAudio.value = enabled
        prefs.edit().putBoolean(PREF_SCREEN_RECORD_MIC_AUDIO, enabled).apply()
    }

    fun setScreenRecordFps(fps: Int) {
        val normalized = if (fps <= 30) 30 else 60
        _screenRecordFps.value = normalized
        prefs.edit().putInt(PREF_SCREEN_RECORD_FPS, normalized).apply()
    }

    fun startScreenRecording(
        targetMode: Int,
        outputPath: String = ScreenRecorderEngine.buildOutputFilePath(targetMode = targetMode)
    ): Boolean {
        val normalizedTarget = targetMode.coerceIn(
            ScreenRecorderEngine.TARGET_TOP,
            ScreenRecorderEngine.TARGET_BOTH
        )
        val (started, helperStatus) = PrivilegedBridge.startScreenRecording(
            context = context,
            targetMode = normalizedTarget,
            includeInternalAudio = _screenRecordInternalAudio.value,
            includeMicAudio = _screenRecordMicAudio.value,
            fps = _screenRecordFps.value,
            outputPath = outputPath
        )
        applyHelperRecordingStatus(helperStatus)
        return started
    }

    fun stopScreenRecording(reason: String = "user"): ScreenRecordingState {
        val helperStatus = PrivilegedBridge.stopScreenRecording(context = context, reason = reason)
        return applyHelperRecordingStatus(helperStatus)
    }

    fun syncScreenRecordingStateFromHelper(): ScreenRecordingState {
        val helperStatus = PrivilegedBridge.getScreenRecordingState()
        return applyHelperRecordingStatus(helperStatus)
    }

    private fun applyHelperRecordingStatus(
        helperStatus: PrivilegedBridge.ScreenRecordHelperStatus
    ): ScreenRecordingState {
        val updated = ScreenRecordingState(
            isRecording = helperStatus.isRecording,
            targetMode = helperStatus.targetMode,
            startedElapsedRealtimeMs = helperStatus.startedElapsedRealtimeMs,
            outputPath = helperStatus.outputPath,
            lastCompletedPath = helperStatus.lastCompletedPath,
            lastStopReason = helperStatus.lastStopReason
        )
        _screenRecordingState.value = updated
        if (!updated.isRecording &&
            updated.lastCompletedPath.isNotEmpty() &&
            updated.lastCompletedPath != lastScannedRecordingPath
        ) {
            lastScannedRecordingPath = updated.lastCompletedPath
            scanRecordedVideoFile(updated.lastCompletedPath)
        }
        return updated
    }

    private fun scanRecordedVideoFile(path: String) {
        if (path.isBlank()) return
        try {
            android.media.MediaScannerConnection.scanFile(
                context.applicationContext,
                arrayOf(path),
                arrayOf("video/mp4"),
                null
            )
        } catch (_: Throwable) {
        }
    }

    private fun isWifiDisplayId(displayId: Int): Boolean {
        return try {
            val d = displayManager?.getDisplay(displayId) ?: return false
            val type = d.javaClass.getMethod("getType").invoke(d) as? Int ?: 0
            type == 3
        } catch (_: Throwable) {
            false
        }
    }

    private fun scheduleScreenCastStateRefresh(delayMs: Long = 0L) {
        if (!isDeviceInteractive()) {
            pendingCastRefreshOnWake = true
            mainHandler.removeCallbacks(castRefreshRunnable)
            return
        }
        val now = SystemClock.elapsedRealtime()
        val settleRemainingMs = castDisconnectSettleUntilElapsedMs - now
        if (settleRemainingMs > 0L && delayMs < settleRemainingMs) {
            return
        }
        mainHandler.removeCallbacks(castRefreshRunnable)
        if (delayMs <= 0L) {
            mainHandler.post(castRefreshRunnable)
        } else {
            mainHandler.postDelayed(castRefreshRunnable, delayMs)
        }
    }

    private fun mergeScreenCastStates(
        helperStatus: PrivilegedBridge.ScreenCastHelperStatus,
        mrStatus: ScreenCastState
    ): ScreenCastState {
        val isCasting = helperStatus.isCasting || mrStatus.isCasting
        val isConnecting = !isCasting && (helperStatus.isConnecting || mrStatus.isConnecting)
        val deviceName = if (isCasting || isConnecting) {
            helperStatus.deviceName.ifBlank { mrStatus.deviceName }
        } else {
            ""
        }
        return ScreenCastState(
            isCasting = isCasting,
            isConnecting = isConnecting,
            deviceName = deviceName
        )
    }

    fun refreshScreenCastStateAsync() {
        val epochSnapshot = castStateEpoch.get()
        castStateExecutor.execute {
            if (epochSnapshot != castStateEpoch.get()) return@execute
            val helperStatus = PrivilegedBridge.getScreenCastState(context)
            mainHandler.post {
                if (epochSnapshot != castStateEpoch.get()) return@post
                if (SystemClock.elapsedRealtime() < castDisconnectSettleUntilElapsedMs) return@post
                val mrStatus = readMediaRouterRemoteDisplayState()
                _screenCastState.value = mergeScreenCastStates(helperStatus, mrStatus)
            }
        }
    }

    fun refreshScreenCastState(): ScreenCastState {
        castDisconnectSettleUntilElapsedMs = 0L
        val epochSnapshot = castStateEpoch.incrementAndGet()
        val helperStatus = PrivilegedBridge.getScreenCastState(context)
        val mrStatus = readMediaRouterRemoteDisplayState()
        val updated = mergeScreenCastStates(helperStatus, mrStatus)
        if (epochSnapshot == castStateEpoch.get()) {
            _screenCastState.value = updated
        }
        return updated
    }

    private fun readMediaRouterRemoteDisplayState(): ScreenCastState {
        val mr = mediaRouter ?: return ScreenCastState()
        return try {
            val route = mr.getSelectedRoute(MEDIA_ROUTER_TYPE_REMOTE_DISPLAY)
                ?: return ScreenCastState()
            if (route === mr.defaultRoute ||
                (route.supportedTypes and MEDIA_ROUTER_TYPE_REMOTE_DISPLAY) == 0
            ) {
                return ScreenCastState()
            }
            val connecting = try {
                route.javaClass.getMethod("isConnecting").invoke(route) as? Boolean ?: false
            } catch (_: Throwable) {
                false
            }
            val rawName = try {
                route.getName(context)?.toString()
            } catch (_: Throwable) {
                null
            }
            ScreenCastState(
                isCasting = !connecting,
                isConnecting = connecting,
                deviceName = PrivilegedHelperMain.sanitizeCastDeviceName(rawName)
            )
        } catch (_: Throwable) {
            ScreenCastState()
        }
    }

    private fun unselectMediaRouterRemoteDisplayRouteOnMain(): Boolean {
        return try {
            val mr = mediaRouter ?: return false
            val selected = mr.getSelectedRoute(MEDIA_ROUTER_TYPE_REMOTE_DISPLAY) ?: return false
            val defRoute = mr.defaultRoute ?: return false
            if (selected !== defRoute &&
                (selected.supportedTypes and MEDIA_ROUTER_TYPE_REMOTE_DISPLAY) != 0
            ) {
                mr.selectRoute(MEDIA_ROUTER_TYPE_REMOTE_DISPLAY, defRoute)
                true
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun disconnectScreenCast(): Boolean {
        castStateEpoch.incrementAndGet()
        castDisconnectSettleUntilElapsedMs = SystemClock.elapsedRealtime() + 350L
        mainHandler.removeCallbacks(castRefreshRunnable)
        mainHandler.removeCallbacks(castPostDisconnectRefreshRunnable)
        _screenCastState.value = ScreenCastState()

        var routeUnselected = false
        if (Looper.myLooper() == Looper.getMainLooper()) {
            routeUnselected = unselectMediaRouterRemoteDisplayRouteOnMain()
        } else {
            val latch = java.util.concurrent.CountDownLatch(1)
            mainHandler.post {
                try {
                    routeUnselected = unselectMediaRouterRemoteDisplayRouteOnMain()
                } finally {
                    latch.countDown()
                }
            }
            try {
                latch.await(200L, java.util.concurrent.TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        val helperDisconnected = PrivilegedBridge.disconnectScreenCast(context)
        mainHandler.removeCallbacks(castPostDisconnectRefreshRunnable)
        mainHandler.postDelayed(castPostDisconnectRefreshRunnable, 350L)
        return helperDisconnected || routeUnselected
    }

    fun openClusterTuneProfilePicker(): ClusterTuneLaunchResult {
        if (!refreshClusterTuneInstalled()) {
            return ClusterTuneLaunchResult.NOT_INSTALLED
        }
        if (_dualScreenDisplayMode.value == 2) {
            return ClusterTuneLaunchResult.TOP_SCREEN_OFF
        }
        val appOpsResult = PServerClient.exec(
            "appops get $CLUSTER_TUNE_PACKAGE SYSTEM_ALERT_WINDOW 2>&1 | tr '\\n' ' '",
            wait = true
        )
        if (appOpsResult.isSuccess) {
            val lower = appOpsResult.getOrDefault("").lowercase(java.util.Locale.US)
            if ("allow" !in lower &&
                ("default" in lower || "ignore" in lower || "deny" in lower || "no operations" in lower)
            ) {
                return ClusterTuneLaunchResult.OVERLAY_PERMISSION_DENIED
            }
        }
        // Flatten newlines into a single line because AYN/Retroid pservice reads stdout via single-line fgets().
        val cmd = "{ am start-foreground-service --user 0 " +
            "-n $CLUSTER_TUNE_OVERLAY_SERVICE " +
            "-a $ACTION_CLUSTER_TUNE_SHOW_PROFILE_PICKER 2>&1; echo __EXIT=\$?; } | tr '\\n' ' '"
        val result = PServerClient.exec(cmd, wait = true)
        val output = result.getOrNull() ?: return ClusterTuneLaunchResult.FAILED
        val exitZero = output.split(Regex("\\s+")).any { it == "__EXIT=0" }
        val hasStartingService = output.contains("Starting service:", ignoreCase = true)
        val hasError = output.contains("Error:", ignoreCase = true) ||
            output.contains("SecurityException", ignoreCase = true) ||
            output.contains("Unable to start service", ignoreCase = true)
        return if ((exitZero || hasStartingService) && !hasError) {
            ClusterTuneLaunchResult.OPENED
        } else {
            ClusterTuneLaunchResult.FAILED
        }
    }
}
