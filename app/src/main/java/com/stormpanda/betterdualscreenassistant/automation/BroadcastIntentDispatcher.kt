package com.stormpanda.betterdualscreenassistant.automation

import android.content.Context
import android.content.Intent
import com.stormpanda.betterdualscreenassistant.R
import com.stormpanda.betterdualscreenassistant.overlay.ScreenOverlayManager
import com.stormpanda.betterdualscreenassistant.system.DeviceProfile
import com.stormpanda.betterdualscreenassistant.system.SystemSettingsRepository

/**
 * Validates and dispatches opt-in external Broadcast Intents to BDSA's repository and overlay
 * controls. Enforces:
 * - Opt-in master toggle (`broadcastIntentsEnabled`)
 * - Screen awake & unlocked gate (`isDeviceInteractive && !isKeyguardLocked`)
 * - Mandatory toast feedback for Screenshot & Screen Record (privacy invariant)
 * - Configurable toast feedback for display/hardware actions (`broadcastIntentsToastEnabled`)
 * - Silent handling (no toast) for Overlay show/hide/toggle and Recents
 * - Zero artificial time-based cooldowns
 */
class BroadcastIntentDispatcher(
    private val host: Host
) {

    interface Host {
        val broadcastIntentsEnabled: Boolean
        val broadcastIntentsToastEnabled: Boolean
        val isDeviceInteractive: Boolean
        val isKeyguardLocked: Boolean

        val isScreenRecording: Boolean
        val dualScreenDisplayMode: Int
        val isTopScreenBlanked: Boolean
        val isBottomScreenBlanked: Boolean
        val isAssistantShowing: Boolean
        val topBrightness: Int
        val bottomBrightness: Int
        val dualBrightness: Int
        val isDualBrightnessActive: Boolean
        val controllerStyle: Int
        val triggerMode: Int
        val gamepadMouseMode: Boolean
        val microphoneEnabled: Boolean
        val profile: DeviceProfile

        fun captureScreenshot(targetMode: Int, combineBothOverride: Boolean?)
        fun startScreenRecording(targetMode: Int)
        fun stopScreenRecording()
        fun hideAssistantOverlay(immediate: Boolean)
        fun showAssistantOverlay(initialTab: Int?)
        fun showRecents(displayId: Int)
        fun wakeBottomScreen()
        fun setDualScreenDisplayMode(mode: Int)
        fun swapScreens(showToast: Boolean)
        fun setDisplayBrightnessPercent(displayId: Int, percent: Int)
        fun setDualScreenBrightnessPercent(percent: Int)
        fun setControllerStyle(mode: Int)
        fun setTriggerMode(mode: Int)
        fun setGamepadMouseMode(enabled: Boolean)
        fun setMicrophoneEnabled(enabled: Boolean)
        fun showToast(message: String)
        fun getString(resId: Int, vararg formatArgs: Any): String
        fun standardControllerLabel(): String
    }

    fun dispatch(intent: Intent?): Boolean {
        val action = intent?.action ?: return false
        if (!host.broadcastIntentsEnabled) return false
        if (!host.isDeviceInteractive || host.isKeyguardLocked) return false

        return when (action) {
            BroadcastIntentContract.ACTION_SCREENSHOT -> handleScreenshot(intent)
            BroadcastIntentContract.ACTION_SCREEN_RECORD -> handleScreenRecord(intent)
            BroadcastIntentContract.ACTION_DISPLAY_MODE -> handleDisplayMode(intent)
            BroadcastIntentContract.ACTION_SWAP_SCREENS -> handleSwapScreens()
            BroadcastIntentContract.ACTION_OVERLAY -> handleOverlay(intent)
            BroadcastIntentContract.ACTION_RECENTS -> handleRecents(intent)
            BroadcastIntentContract.ACTION_BRIGHTNESS -> handleBrightness(intent)
            BroadcastIntentContract.ACTION_CONTROLLER_STYLE -> handleControllerStyle(intent)
            BroadcastIntentContract.ACTION_TRIGGER_MODE -> handleTriggerMode(intent)
            BroadcastIntentContract.ACTION_MOUSE_MODE -> handleMouseMode(intent)
            BroadcastIntentContract.ACTION_MICROPHONE -> handleMicrophone(intent)
            else -> false
        }
    }

    private fun handleScreenshot(intent: Intent): Boolean {
        val target = parseScreenTarget(
            BroadcastIntentContract.getNormalizedStringExtra(intent, BroadcastIntentContract.EXTRA_TARGET)
        ) ?: return false
        val combine = BroadcastIntentContract.getFlexibleBooleanExtra(
            intent,
            BroadcastIntentContract.EXTRA_COMBINE
        )
        host.captureScreenshot(targetMode = target, combineBothOverride = combine)
        return true
    }

    private fun handleScreenRecord(intent: Intent): Boolean {
        val rawAction = BroadcastIntentContract.getNormalizedStringExtra(
            intent,
            BroadcastIntentContract.EXTRA_ACTION
        )
        val recordAction = when (rawAction) {
            null, "toggle" -> "toggle"
            "start", "stop" -> rawAction
            else -> return false
        }
        val target = parseScreenTarget(
            BroadcastIntentContract.getNormalizedStringExtra(intent, BroadcastIntentContract.EXTRA_TARGET)
        ) ?: return false

        val currentlyRecording = host.isScreenRecording
        when (recordAction) {
            "start" -> {
                if (currentlyRecording) {
                    host.showToast(host.getString(R.string.toast_recording_already_active))
                } else {
                    host.startScreenRecording(target)
                }
            }
            "stop" -> {
                if (currentlyRecording) {
                    host.stopScreenRecording()
                }
            }
            "toggle" -> {
                if (currentlyRecording) {
                    host.stopScreenRecording()
                } else {
                    host.startScreenRecording(target)
                }
            }
        }
        return true
    }

    private fun handleDisplayMode(intent: Intent): Boolean {
        val modeRaw = BroadcastIntentContract.getNormalizedStringExtra(
            intent,
            BroadcastIntentContract.EXTRA_MODE
        ) ?: return false
        val currentMode = host.dualScreenDisplayMode
        val targetMode = when (modeRaw) {
            "dual" -> 0
            "top_only", "only_top" -> 1
            "bottom_only", "only_bottom" -> 2
            "toggle_bottom" -> if (currentMode == 1 || host.isBottomScreenBlanked) 0 else 1
            "toggle_top" -> if (currentMode == 2 || host.isTopScreenBlanked) 0 else 2
            else -> return false
        }
        if (targetMode == 1 || targetMode == 2) {
            host.hideAssistantOverlay(immediate = true)
        }
        host.setDualScreenDisplayMode(targetMode)
        if (host.broadcastIntentsToastEnabled) {
            val msgRes = when (targetMode) {
                0 -> R.string.toast_display_mode_dual
                1 -> R.string.toast_display_mode_top_only
                else -> R.string.toast_display_mode_bottom_only
            }
            host.showToast(host.getString(msgRes))
        }
        return true
    }

    private fun handleSwapScreens(): Boolean {
        host.swapScreens(showToast = host.broadcastIntentsToastEnabled)
        return true
    }

    private fun handleOverlay(intent: Intent): Boolean {
        val rawAction = BroadcastIntentContract.getNormalizedStringExtra(
            intent,
            BroadcastIntentContract.EXTRA_ACTION
        )
        val overlayAction = when (rawAction) {
            null, "toggle" -> "toggle"
            "show", "hide" -> rawAction
            else -> return false
        }
        val tab = parseOverlayTab(intent)
        val bottomBlanked = host.isBottomScreenBlanked || host.dualScreenDisplayMode == 1

        when (overlayAction) {
            "hide" -> host.hideAssistantOverlay(immediate = false)
            "show" -> {
                if (bottomBlanked) {
                    host.wakeBottomScreen()
                }
                host.showAssistantOverlay(initialTab = tab)
            }
            "toggle" -> {
                if (bottomBlanked) {
                    host.wakeBottomScreen()
                } else if (host.isAssistantShowing) {
                    host.hideAssistantOverlay(immediate = false)
                } else {
                    host.showAssistantOverlay(initialTab = tab)
                }
            }
        }
        return true
    }

    private fun handleRecents(intent: Intent): Boolean {
        val rawDisplay = BroadcastIntentContract.getNormalizedStringExtra(
            intent,
            BroadcastIntentContract.EXTRA_DISPLAY
        )
        val profile = host.profile
        return when (rawDisplay) {
            null, "bottom" -> {
                if (host.isBottomScreenBlanked || host.dualScreenDisplayMode == 1) {
                    host.wakeBottomScreen()
                }
                if (host.isAssistantShowing) {
                    host.hideAssistantOverlay(immediate = false)
                }
                host.showRecents(profile.bottomDisplayId)
                true
            }
            "top" -> {
                if (host.isTopScreenBlanked || host.dualScreenDisplayMode == 2) {
                    host.setDualScreenDisplayMode(0)
                }
                host.showRecents(profile.topDisplayId)
                true
            }
            else -> false
        }
    }

    private fun handleBrightness(intent: Intent): Boolean {
        val rawDisplay = BroadcastIntentContract.getNormalizedStringExtra(
            intent,
            BroadcastIntentContract.EXTRA_DISPLAY
        )
        val displayTarget = when (rawDisplay) {
            null, "both" -> "both"
            "top", "bottom" -> rawDisplay
            else -> return false
        }

        val explicitValue = BroadcastIntentContract.getFlexibleIntExtra(
            intent,
            BroadcastIntentContract.EXTRA_VALUE
        )
        val explicitDelta = BroadcastIntentContract.getFlexibleIntExtra(
            intent,
            BroadcastIntentContract.EXTRA_DELTA
        )
        val direction = BroadcastIntentContract.getNormalizedStringExtra(
            intent,
            BroadcastIntentContract.EXTRA_DIRECTION
        )
        val step = (BroadcastIntentContract.getFlexibleIntExtra(
            intent,
            BroadcastIntentContract.EXTRA_STEP
        ) ?: BroadcastIntentContract.DEFAULT_BRIGHTNESS_STEP).coerceIn(1, 100)

        val relativeDelta: Int? = when {
            explicitValue != null -> null
            explicitDelta != null -> explicitDelta
            direction == "up" -> step
            direction == "down" -> -step
            else -> return false
        }

        val profile = host.profile
        when (displayTarget) {
            "top" -> {
                val target = if (explicitValue != null) {
                    explicitValue.coerceIn(0, 100)
                } else {
                    (host.topBrightness + (relativeDelta ?: 0)).coerceIn(0, 100)
                }
                host.setDisplayBrightnessPercent(profile.topDisplayId, target)
                if (host.broadcastIntentsToastEnabled) {
                    host.showToast(host.getString(R.string.toast_brightness_top, target))
                }
            }
            "bottom" -> {
                val target = if (explicitValue != null) {
                    explicitValue.coerceIn(0, 100)
                } else {
                    (host.bottomBrightness + (relativeDelta ?: 0)).coerceIn(0, 100)
                }
                host.setDisplayBrightnessPercent(profile.bottomDisplayId, target)
                if (host.broadcastIntentsToastEnabled) {
                    host.showToast(host.getString(R.string.toast_brightness_bottom, target))
                }
            }
            "both" -> {
                if (explicitValue != null) {
                    val target = explicitValue.coerceIn(0, 100)
                    host.setDualScreenBrightnessPercent(target)
                    if (host.broadcastIntentsToastEnabled) {
                        host.showToast(host.getString(R.string.toast_brightness_both, target))
                    }
                } else {
                    val delta = relativeDelta ?: 0
                    if (host.isDualBrightnessActive) {
                        val target = (host.dualBrightness + delta).coerceIn(0, 100)
                        host.setDualScreenBrightnessPercent(target)
                        if (host.broadcastIntentsToastEnabled) {
                            host.showToast(host.getString(R.string.toast_brightness_both, target))
                        }
                    } else {
                        val nextTop = (host.topBrightness + delta).coerceIn(0, 100)
                        val nextBottom = (host.bottomBrightness + delta).coerceIn(0, 100)
                        host.setDisplayBrightnessPercent(profile.topDisplayId, nextTop)
                        host.setDisplayBrightnessPercent(profile.bottomDisplayId, nextBottom)
                        if (host.broadcastIntentsToastEnabled) {
                            host.showToast(
                                host.getString(R.string.toast_brightness_both_split, nextTop, nextBottom)
                            )
                        }
                    }
                }
            }
        }
        return true
    }

    private fun handleControllerStyle(intent: Intent): Boolean {
        val rawMode = BroadcastIntentContract.getNormalizedStringExtra(
            intent,
            BroadcastIntentContract.EXTRA_MODE
        )
        val targetMode = when (rawMode) {
            null, "cycle" -> (host.controllerStyle.coerceIn(0, 2) + 1) % 3
            "xbox" -> 0
            "standard", "odin", "retro" -> 1
            "disabled" -> 2
            else -> return false
        }
        host.setControllerStyle(targetMode)
        if (host.broadcastIntentsToastEnabled) {
            val label = when (targetMode) {
                0 -> host.getString(R.string.fan_option_xbox_style)
                1 -> host.standardControllerLabel()
                else -> host.getString(R.string.fan_option_disable)
            }
            host.showToast(host.getString(R.string.toast_controller_style_changed, label))
        }
        return true
    }

    private fun handleTriggerMode(intent: Intent): Boolean {
        val rawMode = BroadcastIntentContract.getNormalizedStringExtra(
            intent,
            BroadcastIntentContract.EXTRA_MODE
        )
        val targetMode = when (rawMode) {
            null, "cycle" -> (host.triggerMode.coerceIn(0, 2) + 1) % 3
            "analog" -> SystemSettingsRepository.TRIGGER_MODE_ANALOG
            "digital" -> SystemSettingsRepository.TRIGGER_MODE_DIGITAL
            "both" -> SystemSettingsRepository.TRIGGER_MODE_BOTH
            else -> return false
        }
        host.setTriggerMode(targetMode)
        if (host.broadcastIntentsToastEnabled) {
            val label = when (targetMode) {
                SystemSettingsRepository.TRIGGER_MODE_ANALOG ->
                    host.getString(R.string.dialog_trigger_mode_analog)
                SystemSettingsRepository.TRIGGER_MODE_DIGITAL ->
                    host.getString(R.string.dialog_trigger_mode_digital)
                else -> host.getString(R.string.dialog_trigger_mode_both)
            }
            host.showToast(host.getString(R.string.toast_trigger_mode_changed, label))
        }
        return true
    }

    private fun handleMouseMode(intent: Intent): Boolean {
        val rawMode = BroadcastIntentContract.getNormalizedStringExtra(
            intent,
            BroadcastIntentContract.EXTRA_MODE
        )
        val targetEnabled = when (rawMode) {
            null, "toggle" -> !host.gamepadMouseMode
            "on", "true", "1" -> true
            "off", "false", "0" -> false
            else -> return false
        }
        host.setGamepadMouseMode(targetEnabled)
        if (host.broadcastIntentsToastEnabled) {
            val msgRes = if (targetEnabled) {
                R.string.toast_mouse_mode_enabled
            } else {
                R.string.toast_mouse_mode_disabled
            }
            host.showToast(host.getString(msgRes))
        }
        return true
    }

    private fun handleMicrophone(intent: Intent): Boolean {
        val rawMode = BroadcastIntentContract.getNormalizedStringExtra(
            intent,
            BroadcastIntentContract.EXTRA_MODE
        )
        val targetEnabled = when (rawMode) {
            null, "toggle" -> !host.microphoneEnabled
            "on", "unmute", "true", "1" -> true
            "off", "mute", "false", "0" -> false
            else -> return false
        }
        host.setMicrophoneEnabled(targetEnabled)
        if (host.broadcastIntentsToastEnabled) {
            val msgRes = if (targetEnabled) {
                R.string.toast_microphone_enabled
            } else {
                R.string.toast_microphone_muted
            }
            host.showToast(host.getString(msgRes))
        }
        return true
    }

    private fun parseScreenTarget(raw: String?): Int? = when (raw) {
        null, "both" -> SystemSettingsRepository.SCREENSHOT_TARGET_BOTH
        "top" -> SystemSettingsRepository.SCREENSHOT_TARGET_TOP
        "bottom" -> SystemSettingsRepository.SCREENSHOT_TARGET_BOTTOM
        else -> null
    }

    private fun parseOverlayTab(intent: Intent): Int? {
        val intTab = BroadcastIntentContract.getFlexibleIntExtra(intent, BroadcastIntentContract.EXTRA_TAB)
        if (intTab != null) {
            return intTab.coerceIn(0, 1)
        }
        return when (BroadcastIntentContract.getNormalizedStringExtra(intent, BroadcastIntentContract.EXTRA_TAB)) {
            "mode" -> 0
            "settings" -> 1
            else -> null
        }
    }

    companion object {
        fun createServiceHost(
            context: Context,
            repository: SystemSettingsRepository,
            overlayManager: ScreenOverlayManager,
            isDeviceInteractiveProvider: () -> Boolean,
            isKeyguardLockedProvider: () -> Boolean
        ): Host = object : Host {
            override val broadcastIntentsEnabled: Boolean
                get() = repository.broadcastIntentsEnabled.value

            override val broadcastIntentsToastEnabled: Boolean
                get() = repository.broadcastIntentsToastEnabled.value

            override val isDeviceInteractive: Boolean
                get() = isDeviceInteractiveProvider()

            override val isKeyguardLocked: Boolean
                get() = isKeyguardLockedProvider()

            override val isScreenRecording: Boolean
                get() = repository.screenRecordingState.value.isRecording

            override val dualScreenDisplayMode: Int
                get() = repository.dualScreenDisplayMode.value

            override val isTopScreenBlanked: Boolean
                get() = overlayManager.isTopScreenBlanked

            override val isBottomScreenBlanked: Boolean
                get() = overlayManager.isBottomScreenBlanked

            override val isAssistantShowing: Boolean
                get() = overlayManager.isAssistantShowing

            override val topBrightness: Int
                get() = repository.topBrightness.value

            override val bottomBrightness: Int
                get() = repository.bottomBrightness.value

            override val dualBrightness: Int
                get() = repository.dualBrightness.value

            override val isDualBrightnessActive: Boolean
                get() = repository.isDualBrightnessActive.value

            override val controllerStyle: Int
                get() = repository.controllerStyle.value

            override val triggerMode: Int
                get() = repository.triggerMode.value

            override val gamepadMouseMode: Boolean
                get() = repository.gamepadMouseMode.value

            override val microphoneEnabled: Boolean
                get() = repository.microphoneEnabled.value

            override val profile: DeviceProfile
                get() = DeviceProfile.current(context)

            override fun captureScreenshot(targetMode: Int, combineBothOverride: Boolean?) {
                overlayManager.performScreenshotWithToast(
                    targetMode = targetMode,
                    combineBothOverride = combineBothOverride
                )
            }

            override fun startScreenRecording(targetMode: Int) {
                overlayManager.performStartScreenRecording(
                    targetMode = targetMode,
                    showStartToast = true
                )
            }

            override fun stopScreenRecording() {
                overlayManager.performStopScreenRecordingWithToast(reason = "broadcast")
            }

            override fun hideAssistantOverlay(immediate: Boolean) {
                overlayManager.hideAssistantOverlay(immediate = immediate)
            }

            override fun showAssistantOverlay(initialTab: Int?) {
                overlayManager.showAssistantOverlay(initialTab = initialTab)
            }

            override fun showRecents(displayId: Int) {
                overlayManager.showRecentAppsOnDisplay(displayId)
            }

            override fun wakeBottomScreen() {
                overlayManager.wakeBottomScreen()
            }

            override fun setDualScreenDisplayMode(mode: Int) {
                repository.setDualScreenDisplayMode(mode)
            }

            override fun swapScreens(showToast: Boolean) {
                overlayManager.performSwapScreensWithToast(showToast = showToast)
            }

            override fun setDisplayBrightnessPercent(displayId: Int, percent: Int) {
                repository.setDisplayBrightnessPercent(displayId, percent, temporary = false)
            }

            override fun setDualScreenBrightnessPercent(percent: Int) {
                repository.setDualScreenBrightnessPercent(percent, temporary = false)
            }

            override fun setControllerStyle(mode: Int) {
                repository.setControllerStyle(mode)
            }

            override fun setTriggerMode(mode: Int) {
                repository.setTriggerMode(mode)
            }

            override fun setGamepadMouseMode(enabled: Boolean) {
                repository.setGamepadMouseMode(enabled)
            }

            override fun setMicrophoneEnabled(enabled: Boolean) {
                repository.setMicrophoneEnabled(enabled)
            }

            override fun showToast(message: String) {
                overlayManager.showBottomToast(message)
            }

            override fun getString(resId: Int, vararg formatArgs: Any): String =
                if (formatArgs.isEmpty()) {
                    context.getString(resId)
                } else {
                    context.getString(resId, *formatArgs)
                }

            override fun standardControllerLabel(): String =
                profile.standardControllerLabel(context)
        }
    }
}
