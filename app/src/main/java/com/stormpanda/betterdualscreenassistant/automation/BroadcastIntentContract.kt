package com.stormpanda.betterdualscreenassistant.automation

import android.content.Intent
import android.content.IntentFilter
import java.util.Locale

/**
 * Public contract for opt-in external Broadcast Intents accepted by Better Dual Screen Assistant
 * (e.g., from Key Mapper, Tasker, MacroDroid, or `adb shell am broadcast`).
 */
object BroadcastIntentContract {

    const val ACTION_PREFIX = "com.stormpanda.betterdualscreenassistant.action."

    // 1. Capture & Recording
    const val ACTION_SCREENSHOT = "${ACTION_PREFIX}SCREENSHOT"
    const val ACTION_SCREEN_RECORD = "${ACTION_PREFIX}SCREEN_RECORD"

    // 2. Dual-Screen Display & Focus
    const val ACTION_DISPLAY_MODE = "${ACTION_PREFIX}DISPLAY_MODE"
    const val ACTION_SWAP_SCREENS = "${ACTION_PREFIX}SWAP_SCREENS"
    const val ACTION_OVERLAY = "${ACTION_PREFIX}OVERLAY"
    const val ACTION_RECENTS = "${ACTION_PREFIX}RECENTS"
    const val ACTION_BRIGHTNESS = "${ACTION_PREFIX}BRIGHTNESS"

    // 3. Handheld Hardware & Gaming Controls
    const val ACTION_CONTROLLER_STYLE = "${ACTION_PREFIX}CONTROLLER_STYLE"
    const val ACTION_TRIGGER_MODE = "${ACTION_PREFIX}TRIGGER_MODE"
    const val ACTION_MOUSE_MODE = "${ACTION_PREFIX}MOUSE_MODE"
    const val ACTION_MICROPHONE = "${ACTION_PREFIX}MICROPHONE"

    // Extra keys
    const val EXTRA_TARGET = "target"
    const val EXTRA_COMBINE = "combine"
    const val EXTRA_ACTION = "action"
    const val EXTRA_MODE = "mode"
    const val EXTRA_TAB = "tab"
    const val EXTRA_DISPLAY = "display"
    const val EXTRA_VALUE = "value"
    const val EXTRA_DELTA = "delta"
    const val EXTRA_DIRECTION = "direction"
    const val EXTRA_STEP = "step"

    const val DEFAULT_BRIGHTNESS_STEP = 10

    val ALL_ACTIONS: List<String> = listOf(
        ACTION_SCREENSHOT,
        ACTION_SCREEN_RECORD,
        ACTION_DISPLAY_MODE,
        ACTION_SWAP_SCREENS,
        ACTION_OVERLAY,
        ACTION_RECENTS,
        ACTION_BRIGHTNESS,
        ACTION_CONTROLLER_STYLE,
        ACTION_TRIGGER_MODE,
        ACTION_MOUSE_MODE,
        ACTION_MICROPHONE
    )

    fun buildIntentFilter(): IntentFilter = IntentFilter().apply {
        for (action in ALL_ACTIONS) {
            addAction(action)
        }
    }

    /**
     * Returns a trimmed, lowercase (`Locale.ROOT`) string extra, or `null` if absent or blank.
     */
    fun getNormalizedStringExtra(intent: Intent, key: String): String? {
        val extras = intent.extras ?: return null
        if (!extras.containsKey(key)) return null
        @Suppress("DEPRECATION")
        val raw = extras.get(key) ?: return null
        val text = raw.toString().trim()
        if (text.isEmpty()) return null
        return text.lowercase(Locale.ROOT)
    }

    /**
     * Parses a boolean extra that may have been passed either as a native `Boolean` or as a
     * string (`"true"`, `"false"`, `"1"`, `"0"`, `"yes"`, `"no"`), matching Key Mapper ergonomics.
     * Returns `null` if absent or unrecognized.
     */
    fun getFlexibleBooleanExtra(intent: Intent, key: String): Boolean? {
        val extras = intent.extras ?: return null
        if (!extras.containsKey(key)) return null
        @Suppress("DEPRECATION")
        val raw = extras.get(key) ?: return null
        return when (raw) {
            is Boolean -> raw
            is Number -> when (raw.toInt()) {
                1 -> true
                0 -> false
                else -> null
            }
            is CharSequence -> when (raw.toString().trim().lowercase(Locale.ROOT)) {
                "true", "1", "yes" -> true
                "false", "0", "no" -> false
                else -> null
            }
            else -> null
        }
    }

    /**
     * Parses an integer extra that may have been passed as `Int`, `Long`, `Short`, `Byte`, or
     * a decimal `String` (e.g., `"+10"`, `"-10"`, `"75"`). Returns `null` if absent or invalid.
     */
    fun getFlexibleIntExtra(intent: Intent, key: String): Int? {
        val extras = intent.extras ?: return null
        if (!extras.containsKey(key)) return null
        @Suppress("DEPRECATION")
        val raw = extras.get(key) ?: return null
        return when (raw) {
            is Int -> raw
            is Long -> raw.toInt()
            is Short -> raw.toInt()
            is Byte -> raw.toInt()
            is CharSequence -> raw.toString().trim().toIntOrNull()
            else -> null
        }
    }
}
