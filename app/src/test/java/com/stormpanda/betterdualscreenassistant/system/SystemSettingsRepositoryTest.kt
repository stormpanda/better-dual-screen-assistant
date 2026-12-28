package com.stormpanda.betterdualscreenassistant.system

import android.content.Context
import android.os.IBinder
import android.os.Parcel
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.stormpanda.betterdualscreenassistant.privileged.PServerClient
import com.stormpanda.betterdualscreenassistant.privileged.PrivilegedBridge
import com.stormpanda.betterdualscreenassistant.privileged.PrivilegedHelperMain
import com.stormpanda.betterdualscreenassistant.ui.theme.AppThemeOption
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SystemSettingsRepositoryTest {

    private lateinit var context: Context
    private val systemProps = mutableMapOf<String, String>()
    private var simulatedRecActive = false
    private var simulatedRecTarget = 0
    private var simulatedRecStartMs = 0L
    private var simulatedRecOutputPath = ""
    private var simulatedRecCompletedPath = ""
    private var simulatedRecStopReason = ""
    private var lastCapturedRecFps = 0
    private var lastCapturedRecInternal = false
    private var lastCapturedRecMic = false
    private var simulatedCastActive = false
    private var simulatedCastConnecting = false
    private var simulatedCastDeviceName = ""
    private var disconnectCastCalls = 0
    private var reassertOsThemeCalls = 0
    private var reassertOsThemeStatus = PrivilegedHelperMain.OS_THEME_REASSERT_REASSERTED
    private var simulatedMicMuted = false
    private val micPrivacyWrites = java.util.Collections.synchronizedList(mutableListOf<Boolean>())
    private val appliedOsThemes = java.util.Collections.synchronizedList(
        mutableListOf<Triple<List<String>, List<Int>, String>>()
    )

    @Before
    fun setUp() {
        PrivilegedBridge.resetForTesting()
        SystemSettingsRepository.invalidateOsThemeSignature()
        DeviceProfile.testOverride = null
        DeviceProfile.resetCacheForTesting()
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(SystemSettingsRepository.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        context.createDeviceProtectedStorageContext()
            ?.getSharedPreferences(SystemSettingsRepository.PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()
            ?.clear()
            ?.commit()
        systemProps.clear()
        simulatedRecActive = false
        simulatedRecTarget = 0
        simulatedRecStartMs = 0L
        simulatedRecOutputPath = ""
        simulatedRecCompletedPath = ""
        simulatedRecStopReason = ""
        lastCapturedRecFps = 0
        lastCapturedRecInternal = false
        lastCapturedRecMic = false
        simulatedCastActive = false
        simulatedCastConnecting = false
        simulatedCastDeviceName = ""
        disconnectCastCalls = 0
        reassertOsThemeCalls = 0
        reassertOsThemeStatus = PrivilegedHelperMain.OS_THEME_REASSERT_REASSERTED
        simulatedMicMuted = false
        micPrivacyWrites.clear()
        appliedOsThemes.clear()

        val helper = mockk<IBinder>(relaxed = true)
        every { helper.isBinderAlive } returns true
        every { helper.transact(any(), any(), any(), any()) } answers {
            val code = firstArg<Int>()
            val data = secondArg<Parcel>()
            val reply = thirdArg<Parcel?>()
            data.setDataPosition(0)
            if (reply != null) {
                when (code) {
                    PrivilegedHelperMain.TRANSACTION_PING -> {
                        reply.writeNoException()
                        reply.writeInt(PrivilegedHelperMain.HELPER_PROTOCOL_VERSION)
                    }
                    PrivilegedHelperMain.TRANSACTION_SET_SYSTEM_PROP -> {
                        data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                        val k = data.readString() ?: ""
                        val v = data.readString() ?: ""
                        systemProps[k] = v
                        reply.writeNoException()
                    }
                    PrivilegedHelperMain.TRANSACTION_GET_SYSTEM_PROP -> {
                        data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                        val k = data.readString() ?: ""
                        val def = data.readString() ?: ""
                        reply.writeNoException()
                        reply.writeString(systemProps[k] ?: def)
                    }
                    PrivilegedHelperMain.TRANSACTION_GET_BRIGHTNESS -> {
                        reply.writeNoException()
                        reply.writeFloatArray(floatArrayOf(0.5f, 0.0f, 1.0f, 0.5f))
                    }
                    PrivilegedHelperMain.TRANSACTION_START_SCREEN_RECORD -> {
                        data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                        simulatedRecTarget = data.readInt()
                        lastCapturedRecInternal = data.readInt() != 0
                        lastCapturedRecMic = data.readInt() != 0
                        lastCapturedRecFps = data.readInt()
                        simulatedRecOutputPath = data.readString() ?: ""
                        simulatedRecActive = true
                        simulatedRecStartMs = 5_000L
                        reply.writeNoException()
                        reply.writeInt(1)
                        reply.writeInt(1)
                        reply.writeInt(simulatedRecTarget)
                        reply.writeLong(simulatedRecStartMs)
                        reply.writeString(simulatedRecOutputPath)
                        reply.writeString(simulatedRecCompletedPath)
                        reply.writeString(simulatedRecStopReason)
                    }
                    PrivilegedHelperMain.TRANSACTION_STOP_SCREEN_RECORD -> {
                        data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                        simulatedRecStopReason = data.readString() ?: "user"
                        simulatedRecActive = false
                        simulatedRecCompletedPath = simulatedRecOutputPath
                        simulatedRecOutputPath = ""
                        simulatedRecStartMs = 0L
                        reply.writeNoException()
                        reply.writeInt(0)
                        reply.writeInt(simulatedRecTarget)
                        reply.writeLong(0L)
                        reply.writeString("")
                        reply.writeString(simulatedRecCompletedPath)
                        reply.writeString(simulatedRecStopReason)
                    }
                    PrivilegedHelperMain.TRANSACTION_GET_SCREEN_RECORD_STATE -> {
                        data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                        reply.writeNoException()
                        reply.writeInt(if (simulatedRecActive) 1 else 0)
                        reply.writeInt(simulatedRecTarget)
                        reply.writeLong(simulatedRecStartMs)
                        reply.writeString(simulatedRecOutputPath)
                        reply.writeString(simulatedRecCompletedPath)
                        reply.writeString(simulatedRecStopReason)
                    }
                    PrivilegedHelperMain.TRANSACTION_GET_SCREEN_CAST_STATE -> {
                        data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                        reply.writeNoException()
                        reply.writeInt(if (simulatedCastActive) 1 else 0)
                        reply.writeInt(if (simulatedCastConnecting) 1 else 0)
                        reply.writeString(simulatedCastDeviceName)
                    }
                    PrivilegedHelperMain.TRANSACTION_DISCONNECT_SCREEN_CAST -> {
                        data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                        disconnectCastCalls++
                        simulatedCastActive = false
                        simulatedCastConnecting = false
                        simulatedCastDeviceName = ""
                        reply.writeNoException()
                        reply.writeInt(1)
                    }
                    PrivilegedHelperMain.TRANSACTION_GET_MICROPHONE_PRIVACY -> {
                        data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                        reply.writeNoException()
                        reply.writeInt(if (simulatedMicMuted) 1 else 0)
                    }
                    PrivilegedHelperMain.TRANSACTION_SET_MICROPHONE_PRIVACY -> {
                        data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                        val muted = data.readInt() != 0
                        simulatedMicMuted = muted
                        micPrivacyWrites.add(muted)
                        reply.writeNoException()
                        reply.writeInt(1)
                    }
                    PrivilegedHelperMain.TRANSACTION_APPLY_OS_THEME -> {
                        data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                        val names = data.createStringArray()?.toList().orEmpty()
                        val colors = data.createIntArray()?.toList().orEmpty()
                        data.readInt() // targetNightMode
                        data.readInt() // savedNightMode
                        val injectedJson = data.readString() ?: ""
                        appliedOsThemes.add(Triple(names, colors, injectedJson))
                        reply.writeNoException()
                        reply.writeInt(1)
                    }
                    PrivilegedHelperMain.TRANSACTION_REASSERT_OS_THEME_IF_NEEDED -> {
                        data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                        reassertOsThemeCalls++
                        reply.writeNoException()
                        reply.writeInt(reassertOsThemeStatus)
                    }
                    else -> {
                        reply.writeNoException()
                    }
                }
                reply.setDataPosition(0)
            }
            true
        }
        val field = PrivilegedBridge::class.java.getDeclaredField("helperBinder").apply {
            isAccessible = true
        }
        field.set(PrivilegedBridge, helper)
    }

    @After
    fun tearDown() {
        PrivilegedBridge.resetForTesting()
        DeviceProfile.testOverride = null
        DeviceProfile.resetCacheForTesting()
        val field = PrivilegedBridge::class.java.getDeclaredField("helperBinder").apply {
            isAccessible = true
        }
        field.set(PrivilegedBridge, null)
    }

    @Test
    fun `setDualScreenDisplayMode updates mode touch-disable property and saves-restores focus lock`() {
        val repo = SystemSettingsRepository(context)

        // Lock focus to bottom screen (2) while in Dual Screen mode (0):
        // must ONLY update screen_focus_lock and leave Home and Back Focus Lock (enable_system_key_focus_lock) off (unset / 0)
        repo.setScreenFocusLock(2)
        assertEquals(2, repo.screenFocusLock.value)
        assertEquals(2, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_SCREEN_FOCUS_LOCK, -1))
        assertEquals(0, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, 0))

        // Switch to Only Top Screen (mode 1) -> saves focus lock = 2 & key focus lock = 0, forces single-screen override, disables bottom touch ("0,1")
        repo.setDualScreenDisplayMode(1)
        assertEquals(1, repo.dualScreenDisplayMode.value)
        assertEquals(1, repo.screenFocusLock.value)
        assertEquals(1, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, 0))
        assertEquals("0,1", systemProps["sys.temp.disabled.touch"])

        // Switch to Only Bottom Screen (mode 2) -> forces focus lock to 2, disables top touch ("1,0")
        repo.setDualScreenDisplayMode(2)
        assertEquals(2, repo.dualScreenDisplayMode.value)
        assertEquals(2, repo.screenFocusLock.value)
        assertEquals(1, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, 0))
        assertEquals("1,0", systemProps["sys.temp.disabled.touch"])

        // Switch back to Dual Screen (mode 0) -> restores saved focus lock (2), restores Home and Back Focus Lock to 0, and enables both touch panels ("0,0")
        repo.setDualScreenDisplayMode(0)
        assertEquals(0, repo.dualScreenDisplayMode.value)
        assertEquals(2, repo.screenFocusLock.value)
        assertEquals(0, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, -1))
        assertEquals("0,0", systemProps["sys.temp.disabled.touch"])

        repo.unregister()
    }

    @Test
    fun `Home and Back Focus Lock stays disabled across refreshAll observer updates and external mode resets`() {
        val repo = SystemSettingsRepository(context)
        repo.register()

        // 1. User has Home and Back Focus Lock OFF (0), sets Focus Mode to Top Screen (1)
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, 0)
        repo.setScreenFocusLock(1)
        repo.refreshAll()
        assertEquals(0, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, -1))

        // 2. Long-press AYN button blanks bottom screen (mode 1) -> temporary single-screen override sets enable_system_key_focus_lock = 1
        repo.setDualScreenDisplayMode(1)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals(1, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, -1))

        // 3. Even if dual_screen_display_mode is reset to 0 externally before restoreDualScreenFocusLock() runs,
        //    refreshAll() restores the saved Dual-Screen value (0) instead of clobbering it with 1.
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_DUAL_SCREEN_DISPLAY_MODE, 0)
        repo.refreshAll()
        assertEquals(0, repo.dualScreenDisplayMode.value)
        assertEquals(1, repo.screenFocusLock.value)
        assertEquals(0, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, -1))

        // 4. Conversely, if the user explicitly enables Home and Back Focus Lock (1) in Thor Settings while in Dual-Screen mode,
        //    entering and exiting single-screen mode preserves their enabled (1) preference.
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, 1)
        repo.refreshAll()
        repo.setDualScreenDisplayMode(1)
        repo.setDualScreenDisplayMode(0)
        assertEquals(1, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, -1))

        repo.unregister()
    }

    @Test
    fun `reapplyTouchDisableForCurrentMode arms override after external single-screen entry and restores on return to dual mode`() {
        val repo = SystemSettingsRepository(context)
        val prefs = DirectBootPrefs.open(context, SystemSettingsRepository.PREFS_NAME)

        // 1. Save Dual-Screen baseline: Top Focus Locked (1), Home and Back Focus Lock OFF (0)
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_DUAL_SCREEN_DISPLAY_MODE, 0)
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_SCREEN_FOCUS_LOCK, 1)
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, 0)
        repo.refreshAll()
        assertFalse(prefs.getBoolean(SystemSettingsRepository.PREF_SINGLE_SCREEN_FOCUS_OVERRIDE_ACTIVE, false))

        // 2. External app/firmware enters Mode 1 with focus lock cleared to 0 (override flag still false)
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_DUAL_SCREEN_DISPLAY_MODE, 1)
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_SCREEN_FOCUS_LOCK, 0)
        repo.refreshAll()
        assertEquals(1, repo.dualScreenDisplayMode.value)
        assertFalse(prefs.getBoolean(SystemSettingsRepository.PREF_SINGLE_SCREEN_FOCUS_OVERRIDE_ACTIVE, false))

        // 3. Wake reapplication forces Mode 1 focus lock and must arm the override flag without clobbering saved 0
        repo.reapplyTouchDisableForCurrentMode()
        assertEquals(1, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_SCREEN_FOCUS_LOCK, -1))
        assertEquals(1, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, -1))
        assertTrue(prefs.getBoolean(SystemSettingsRepository.PREF_SINGLE_SCREEN_FOCUS_OVERRIDE_ACTIVE, false))

        // 4. Returning to Mode 0 externally restores the original Dual-Screen baseline (1, 0)
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_DUAL_SCREEN_DISPLAY_MODE, 0)
        repo.refreshAll()
        assertEquals(1, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_SCREEN_FOCUS_LOCK, -1))
        assertEquals(0, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, -1))
        assertFalse(prefs.getBoolean(SystemSettingsRepository.PREF_SINGLE_SCREEN_FOCUS_OVERRIDE_ACTIVE, false))

        repo.unregister()
    }

    @Test
    fun `reapplyTouchDisableForCurrentMode uses live display mode and restores instead of re-enabling lock when mode reset to 0`() {
        val repo = SystemSettingsRepository(context)

        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, 0)
        repo.setScreenFocusLock(0)
        repo.setDualScreenDisplayMode(1)
        assertEquals(1, repo.dualScreenDisplayMode.value)
        assertEquals(1, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, -1))

        // External reset back to Mode 0 and focus lock 0 without calling refreshAll() first (stale _dualScreenDisplayMode == 1)
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_DUAL_SCREEN_DISPLAY_MODE, 0)
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_SCREEN_FOCUS_LOCK, 0)

        repo.reapplyTouchDisableForCurrentMode()
        assertEquals(0, repo.dualScreenDisplayMode.value)
        assertEquals(0, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, -1))
        assertEquals("0,0", systemProps["sys.temp.disabled.touch"])

        repo.unregister()
    }

    @Test
    fun `setDualScreenDisplayMode switching from external single-screen mode preserves saved dual-screen Home and Back Focus Lock`() {
        val repo = SystemSettingsRepository(context)
        val prefs = DirectBootPrefs.open(context, SystemSettingsRepository.PREFS_NAME)

        // 1. Dual-Screen baseline saved: Bottom Focus Locked (2), Home and Back Focus Lock OFF (0)
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_DUAL_SCREEN_DISPLAY_MODE, 0)
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_SCREEN_FOCUS_LOCK, 2)
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, 0)
        repo.refreshAll()

        // 2. External single-screen entry sets Mode 1 and enable_system_key_focus_lock = 1 without BDSA override flag
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_DUAL_SCREEN_DISPLAY_MODE, 1)
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, 1)

        // 3. Switching to Mode 2 via BDSA arms override without clobbering saved Dual-Screen baseline
        repo.setDualScreenDisplayMode(2)
        assertTrue(prefs.getBoolean(SystemSettingsRepository.PREF_SINGLE_SCREEN_FOCUS_OVERRIDE_ACTIVE, false))

        // 4. Returning to Dual-Screen mode restores (2, 0) rather than latching 1
        repo.setDualScreenDisplayMode(0)
        assertEquals(2, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_SCREEN_FOCUS_LOCK, -1))
        assertEquals(0, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, -1))
        assertFalse(prefs.getBoolean(SystemSettingsRepository.PREF_SINGLE_SCREEN_FOCUS_OVERRIDE_ACTIVE, false))

        repo.unregister()
    }

    @Test
    fun `redundant setDualScreenDisplayMode(0) and restoreDualScreenFocusLock do not clobber live settings when override is inactive`() {
        val repo = SystemSettingsRepository(context)
        val prefs = DirectBootPrefs.open(context, SystemSettingsRepository.PREFS_NAME)

        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_DUAL_SCREEN_DISPLAY_MODE, 0)
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_SCREEN_FOCUS_LOCK, 0)
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, 0)
        prefs.edit()
            .putInt(SystemSettingsRepository.PREF_SAVED_DUAL_SCREEN_FOCUS_LOCK, 2)
            .putInt(SystemSettingsRepository.PREF_SAVED_ENABLE_SYSTEM_KEY_FOCUS_LOCK, 1)
            .putBoolean(SystemSettingsRepository.PREF_SINGLE_SCREEN_FOCUS_OVERRIDE_ACTIVE, false)
            .commit()

        repo.setDualScreenDisplayMode(0)
        repo.restoreDualScreenFocusLock()

        assertEquals(0, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_SCREEN_FOCUS_LOCK, -1))
        assertEquals(0, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_ENABLE_SYSTEM_KEY_FOCUS_LOCK, -1))

        repo.unregister()
    }

    @Test
    fun `setControllerStyle writes expected ABXY flip and gamepad layout settings`() {
        val repo = SystemSettingsRepository(context)

        // Style 0: Xbox
        repo.setControllerStyle(0)
        assertEquals(0, repo.controllerStyle.value)
        assertEquals(0, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_TEMP_ABXY_LAYOUT_MODE, -1))
        assertEquals(1, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_FLIP_BUTTON_LAYOUT, -1))
        assertEquals(0, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_NO_CREATE_GAMEPAD_LAYOUT, -1))

        // Style 1: Odin / Standard
        repo.setControllerStyle(1)
        assertEquals(1, repo.controllerStyle.value)
        assertEquals(1, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_TEMP_ABXY_LAYOUT_MODE, -1))
        assertEquals(0, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_FLIP_BUTTON_LAYOUT, -1))
        assertEquals(0, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_NO_CREATE_GAMEPAD_LAYOUT, -1))

        // Style 2: Disabled (Ban On Use)
        repo.setControllerStyle(2)
        assertEquals(2, repo.controllerStyle.value)
        assertEquals(2, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_TEMP_ABXY_LAYOUT_MODE, -1))
        assertEquals(1, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_NO_CREATE_GAMEPAD_LAYOUT, -1))
        assertEquals(0, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_FLIP_BUTTON_LAYOUT, -1))

        repo.unregister()
    }

    @Test
    fun `hardware and system toggles update stateFlows and Settings accurately`() {
        Settings.System.putFloat(context.contentResolver, SystemSettingsRepository.KEY_PEAK_REFRESH_RATE, 120f)
        val repo = SystemSettingsRepository(context)

        repo.setPerformanceMode(2)
        assertEquals(2, repo.performanceMode.value)

        repo.setFanMode(5)
        assertEquals(5, repo.fanMode.value)

        repo.setCustomFanSpeed(75)
        assertEquals(75, repo.fanSpeed.value)

        repo.toggleChargingSeparation()
        assertTrue(repo.chargingSeparation.value)
        repo.toggleChargingSeparation()
        assertFalse(repo.chargingSeparation.value)

        repo.toggleVibrate()
        assertFalse(repo.vibrateOn.value) // default is true (1)

        repo.toggleForceLandscape()
        assertFalse(repo.forceLandscape.value) // default is true (1)

        // Refresh rate toggles from 120 down to 60
        assertEquals(120, repo.refreshRate.value)
        repo.toggleRefreshRate()
        assertEquals(60, repo.refreshRate.value)

        assertTrue(repo.toggleTouchLock())
        assertTrue(repo.touchLockEnabled.value)

        // Trigger mode maps 0 = Analog, 1 = Digital, 2 = Both and clamps to 0..2
        assertEquals(0, SystemSettingsRepository.TRIGGER_MODE_ANALOG)
        assertEquals(1, SystemSettingsRepository.TRIGGER_MODE_DIGITAL)
        assertEquals(2, SystemSettingsRepository.TRIGGER_MODE_BOTH)
        repo.setTriggerMode(SystemSettingsRepository.TRIGGER_MODE_ANALOG)
        assertEquals(0, repo.triggerMode.value)
        assertEquals(0, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_TRIGGER_INPUT_MODE, -1))
        repo.setTriggerMode(SystemSettingsRepository.TRIGGER_MODE_DIGITAL)
        assertEquals(1, repo.triggerMode.value)
        assertEquals(1, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_TRIGGER_INPUT_MODE, -1))
        repo.setTriggerMode(SystemSettingsRepository.TRIGGER_MODE_BOTH)
        assertEquals(2, repo.triggerMode.value)
        assertEquals(2, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_TRIGGER_INPUT_MODE, -1))
        repo.setTriggerMode(5)
        assertEquals(2, repo.triggerMode.value)
        repo.setTriggerMode(-3)
        assertEquals(0, repo.triggerMode.value)

        repo.toggleChargeLimit80()
        assertTrue(repo.chargeLimit80.value)

        repo.toggleGamepadMouseMode()
        assertTrue(repo.gamepadMouseMode.value)

        // Simulate GameAssistant active in a game (is_show_floatingIcon = 1); toggling Key Mapper must ONLY
        // update key_adapter_enable (default 1 -> 0 -> 1) and never clobber GameAssistant's is_show_floatingIcon!
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_SHOW_FLOATING_ICON, 1)
        assertTrue(repo.keyMapperEnabled.value)
        repo.toggleKeyMapper()
        assertFalse(repo.keyMapperEnabled.value)
        assertEquals(0, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_ADAPTER_ENABLE, -1))
        assertEquals(1, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_SHOW_FLOATING_ICON, -1))
        repo.toggleKeyMapper()
        assertTrue(repo.keyMapperEnabled.value)
        assertEquals(1, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_ADAPTER_ENABLE, -1))
        assertEquals(1, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_SHOW_FLOATING_ICON, -1))

        repo.toggleKeepScreenOn()
        assertTrue(repo.keepScreenOn.value)
        repo.toggleKeepScreenOn()
        assertFalse(repo.keepScreenOn.value)

        repo.togglePreventAccidentalHome()
        assertFalse(repo.preventAccidentalHome.value) // default is true (1)

        repo.unregister()
    }

    @Test
    fun `brightness LED and volume controls clamp percentages and synchronize dual sliders`() {
        val repo = SystemSettingsRepository(context)

        repo.setDualScreenBrightnessPercent(80, temporary = false)
        assertTrue(repo.isDualBrightnessActive.value)
        assertEquals(80, repo.dualBrightness.value)
        assertEquals(80, repo.topBrightness.value)
        assertEquals(80, repo.bottomBrightness.value)

        repo.setDisplayBrightnessPercent(0, 90, temporary = false)
        repo.setDisplayBrightnessPercent(4, 30, temporary = false)
        assertFalse(repo.isDualBrightnessActive.value)
        assertEquals(90, repo.topBrightness.value)
        assertEquals(30, repo.bottomBrightness.value)

        // LED brightness
        repo.setLedBrightnessPercent(0)
        assertEquals(0, repo.ledBrightnessPercent.value)
        assertEquals(0f, Settings.System.getFloat(context.contentResolver, SystemSettingsRepository.KEY_LED_BRIGHTNESS_PERCENT, -1f), 0.001f)

        repo.setLedBrightnessPercent(100)
        assertEquals(100, repo.ledBrightnessPercent.value)
        assertEquals(1f, Settings.System.getFloat(context.contentResolver, SystemSettingsRepository.KEY_LED_BRIGHTNESS_PERCENT, -1f), 0.001f)

        // Secondary & Dual volume
        repo.setSecondaryVolumePercent(50)
        assertFalse(repo.isDualVolumeActive.value)
        assertEquals(50, repo.secondaryVolumePercent.value)

        repo.setDualVolumePercent(70)
        assertTrue(repo.isDualVolumeActive.value)
        assertEquals(70, repo.dualVolumePercent.value)
        assertEquals(70, repo.secondaryVolumePercent.value)

        repo.unregister()
    }

    @Test
    fun `volume mute toggles save restore fallback and clear on manual adjustment`() {
        val repo = SystemSettingsRepository(context)

        // Start from linked dual volume at 75%
        repo.setDualVolumePercent(75)
        assertTrue(repo.isDualVolumeActive.value)
        assertEquals(75, repo.primaryVolumePercent.value)
        assertEquals(75, repo.secondaryVolumePercent.value)

        // 1. Primary mute -> 0, unlinks dual; second toggle restores 75%
        repo.togglePrimaryVolumeMute()
        assertFalse(repo.isDualVolumeActive.value)
        assertEquals(0, repo.primaryVolumePercent.value)
        assertEquals(75, repo.primaryVolumeBeforeMute.value)
        assertEquals(75, repo.secondaryVolumePercent.value)

        repo.togglePrimaryVolumeMute()
        assertFalse(repo.isDualVolumeActive.value)
        assertEquals(75, repo.primaryVolumePercent.value)
        assertNull(repo.primaryVolumeBeforeMute.value)

        // 2. Secondary mute -> 0, second toggle restores exact previous level
        repo.setSecondaryVolumePercent(40)
        repo.toggleSecondaryVolumeMute()
        assertFalse(repo.isDualVolumeActive.value)
        assertEquals(0, repo.secondaryVolumePercent.value)
        assertEquals(40, repo.secondaryVolumeBeforeMute.value)

        repo.toggleSecondaryVolumeMute()
        assertEquals(40, repo.secondaryVolumePercent.value)
        assertNull(repo.secondaryVolumeBeforeMute.value)

        // 3. Manual change to 0 clears saved pre-mute level -> unmute restores default 50%
        repo.togglePrimaryVolumeMute()
        assertEquals(0, repo.primaryVolumePercent.value)
        assertEquals(75, repo.primaryVolumeBeforeMute.value)
        repo.setPrimaryVolumePercent(0)
        assertNull(repo.primaryVolumeBeforeMute.value)
        repo.togglePrimaryVolumeMute()
        assertEquals(SystemSettingsRepository.DEFAULT_UNMUTE_VOLUME_PERCENT, repo.primaryVolumePercent.value)

        // 4. Manual raise while muted clears saved pre-mute level
        repo.setSecondaryVolumePercent(80)
        repo.toggleSecondaryVolumeMute()
        assertEquals(0, repo.secondaryVolumePercent.value)
        assertEquals(80, repo.secondaryVolumeBeforeMute.value)
        repo.setSecondaryVolumePercent(30)
        assertEquals(30, repo.secondaryVolumePercent.value)
        assertNull(repo.secondaryVolumeBeforeMute.value)
        repo.setSecondaryVolumePercent(0)
        repo.toggleSecondaryVolumeMute()
        assertEquals(SystemSettingsRepository.DEFAULT_UNMUTE_VOLUME_PERCENT, repo.secondaryVolumePercent.value)

        // 5. Dual mute silences both screens and preserves per-screen saved levels
        repo.setDualVolumePercent(65)
        repo.setPrimaryVolumePercent(85)
        repo.setSecondaryVolumePercent(35)
        repo.toggleDualVolumeMute()
        assertTrue(repo.isDualVolumeActive.value)
        assertEquals(0, repo.dualVolumePercent.value)
        assertEquals(0, repo.primaryVolumePercent.value)
        assertEquals(0, repo.secondaryVolumePercent.value)
        assertEquals(65, repo.dualVolumeBeforeMute.value)
        assertEquals(85, repo.primaryVolumeBeforeMute.value)
        assertEquals(35, repo.secondaryVolumeBeforeMute.value)

        // Unmuting primary alone after dual mute restores primary's pre-mute level (85%)
        repo.togglePrimaryVolumeMute()
        assertFalse(repo.isDualVolumeActive.value)
        assertEquals(85, repo.primaryVolumePercent.value)
        assertNull(repo.primaryVolumeBeforeMute.value)
        assertEquals(0, repo.secondaryVolumePercent.value)

        // Re-muting dual and unmuting dual restores dual's saved level linked
        repo.setDualVolumePercent(60)
        repo.toggleDualVolumeMute()
        assertEquals(0, repo.primaryVolumePercent.value)
        assertEquals(0, repo.secondaryVolumePercent.value)
        assertEquals(60, repo.dualVolumeBeforeMute.value)
        repo.toggleDualVolumeMute()
        assertTrue(repo.isDualVolumeActive.value)
        assertEquals(60, repo.dualVolumePercent.value)
        assertEquals(60, repo.primaryVolumePercent.value)
        assertEquals(60, repo.secondaryVolumePercent.value)
        assertNull(repo.dualVolumeBeforeMute.value)

        // 6. If both screens are individually muted, dual toggle unmutes instead of staying silent
        repo.togglePrimaryVolumeMute()
        repo.toggleSecondaryVolumeMute()
        assertEquals(0, repo.primaryVolumePercent.value)
        assertEquals(0, repo.secondaryVolumePercent.value)
        repo.toggleDualVolumeMute()
        assertTrue(repo.isDualVolumeActive.value)
        assertEquals(60, repo.dualVolumePercent.value)
        assertEquals(60, repo.primaryVolumePercent.value)
        assertEquals(60, repo.secondaryVolumePercent.value)

        repo.unregister()
    }

    @Test
    fun `brightness mute toggles save restore fallback and expose stored flows`() {
        val repo = SystemSettingsRepository(context)
        val bottomId = DeviceProfile.current(context).bottomDisplayId

        // Start from linked dual brightness at 75%
        repo.setDualScreenBrightnessPercent(75, temporary = false)
        assertTrue(repo.isDualBrightnessActive.value)
        assertEquals(75, repo.topBrightness.value)
        assertEquals(75, repo.bottomBrightness.value)

        // 1. Top mute -> 0, unlinks dual, stores 75; second toggle restores 75
        repo.toggleDisplayBrightnessMute(0)
        assertFalse(repo.isDualBrightnessActive.value)
        assertEquals(0, repo.topBrightness.value)
        assertEquals(75, repo.topBrightnessBeforeMute.value)
        assertEquals(75, repo.bottomBrightness.value)

        repo.toggleDisplayBrightnessMute(0)
        assertEquals(75, repo.topBrightness.value)
        assertNull(repo.topBrightnessBeforeMute.value)

        // 2. Bottom mute -> 0, stores 40; second toggle restores 40
        repo.setDisplayBrightnessPercent(bottomId, 40, temporary = false)
        repo.toggleDisplayBrightnessMute(bottomId)
        assertEquals(0, repo.bottomBrightness.value)
        assertEquals(40, repo.bottomBrightnessBeforeMute.value)

        repo.toggleDisplayBrightnessMute(bottomId)
        assertEquals(40, repo.bottomBrightness.value)
        assertNull(repo.bottomBrightnessBeforeMute.value)

        // 3. Manual drag to 0 clears stored level -> unmute restores default 50%
        repo.toggleDisplayBrightnessMute(0)
        assertEquals(75, repo.topBrightnessBeforeMute.value)
        repo.setDisplayBrightnessPercent(0, 0, temporary = false)
        assertNull(repo.topBrightnessBeforeMute.value)
        repo.toggleDisplayBrightnessMute(0)
        assertEquals(SystemSettingsRepository.DEFAULT_UNMUTE_BRIGHTNESS_PERCENT, repo.topBrightness.value)

        // 4. Dual mute dims both to 0 and preserves per-screen stored levels
        repo.setDualScreenBrightnessPercent(65, temporary = false)
        repo.setDisplayBrightnessPercent(0, 85, temporary = false)
        repo.setDisplayBrightnessPercent(bottomId, 35, temporary = false)
        repo.toggleDualBrightnessMute()
        assertTrue(repo.isDualBrightnessActive.value)
        assertEquals(0, repo.dualBrightness.value)
        assertEquals(0, repo.topBrightness.value)
        assertEquals(0, repo.bottomBrightness.value)
        assertEquals(65, repo.dualBrightnessBeforeMute.value)
        assertEquals(85, repo.topBrightnessBeforeMute.value)
        assertEquals(35, repo.bottomBrightnessBeforeMute.value)

        // Unmuting top alone restores top's 85%
        repo.toggleDisplayBrightnessMute(0)
        assertFalse(repo.isDualBrightnessActive.value)
        assertEquals(85, repo.topBrightness.value)
        assertNull(repo.topBrightnessBeforeMute.value)
        assertEquals(0, repo.bottomBrightness.value)

        // 5. When both screens are individually at 0, dual toggle restores dual level linked
        repo.setDualScreenBrightnessPercent(60, temporary = false)
        repo.toggleDisplayBrightnessMute(0)
        repo.toggleDisplayBrightnessMute(bottomId)
        assertEquals(0, repo.topBrightness.value)
        assertEquals(0, repo.bottomBrightness.value)
        repo.toggleDualBrightnessMute()
        assertTrue(repo.isDualBrightnessActive.value)
        assertEquals(60, repo.dualBrightness.value)
        assertEquals(60, repo.topBrightness.value)
        assertEquals(60, repo.bottomBrightness.value)
        assertNull(repo.dualBrightnessBeforeMute.value)

        repo.unregister()
    }

    @Test
    fun `volume drag deduplicates unchanged integer steps and commits on release`() {
        val repo = SystemSettingsRepository(context)
        val audioManager = context.getSystemService(android.media.AudioManager::class.java)!!

        // 50%, 51%, 52% all round to step 8/15 (8/15 = 53.3%, 7.5..8.4 -> 8)
        repo.setPrimaryVolumePercent(50, temporary = true)
        assertEquals(50, repo.primaryVolumePercent.value)
        assertEquals(8, audioManager.getStreamVolume(android.media.AudioManager.STREAM_MUSIC))

        // Externally perturb stream volume; dragging within the same mapped step (51%, 52%)
        // should be deduplicated against lastAppliedPrimaryStep and not rewrite AudioManager.
        audioManager.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, 3, 0)
        repo.setPrimaryVolumePercent(51, temporary = true)
        repo.setPrimaryVolumePercent(52, temporary = true)
        assertEquals(52, repo.primaryVolumePercent.value)
        assertEquals(3, audioManager.getStreamVolume(android.media.AudioManager.STREAM_MUSIC))

        // Crossing into step 9/15 (60%) applies immediately during drag
        repo.setPrimaryVolumePercent(60, temporary = true)
        assertEquals(60, repo.primaryVolumePercent.value)
        assertEquals(9, audioManager.getStreamVolume(android.media.AudioManager.STREAM_MUSIC))

        // Releasing secondary drag updates state cleanly
        repo.setSecondaryVolumePercent(50, temporary = true)
        repo.setSecondaryVolumePercent(51, temporary = true)
        repo.setSecondaryVolumePercent(60, temporary = false)
        assertEquals(60, repo.secondaryVolumePercent.value)

        repo.unregister()
    }

    @Test
    fun `quick tile ordering moving and minimum-1-enabled invariant work properly`() {
        val repo = SystemSettingsRepository(context)

        // 1. setQuickTileOrder normalizes partial list by appending remaining tiles
        val customPrefix = listOf(QuickSettingTileId.SCREENSHOT, QuickSettingTileId.WIFI)
        repo.setQuickTileOrder(customPrefix)
        val newOrder = repo.quickTileOrder.value
        assertEquals(QuickSettingTileId.entries.size, newOrder.size)
        assertEquals(QuickSettingTileId.SCREENSHOT, newOrder[0])
        assertEquals(QuickSettingTileId.WIFI, newOrder[1])

        // 2. Reset back to default
        repo.resetQuickTilesToDefault()
        assertEquals(QuickSettingTileId.defaultOrder, repo.quickTileOrder.value)
        assertEquals(QuickSettingTileId.defaultDisabled, repo.disabledQuickTiles.value)

        // 3. Move active quick tile swaps positions among active tiles
        val activeBefore = repo.quickTileOrder.value.filter { it !in repo.disabledQuickTiles.value }
        val firstActive = activeBefore[0]
        val secondActive = activeBefore[1]
        repo.moveActiveQuickTile(0, 1)
        val activeAfter = repo.quickTileOrder.value.filter { it !in repo.disabledQuickTiles.value }
        assertEquals(secondActive, activeAfter[0])
        assertEquals(firstActive, activeAfter[1])

        // 4. Disable all active tiles except one -> last tile cannot be disabled!
        val currentlyActive = repo.quickTileOrder.value.filter { it !in repo.disabledQuickTiles.value }
        for (i in 0 until currentlyActive.size - 1) {
            repo.setQuickTileEnabled(currentlyActive[i], false)
        }
        val lastRemainingTile = currentlyActive.last()
        assertFalse(lastRemainingTile in repo.disabledQuickTiles.value)

        // Attempt to disable the final remaining enabled tile -> must be ignored
        repo.setQuickTileEnabled(lastRemainingTile, false)
        assertFalse(lastRemainingTile in repo.disabledQuickTiles.value)

        repo.unregister()
    }

    @Test
    fun `moveActiveQuickTile on Retroid Pocket Duo aligns indices with visible supported tiles`() {
        DeviceProfile.testOverride = DeviceProfile.RETROID_POCKET_DUO
        val repo = SystemSettingsRepository(context)
        repo.resetQuickTilesToDefault()
        // Also enable unsupported PREVENT_ACCIDENTAL_HOME in prefs to ensure both hidden tiles are skipped cleanly
        repo.setQuickTileEnabled(QuickSettingTileId.PREVENT_ACCIDENTAL_HOME, true)

        fun visibleActiveTiles(): List<QuickSettingTileId> {
            val supported = QuickSettingTileId.supportedEntries(DeviceProfile.RETROID_POCKET_DUO).toSet()
            return repo.quickTileOrder.value.filter { it in supported && it !in repo.disabledQuickTiles.value }
        }

        val initialVisible = visibleActiveTiles()
        // Default visible active order on Duo has FORCE_LANDSCAPE at index 7 and THEME_MODE at index 8
        assertEquals(QuickSettingTileId.FORCE_LANDSCAPE, initialVisible[7])
        assertEquals(QuickSettingTileId.THEME_MODE, initialVisible[8])

        // Moving THEME_MODE (8) left to FORCE_LANDSCAPE (7) must swap them visibly (not swap with hidden AMBIENT_LIGHT)
        repo.moveActiveQuickTile(fromActiveIndex = 8, toActiveIndex = 7)
        val afterSwap = visibleActiveTiles()
        assertEquals(QuickSettingTileId.THEME_MODE, afterSwap[7])
        assertEquals(QuickSettingTileId.FORCE_LANDSCAPE, afterSwap[8])

        // Moving FORCE_LANDSCAPE (now at visible index 8) to slot 0 moves FORCE_LANDSCAPE to the front
        repo.moveActiveQuickTile(fromActiveIndex = 8, toActiveIndex = 0)
        assertEquals(QuickSettingTileId.FORCE_LANDSCAPE, visibleActiveTiles()[0])

        repo.unregister()
    }

    @Test
    fun `theme mode custom accent and UI visibility preferences update stateFlows`() {
        val repo = SystemSettingsRepository(context)

        repo.setThemeMode(AppThemeOption.VALHALLA.id)
        assertEquals(AppThemeOption.VALHALLA.id, repo.themeMode.value)

        // Retroid readability boost defaults to true and persists across repository instances
        assertTrue(repo.retroidReadabilityBoost.value)
        repo.setRetroidReadabilityBoost(false)
        assertFalse(repo.retroidReadabilityBoost.value)
        assertFalse(SystemSettingsRepository(context).retroidReadabilityBoost.value)
        repo.setRetroidReadabilityBoost(true)
        assertTrue(repo.retroidReadabilityBoost.value)

        // External SharedPreferences edits & refreshAll() resync uiLookMode and retroidReadabilityBoost
        repo.register()
        val prefs = context.getSharedPreferences(SystemSettingsRepository.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putInt(SystemSettingsRepository.PREF_UI_LOOK_MODE, 2)
            .putBoolean(SystemSettingsRepository.PREF_RETROID_READABILITY_BOOST, false)
            .commit()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals(2, repo.uiLookMode.value)
        assertFalse(repo.retroidReadabilityBoost.value)

        prefs.edit()
            .putBoolean(SystemSettingsRepository.PREF_RETROID_READABILITY_BOOST, true)
            .commit()
        repo.refreshAll(refreshDisplayBrightness = false, refreshMegingiardTheme = false)
        assertTrue(repo.retroidReadabilityBoost.value)

        // Unsupported preventAccidentalHome reads false without side effects and resets via background helper
        DeviceProfile.testOverride = DeviceProfile.RETROID_POCKET_DUO
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_PREVENT_ACCIDENTAL_HOME, 1)
        repo.refreshAll(refreshDisplayBrightness = false, refreshMegingiardTheme = false)
        assertFalse(repo.preventAccidentalHome.value)
        assertEquals(1, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_PREVENT_ACCIDENTAL_HOME, -1))
        repo.resetUnsupportedPreventAccidentalHomeIfNeeded()
        assertEquals(0, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_PREVENT_ACCIDENTAL_HOME, -1))
        DeviceProfile.testOverride = null

        repo.setCustomAccentArgb(0xFF112233.toInt())
        assertEquals(0xFF112233.toInt(), repo.customAccentArgb.value)

        repo.setInjectOsTheme(true)
        assertTrue(repo.injectOsTheme.value)
        repo.setInjectOsTheme(false)
        assertFalse(repo.injectOsTheme.value)

        repo.setRememberLastTab(false)
        assertFalse(repo.rememberLastTab.value)

        repo.setShowLedBrightnessSlider(false)
        assertFalse(repo.showLedBrightnessSlider.value)

        repo.setShowSwapScreensButton(false)
        assertFalse(repo.showSwapScreensButton.value)

        repo.setShowEditButton(false)
        assertFalse(repo.showEditButton.value)

        assertTrue(repo.showTasksButton.value)
        repo.setShowTasksButton(false)
        assertFalse(repo.showTasksButton.value)
        val reloadedForTasks = SystemSettingsRepository(context)
        assertFalse(reloadedForTasks.showTasksButton.value)
        reloadedForTasks.unregister()
        repo.setShowTasksButton(true)
        assertTrue(repo.showTasksButton.value)

        repo.setNoMoreCloseBottomScreenTip(true)
        assertFalse(repo.shouldShowCloseBottomScreenTip())

        // Temperature unit defaults to Celsius (false), toggles to Fahrenheit (true), and persists
        assertFalse(repo.tempFahrenheit.value)
        repo.toggleTempFahrenheit()
        assertTrue(repo.tempFahrenheit.value)
        repo.setTempFahrenheit(false)
        assertFalse(repo.tempFahrenheit.value)
        repo.setTempFahrenheit(true)
        val reloadedRepo = SystemSettingsRepository(context)
        assertTrue(reloadedRepo.tempFahrenheit.value)
        reloadedRepo.unregister()

        repo.unregister()
    }

    @Test
    fun `toggleRefreshRate updates UI state immediately while deferring and coalescing Settings writes`() {
        Settings.System.putFloat(context.contentResolver, SystemSettingsRepository.KEY_MIN_REFRESH_RATE, 120f)
        Settings.System.putFloat(context.contentResolver, SystemSettingsRepository.KEY_PEAK_REFRESH_RATE, 120f)
        val wrappedContext = object : android.content.ContextWrapper(context) {
            override fun getSystemServiceName(serviceClass: Class<*>): String? {
                if (serviceClass == android.hardware.display.DisplayManager::class.java) {
                    return Context.DISPLAY_SERVICE
                }
                return super.getSystemServiceName(serviceClass)
            }

            override fun getSystemService(name: String): Any? {
                if (name == Context.DISPLAY_SERVICE) return null
                return super.getSystemService(name)
            }
        }

        val repo = SystemSettingsRepository(wrappedContext)
        assertEquals(120, repo.refreshRate.value)

        // Single tap: UI state flips immediately to 60, while Settings.System write is deferred
        repo.toggleRefreshRate()
        assertEquals(60, repo.refreshRate.value)
        assertEquals(
            120f,
            Settings.System.getFloat(context.contentResolver, SystemSettingsRepository.KEY_PEAK_REFRESH_RATE, -1f),
            0.01f
        )

        // Intervening refreshAll() during the 220ms settle window must not clobber optimistic UI state
        repo.refreshAll(refreshDisplayBrightness = false, refreshMegingiardTheme = false)
        assertEquals(60, repo.refreshRate.value)

        // Once the settle window commits, both min and peak refresh rates are updated to 60f
        repo.commitPendingRefreshRate()
        assertEquals(
            60f,
            Settings.System.getFloat(context.contentResolver, SystemSettingsRepository.KEY_MIN_REFRESH_RATE, -1f),
            0.01f
        )
        assertEquals(
            60f,
            Settings.System.getFloat(context.contentResolver, SystemSettingsRepository.KEY_PEAK_REFRESH_RATE, -1f),
            0.01f
        )

        // Rapid double-tap (60 -> 120 -> 60) within settle window coalesces back to 60 without writing 120f
        repo.toggleRefreshRate()
        assertEquals(120, repo.refreshRate.value)
        repo.toggleRefreshRate()
        assertEquals(60, repo.refreshRate.value)
        repo.commitPendingRefreshRate()
        assertEquals(
            60f,
            Settings.System.getFloat(context.contentResolver, SystemSettingsRepository.KEY_PEAK_REFRESH_RATE, -1f),
            0.01f
        )

        // Unregistering while a write is pending flushes it synchronously
        repo.toggleRefreshRate()
        assertEquals(120, repo.refreshRate.value)
        repo.unregister()
        assertEquals(
            120f,
            Settings.System.getFloat(context.contentResolver, SystemSettingsRepository.KEY_PEAK_REFRESH_RATE, -1f),
            0.01f
        )
    }

    @Test
    fun `resyncFloatingIconGestureGuard notifies observers only when is_show_floatingIcon is active without modifying value`() {
        val repo = SystemSettingsRepository(context)
        val uri = Settings.System.getUriFor(SystemSettingsRepository.KEY_SHOW_FLOATING_ICON)
        var observerCallCount = 0
        val observer = object : android.database.ContentObserver(
            android.os.Handler(android.os.Looper.getMainLooper())
        ) {
            override fun onChange(selfChange: Boolean) {
                observerCallCount++
            }
        }
        context.contentResolver.registerContentObserver(uri, false, observer)
        try {
            // 1. When is_show_floatingIcon is 0 (outside a game), resync does not emit spurious notifications
            Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_SHOW_FLOATING_ICON, 0)
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            observerCallCount = 0
            repo.resyncFloatingIconGestureGuard()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            assertEquals(0, observerCallCount)
            assertEquals(0, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_SHOW_FLOATING_ICON, -1))

            // 2. When is_show_floatingIcon is 1 (GameAssistant active), resync notifies SystemUI observer without modifying value
            Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_SHOW_FLOATING_ICON, 1)
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            observerCallCount = 0
            repo.resyncFloatingIconGestureGuard()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            assertEquals(1, observerCallCount)
            assertEquals(1, Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_SHOW_FLOATING_ICON, -1))
        } finally {
            context.contentResolver.unregisterContentObserver(observer)
            repo.unregister()
        }
    }

    @Test
    fun `setPromotedToManager persists preference and defers launcher alias swap while MainActivity is started`() {
        val pm = context.packageManager
        val assistantComp = android.content.ComponentName(
            context.packageName,
            SystemSettingsRepository.LAUNCHER_ALIAS_ASSISTANT
        )
        val managerComp = android.content.ComponentName(
            context.packageName,
            SystemSettingsRepository.LAUNCHER_ALIAS_MANAGER
        )
        pm.setComponentEnabledSetting(
            assistantComp,
            android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
            android.content.pm.PackageManager.DONT_KILL_APP
        )
        pm.setComponentEnabledSetting(
            managerComp,
            android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
            android.content.pm.PackageManager.DONT_KILL_APP
        )

        val repo = SystemSettingsRepository(context)
        assertFalse(repo.promotedToManager.value)

        // 1. While MainActivity is started, toggling promotion updates StateFlow & SharedPreferences immediately
        //    but defers PackageManager component state mutation until MainActivity stops.
        val token = 4242
        repo.setMainActivityStarted(token, started = true)
        repo.setPromotedToManager(true)
        assertTrue(repo.promotedToManager.value)
        assertTrue(
            context.getSharedPreferences(SystemSettingsRepository.PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(SystemSettingsRepository.PREF_PROMOTED_TO_MANAGER, false)
        )
        assertEquals(
            android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
            pm.getComponentEnabledSetting(managerComp)
        )

        // Configuration change stop (flushIfStopped = false) must NOT flush prematurely
        repo.setMainActivityStarted(token, started = false, flushIfStopped = false)
        assertEquals(
            android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
            pm.getComponentEnabledSetting(managerComp)
        )

        // Recreated MainActivity starts and then genuinely stops (flushIfStopped = true) -> flushes alias swap!
        val recreatedToken = 4243
        repo.setMainActivityStarted(recreatedToken, started = true)
        repo.setMainActivityStarted(recreatedToken, started = false, flushIfStopped = true)
        assertEquals(
            android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            pm.getComponentEnabledSetting(managerComp)
        )
        assertEquals(
            android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            pm.getComponentEnabledSetting(assistantComp)
        )

        // 2. When no MainActivity is started, demoting back to Assistant swaps aliases immediately
        repo.setPromotedToManager(false)
        assertFalse(repo.promotedToManager.value)
        assertEquals(
            android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            pm.getComponentEnabledSetting(assistantComp)
        )
        assertEquals(
            android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            pm.getComponentEnabledSetting(managerComp)
        )

        repo.unregister()
    }

    @Test
    fun `screen recording preferences persist and start-stop-sync update screenRecordingState`() {
        val repo = SystemSettingsRepository(context)
        assertTrue(repo.screenRecordInternalAudio.value)
        assertFalse(repo.screenRecordMicAudio.value)
        assertEquals(60, repo.screenRecordFps.value)
        assertFalse(repo.screenRecordingState.value.isRecording)

        repo.setScreenRecordInternalAudio(false)
        repo.setScreenRecordMicAudio(true)
        repo.setScreenRecordFps(24) // clamps to 30
        assertFalse(repo.screenRecordInternalAudio.value)
        assertTrue(repo.screenRecordMicAudio.value)
        assertEquals(30, repo.screenRecordFps.value)

        // Verify persistence across new repository instance
        val reloaded = SystemSettingsRepository(context)
        assertFalse(reloaded.screenRecordInternalAudio.value)
        assertTrue(reloaded.screenRecordMicAudio.value)
        assertEquals(30, reloaded.screenRecordFps.value)

        val validRecPath = "/sdcard/Movies/ScreenRecordings/test_both.mp4"
        val started = reloaded.startScreenRecording(targetMode = 99, outputPath = validRecPath)
        assertTrue(started)
        assertFalse(lastCapturedRecInternal)
        assertTrue(lastCapturedRecMic)
        assertEquals(30, lastCapturedRecFps)
        assertTrue(reloaded.screenRecordingState.value.isRecording)
        assertEquals(2, reloaded.screenRecordingState.value.targetMode)
        assertEquals(validRecPath, reloaded.screenRecordingState.value.outputPath)

        // Verify syncScreenRecordingStateFromHelper reflects live helper state on a fresh instance
        val synced = repo.syncScreenRecordingStateFromHelper()
        assertTrue(synced.isRecording)
        assertEquals(2, synced.targetMode)
        assertEquals(validRecPath, synced.outputPath)

        val stoppedState = reloaded.stopScreenRecording("user")
        assertFalse(stoppedState.isRecording)
        assertEquals(validRecPath, stoppedState.lastCompletedPath)
        assertEquals("user", stoppedState.lastStopReason)

        repo.unregister()
        reloaded.unregister()
    }

    @Test
    fun `DirectBootPrefs persists locked-boot mutations and merges into credential storage upon unlock`() {
        val prefName = "direct_boot_test_prefs"
        val ceBacking = context.getSharedPreferences("${prefName}_ce", Context.MODE_PRIVATE).apply {
            edit().clear().putString("existing_ce_key", "preserved").commit()
        }
        val deBacking = context.getSharedPreferences("${prefName}_de", Context.MODE_PRIVATE).apply {
            edit().clear().putBoolean("replace_stock", true).commit()
        }

        var unlocked = false
        val mockUm = mockk<android.os.UserManager>()
        every { mockUm.isUserUnlocked } answers { unlocked }

        val deContext = object : android.content.ContextWrapper(context) {
            override fun isDeviceProtectedStorage(): Boolean = true
            override fun getSharedPreferences(name: String?, mode: Int) = deBacking
        }
        val lockedAwareContext = object : android.content.ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun isDeviceProtectedStorage(): Boolean = false
            override fun createDeviceProtectedStorageContext(): Context = deContext
            override fun getSystemServiceName(serviceClass: Class<*>): String? {
                if (serviceClass == android.os.UserManager::class.java) {
                    return Context.USER_SERVICE
                }
                return super.getSystemServiceName(serviceClass)
            }
            override fun getSystemService(name: String): Any? {
                if (name == Context.USER_SERVICE) {
                    return mockUm
                }
                return super.getSystemService(name)
            }
            override fun getSharedPreferences(name: String?, mode: Int): android.content.SharedPreferences {
                if (!unlocked) {
                    throw IllegalStateException("SharedPreferences in credential encrypted storage are not available until after user is unlocked")
                }
                return ceBacking
            }
        }

        val prefs = DirectBootPrefs.open(lockedAwareContext, prefName)
        // 1. Read & write during Direct Boot (locked) must NOT throw IllegalStateException
        assertTrue(prefs.getBoolean("replace_stock", false))
        prefs.edit().putInt("locked_boot_page", 2).commit()
        assertEquals(2, prefs.getInt("locked_boot_page", 0))

        // 2. Unlock user -> locked-boot mutation merges into CE storage while preserving existing CE keys
        unlocked = true
        assertEquals(2, prefs.getInt("locked_boot_page", 0))
        assertEquals("preserved", prefs.getString("existing_ce_key", null))
        assertEquals(2, ceBacking.getInt("locked_boot_page", 0))
    }

    @Test
    fun `readSavedDisabledQuickTiles keeps at least one supported tile enabled on Retroid Pocket Duo`() {
        DeviceProfile.testOverride = DeviceProfile.RETROID_POCKET_DUO
        val supported = QuickSettingTileId.supportedEntries(DeviceProfile.RETROID_POCKET_DUO)
        // Disable all 22 supported Retroid tiles while leaving unsupported AYN-only tiles out of disabled set
        DirectBootPrefs.open(context, SystemSettingsRepository.PREFS_NAME).edit()
            .putString("disabled_quick_tiles", supported.joinToString(",") { it.key })
            .putString("known_quick_tiles", QuickSettingTileId.entries.joinToString(",") { it.key })
            .commit()

        val repo = SystemSettingsRepository(context)
        val activeSupported = supported.filter { it !in repo.disabledQuickTiles.value }
        assertTrue("Expected at least 1 supported tile active on Retroid Pocket Duo", activeSupported.isNotEmpty())
        repo.unregister()
    }

    @Test
    fun `setDisplayBrightnessPercent stages pendingBlankedBottomLinear while OLED bottom screen is blanked`() {
        DeviceProfile.testOverride = DeviceProfile.AYN_THOR
        var setBrightnessCalls = 0
        val helper = mockk<IBinder>(relaxed = true)
        every { helper.isBinderAlive } returns true
        every { helper.transact(any(), any(), any(), any()) } answers {
            val code = firstArg<Int>()
            val reply = thirdArg<Parcel?>()
            if (code == PrivilegedHelperMain.TRANSACTION_SET_BRIGHTNESS) {
                setBrightnessCalls++
            }
            if (reply != null) {
                when (code) {
                    PrivilegedHelperMain.TRANSACTION_GET_BRIGHTNESS -> {
                        reply.writeNoException()
                        reply.writeFloatArray(floatArrayOf(0.5f, 0.0f, 1.0f, 0.5f))
                    }
                    else -> reply.writeNoException()
                }
                reply.setDataPosition(0)
            }
            true
        }
        val field = PrivilegedBridge::class.java.getDeclaredField("helperBinder").apply { isAccessible = true }
        field.set(PrivilegedBridge, helper)

        val repo = SystemSettingsRepository(context)
        repo.setDualScreenDisplayMode(1) // Only Top Screen -> Bottom OLED display 4 is blanked
        setBrightnessCalls = 0

        repo.setDisplayBrightnessPercent(displayId = 4, percent = 80, temporary = false)
        assertEquals("Changing slider while OLED bottom screen is blanked must not wake display hardware", 0, setBrightnessCalls)
        val pending = repo.consumePendingBlankedBottomLinear()
        org.junit.Assert.assertNotNull(pending)
        assertEquals(0.8f, pending!!, 0.01f)
        org.junit.Assert.assertNull(repo.consumePendingBlankedBottomLinear())
        repo.unregister()
    }

    class FakeMegingiardThemeProvider : android.content.ContentProvider() {
        companion object {
            var syncedMode: String = "DARK_OLED"
            var syncedAccentArgb: Int = 0xFF26A69A.toInt()
        }

        override fun onCreate(): Boolean = true
        override fun query(
            uri: android.net.Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): android.database.Cursor {
            return android.database.MatrixCursor(arrayOf("theme_mode", "accent_color")).apply {
                addRow(arrayOf<Any?>(syncedMode, syncedAccentArgb))
            }
        }
        override fun getType(uri: android.net.Uri): String? = null
        override fun insert(uri: android.net.Uri, values: android.content.ContentValues?): android.net.Uri? = null
        override fun delete(uri: android.net.Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(
            uri: android.net.Uri,
            values: android.content.ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?
        ): Int = 0
    }

    @Test
    fun `setThemeMode SYNC_MEGINGIARD injects OS theme when provider values were already cached and flushes on focus loss`() {
        val syncedTealArgb = 0xFF26A69A.toInt()
        FakeMegingiardThemeProvider.syncedMode = "DARK_OLED"
        FakeMegingiardThemeProvider.syncedAccentArgb = syncedTealArgb
        val mgAppInfo = android.content.pm.ApplicationInfo().apply {
            packageName = "com.stormpanda.megingiard"
        }
        val providerInfo = android.content.pm.ProviderInfo().apply {
            name = FakeMegingiardThemeProvider::class.java.name
            authority = "com.stormpanda.megingiard.provider"
            packageName = "com.stormpanda.megingiard"
            applicationInfo = mgAppInfo
            exported = true
        }
        val pkgInfo = android.content.pm.PackageInfo().apply {
            packageName = "com.stormpanda.megingiard"
            applicationInfo = mgAppInfo
            providers = arrayOf(providerInfo)
        }
        org.robolectric.Shadows.shadowOf(context.packageManager).installPackage(pkgInfo)
        val provider = FakeMegingiardThemeProvider().apply { attachInfo(context, providerInfo) }
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(
            providerInfo.authority,
            provider
        )

        fun awaitCondition(timeoutMs: Long = 1500L, predicate: () -> Boolean) {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                if (predicate()) return
                Thread.sleep(15L)
            }
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            assertTrue("Timed out waiting for async condition", predicate())
        }

        val repo = SystemSettingsRepository(context)
        repo.setThemeMode(AppThemeOption.MEGINGIARD_DARK.id)
        repo.setCustomAccentArgb(0xFFCC0000.toInt())
        repo.setInjectOsTheme(true)
        repo.refreshAll()

        // Wait until Megingiard provider values are cached while still on MEGINGIARD_DARK
        awaitCondition {
            repo.isMegingiardProviderAvailable.value &&
                repo.syncedMegingiardOption.value == AppThemeOption.MEGINGIARD_DARK_OLED &&
                repo.syncedMegingiardAccentArgb.value == syncedTealArgb &&
                appliedOsThemes.isNotEmpty()
        }
        appliedOsThemes.clear()

        // 1. Inside MainActivity (focused): switch to SYNC_MEGINGIARD while provider values are already cached.
        //    OS injection must stay deferred while focused, then flush IMMEDIATELY (< 650ms) when focus is lost.
        val activityToken = 777
        repo.setSettingsUiActive(activityToken, active = true)
        repo.setThemeMode(AppThemeOption.SYNC_MEGINGIARD.id)
        Thread.sleep(60L)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertTrue("OS theme sync must remain deferred while MainActivity is focused", appliedOsThemes.isEmpty())

        // Simulate pulling down the notification shade immediately (< 650ms debounce window)
        repo.setSettingsUiActive(activityToken, active = false, flushIfInactive = true)
        awaitCondition { appliedOsThemes.isNotEmpty() }

        val (names1, colors1, json1) = appliedOsThemes.last()
        val colorMap1 = names1.indices.associate { names1[it] to colors1[it] }
        assertTrue("Expected synced Teal hex in injectedJson: $json1", json1.contains("26A69A"))
        assertEquals(syncedTealArgb, colorMap1["android:color/system_shade_active_dark"])

        // 2. Outside MainActivity (e.g. bottom-screen overlay dialog): switch to STOCK_DARK and back to
        //    SYNC_MEGINGIARD while cached provider values remain unchanged -> must still inject after debounce!
        repo.setThemeMode(AppThemeOption.STOCK_DARK.id)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(700L, java.util.concurrent.TimeUnit.MILLISECONDS)
        awaitCondition { appliedOsThemes.last().first.isEmpty() }
        appliedOsThemes.clear()

        repo.setThemeMode(AppThemeOption.SYNC_MEGINGIARD.id)
        // Give themeSyncExecutor a moment to complete and schedule the debounced sync, then advance looper
        Thread.sleep(80L)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(700L, java.util.concurrent.TimeUnit.MILLISECONDS)
        awaitCondition { appliedOsThemes.isNotEmpty() }

        val (names2, colors2, json2) = appliedOsThemes.last()
        val colorMap2 = names2.indices.associate { names2[it] to colors2[it] }
        assertTrue(json2.contains("26A69A"))
        assertEquals(syncedTealArgb, colorMap2["android:color/system_shade_active_dark"])

        repo.unregister()
    }

    @Test
    fun `screenCastState syncs on WIFI_DISPLAY_STATUS_CHANGED broadcast disconnects cleanly and migrates screen_cast disabled by default`() {
        // Simulate upgrading from a version prior to screen_cast whileWIFI was enabled by the user
        val legacyKnown = QuickSettingTileId.entries
            .filter { it != QuickSettingTileId.SCREEN_CAST }
        val legacyDisabled = legacyKnown
            .filter { !it.enabledByDefault && it != QuickSettingTileId.WIFI }
        DirectBootPrefs.open(context, SystemSettingsRepository.PREFS_NAME).edit()
            .putString("disabled_quick_tiles", legacyDisabled.joinToString(",") { it.key })
            .putString("known_quick_tiles", legacyKnown.joinToString(",") { it.key })
            .commit()

        val repo = SystemSettingsRepository(context).also { it.register() }
        fun awaitCastRefresh() {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            Thread.sleep(60L)
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
        }

        awaitCastRefresh()
        // User's enabled WIFI choice is preserved while newly introduced SCREEN_CAST defaults to disabled
        assertFalse(QuickSettingTileId.WIFI in repo.disabledQuickTiles.value)
        assertTrue(QuickSettingTileId.SCREEN_CAST in repo.disabledQuickTiles.value)
        assertTrue(QuickSettingTileId.SCREEN_CAST in repo.quickTileOrder.value)
        assertFalse(repo.screenCastState.value.isActiveOrConnecting)

        // Simulate Miracast connecting via WIFI_DISPLAY_STATUS_CHANGED broadcast (with real WifiDisplayStatus extra)
        val wfdStatusExtra = Class.forName("android.hardware.display.WifiDisplayStatus")
            .getDeclaredConstructor()
            .newInstance() as android.os.Parcelable
        fun buildWfdBroadcastIntent(): android.content.Intent =
            android.content.Intent(SystemSettingsRepository.ACTION_WIFI_DISPLAY_STATUS_CHANGED).apply {
                putExtra("android.hardware.display.extra.WIFI_DISPLAY_STATUS", wfdStatusExtra)
            }

        simulatedCastConnecting = true
        simulatedCastDeviceName = "Living Room TV"
        context.sendBroadcast(buildWfdBroadcastIntent())
        awaitCastRefresh()
        assertFalse(repo.screenCastState.value.isCasting)
        assertTrue(repo.screenCastState.value.isConnecting)
        assertEquals("Living Room TV", repo.screenCastState.value.deviceName)

        // Transition to connected
        simulatedCastConnecting = false
        simulatedCastActive = true
        context.sendBroadcast(buildWfdBroadcastIntent())
        awaitCastRefresh()
        assertTrue(repo.screenCastState.value.isCasting)
        assertFalse(repo.screenCastState.value.isConnecting)
        assertEquals("Living Room TV", repo.screenCastState.value.deviceName)

        // Disconnect clears state immediately, invokes helper disconnect, and suppresses 0ms bounce-back during settle window
        assertTrue(repo.disconnectScreenCast())
        assertEquals(1, disconnectCastCalls)
        assertFalse(repo.screenCastState.value.isActiveOrConnecting)
        assertEquals("", repo.screenCastState.value.deviceName)

        // Advance past the 350ms post-disconnect settle refresh and verify state remains clean
        org.robolectric.shadows.ShadowLooper.idleMainLooper(400L, java.util.concurrent.TimeUnit.MILLISECONDS)
        awaitCastRefresh()
        assertFalse(repo.screenCastState.value.isActiveOrConnecting)

        repo.unregister()
    }

    @Test
    fun `IME pin screen mode is preserved across lock unlock and stale stock clobber`() {
        var wmPinMode = 2
        var keyguardLocked = false
        val repo = SystemSettingsRepository(context).apply {
            pinScreenModeReaderOverride = { wmPinMode }
            pinScreenModeWriterOverride = { mode ->
                wmPinMode = mode
                true
            }
            isKeyguardLockedOverride = { keyguardLocked }
            bootCountReaderOverride = { 10 }
        }

        // Initial startup while unlocked records boot count & live pin mode
        repo.reconcileImePinModeOnStartup()
        assertEquals(2, wmPinMode)

        // Screen off -> stock drains stale ACTION_USER_PRESENT and clobbers pin mode to 0
        repo.captureImePinModeBeforePowerTransition()
        wmPinMode = 0
        repo.reassertImePinModeAfterScreenOffBroadcast()
        assertEquals("Post-SCREEN_OFF reassert must recover stock clobber", 2, wmPinMode)

        // Wake onto Keyguard -> temporarily resets to 0 for PIN/password entry on top screen
        keyguardLocked = true
        repo.handlePreScreenOnImePinMode()
        assertEquals(0, wmPinMode)
        repo.handlePostScreenOnImePinMode()
        assertEquals(0, wmPinMode)

        // Screen times out while still locked -> must NOT overwrite saved pin mode with 0
        repo.captureImePinModeBeforePowerTransition()
        repo.handlePreScreenOnImePinMode()
        assertEquals(0, wmPinMode)

        // Unlock -> restores pinned keyboard mode (2)
        keyguardLocked = false
        repo.handleUserPresentImePinMode()
        assertEquals(2, wmPinMode)

        // User manually unpins Gboard -> lock/unlock must keep it unpinned (0)
        wmPinMode = 0
        repo.captureImePinModeBeforePowerTransition()
        keyguardLocked = true
        repo.handlePreScreenOnImePinMode()
        keyguardLocked = false
        repo.handleUserPresentImePinMode()
        assertEquals(0, wmPinMode)

        repo.unregister()
    }

    @Test
    fun `IME pin screen mode survives reboot when stock zeroes it during locked boot`() {
        var wmPinMode = 2
        var keyguardLocked = false
        var bootCount = 15

        val beforeReboot = SystemSettingsRepository(context).apply {
            pinScreenModeReaderOverride = { wmPinMode }
            pinScreenModeWriterOverride = { mode ->
                wmPinMode = mode
                true
            }
            isKeyguardLockedOverride = { keyguardLocked }
            bootCountReaderOverride = { bootCount }
        }
        beforeReboot.reconcileImePinModeOnStartup()
        beforeReboot.captureImePinModeBeforePowerTransition(synchronous = true)
        beforeReboot.unregister()

        // Simulate reboot: BOOT_COUNT increments, device boots locked, and stock already zeroed pin mode
        bootCount = 16
        keyguardLocked = true
        wmPinMode = 0

        val afterReboot = SystemSettingsRepository(context).apply {
            pinScreenModeReaderOverride = { wmPinMode }
            pinScreenModeWriterOverride = { mode ->
                wmPinMode = mode
                true
            }
            isKeyguardLockedOverride = { keyguardLocked }
            bootCountReaderOverride = { bootCount }
        }
        afterReboot.reconcileImePinModeOnStartup()
        assertEquals("Pin mode must stay 0 while on lockscreen", 0, wmPinMode)

        // User unlocks -> restores pre-reboot pinned mode (2)
        keyguardLocked = false
        afterReboot.handleUserPresentImePinMode()
        assertEquals("Pin mode must be restored after reboot + unlock", 2, wmPinMode)

        // User unpins manually, then service restarts within the SAME boot -> must NOT re-pin
        wmPinMode = 0
        afterReboot.reconcileImePinModeOnStartup()
        assertEquals("Same-boot restart must not override manual unpin", 0, wmPinMode)

        afterReboot.unregister()
    }

    @Test
    fun `setDualScreenDisplayMode preserves and restores IME pin screen mode across single-screen transitions`() {
        var wmPinMode = 2
        val repo = SystemSettingsRepository(context).apply {
            pinScreenModeReaderOverride = { wmPinMode }
            pinScreenModeWriterOverride = { mode ->
                wmPinMode = mode
                true
            }
            isKeyguardLockedOverride = { false }
        }

        // Dual (0) -> Only Top (1) saves pin mode (2) and temporarily clears to 0
        repo.setDualScreenDisplayMode(1)
        assertEquals(0, wmPinMode)

        // Only Top (1) -> Only Bottom (2) must not clobber saved pin mode (2) with 0
        repo.setDualScreenDisplayMode(2)
        assertEquals(0, wmPinMode)

        // Returning to Dual (0) restores pin mode (2)
        repo.setDualScreenDisplayMode(0)
        assertEquals(2, wmPinMode)

        // Redundant setDualScreenDisplayMode(0) while already in Dual mode must not clear pin mode
        repo.setDualScreenDisplayMode(0)
        assertEquals(2, wmPinMode)

        repo.unregister()
    }

    @Test
    fun `screenshotTargetMode defaults to Ask Every Time, clamps out-of-range values, and persists across reloads`() {
        val repo = SystemSettingsRepository(context)
        assertEquals(SystemSettingsRepository.SCREENSHOT_TARGET_ASK, repo.screenshotTargetMode.value)

        repo.setScreenshotTargetMode(SystemSettingsRepository.SCREENSHOT_TARGET_TOP)
        assertEquals(SystemSettingsRepository.SCREENSHOT_TARGET_TOP, repo.screenshotTargetMode.value)

        repo.setScreenshotTargetMode(SystemSettingsRepository.SCREENSHOT_TARGET_BOTH)
        assertEquals(SystemSettingsRepository.SCREENSHOT_TARGET_BOTH, repo.screenshotTargetMode.value)

        // Clamping out-of-range inputs
        repo.setScreenshotTargetMode(99)
        assertEquals(SystemSettingsRepository.SCREENSHOT_TARGET_BOTH, repo.screenshotTargetMode.value)
        repo.setScreenshotTargetMode(-99)
        assertEquals(SystemSettingsRepository.SCREENSHOT_TARGET_ASK, repo.screenshotTargetMode.value)

        // Persists across reload
        repo.setScreenshotTargetMode(SystemSettingsRepository.SCREENSHOT_TARGET_BOTTOM)
        val reloaded = SystemSettingsRepository(context)
        assertEquals(SystemSettingsRepository.SCREENSHOT_TARGET_BOTTOM, reloaded.screenshotTargetMode.value)

        repo.unregister()
        reloaded.unregister()
    }

    @Test
    fun `screenshotCombineBoth defaults to false and persists across reloads`() {
        val repo = SystemSettingsRepository(context)
        assertFalse(repo.screenshotCombineBoth.value)

        repo.setScreenshotCombineBoth(true)
        assertTrue(repo.screenshotCombineBoth.value)

        val reloaded = SystemSettingsRepository(context)
        assertTrue(reloaded.screenshotCombineBoth.value)

        reloaded.setScreenshotCombineBoth(false)
        assertFalse(reloaded.screenshotCombineBoth.value)

        repo.unregister()
        reloaded.unregister()
    }

    @Test
    fun `broadcastIntentsEnabled and broadcastIntentsToastEnabled defaults and persistence`() {
        val repo = SystemSettingsRepository(context)
        assertFalse(repo.broadcastIntentsEnabled.value)
        assertTrue(repo.broadcastIntentsToastEnabled.value)

        repo.setBroadcastIntentsEnabled(true)
        repo.setBroadcastIntentsToastEnabled(false)
        assertTrue(repo.broadcastIntentsEnabled.value)
        assertFalse(repo.broadcastIntentsToastEnabled.value)

        val reloaded = SystemSettingsRepository(context)
        assertTrue(reloaded.broadcastIntentsEnabled.value)
        assertFalse(reloaded.broadcastIntentsToastEnabled.value)

        reloaded.setBroadcastIntentsEnabled(false)
        reloaded.setBroadcastIntentsToastEnabled(true)
        assertFalse(reloaded.broadcastIntentsEnabled.value)
        assertTrue(reloaded.broadcastIntentsToastEnabled.value)

        repo.unregister()
        reloaded.unregister()
    }

    @Test
    fun `hardwareButtonShortPressEnabled and hardwareButtonLongPressEnabled defaults and persistence`() {
        val repo = SystemSettingsRepository(context)
        assertTrue(repo.hardwareButtonShortPressEnabled.value)
        assertTrue(repo.hardwareButtonLongPressEnabled.value)

        repo.setHardwareButtonShortPressEnabled(false)
        repo.setHardwareButtonLongPressEnabled(false)
        assertFalse(repo.hardwareButtonShortPressEnabled.value)
        assertFalse(repo.hardwareButtonLongPressEnabled.value)

        val reloaded = SystemSettingsRepository(context)
        assertFalse(reloaded.hardwareButtonShortPressEnabled.value)
        assertFalse(reloaded.hardwareButtonLongPressEnabled.value)

        reloaded.setHardwareButtonShortPressEnabled(true)
        reloaded.setHardwareButtonLongPressEnabled(true)
        assertTrue(reloaded.hardwareButtonShortPressEnabled.value)
        assertTrue(reloaded.hardwareButtonLongPressEnabled.value)

        repo.unregister()
        reloaded.unregister()
    }

    @Test
    fun `setGamepadMouseMode updates state explicitly`() {
        val repo = SystemSettingsRepository(context)
        repo.setGamepadMouseMode(true)
        assertTrue(repo.gamepadMouseMode.value)
        repo.setGamepadMouseMode(false)
        assertFalse(repo.gamepadMouseMode.value)
        repo.unregister()
    }

    @Test
    fun `openClusterTuneProfilePicker checks install state top screen state overlay permission and launches service`() {
        val repo = SystemSettingsRepository(context)
        assertFalse(repo.isClusterTuneInstalled.value)
        assertEquals(ClusterTuneLaunchResult.NOT_INSTALLED, repo.openClusterTuneProfilePicker())

        // Register ClusterTune package in Robolectric PackageManager
        val pkgInfo = android.content.pm.PackageInfo().apply {
            packageName = SystemSettingsRepository.CLUSTER_TUNE_PACKAGE
            applicationInfo = android.content.pm.ApplicationInfo().apply {
                packageName = SystemSettingsRepository.CLUSTER_TUNE_PACKAGE
                enabled = true
            }
        }
        org.robolectric.Shadows.shadowOf(context.packageManager).installPackage(pkgInfo)
        assertTrue(repo.refreshClusterTuneInstalled())
        assertTrue(repo.isClusterTuneInstalled.value)

        // Mode 2 (Only Bottom) -> top screen is off
        repo.setDualScreenDisplayMode(2)
        assertEquals(ClusterTuneLaunchResult.TOP_SCREEN_OFF, repo.openClusterTuneProfilePicker())
        repo.setDualScreenDisplayMode(0)

        mockkObject(PServerClient)
        try {
            // Overlay permission denied -> OVERLAY_PERMISSION_DENIED
            every {
                PServerClient.exec(match { it.startsWith("appops get com.aure.clustertune SYSTEM_ALERT_WINDOW") }, true)
            } returns Result.success("Uid mode: SYSTEM_ALERT_WINDOW: default")
            assertEquals(
                ClusterTuneLaunchResult.OVERLAY_PERMISSION_DENIED,
                repo.openClusterTuneProfilePicker()
            )

            // Overlay permission allowed + flattened single-line pservice output -> OPENED
            every {
                PServerClient.exec(match { it.startsWith("appops get com.aure.clustertune SYSTEM_ALERT_WINDOW") }, true)
            } returns Result.success("Uid mode: SYSTEM_ALERT_WINDOW: allow ")
            every {
                PServerClient.exec(match { it.contains("com.aure.clustertune/.overlay.OverlayHostService") }, true)
            } returns Result.success("Starting service: Intent { act=com.aure.clustertune.overlay.SHOW_PROFILE_PICKER } __EXIT=0 ")
            assertEquals(ClusterTuneLaunchResult.OPENED, repo.openClusterTuneProfilePicker())

            // Single-line fgets output containing only "Starting service:" (without __EXIT marker) -> OPENED
            every {
                PServerClient.exec(match { it.contains("com.aure.clustertune/.overlay.OverlayHostService") }, true)
            } returns Result.success("Starting service: Intent { act=com.aure.clustertune.overlay.SHOW_PROFILE_PICKER }")
            assertEquals(ClusterTuneLaunchResult.OPENED, repo.openClusterTuneProfilePicker())

            // Service error output -> FAILED
            every {
                PServerClient.exec(match { it.contains("com.aure.clustertune/.overlay.OverlayHostService") }, true)
            } returns Result.success("Error: Not found; no service started. __EXIT=255 ")
            assertEquals(ClusterTuneLaunchResult.FAILED, repo.openClusterTuneProfilePicker())
        } finally {
            unmockkObject(PServerClient)
        }

        repo.unregister()
    }

    @Test
    fun `ACTION_OVERLAY_CHANGED triggers OS theme integrity reassert and ACTION_USER_UNLOCKED forces re-sync`() {
        fun awaitCondition(timeoutMs: Long = 1500L, predicate: () -> Boolean) {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                if (predicate()) return
                Thread.sleep(15L)
            }
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            assertTrue("Timed out waiting for async condition", predicate())
        }

        val repo = SystemSettingsRepository(context).also { it.register() }
        repo.setThemeMode(AppThemeOption.MEGINGIARD_DARK.id)
        repo.setCustomAccentArgb(0xFFCC0000.toInt())
        repo.setInjectOsTheme(true)
        awaitCondition { appliedOsThemes.isNotEmpty() && PrivilegedBridge.hasActiveOsThemeRequest() }
        appliedOsThemes.clear()
        reassertOsThemeCalls = 0

        // 1. While Settings UI is active, OVERLAY_CHANGED defers re-sync until Settings UI closes
        val uiToken = 4242
        repo.setSettingsUiActive(uiToken, active = true)
        val overlayIntent = android.content.Intent("android.intent.action.OVERLAY_CHANGED").apply {
            data = android.net.Uri.parse("package:android")
        }
        val overlayReceiverField = SystemSettingsRepository::class.java
            .getDeclaredField("overlayChangedReceiver").apply { isAccessible = true }
        val overlayReceiver = overlayReceiverField.get(repo) as android.content.BroadcastReceiver
        overlayReceiver.onReceive(context, overlayIntent)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(200L, java.util.concurrent.TimeUnit.MILLISECONDS)
        assertEquals(0, reassertOsThemeCalls)

        // Closing Settings UI flushes the deferred forced sync
        repo.setSettingsUiActive(uiToken, active = false, flushIfInactive = true)
        awaitCondition { appliedOsThemes.isNotEmpty() }
        appliedOsThemes.clear()

        // 2. When Settings UI is inactive, OVERLAY_CHANGED triggers TRANSACTION_REASSERT_OS_THEME_IF_NEEDED
        overlayReceiver.onReceive(context, overlayIntent)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(200L, java.util.concurrent.TimeUnit.MILLISECONDS)
        awaitCondition { reassertOsThemeCalls == 1 }

        // 3. ACTION_USER_UNLOCKED forces a fresh OS theme sync even when signature already matches
        val volumeReceiverField = SystemSettingsRepository::class.java
            .getDeclaredField("volumeReceiver").apply { isAccessible = true }
        val volumeReceiver = volumeReceiverField.get(repo) as android.content.BroadcastReceiver
        volumeReceiver.onReceive(context, android.content.Intent(android.content.Intent.ACTION_USER_UNLOCKED))
        awaitCondition { appliedOsThemes.isNotEmpty() }

        // 4. When injectOsTheme is false, OVERLAY_CHANGED is ignored
        repo.setInjectOsTheme(false)
        awaitCondition { !PrivilegedBridge.hasActiveOsThemeRequest() }
        reassertOsThemeCalls = 0
        overlayReceiver.onReceive(context, overlayIntent)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(200L, java.util.concurrent.TimeUnit.MILLISECONDS)
        Thread.sleep(50L)
        assertEquals(0, reassertOsThemeCalls)

        repo.unregister()
    }

    @Test
    fun `settings, cast, overlay, and package refreshes defer while non-interactive and flush on wake`() {
        fun awaitCondition(timeoutMs: Long = 1500L, predicate: () -> Boolean) {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                if (predicate()) return
                Thread.sleep(15L)
            }
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            assertTrue("Timed out waiting for async condition", predicate())
        }

        val repo = SystemSettingsRepository(context).also { it.register() }
        var interactive = false
        repo.isDeviceInteractiveOverride = { interactive }

        repo.setThemeMode(AppThemeOption.MEGINGIARD_DARK.id)
        repo.setCustomAccentArgb(0xFFCC0000.toInt())
        repo.setInjectOsTheme(true)
        awaitCondition { appliedOsThemes.isNotEmpty() && PrivilegedBridge.hasActiveOsThemeRequest() }
        appliedOsThemes.clear()
        reassertOsThemeCalls = 0

        val settingsObserverField = SystemSettingsRepository::class.java
            .getDeclaredField("settingsObserver").apply { isAccessible = true }
        val settingsObserver = settingsObserverField.get(repo) as android.database.ContentObserver
        val overlayReceiverField = SystemSettingsRepository::class.java
            .getDeclaredField("overlayChangedReceiver").apply { isAccessible = true }
        val overlayReceiver = overlayReceiverField.get(repo) as android.content.BroadcastReceiver
        val pkgReceiverField = SystemSettingsRepository::class.java
            .getDeclaredField("megingiardPackageReceiver").apply { isAccessible = true }
        val pkgReceiver = pkgReceiverField.get(repo) as android.content.BroadcastReceiver
        val scheduleCastMethod = SystemSettingsRepository::class.java
            .getDeclaredMethod("scheduleScreenCastStateRefresh", Long::class.javaPrimitiveType)
            .apply { isAccessible = true }

        fun getFlag(name: String): Boolean = SystemSettingsRepository::class.java
            .getDeclaredField(name).apply { isAccessible = true }.getBoolean(repo)

        // 1. Non-display-mode settings change is deferred while non-interactive
        val initialPerf = repo.performanceMode.value
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_PERFORMANCE_MODE, 2)
        settingsObserver.onChange(false, Settings.System.getUriFor(SystemSettingsRepository.KEY_PERFORMANCE_MODE))
        assertEquals(initialPerf, repo.performanceMode.value)
        assertTrue(getFlag("pendingSettingsRefreshOnWake"))

        // 2. Display-mode changes apply immediately even while non-interactive
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_DUAL_SCREEN_DISPLAY_MODE, 1)
        settingsObserver.onChange(false, Settings.System.getUriFor(SystemSettingsRepository.KEY_DUAL_SCREEN_DISPLAY_MODE))
        assertEquals(1, repo.dualScreenDisplayMode.value)

        // 3. Cast, OVERLAY_CHANGED, Megingiard, and ClusterTune refreshes defer while non-interactive
        scheduleCastMethod.invoke(repo, 0L)
        overlayReceiver.onReceive(
            context,
            android.content.Intent("android.intent.action.OVERLAY_CHANGED").apply {
                data = android.net.Uri.parse("package:android")
            }
        )
        pkgReceiver.onReceive(
            context,
            android.content.Intent(android.content.Intent.ACTION_PACKAGE_CHANGED).apply {
                data = android.net.Uri.parse("package:com.stormpanda.megingiard")
            }
        )
        pkgReceiver.onReceive(
            context,
            android.content.Intent(android.content.Intent.ACTION_PACKAGE_ADDED).apply {
                data = android.net.Uri.parse("package:${SystemSettingsRepository.CLUSTER_TUNE_PACKAGE}")
            }
        )
        org.robolectric.shadows.ShadowLooper.idleMainLooper(200L, java.util.concurrent.TimeUnit.MILLISECONDS)
        assertEquals(0, reassertOsThemeCalls)
        assertTrue(getFlag("pendingCastRefreshOnWake"))
        assertTrue(getFlag("pendingOsThemeCheckOnWake"))
        assertTrue(getFlag("pendingMegingiardRefreshOnWake"))
        assertTrue(getFlag("pendingClusterTuneRefreshOnWake"))

        // 4. Wake flush applies deferred refreshes and clears flags
        interactive = true
        repo.flushPendingWakeRefreshes()
        org.robolectric.shadows.ShadowLooper.idleMainLooper(200L, java.util.concurrent.TimeUnit.MILLISECONDS)
        assertEquals(2, repo.performanceMode.value)
        awaitCondition { reassertOsThemeCalls == 1 }
        assertFalse(getFlag("pendingSettingsRefreshOnWake"))
        assertFalse(getFlag("pendingCastRefreshOnWake"))
        assertFalse(getFlag("pendingOsThemeCheckOnWake"))
        assertFalse(getFlag("pendingMegingiardRefreshOnWake"))
        assertFalse(getFlag("pendingClusterTuneRefreshOnWake"))

        repo.isDeviceInteractiveOverride = null
        repo.unregister()
    }

    @Test
    fun `themeSyncExecutor and castStateExecutor allow core thread timeout`() {
        val repo = SystemSettingsRepository(context)
        val themeExecutor = SystemSettingsRepository::class.java
            .getDeclaredField("themeSyncExecutor").apply { isAccessible = true }
            .get(repo) as java.util.concurrent.ThreadPoolExecutor
        val castExecutor = SystemSettingsRepository::class.java
            .getDeclaredField("castStateExecutor").apply { isAccessible = true }
            .get(repo) as java.util.concurrent.ThreadPoolExecutor

        assertTrue(themeExecutor.allowsCoreThreadTimeOut())
        assertTrue(castExecutor.allowsCoreThreadTimeOut())
        repo.unregister()
    }

    @Test
    fun `toggleChargingSeparation switches 5V charging to 9V and restores 5V when disabled`() {
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_CHARGING_SEPARATION, 0)
        Settings.System.putInt(
            context.contentResolver,
            SystemSettingsRepository.KEY_CHARGING_LIMIT_POWER_LIMIT,
            SystemSettingsRepository.CHARGING_POWER_LIMIT_5V
        )
        val repo = SystemSettingsRepository(context)
        repo.register()

        // Enable Charging Separation -> switches 5V (1) to 9V (0)
        repo.toggleChargingSeparation()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertTrue(repo.chargingSeparation.value)
        assertEquals(
            1,
            Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_CHARGING_SEPARATION, -1)
        )
        assertEquals(
            SystemSettingsRepository.CHARGING_POWER_LIMIT_9V,
            Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_CHARGING_LIMIT_POWER_LIMIT, -1)
        )

        // Disable Charging Separation -> restores 5V (1)
        repo.toggleChargingSeparation()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertFalse(repo.chargingSeparation.value)
        assertEquals(
            0,
            Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_CHARGING_SEPARATION, -1)
        )
        assertEquals(
            SystemSettingsRepository.CHARGING_POWER_LIMIT_5V,
            Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_CHARGING_LIMIT_POWER_LIMIT, -1)
        )

        repo.unregister()
    }

    @Test
    fun `toggleChargingSeparation leaves charging power limit untouched when already 9V or unset`() {
        // Case 1: Explicitly 9V (0)
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_CHARGING_SEPARATION, 0)
        Settings.System.putInt(
            context.contentResolver,
            SystemSettingsRepository.KEY_CHARGING_LIMIT_POWER_LIMIT,
            SystemSettingsRepository.CHARGING_POWER_LIMIT_9V
        )
        val repo = SystemSettingsRepository(context)
        repo.register()

        repo.toggleChargingSeparation()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals(
            SystemSettingsRepository.CHARGING_POWER_LIMIT_9V,
            Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_CHARGING_LIMIT_POWER_LIMIT, -1)
        )

        repo.toggleChargingSeparation()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals(
            SystemSettingsRepository.CHARGING_POWER_LIMIT_9V,
            Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_CHARGING_LIMIT_POWER_LIMIT, -1)
        )
        repo.unregister()

        // Case 2: Key unset (default 9V, e.g. fresh Retroid Pocket Duo)
        Settings.System.putString(
            context.contentResolver,
            SystemSettingsRepository.KEY_CHARGING_LIMIT_POWER_LIMIT,
            null
        )
        val repoUnset = SystemSettingsRepository(context)
        repoUnset.register()

        repoUnset.toggleChargingSeparation()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals(
            null,
            Settings.System.getString(context.contentResolver, SystemSettingsRepository.KEY_CHARGING_LIMIT_POWER_LIMIT)
        )

        repoUnset.toggleChargingSeparation()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals(
            null,
            Settings.System.getString(context.contentResolver, SystemSettingsRepository.KEY_CHARGING_LIMIT_POWER_LIMIT)
        )
        repoUnset.unregister()
    }

    @Test
    fun `external charging separation ContentObserver toggles switch to 9V and restore 5V both interactive and screen-off`() {
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_CHARGING_SEPARATION, 0)
        Settings.System.putInt(
            context.contentResolver,
            SystemSettingsRepository.KEY_CHARGING_LIMIT_POWER_LIMIT,
            SystemSettingsRepository.CHARGING_POWER_LIMIT_5V
        )
        val repo = SystemSettingsRepository(context)
        var interactive = true
        repo.isDeviceInteractiveOverride = { interactive }
        repo.register()

        val sepUri = Settings.System.getUriFor(SystemSettingsRepository.KEY_CHARGING_SEPARATION)

        // Interactive external enable -> switches 5V -> 9V
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_CHARGING_SEPARATION, 1)
        context.contentResolver.notifyChange(sepUri, null)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertTrue(repo.chargingSeparation.value)
        assertEquals(
            SystemSettingsRepository.CHARGING_POWER_LIMIT_9V,
            Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_CHARGING_LIMIT_POWER_LIMIT, -1)
        )

        // Non-interactive (screen-off) external disable -> restores 5V immediately
        interactive = false
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_CHARGING_SEPARATION, 0)
        context.contentResolver.notifyChange(sepUri, null)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertFalse(repo.chargingSeparation.value)
        assertEquals(
            SystemSettingsRepository.CHARGING_POWER_LIMIT_5V,
            Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_CHARGING_LIMIT_POWER_LIMIT, -1)
        )

        // Non-interactive (screen-off) external enable -> switches 5V -> 9V immediately
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_CHARGING_SEPARATION, 1)
        context.contentResolver.notifyChange(sepUri, null)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertTrue(repo.chargingSeparation.value)
        assertEquals(
            SystemSettingsRepository.CHARGING_POWER_LIMIT_9V,
            Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_CHARGING_LIMIT_POWER_LIMIT, -1)
        )

        repo.isDeviceInteractiveOverride = null
        repo.unregister()
    }

    @Test
    fun `manual charging power limit change during active Charging Separation is respected and clears pending restore`() {
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_CHARGING_SEPARATION, 0)
        Settings.System.putInt(
            context.contentResolver,
            SystemSettingsRepository.KEY_CHARGING_LIMIT_POWER_LIMIT,
            SystemSettingsRepository.CHARGING_POWER_LIMIT_5V
        )
        val repo = SystemSettingsRepository(context)
        repo.register()

        val limitUri = Settings.System.getUriFor(SystemSettingsRepository.KEY_CHARGING_LIMIT_POWER_LIMIT)

        // 1. Enable Charging Separation -> switches 5V (1) -> 9V (0)
        repo.toggleChargingSeparation()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals(
            SystemSettingsRepository.CHARGING_POWER_LIMIT_9V,
            Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_CHARGING_LIMIT_POWER_LIMIT, -1)
        )

        // 2. User manually switches back to 5V (1) while Charging Separation is still ON
        Settings.System.putInt(
            context.contentResolver,
            SystemSettingsRepository.KEY_CHARGING_LIMIT_POWER_LIMIT,
            SystemSettingsRepository.CHARGING_POWER_LIMIT_5V
        )
        context.contentResolver.notifyChange(limitUri, null)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()

        // 3. Unrelated refreshAll() must NOT re-force 9V
        repo.refreshAll()
        assertEquals(
            SystemSettingsRepository.CHARGING_POWER_LIMIT_5V,
            Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_CHARGING_LIMIT_POWER_LIMIT, -1)
        )

        // 4. If user then manually switches to 9V (0) and disables Charging Separation,
        //    it stays 9V (pending restore to 5V was cleared).
        Settings.System.putInt(
            context.contentResolver,
            SystemSettingsRepository.KEY_CHARGING_LIMIT_POWER_LIMIT,
            SystemSettingsRepository.CHARGING_POWER_LIMIT_9V
        )
        context.contentResolver.notifyChange(limitUri, null)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()

        repo.toggleChargingSeparation()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertFalse(repo.chargingSeparation.value)
        assertEquals(
            SystemSettingsRepository.CHARGING_POWER_LIMIT_9V,
            Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_CHARGING_LIMIT_POWER_LIMIT, -1)
        )

        repo.unregister()
    }

    @Test
    fun `charging power limit restore persists across repository restart`() {
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_CHARGING_SEPARATION, 0)
        Settings.System.putInt(
            context.contentResolver,
            SystemSettingsRepository.KEY_CHARGING_LIMIT_POWER_LIMIT,
            SystemSettingsRepository.CHARGING_POWER_LIMIT_5V
        )
        val firstRepo = SystemSettingsRepository(context)
        firstRepo.register()

        // Enable Charging Separation -> switches 5V -> 9V and persists override in DirectBootPrefs
        firstRepo.toggleChargingSeparation()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals(
            SystemSettingsRepository.CHARGING_POWER_LIMIT_9V,
            Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_CHARGING_LIMIT_POWER_LIMIT, -1)
        )
        firstRepo.unregister()

        // Simulate process restart while Charging Separation was turned off externally before restart
        Settings.System.putInt(context.contentResolver, SystemSettingsRepository.KEY_CHARGING_SEPARATION, 0)
        val secondRepo = SystemSettingsRepository(context)
        secondRepo.register()
        assertFalse(secondRepo.chargingSeparation.value)
        assertEquals(
            SystemSettingsRepository.CHARGING_POWER_LIMIT_5V,
            Settings.System.getInt(context.contentResolver, SystemSettingsRepository.KEY_CHARGING_LIMIT_POWER_LIMIT, -1)
        )
        secondRepo.unregister()
    }

    @Test
    fun `overlay transparency and blur persist and clamp to configured bounds`() {
        val firstRepo = SystemSettingsRepository(context)
        assertEquals(0, firstRepo.overlayTransparencyPercent.value)
        assertEquals(0, firstRepo.overlayCardTransparencyPercent.value)
        assertEquals(
            SystemSettingsRepository.OVERLAY_BLUR_DEFAULT_PERCENT,
            firstRepo.overlayBlurPercent.value
        )
        assertEquals(0f, SystemSettingsRepository.resolveOverlayBlurInternalRadius(0), 0.0001f)
        assertEquals(30f, SystemSettingsRepository.resolveOverlayBlurInternalRadius(30), 0.0001f)
        assertEquals(50f, SystemSettingsRepository.resolveOverlayBlurInternalRadius(50), 0.0001f)
        assertEquals(100f, SystemSettingsRepository.resolveOverlayBlurInternalRadius(100), 0.0001f)

        firstRepo.setOverlayTransparencyPercent(150)
        firstRepo.setOverlayCardTransparencyPercent(180)
        firstRepo.setOverlayBlurPercent(999)
        assertEquals(
            SystemSettingsRepository.OVERLAY_TRANSPARENCY_MAX_PERCENT,
            firstRepo.overlayTransparencyPercent.value
        )
        assertEquals(
            SystemSettingsRepository.OVERLAY_CARD_TRANSPARENCY_MAX_PERCENT,
            firstRepo.overlayCardTransparencyPercent.value
        )
        assertEquals(
            SystemSettingsRepository.OVERLAY_BLUR_MAX_PERCENT,
            firstRepo.overlayBlurPercent.value
        )

        firstRepo.setOverlayTransparencyPercent(-10)
        firstRepo.setOverlayCardTransparencyPercent(-25)
        firstRepo.setOverlayBlurPercent(-5)
        assertEquals(0, firstRepo.overlayTransparencyPercent.value)
        assertEquals(0, firstRepo.overlayCardTransparencyPercent.value)
        assertEquals(0, firstRepo.overlayBlurPercent.value)

        firstRepo.setOverlayTransparencyPercent(55)
        firstRepo.setOverlayCardTransparencyPercent(28)
        firstRepo.setOverlayBlurPercent(63)

        val secondRepo = SystemSettingsRepository(context)
        assertEquals(55, secondRepo.overlayTransparencyPercent.value)
        assertEquals(28, secondRepo.overlayCardTransparencyPercent.value)
        assertEquals(63, secondRepo.overlayBlurPercent.value)

        // External SharedPreferences edits & refreshAll() resync and clamp all three overlay backdrop prefs
        secondRepo.register()
        val prefs = context.getSharedPreferences(SystemSettingsRepository.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putInt(SystemSettingsRepository.PREF_OVERLAY_TRANSPARENCY_PERCENT, 72)
            .putInt(SystemSettingsRepository.PREF_OVERLAY_CARD_TRANSPARENCY_PERCENT, 41)
            .putInt(SystemSettingsRepository.PREF_OVERLAY_BLUR_PERCENT, 84)
            .commit()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals(72, secondRepo.overlayTransparencyPercent.value)
        assertEquals(41, secondRepo.overlayCardTransparencyPercent.value)
        assertEquals(84, secondRepo.overlayBlurPercent.value)
        secondRepo.unregister()

        prefs.edit()
            .putInt(SystemSettingsRepository.PREF_OVERLAY_TRANSPARENCY_PERCENT, 140)
            .putInt(SystemSettingsRepository.PREF_OVERLAY_CARD_TRANSPARENCY_PERCENT, -15)
            .putInt(SystemSettingsRepository.PREF_OVERLAY_BLUR_PERCENT, 999)
            .commit()
        secondRepo.refreshAll(refreshDisplayBrightness = false, refreshMegingiardTheme = false)
        assertEquals(
            SystemSettingsRepository.OVERLAY_TRANSPARENCY_MAX_PERCENT,
            secondRepo.overlayTransparencyPercent.value
        )
        assertEquals(0, secondRepo.overlayCardTransparencyPercent.value)
        assertEquals(
            SystemSettingsRepository.OVERLAY_BLUR_MAX_PERCENT,
            secondRepo.overlayBlurPercent.value
        )
    }

    @Test
    fun `microphoneEnabled syncs with helper privacy state, toggles cleanly, and migrates disabled by default`() {
        // Simulate upgrading from a version prior to MICROPHONE while WIFI was enabled by user
        val legacyKnown = QuickSettingTileId.entries
            .filter { it != QuickSettingTileId.MICROPHONE }
        val legacyDisabled = legacyKnown
            .filter { !it.enabledByDefault && it != QuickSettingTileId.WIFI }
        DirectBootPrefs.open(context, SystemSettingsRepository.PREFS_NAME).edit()
            .putString("disabled_quick_tiles", legacyDisabled.joinToString(",") { it.key })
            .putString("known_quick_tiles", legacyKnown.joinToString(",") { it.key })
            .commit()

        simulatedMicMuted = true
        val repo = SystemSettingsRepository(context).also { it.register() }
        fun awaitMicExecutor() {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            Thread.sleep(60L)
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
        }

        awaitMicExecutor()
        // Migration keeps user's WIFI enabled while newly introduced MICROPHONE defaults to disabled
        assertFalse(QuickSettingTileId.WIFI in repo.disabledQuickTiles.value)
        assertTrue(QuickSettingTileId.MICROPHONE in repo.disabledQuickTiles.value)
        assertTrue(QuickSettingTileId.MICROPHONE in repo.quickTileOrder.value)
        // Initial refresh synced muted=true -> microphoneEnabled=false
        assertFalse(repo.microphoneEnabled.value)

        // Toggle microphone ON (privacy muted=false)
        repo.toggleMicrophone()
        assertTrue(repo.microphoneEnabled.value)
        awaitMicExecutor()
        assertEquals(listOf(false), micPrivacyWrites)
        assertFalse(simulatedMicMuted)

        // Explicit mute (microphoneEnabled=false -> privacy muted=true)
        repo.setMicrophoneEnabled(false)
        assertFalse(repo.microphoneEnabled.value)
        awaitMicExecutor()
        assertEquals(listOf(false, true), micPrivacyWrites)
        assertTrue(simulatedMicMuted)

        repo.unregister()
    }
}
