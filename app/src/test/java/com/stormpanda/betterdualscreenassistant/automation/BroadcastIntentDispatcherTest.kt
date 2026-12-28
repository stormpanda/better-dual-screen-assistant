package com.stormpanda.betterdualscreenassistant.automation

import android.content.Context
import android.content.Intent
import com.stormpanda.betterdualscreenassistant.R
import androidx.test.core.app.ApplicationProvider
import com.stormpanda.betterdualscreenassistant.system.DeviceProfile
import com.stormpanda.betterdualscreenassistant.system.SystemSettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BroadcastIntentDispatcherTest {

    private lateinit var context: Context
    private lateinit var host: FakeHost
    private lateinit var dispatcher: BroadcastIntentDispatcher

    private class FakeHost(private val context: Context) : BroadcastIntentDispatcher.Host {
        override var broadcastIntentsEnabled: Boolean = true
        override var broadcastIntentsToastEnabled: Boolean = true
        override var isDeviceInteractive: Boolean = true
        override var isKeyguardLocked: Boolean = false

        override var isScreenRecording: Boolean = false
        var currentDisplayMode: Int = 0
        override val dualScreenDisplayMode: Int get() = currentDisplayMode
        override var isTopScreenBlanked: Boolean = false
        override var isBottomScreenBlanked: Boolean = false
        override var isAssistantShowing: Boolean = false
        override var topBrightness: Int = 50
        override var bottomBrightness: Int = 40
        override var dualBrightness: Int = 60
        override var isDualBrightnessActive: Boolean = false
        var currentControllerStyle: Int = 0
        override val controllerStyle: Int get() = currentControllerStyle
        var currentTriggerMode: Int = SystemSettingsRepository.TRIGGER_MODE_ANALOG
        override val triggerMode: Int get() = currentTriggerMode
        var currentGamepadMouseMode: Boolean = false
        override val gamepadMouseMode: Boolean get() = currentGamepadMouseMode
        var currentMicrophoneEnabled: Boolean = true
        override val microphoneEnabled: Boolean get() = currentMicrophoneEnabled
        override var profile: DeviceProfile = DeviceProfile.AYN_THOR

        val screenshotCalls = mutableListOf<Pair<Int, Boolean?>>()
        val startRecordCalls = mutableListOf<Int>()
        var stopRecordCount = 0
        val hideOverlayCalls = mutableListOf<Boolean>()
        val showOverlayCalls = mutableListOf<Int?>()
        val recentsCalls = mutableListOf<Int>()
        var wakeBottomCount = 0
        val displayModeCalls = mutableListOf<Int>()
        val swapScreenCalls = mutableListOf<Boolean>()
        val displayBrightnessCalls = mutableListOf<Pair<Int, Int>>()
        val dualBrightnessCalls = mutableListOf<Int>()
        val controllerStyleCalls = mutableListOf<Int>()
        val triggerModeCalls = mutableListOf<Int>()
        val mouseModeCalls = mutableListOf<Boolean>()
        val microphoneCalls = mutableListOf<Boolean>()
        val toasts = mutableListOf<String>()

        override fun captureScreenshot(targetMode: Int, combineBothOverride: Boolean?) {
            screenshotCalls.add(targetMode to combineBothOverride)
        }

        override fun startScreenRecording(targetMode: Int) {
            startRecordCalls.add(targetMode)
            isScreenRecording = true
        }

        override fun stopScreenRecording() {
            stopRecordCount++
            isScreenRecording = false
        }

        override fun hideAssistantOverlay(immediate: Boolean) {
            hideOverlayCalls.add(immediate)
            isAssistantShowing = false
        }

        override fun showAssistantOverlay(initialTab: Int?) {
            showOverlayCalls.add(initialTab)
            isAssistantShowing = true
        }

        override fun showRecents(displayId: Int) {
            recentsCalls.add(displayId)
        }

        override fun wakeBottomScreen() {
            wakeBottomCount++
            isBottomScreenBlanked = false
            currentDisplayMode = 0
        }

        override fun setDualScreenDisplayMode(mode: Int) {
            displayModeCalls.add(mode)
            currentDisplayMode = mode
            isBottomScreenBlanked = mode == 1
            isTopScreenBlanked = mode == 2
        }

        override fun swapScreens(showToast: Boolean) {
            swapScreenCalls.add(showToast)
        }

        override fun setDisplayBrightnessPercent(displayId: Int, percent: Int) {
            displayBrightnessCalls.add(displayId to percent)
            if (displayId == profile.topDisplayId) topBrightness = percent
            if (displayId == profile.bottomDisplayId) bottomBrightness = percent
            isDualBrightnessActive = false
        }

        override fun setDualScreenBrightnessPercent(percent: Int) {
            dualBrightnessCalls.add(percent)
            dualBrightness = percent
            topBrightness = percent
            bottomBrightness = percent
            isDualBrightnessActive = true
        }

        override fun setControllerStyle(mode: Int) {
            controllerStyleCalls.add(mode)
            currentControllerStyle = mode
        }

        override fun setTriggerMode(mode: Int) {
            triggerModeCalls.add(mode)
            currentTriggerMode = mode
        }

        override fun setGamepadMouseMode(enabled: Boolean) {
            mouseModeCalls.add(enabled)
            currentGamepadMouseMode = enabled
        }

        override fun setMicrophoneEnabled(enabled: Boolean) {
            microphoneCalls.add(enabled)
            currentMicrophoneEnabled = enabled
        }

        override fun showToast(message: String) {
            toasts.add(message)
        }

        override fun getString(resId: Int, vararg formatArgs: Any): String =
            if (formatArgs.isEmpty()) context.getString(resId)
            else context.getString(resId, *formatArgs)

        override fun standardControllerLabel(): String =
            profile.standardControllerLabel(context)
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        host = FakeHost(context)
        dispatcher = BroadcastIntentDispatcher(host)
    }

    @Test
    fun `disabled master toggle rejects all actions`() {
        host.broadcastIntentsEnabled = false
        for (action in BroadcastIntentContract.ALL_ACTIONS) {
            val intent = Intent(action).apply {
                putExtra(BroadcastIntentContract.EXTRA_MODE, "dual")
                putExtra(BroadcastIntentContract.EXTRA_VALUE, 50)
            }
            assertFalse("Expected $action to be rejected when disabled", dispatcher.dispatch(intent))
        }
        assertTrue(host.screenshotCalls.isEmpty())
        assertTrue(host.toasts.isEmpty())
    }

    @Test
    fun `asleep or locked device rejects all actions`() {
        host.isDeviceInteractive = false
        for (action in BroadcastIntentContract.ALL_ACTIONS) {
            val intent = Intent(action).apply {
                putExtra(BroadcastIntentContract.EXTRA_MODE, "dual")
                putExtra(BroadcastIntentContract.EXTRA_VALUE, 50)
            }
            assertFalse("Expected $action rejected when asleep", dispatcher.dispatch(intent))
        }

        host.isDeviceInteractive = true
        host.isKeyguardLocked = true
        for (action in BroadcastIntentContract.ALL_ACTIONS) {
            val intent = Intent(action).apply {
                putExtra(BroadcastIntentContract.EXTRA_MODE, "dual")
                putExtra(BroadcastIntentContract.EXTRA_VALUE, 50)
            }
            assertFalse("Expected $action rejected when locked", dispatcher.dispatch(intent))
        }
    }

    @Test
    fun `no artificial cooldown blocks rapid sequential calls`() {
        repeat(5) {
            assertTrue(dispatcher.dispatch(Intent(BroadcastIntentContract.ACTION_SCREENSHOT)))
            assertTrue(dispatcher.dispatch(Intent(BroadcastIntentContract.ACTION_SWAP_SCREENS)))
        }
        assertEquals(5, host.screenshotCalls.size)
        assertEquals(5, host.swapScreenCalls.size)
    }

    @Test
    fun `screenshot parses default, explicit targets, flexible combine, and rejects unknown target`() {
        assertTrue(dispatcher.dispatch(Intent(BroadcastIntentContract.ACTION_SCREENSHOT)))
        assertEquals(SystemSettingsRepository.SCREENSHOT_TARGET_BOTH to null, host.screenshotCalls.last())

        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_SCREENSHOT).apply {
                    putExtra(BroadcastIntentContract.EXTRA_TARGET, " TOP ")
                }
            )
        )
        assertEquals(SystemSettingsRepository.SCREENSHOT_TARGET_TOP to null, host.screenshotCalls.last())

        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_SCREENSHOT).apply {
                    putExtra(BroadcastIntentContract.EXTRA_TARGET, "both")
                    putExtra(BroadcastIntentContract.EXTRA_COMBINE, "true")
                }
            )
        )
        assertEquals(SystemSettingsRepository.SCREENSHOT_TARGET_BOTH to true, host.screenshotCalls.last())

        assertFalse(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_SCREENSHOT).apply {
                    putExtra(BroadcastIntentContract.EXTRA_TARGET, "invalid")
                }
            )
        )
    }

    @Test
    fun `screen record toggles, starts, stops, and always notifies when already running`() {
        host.broadcastIntentsToastEnabled = false

        // Default toggle starts recording both
        assertTrue(dispatcher.dispatch(Intent(BroadcastIntentContract.ACTION_SCREEN_RECORD)))
        assertEquals(listOf(SystemSettingsRepository.SCREENSHOT_TARGET_BOTH), host.startRecordCalls)

        // Explicit start while already recording shows toast even with toastEnabled=false
        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_SCREEN_RECORD).apply {
                    putExtra(BroadcastIntentContract.EXTRA_ACTION, "start")
                    putExtra(BroadcastIntentContract.EXTRA_TARGET, "top")
                }
            )
        )
        assertEquals(1, host.startRecordCalls.size)
        assertEquals(1, host.toasts.size)

        // Toggle stops recording
        assertTrue(dispatcher.dispatch(Intent(BroadcastIntentContract.ACTION_SCREEN_RECORD)))
        assertEquals(1, host.stopRecordCount)
        assertFalse(host.isScreenRecording)

        // Explicit start bottom
        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_SCREEN_RECORD).apply {
                    putExtra(BroadcastIntentContract.EXTRA_ACTION, "start")
                    putExtra(BroadcastIntentContract.EXTRA_TARGET, "bottom")
                }
            )
        )
        assertEquals(SystemSettingsRepository.SCREENSHOT_TARGET_BOTTOM, host.startRecordCalls.last())

        // Invalid action ignored
        assertFalse(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_SCREEN_RECORD).apply {
                    putExtra(BroadcastIntentContract.EXTRA_ACTION, "pause")
                }
            )
        )
    }

    @Test
    fun `display mode handles explicit modes, toggle_bottom, toggle_top, and overlay dismissal`() {
        assertFalse(dispatcher.dispatch(Intent(BroadcastIntentContract.ACTION_DISPLAY_MODE)))

        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_DISPLAY_MODE).apply {
                    putExtra(BroadcastIntentContract.EXTRA_MODE, "top_only")
                }
            )
        )
        assertEquals(1, host.dualScreenDisplayMode)
        assertEquals(listOf(true), host.hideOverlayCalls)

        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_DISPLAY_MODE).apply {
                    putExtra(BroadcastIntentContract.EXTRA_MODE, "toggle_bottom")
                }
            )
        )
        assertEquals(0, host.dualScreenDisplayMode)

        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_DISPLAY_MODE).apply {
                    putExtra(BroadcastIntentContract.EXTRA_MODE, "toggle_top")
                }
            )
        )
        assertEquals(2, host.dualScreenDisplayMode)

        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_DISPLAY_MODE).apply {
                    putExtra(BroadcastIntentContract.EXTRA_MODE, "toggle_top")
                }
            )
        )
        assertEquals(0, host.dualScreenDisplayMode)
    }

    @Test
    fun `overlay action toggles, shows with tab, wakes blanked bottom, and never toasts`() {
        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_OVERLAY).apply {
                    putExtra(BroadcastIntentContract.EXTRA_ACTION, "show")
                    putExtra(BroadcastIntentContract.EXTRA_TAB, "settings")
                }
            )
        )
        assertEquals(listOf<Int?>(1), host.showOverlayCalls)
        assertTrue(host.toasts.isEmpty())

        // Toggle hides when showing
        assertTrue(dispatcher.dispatch(Intent(BroadcastIntentContract.ACTION_OVERLAY)))
        assertEquals(listOf(false), host.hideOverlayCalls)

        // Toggle wakes blanked bottom screen
        host.isBottomScreenBlanked = true
        host.currentDisplayMode = 1
        assertTrue(dispatcher.dispatch(Intent(BroadcastIntentContract.ACTION_OVERLAY)))
        assertEquals(1, host.wakeBottomCount)
        assertTrue(host.toasts.isEmpty())
    }

    @Test
    fun `recents defaults to bottom display, supports top display, wakes blanked displays, dismisses overlay, never toasts, and rejects invalid display`() {
        // Default (no extras) on AYN Thor targets bottom display (4) with no toast
        host.profile = DeviceProfile.AYN_THOR
        assertTrue(dispatcher.dispatch(Intent(BroadcastIntentContract.ACTION_RECENTS)))
        assertEquals(listOf(DeviceProfile.AYN_THOR.bottomDisplayId), host.recentsCalls)
        assertTrue(host.toasts.isEmpty())

        // Explicit bottom on Retroid Pocket Duo targets bottom display (2)
        host.profile = DeviceProfile.RETROID_POCKET_DUO
        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_RECENTS).apply {
                    putExtra(BroadcastIntentContract.EXTRA_DISPLAY, "bottom")
                }
            )
        )
        assertEquals(DeviceProfile.RETROID_POCKET_DUO.bottomDisplayId, host.recentsCalls.last())

        // Explicit top (trimmed, case-insensitive) targets top display (0)
        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_RECENTS).apply {
                    putExtra(BroadcastIntentContract.EXTRA_DISPLAY, " TOP ")
                }
            )
        )
        assertEquals(DeviceProfile.RETROID_POCKET_DUO.topDisplayId, host.recentsCalls.last())

        // Blanked bottom screen is woken before showing bottom recents
        host.isBottomScreenBlanked = true
        host.currentDisplayMode = 1
        assertTrue(dispatcher.dispatch(Intent(BroadcastIntentContract.ACTION_RECENTS)))
        assertEquals(1, host.wakeBottomCount)
        assertEquals(DeviceProfile.RETROID_POCKET_DUO.bottomDisplayId, host.recentsCalls.last())

        // Blanked top screen resets display mode to dual before showing top recents
        host.isTopScreenBlanked = true
        host.currentDisplayMode = 2
        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_RECENTS).apply {
                    putExtra(BroadcastIntentContract.EXTRA_DISPLAY, "top")
                }
            )
        )
        assertEquals(0, host.dualScreenDisplayMode)
        assertEquals(listOf(0), host.displayModeCalls)
        assertEquals(DeviceProfile.RETROID_POCKET_DUO.topDisplayId, host.recentsCalls.last())

        // Open assistant overlay is dismissed when opening bottom recents
        host.isAssistantShowing = true
        assertTrue(dispatcher.dispatch(Intent(BroadcastIntentContract.ACTION_RECENTS)))
        assertEquals(listOf(false), host.hideOverlayCalls)
        assertFalse(host.isAssistantShowing)
        assertEquals(DeviceProfile.RETROID_POCKET_DUO.bottomDisplayId, host.recentsCalls.last())

        // Invalid display values are rejected without invoking showRecents
        val countBeforeInvalid = host.recentsCalls.size
        assertFalse(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_RECENTS).apply {
                    putExtra(BroadcastIntentContract.EXTRA_DISPLAY, "both")
                }
            )
        )
        assertFalse(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_RECENTS).apply {
                    putExtra(BroadcastIntentContract.EXTRA_DISPLAY, "invalid")
                }
            )
        )
        assertEquals(countBeforeInvalid, host.recentsCalls.size)
        assertTrue(host.toasts.isEmpty())
    }

    @Test
    fun `brightness handles exact value, signed string delta, direction with default and custom step`() {
        // Exact top brightness as string
        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_BRIGHTNESS).apply {
                    putExtra(BroadcastIntentContract.EXTRA_DISPLAY, "top")
                    putExtra(BroadcastIntentContract.EXTRA_VALUE, "75")
                }
            )
        )
        assertEquals(75, host.topBrightness)

        // Direction down on bottom with default step 10 (40 -> 30)
        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_BRIGHTNESS).apply {
                    putExtra(BroadcastIntentContract.EXTRA_DISPLAY, "bottom")
                    putExtra(BroadcastIntentContract.EXTRA_DIRECTION, "down")
                }
            )
        )
        assertEquals(30, host.bottomBrightness)

        // Delta on both when independent preserves offset (75+15=90, 30+15=45)
        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_BRIGHTNESS).apply {
                    putExtra(BroadcastIntentContract.EXTRA_DISPLAY, "both")
                    putExtra(BroadcastIntentContract.EXTRA_DELTA, "+15")
                }
            )
        )
        assertEquals(90, host.topBrightness)
        assertEquals(45, host.bottomBrightness)

        // Exact both activates dual brightness
        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_BRIGHTNESS).apply {
                    putExtra(BroadcastIntentContract.EXTRA_VALUE, 60)
                }
            )
        )
        assertTrue(host.isDualBrightnessActive)
        assertEquals(60, host.dualBrightness)

        // Direction up with custom step 25 on synced dual brightness (60 -> 85)
        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_BRIGHTNESS).apply {
                    putExtra(BroadcastIntentContract.EXTRA_DIRECTION, "up")
                    putExtra(BroadcastIntentContract.EXTRA_STEP, "25")
                }
            )
        )
        assertEquals(85, host.dualBrightness)

        // Missing adjustment ignored
        assertFalse(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_BRIGHTNESS).apply {
                    putExtra(BroadcastIntentContract.EXTRA_DISPLAY, "top")
                }
            )
        )
    }

    @Test
    fun `controller style, trigger mode, and mouse mode handle explicit and cycle modes with device labels`() {
        host.profile = DeviceProfile.AYN_THOR
        host.currentControllerStyle = 0
        assertTrue(dispatcher.dispatch(Intent(BroadcastIntentContract.ACTION_CONTROLLER_STYLE)))
        assertEquals(1, host.controllerStyle)
        assertTrue(host.toasts.last().contains("Odin"))

        host.profile = DeviceProfile.RETROID_POCKET_DUO
        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_CONTROLLER_STYLE).apply {
                    putExtra(BroadcastIntentContract.EXTRA_MODE, "retro")
                }
            )
        )
        assertEquals(1, host.controllerStyle)
        assertTrue(host.toasts.last().contains("Retro"))

        // Trigger mode cycle: 0 -> 1 -> 2 -> 0
        assertTrue(dispatcher.dispatch(Intent(BroadcastIntentContract.ACTION_TRIGGER_MODE)))
        assertEquals(SystemSettingsRepository.TRIGGER_MODE_DIGITAL, host.triggerMode)
        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_TRIGGER_MODE).apply {
                    putExtra(BroadcastIntentContract.EXTRA_MODE, "analog")
                }
            )
        )
        assertEquals(SystemSettingsRepository.TRIGGER_MODE_ANALOG, host.triggerMode)

        // Mouse mode toggle, explicit off, explicit on
        assertTrue(dispatcher.dispatch(Intent(BroadcastIntentContract.ACTION_MOUSE_MODE)))
        assertTrue(host.gamepadMouseMode)
        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_MOUSE_MODE).apply {
                    putExtra(BroadcastIntentContract.EXTRA_MODE, "off")
                }
            )
        )
        assertFalse(host.gamepadMouseMode)
    }

    @Test
    fun `toastEnabled false suppresses display and hardware toasts`() {
        host.broadcastIntentsToastEnabled = false
        assertTrue(dispatcher.dispatch(Intent(BroadcastIntentContract.ACTION_SWAP_SCREENS)))
        assertEquals(listOf(false), host.swapScreenCalls)
        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_DISPLAY_MODE).apply {
                    putExtra(BroadcastIntentContract.EXTRA_MODE, "dual")
                }
            )
        )
        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_BRIGHTNESS).apply {
                    putExtra(BroadcastIntentContract.EXTRA_VALUE, 50)
                }
            )
        )
        assertTrue(dispatcher.dispatch(Intent(BroadcastIntentContract.ACTION_CONTROLLER_STYLE)))
        assertTrue(dispatcher.dispatch(Intent(BroadcastIntentContract.ACTION_TRIGGER_MODE)))
        assertTrue(dispatcher.dispatch(Intent(BroadcastIntentContract.ACTION_MOUSE_MODE)))
        assertTrue(dispatcher.dispatch(Intent(BroadcastIntentContract.ACTION_MICROPHONE)))
        assertTrue(host.toasts.isEmpty())
    }

    @Test
    fun `ACTION_MICROPHONE supports toggle, on, off, mute, unmute and ignores invalid modes`() {
        host.currentMicrophoneEnabled = true

        // Default (no mode) toggles ON -> OFF (muted)
        assertTrue(dispatcher.dispatch(Intent(BroadcastIntentContract.ACTION_MICROPHONE)))
        assertEquals(listOf(false), host.microphoneCalls)
        assertEquals(listOf(context.getString(R.string.toast_microphone_muted)), host.toasts)

        // Explicit unmute -> ON
        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_MICROPHONE).apply {
                    putExtra(BroadcastIntentContract.EXTRA_MODE, "unmute")
                }
            )
        )
        assertEquals(listOf(false, true), host.microphoneCalls)
        assertEquals(context.getString(R.string.toast_microphone_enabled), host.toasts.last())

        // Explicit mute -> OFF
        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_MICROPHONE).apply {
                    putExtra(BroadcastIntentContract.EXTRA_MODE, "mute")
                }
            )
        )
        assertEquals(listOf(false, true, false), host.microphoneCalls)

        // Explicit on -> ON
        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_MICROPHONE).apply {
                    putExtra(BroadcastIntentContract.EXTRA_MODE, "on")
                }
            )
        )
        assertEquals(listOf(false, true, false, true), host.microphoneCalls)

        // Explicit off -> OFF
        assertTrue(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_MICROPHONE).apply {
                    putExtra(BroadcastIntentContract.EXTRA_MODE, "off")
                }
            )
        )
        assertEquals(listOf(false, true, false, true, false), host.microphoneCalls)

        // Invalid mode is rejected without modifying state
        assertFalse(
            dispatcher.dispatch(
                Intent(BroadcastIntentContract.ACTION_MICROPHONE).apply {
                    putExtra(BroadcastIntentContract.EXTRA_MODE, "invalid")
                }
            )
        )
        assertEquals(5, host.microphoneCalls.size)

        // Locked screen rejects ACTION_MICROPHONE
        host.isKeyguardLocked = true
        assertFalse(dispatcher.dispatch(Intent(BroadcastIntentContract.ACTION_MICROPHONE)))
        assertEquals(5, host.microphoneCalls.size)
    }

    @Test
    fun `flexible parsers handle nulls, blanks, and invalid inputs cleanly`() {
        val empty = Intent(BroadcastIntentContract.ACTION_SCREENSHOT)
        assertNull(BroadcastIntentContract.getNormalizedStringExtra(empty, "missing"))
        assertNull(BroadcastIntentContract.getFlexibleBooleanExtra(empty, "missing"))
        assertNull(BroadcastIntentContract.getFlexibleIntExtra(empty, "missing"))

        val invalid = Intent(BroadcastIntentContract.ACTION_SCREENSHOT).apply {
            putExtra("b", "maybe")
            putExtra("i", "abc")
            putExtra("s", "   ")
        }
        assertNull(BroadcastIntentContract.getFlexibleBooleanExtra(invalid, "b"))
        assertNull(BroadcastIntentContract.getFlexibleIntExtra(invalid, "i"))
        assertNull(BroadcastIntentContract.getNormalizedStringExtra(invalid, "s"))
    }
}
