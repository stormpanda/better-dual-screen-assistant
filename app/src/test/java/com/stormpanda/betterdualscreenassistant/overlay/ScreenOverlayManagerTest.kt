package com.stormpanda.betterdualscreenassistant.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import com.stormpanda.betterdualscreenassistant.privileged.PrivilegedBridge
import com.stormpanda.betterdualscreenassistant.system.DeviceProfile
import com.stormpanda.betterdualscreenassistant.system.OverviewProxyClient
import com.stormpanda.betterdualscreenassistant.system.SystemSettingsRepository
import com.stormpanda.betterdualscreenassistant.system.TelemetryMonitor
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class ScreenOverlayManagerTest {

    private lateinit var context: Context
    private lateinit var mockRepository: SystemSettingsRepository
    private lateinit var mockTelemetryMonitor: TelemetryMonitor
    private lateinit var mockOverviewProxyClient: OverviewProxyClient

    @Before
    fun setUp() {
        PrivilegedBridge.resetForTesting()
        DeviceProfile.testOverride = null
        DeviceProfile.resetCacheForTesting()
        context = ApplicationProvider.getApplicationContext()
        mockRepository = mockk(relaxed = true)
        every { mockRepository.consumePendingBlankedTopLinear() } returns null
        every { mockRepository.consumePendingBlankedBottomLinear() } returns null
        mockTelemetryMonitor = mockk(relaxed = true)
        mockOverviewProxyClient = mockk(relaxed = true)
        mockkObject(PrivilegedBridge)
        every { PrivilegedBridge.getDisplayBrightnessInfo(any(), any()) } returns floatArrayOf(0.5f, 0f, 1f)
        every { PrivilegedBridge.setDisplayBrightness(any(), any(), any(), any()) } just runs
        every { PrivilegedBridge.setTopScreenBlanked(any(), any(), any()) } just runs
        every { PrivilegedBridge.setBottomScreenBlanked(any(), any(), any()) } just runs
        every { PrivilegedBridge.setBacklightPower(any(), any(), any()) } just runs
        every { PrivilegedBridge.updateSavedBrightness(any(), any()) } just runs
        every { PrivilegedBridge.setSystemProperty(any(), any()) } just runs
        every { PrivilegedBridge.setFpsTrackingActive(any()) } just runs
    }

    @After
    fun tearDown() {
        unmockkAll()
        PrivilegedBridge.resetForTesting()
        DeviceProfile.testOverride = null
        DeviceProfile.resetCacheForTesting()
    }

    @Test
    fun `createBlankOverlayLayoutParams never sets FLAG_LAYOUT_NO_LIMITS on Bottom Display 4`() {
        val manager = ScreenOverlayManager(
            context = context,
            repository = mockRepository,
            telemetryMonitor = mockTelemetryMonitor,
            overviewProxyClient = mockOverviewProxyClient
        )

        val method = ScreenOverlayManager::class.java.getDeclaredMethod(
            "createBlankOverlayLayoutParams",
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType
        ).apply {
            isAccessible = true
        }

        // Bottom Display (ID 4): MUST NOT include FLAG_LAYOUT_NO_LIMITS (prevents 1920px primary surface clipping bug)
        val bottomLp = method.invoke(
            manager,
            DeviceProfile.AYN_THOR.bottomDisplayId,
            1240,
            1080
        ) as WindowManager.LayoutParams
        assertEquals(
            0,
            bottomLp.flags and WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        )
        assertTrue((bottomLp.flags and WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN) != 0)
        assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, bottomLp.type)
        assertEquals(PixelFormat.TRANSLUCENT, bottomLp.format)
        assertEquals(Gravity.CENTER, bottomLp.gravity)
        assertEquals(0, bottomLp.fitInsetsTypes)

        // Top Display (ID 0): DOES include FLAG_LAYOUT_NO_LIMITS
        val topLp = method.invoke(
            manager,
            ScreenOverlayManager.TOP_DISPLAY_ID,
            1920,
            1080
        ) as WindowManager.LayoutParams
        assertTrue(
            (topLp.flags and WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS) != 0
        )
    }

    @Test
    fun `createAssistantOverlayLayoutParams matches stock TccServices fullscreen flags without NO_LIMITS`() {
        val manager = ScreenOverlayManager(
            context = context,
            repository = mockRepository,
            telemetryMonitor = mockTelemetryMonitor,
            overviewProxyClient = mockOverviewProxyClient
        )

        val thorLp = manager.createAssistantOverlayLayoutParams(
            width = 1240,
            height = 1080,
            useLocalFocusMode = true
        )
        assertEquals(1240, thorLp.width)
        assertEquals(1080, thorLp.height)
        assertEquals(0, thorLp.flags and WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
        @Suppress("DEPRECATION")
        assertTrue((thorLp.flags and WindowManager.LayoutParams.FLAG_FULLSCREEN) != 0)
        assertTrue((thorLp.flags and WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN) != 0)
        assertTrue((thorLp.flags and WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS) != 0)
        assertTrue((thorLp.flags and WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM) != 0)
        assertTrue((thorLp.flags and WindowManager.LayoutParams.FLAG_LOCAL_FOCUS_MODE) != 0)
        assertEquals(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING, thorLp.softInputMode)
        assertEquals(Gravity.CENTER, thorLp.gravity)
        assertEquals(0, thorLp.fitInsetsTypes)

        val duoLp = manager.createAssistantOverlayLayoutParams(
            width = 1280,
            height = 960,
            useLocalFocusMode = false
        )
        assertEquals(0, duoLp.flags and WindowManager.LayoutParams.FLAG_LOCAL_FOCUS_MODE)
        @Suppress("DEPRECATION")
        assertTrue((duoLp.flags and WindowManager.LayoutParams.FLAG_FULLSCREEN) != 0)
        assertEquals(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING, duoLp.softInputMode)
    }

    @Test
    fun `performToggleTouchLockWithToast toggles touch lock in repository`() {
        val manager = ScreenOverlayManager(
            context = context,
            repository = mockRepository,
            telemetryMonitor = mockTelemetryMonitor,
            overviewProxyClient = mockOverviewProxyClient
        )

        manager.performToggleTouchLockWithToast()
        ShadowLooper.idleMainLooper()
        verify(exactly = 1) { mockRepository.toggleTouchLock() }
    }

    @Test
    fun `isAssistantShowing isTopScreenBlanked and isBottomScreenBlanked default to false`() {
        val manager = ScreenOverlayManager(
            context = context,
            repository = mockRepository,
            telemetryMonitor = mockTelemetryMonitor,
            overviewProxyClient = mockOverviewProxyClient
        )

        assertFalse(manager.isAssistantShowing)
        assertFalse(manager.isTopScreenBlanked)
        assertFalse(manager.isBottomScreenBlanked)
    }

    @Test
    fun `applyDisplayModeOverlays updates top and bottom screen blanked states`() {
        every { mockRepository.topBrightness } returns MutableStateFlow(50)
        every { mockRepository.bottomBrightness } returns MutableStateFlow(50)

        val manager = ScreenOverlayManager(
            context = context,
            repository = mockRepository,
            telemetryMonitor = mockTelemetryMonitor,
            overviewProxyClient = mockOverviewProxyClient
        )

        // Mode 1: Only Top -> bottom screen blanked, top screen unblanked
        manager.applyDisplayModeOverlays(1)
        ShadowLooper.idleMainLooper()
        assertFalse(manager.isTopScreenBlanked)
        assertTrue(manager.isBottomScreenBlanked)
        verify { PrivilegedBridge.setBottomScreenBlanked(context, blank = true, showCoverWindow = false) }

        // Mode 2: Only Bottom -> top screen blanked, bottom screen unblanked
        manager.applyDisplayModeOverlays(2)
        ShadowLooper.idleMainLooper()
        assertTrue(manager.isTopScreenBlanked)
        assertFalse(manager.isBottomScreenBlanked)
        verify { PrivilegedBridge.setBottomScreenBlanked(context, blank = false, showCoverWindow = false) }
        verify { PrivilegedBridge.setTopScreenBlanked(context, blank = true, showCoverWindow = false) }

        // Mode 0: Dual Screen -> both unblanked
        manager.applyDisplayModeOverlays(0)
        ShadowLooper.idleMainLooper()
        assertFalse(manager.isTopScreenBlanked)
        assertFalse(manager.isBottomScreenBlanked)
        verify { PrivilegedBridge.setTopScreenBlanked(context, blank = false, showCoverWindow = false) }
    }

    @Test
    fun `wakeBottomScreen restores dual screen mode when mode is 1 or unblanks bottom screen`() {
        every { mockRepository.dualScreenDisplayMode } returns MutableStateFlow(1)
        val manager = ScreenOverlayManager(
            context = context,
            repository = mockRepository,
            telemetryMonitor = mockTelemetryMonitor,
            overviewProxyClient = mockOverviewProxyClient
        )

        manager.wakeBottomScreen()
        ShadowLooper.idleMainLooper()
        verify(exactly = 1) { mockRepository.setDualScreenDisplayMode(0) }
    }

    @Test
    fun `onDeviceScreenInteractiveChanged restores brightness on sleep and re-blanks on wake`() {
        every { mockRepository.topBrightness } returns MutableStateFlow(60)
        every { mockRepository.bottomBrightness } returns MutableStateFlow(60)

        val manager = ScreenOverlayManager(
            context = context,
            repository = mockRepository,
            telemetryMonitor = mockTelemetryMonitor,
            overviewProxyClient = mockOverviewProxyClient
        )

        // Blank bottom screen (Mode 1)
        manager.applyDisplayModeOverlays(1)
        ShadowLooper.idleMainLooper()
        assertTrue(manager.isBottomScreenBlanked)

        // Device goes non-interactive (screen sleep) -> restores saved bottom brightness (0.5f)
        manager.onDeviceScreenInteractiveChanged(false)
        ShadowLooper.idleMainLooper()
        verify { PrivilegedBridge.setDisplayBrightness(context, DeviceProfile.AYN_THOR.bottomDisplayId, 0.5f, false) }

        // Device wakes up (interactive) -> reapplies touch disable and sets blanked display brightness to -1.0f
        manager.onDeviceScreenInteractiveChanged(true)
        ShadowLooper.idleMainLooper()
        verify { mockRepository.reapplyTouchDisableForCurrentMode() }
        verify { PrivilegedBridge.setBottomScreenBlanked(context, blank = true, showCoverWindow = true) }
        verify { PrivilegedBridge.setDisplayBrightness(context, DeviceProfile.AYN_THOR.bottomDisplayId, -1.0f, false) }
    }

    @Test
    fun `performCleanMemoryWithToast invokes repository cleanMemory`() {
        every { mockRepository.cleanMemory() } returns (3 to "4.2 GB")
        val manager = ScreenOverlayManager(
            context = context,
            repository = mockRepository,
            telemetryMonitor = mockTelemetryMonitor,
            overviewProxyClient = mockOverviewProxyClient
        )

        manager.performCleanMemoryWithToast()
        ShadowLooper.idleMainLooper()
        verify(exactly = 1) { mockRepository.cleanMemory() }
    }

    @Test
    fun `performClearAllTasksWithToast invokes repository clearAllRecentTasks`() {
        every { mockRepository.clearAllRecentTasks() } returns 3
        val manager = ScreenOverlayManager(
            context = context,
            repository = mockRepository,
            telemetryMonitor = mockTelemetryMonitor,
            overviewProxyClient = mockOverviewProxyClient
        )

        manager.performClearAllTasksWithToast()
        ShadowLooper.idleMainLooper(300L, java.util.concurrent.TimeUnit.MILLISECONDS)
        verify(timeout = 1_500L, exactly = 1) { mockRepository.clearAllRecentTasks() }
    }

    @Test
    fun `Retroid Pocket Duo blanks via panel backlight sysfs without cover window or negative brightness`() {
        DeviceProfile.testOverride = DeviceProfile.RETROID_POCKET_DUO
        val manager = ScreenOverlayManager(
            context = context,
            repository = mockRepository,
            telemetryMonitor = mockTelemetryMonitor,
            overviewProxyClient = mockOverviewProxyClient
        )

        val method = ScreenOverlayManager::class.java.getDeclaredMethod(
            "createBlankOverlayLayoutParams",
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType
        ).apply { isAccessible = true }
        val retroidBottomLp = method.invoke(manager, 2, 1280, 960) as WindowManager.LayoutParams
        assertEquals(0, retroidBottomLp.flags and WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)

        // Mode 1: Only Top -> blanks panel 1 via sysfs, leaves panel 0 unblanked
        manager.applyDisplayModeOverlays(1)
        ShadowLooper.idleMainLooper()
        assertFalse(manager.isTopScreenBlanked)
        assertTrue(manager.isBottomScreenBlanked)
        verify { PrivilegedBridge.setBacklightPower(context, panelIndex = 1, blanked = true) }
        verify(exactly = 0) { PrivilegedBridge.setBottomScreenBlanked(any(), any(), any()) }
        verify(exactly = 0) { PrivilegedBridge.setDisplayBrightness(any(), any(), -1.0f, any()) }

        // Mode 2: Only Bottom -> blanks panel 0 via sysfs, unblanks panel 1
        manager.applyDisplayModeOverlays(2)
        ShadowLooper.idleMainLooper()
        assertTrue(manager.isTopScreenBlanked)
        assertFalse(manager.isBottomScreenBlanked)
        verify { PrivilegedBridge.setBacklightPower(context, panelIndex = 0, blanked = true) }
        verify { PrivilegedBridge.setBacklightPower(context, panelIndex = 1, blanked = false) }

        // Interactive wake re-asserts backlight power on blanked panel
        manager.onDeviceScreenInteractiveChanged(true)
        ShadowLooper.idleMainLooper()
        verify { mockRepository.reapplyTouchDisableForCurrentMode() }
        verify(atLeast = 2) { PrivilegedBridge.setBacklightPower(context, panelIndex = 0, blanked = true) }
    }

    @Test
    fun `addOverlayViewWithPrivilegeFallback uses 2021 when session installed and falls back to 2038 on error`() {
        val manager = ScreenOverlayManager(
            context = context,
            repository = mockRepository,
            telemetryMonitor = mockTelemetryMonitor,
            overviewProxyClient = mockOverviewProxyClient
        )
        val attachMethod = ScreenOverlayManager::class.java.getDeclaredMethod(
            "addOverlayViewWithPrivilegeFallback",
            WindowManager::class.java,
            android.view.View::class.java,
            WindowManager.LayoutParams::class.java
        ).apply { isAccessible = true }

        val dummyView = android.view.View(context)
        val lp = WindowManager.LayoutParams()
        val observedTypes = mutableListOf<Int>()
        var failOnPrivilegedType = false
        val mockWm = mockk<WindowManager>()
        every { mockWm.addView(any(), any()) } answers {
            val params = secondArg<WindowManager.LayoutParams>()
            observedTypes.add(params.type)
            if (failOnPrivilegedType && params.type == ScreenOverlayManager.PRIVILEGED_OVERLAY_WINDOW_TYPE) {
                throw SecurityException("Simulated privileged type rejection")
            }
        }

        // 1. Privileged window session installed -> attaches directly as 2021 (TYPE_BOOT_PROGRESS)
        every { PrivilegedBridge.installPrivilegedWindowSession() } returns true
        attachMethod.invoke(manager, mockWm, dummyView, lp)
        assertEquals(listOf(ScreenOverlayManager.PRIVILEGED_OVERLAY_WINDOW_TYPE), observedTypes)
        assertEquals(ScreenOverlayManager.PRIVILEGED_OVERLAY_WINDOW_TYPE, lp.type)

        // 2. Privileged window type throws -> falls back cleanly to TYPE_APPLICATION_OVERLAY (2038)
        observedTypes.clear()
        failOnPrivilegedType = true
        attachMethod.invoke(manager, mockWm, dummyView, lp)
        assertEquals(
            listOf(
                ScreenOverlayManager.PRIVILEGED_OVERLAY_WINDOW_TYPE,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            ),
            observedTypes
        )
        assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, lp.type)
    }

    @Test
    fun `useLocalFocusMode and cold-start Retroid backlight sync follow DeviceProfile invariants`() {
        val lpMethod = ScreenOverlayManager::class.java.getDeclaredMethod(
            "createBlankOverlayLayoutParams",
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType
        ).apply { isAccessible = true }

        // AYN Thor sets FLAG_LOCAL_FOCUS_MODE
        DeviceProfile.testOverride = DeviceProfile.AYN_THOR
        val aynManager = ScreenOverlayManager(context, mockRepository, mockTelemetryMonitor, mockOverviewProxyClient)
        val aynLp = lpMethod.invoke(aynManager, 4, 1240, 1080) as WindowManager.LayoutParams
        assertTrue((aynLp.flags and WindowManager.LayoutParams.FLAG_LOCAL_FOCUS_MODE) != 0)

        // Retroid Pocket Duo omits FLAG_LOCAL_FOCUS_MODE and syncs both panel backlights on cold-start Mode 0
        DeviceProfile.testOverride = DeviceProfile.RETROID_POCKET_DUO
        val duoManager = ScreenOverlayManager(context, mockRepository, mockTelemetryMonitor, mockOverviewProxyClient)
        val duoLp = lpMethod.invoke(duoManager, 2, 1280, 960) as WindowManager.LayoutParams
        assertEquals(0, duoLp.flags and WindowManager.LayoutParams.FLAG_LOCAL_FOCUS_MODE)

        duoManager.applyDisplayModeOverlays(0)
        ShadowLooper.idleMainLooper()
        verify(exactly = 1) { PrivilegedBridge.setBacklightPower(context, panelIndex = 0, blanked = false) }
        verify(exactly = 1) { PrivilegedBridge.setBacklightPower(context, panelIndex = 1, blanked = false) }
    }

    @Test
    fun `resolveCastSettingsTargetDisplayId targets Top Screen unless Only Bottom Screen mode is active`() {
        assertEquals(0, ScreenOverlayManager.resolveCastSettingsTargetDisplayId(dualScreenMode = 0, bottomDisplayId = 4))
        assertEquals(0, ScreenOverlayManager.resolveCastSettingsTargetDisplayId(dualScreenMode = 1, bottomDisplayId = 4))
        assertEquals(4, ScreenOverlayManager.resolveCastSettingsTargetDisplayId(dualScreenMode = 2, bottomDisplayId = 4))
        assertEquals(2, ScreenOverlayManager.resolveCastSettingsTargetDisplayId(dualScreenMode = 2, bottomDisplayId = 2))
    }

    @Test
    fun `openClusterTuneProfilePickerOnTopScreen skips launch when uninstalled or top screen is off`() {
        every { mockRepository.dualScreenDisplayMode } returns MutableStateFlow(0)
        every { mockRepository.refreshClusterTuneInstalled() } returns false
        val manager = ScreenOverlayManager(
            context = context,
            repository = mockRepository,
            telemetryMonitor = mockTelemetryMonitor,
            overviewProxyClient = mockOverviewProxyClient
        )

        manager.openClusterTuneProfilePickerOnTopScreen()
        ShadowLooper.idleMainLooper()
        verify(exactly = 0) { mockRepository.openClusterTuneProfilePicker() }

        every { mockRepository.refreshClusterTuneInstalled() } returns true
        every { mockRepository.dualScreenDisplayMode } returns MutableStateFlow(2)
        manager.openClusterTuneProfilePickerOnTopScreen()
        ShadowLooper.idleMainLooper()
        verify(exactly = 0) { mockRepository.openClusterTuneProfilePicker() }

        // When installed and top screen is on, launches ClusterTune without dismissing BDSA overlay
        val launched = java.util.concurrent.CountDownLatch(1)
        every { mockRepository.dualScreenDisplayMode } returns MutableStateFlow(0)
        every { mockRepository.openClusterTuneProfilePicker() } answers {
            launched.countDown()
            com.stormpanda.betterdualscreenassistant.system.ClusterTuneLaunchResult.OPENED
        }
        val showingField = ScreenOverlayManager::class.java.getDeclaredField("isAssistantShowing").apply {
            isAccessible = true
        }
        showingField.setBoolean(manager, true)

        manager.openClusterTuneProfilePickerOnTopScreen()
        assertTrue(launched.await(2, java.util.concurrent.TimeUnit.SECONDS))
        ShadowLooper.idleMainLooper()
        assertTrue("BDSA overlay should remain open when opening ClusterTune", manager.isAssistantShowing)
        verify(exactly = 1) { mockRepository.openClusterTuneProfilePicker() }
    }

    @Test
    fun `onDeviceScreenInteractiveChanged skips duplicate brightness restores until screen wakes again`() {
        DeviceProfile.testOverride = DeviceProfile.AYN_THOR
        every { mockRepository.consumePendingBlankedTopLinear() } returns null
        every { mockRepository.consumePendingBlankedBottomLinear() } returns null

        val manager = ScreenOverlayManager(
            context = context,
            repository = mockRepository,
            telemetryMonitor = mockTelemetryMonitor,
            overviewProxyClient = mockOverviewProxyClient
        )

        fun setField(name: String, value: Any?) {
            ScreenOverlayManager::class.java.getDeclaredField(name).apply {
                isAccessible = true
            }.set(manager, value)
        }

        setField("isTopScreenBlanked", true)
        setField("isBottomScreenBlanked", true)
        setField("savedTopBrightnessLinear", 0.35f)
        setField("savedBottomBrightnessLinear", 0.55f)

        // First screen-off restores both blanked displays once
        manager.onDeviceScreenInteractiveChanged(false)
        ShadowLooper.idleMainLooper()
        verify(exactly = 1) { PrivilegedBridge.setDisplayBrightness(context, 0, 0.35f, false) }
        verify(exactly = 1) { PrivilegedBridge.setDisplayBrightness(context, 4, 0.55f, false) }

        // Duplicate screen-off does NOT re-send brightness IPCs
        manager.onDeviceScreenInteractiveChanged(false)
        ShadowLooper.idleMainLooper()
        verify(exactly = 1) { PrivilegedBridge.setDisplayBrightness(context, 0, 0.35f, false) }
        verify(exactly = 1) { PrivilegedBridge.setDisplayBrightness(context, 4, 0.55f, false) }

        // Waking resets the sleep-restore guards so the next screen-off restores once more
        manager.onDeviceScreenInteractiveChanged(true)
        ShadowLooper.idleMainLooper()
        manager.onDeviceScreenInteractiveChanged(false)
        ShadowLooper.idleMainLooper()
        verify(exactly = 2) { PrivilegedBridge.setDisplayBrightness(context, 0, 0.35f, false) }
        verify(exactly = 2) { PrivilegedBridge.setDisplayBrightness(context, 4, 0.55f, false) }
    }

    @Test
    fun `screen off trims HWUI memory and clears PluginIconLoader cache`() {
        val manager = ScreenOverlayManager(
            context = context,
            repository = mockRepository,
            telemetryMonitor = mockTelemetryMonitor,
            overviewProxyClient = mockOverviewProxyClient
        )
        val trimmedLevels = mutableListOf<Int>()
        manager.trimHwuiMemoryOverride = { trimmedLevels.add(it) }

        val cacheField = com.stormpanda.betterdualscreenassistant.plugin.PluginIconLoader::class.java
            .getDeclaredField("cache").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val cache = cacheField.get(com.stormpanda.betterdualscreenassistant.plugin.PluginIconLoader) as android.util.LruCache<String, Any>
        val missingClass = Class.forName("com.stormpanda.betterdualscreenassistant.plugin.PluginIconLoader\$CachedIcon\$Missing")
        val missingInstance = missingClass.getField("INSTANCE").get(null)
        cache.put("com.example.plugin:1:123", missingInstance)
        assertTrue(com.stormpanda.betterdualscreenassistant.plugin.PluginIconLoader.isCached("com.example.plugin", 1L, 123))

        manager.onDeviceScreenInteractiveChanged(false)
        ShadowLooper.idleMainLooper()

        assertFalse(com.stormpanda.betterdualscreenassistant.plugin.PluginIconLoader.isCached("com.example.plugin", 1L, 123))
        assertEquals(listOf(android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN), trimmedLevels)
    }

    @Test
    fun `getDisplayContext and getWindowManagerForDisplay cache per display and invalidate on locale change`() {
        val manager = ScreenOverlayManager(
            context = context,
            repository = mockRepository,
            telemetryMonitor = mockTelemetryMonitor,
            overviewProxyClient = mockOverviewProxyClient
        )
        val getDisplayContextMethod = ScreenOverlayManager::class.java
            .getDeclaredMethod("getDisplayContext", Int::class.javaPrimitiveType)
            .apply { isAccessible = true }
        val getWindowManagerMethod = ScreenOverlayManager::class.java
            .getDeclaredMethod("getWindowManagerForDisplay", Int::class.javaPrimitiveType)
            .apply { isAccessible = true }

        val ctx1 = getDisplayContextMethod.invoke(manager, 0) as Context
        val ctx2 = getDisplayContextMethod.invoke(manager, 0) as Context
        val wm1 = getWindowManagerMethod.invoke(manager, 0) as WindowManager
        val wm2 = getWindowManagerMethod.invoke(manager, 0) as WindowManager
        assertTrue(ctx1 === ctx2)
        assertTrue(wm1 === wm2)

        manager.onLocaleChanged()
        ShadowLooper.idleMainLooper()

        val ctxAfterLocale = getDisplayContextMethod.invoke(manager, 0) as Context
        val wmAfterLocale = getWindowManagerMethod.invoke(manager, 0) as WindowManager
        assertFalse(ctx1 === ctxAfterLocale)
        assertFalse(wm1 === wmAfterLocale)
    }

    @Test
    fun `computeEffectiveBlurBehindRadiusPx returns zero when opaque or blur is zero and scales 0 to 100 per display`() {
        assertEquals(
            0,
            ScreenOverlayManager.computeEffectiveBlurBehindRadiusPx(
                transparencyPercent = 0,
                blurPercent = 100,
                widthPx = 1240,
                heightPx = 1080
            )
        )
        // AYN Thor 1240x1080 -> 1.5x normalized density (0% -> 0px, 30% -> 45px, 50% -> 75px, 100% -> 150px)
        assertEquals(
            0,
            ScreenOverlayManager.computeEffectiveBlurBehindRadiusPx(
                transparencyPercent = 50,
                blurPercent = 0,
                widthPx = 1240,
                heightPx = 1080
            )
        )
        assertEquals(
            45,
            ScreenOverlayManager.computeEffectiveBlurBehindRadiusPx(
                transparencyPercent = 50,
                blurPercent = 30,
                widthPx = 1240,
                heightPx = 1080
            )
        )
        assertEquals(
            75,
            ScreenOverlayManager.computeEffectiveBlurBehindRadiusPx(
                transparencyPercent = 50,
                blurPercent = 50,
                widthPx = 1240,
                heightPx = 1080
            )
        )
        assertEquals(
            150,
            ScreenOverlayManager.computeEffectiveBlurBehindRadiusPx(
                transparencyPercent = 50,
                blurPercent = 999,
                widthPx = 1240,
                heightPx = 1080
            )
        )
        // Retroid Pocket Duo 1280x960 -> 4/3x normalized density (0% -> 0px, 30% -> 40px, 50% -> 67px, 100% -> 133px)
        assertEquals(
            0,
            ScreenOverlayManager.computeEffectiveBlurBehindRadiusPx(
                transparencyPercent = 40,
                blurPercent = 0,
                widthPx = 1280,
                heightPx = 960
            )
        )
        assertEquals(
            40,
            ScreenOverlayManager.computeEffectiveBlurBehindRadiusPx(
                transparencyPercent = 40,
                blurPercent = 30,
                widthPx = 1280,
                heightPx = 960
            )
        )
        assertEquals(
            67,
            ScreenOverlayManager.computeEffectiveBlurBehindRadiusPx(
                transparencyPercent = 40,
                blurPercent = 50,
                widthPx = 1280,
                heightPx = 960
            )
        )
        assertEquals(
            133,
            ScreenOverlayManager.computeEffectiveBlurBehindRadiusPx(
                transparencyPercent = 40,
                blurPercent = 100,
                widthPx = 1280,
                heightPx = 960
            )
        )
    }

    @Test
    fun `createAssistantOverlayLayoutParams toggles FLAG_BLUR_BEHIND and keep-alive FLAG_DIM_BEHIND without NO_LIMITS`() {
        val manager = ScreenOverlayManager(
            context = context,
            repository = mockRepository,
            telemetryMonitor = mockTelemetryMonitor,
            overviewProxyClient = mockOverviewProxyClient
        )

        val noBlurLp = manager.createAssistantOverlayLayoutParams(
            width = 1240,
            height = 1080,
            useLocalFocusMode = true,
            blurBehindRadiusPx = 0
        )
        assertEquals(0, noBlurLp.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        assertEquals(0, noBlurLp.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        assertEquals(0f, noBlurLp.dimAmount, 0.0001f)
        assertEquals(0, noBlurLp.flags and WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
        assertEquals(0, noBlurLp.blurBehindRadius)

        val blurredLp = manager.createAssistantOverlayLayoutParams(
            width = 1240,
            height = 1080,
            useLocalFocusMode = true,
            blurBehindRadiusPx = 36
        )
        assertTrue((blurredLp.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND) != 0)
        assertTrue((blurredLp.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0)
        assertEquals(ScreenOverlayManager.BLUR_KEEP_ALIVE_DIM_AMOUNT, blurredLp.dimAmount, 0.0001f)
        assertEquals(0, blurredLp.flags and WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
        assertEquals(36, blurredLp.blurBehindRadius)

        // Enter animation frame 0: attaches keep-alive blur layer at 0px before ramping up
        val enterStartLp = manager.createAssistantOverlayLayoutParams(
            width = 1240,
            height = 1080,
            useLocalFocusMode = true,
            blurBehindRadiusPx = 0,
            keepBlurLayerAttachedWhenZero = true
        )
        assertTrue((enterStartLp.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND) != 0)
        assertTrue((enterStartLp.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0)
        assertEquals(ScreenOverlayManager.BLUR_KEEP_ALIVE_DIM_AMOUNT, enterStartLp.dimAmount, 0.0001f)
        assertEquals(0, enterStartLp.blurBehindRadius)

        // Frame-0 dismissal clears keep-alive blur/dim flags even though blurBehindRadius is still 0
        assertTrue(
            ScreenOverlayManager.applyAssistantBlurLayoutParams(
                lp = enterStartLp,
                blurBehindRadiusPx = 0,
                keepBlurLayerAttachedWhenZero = false
            )
        )
        assertEquals(0, enterStartLp.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        assertEquals(0, enterStartLp.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        assertEquals(0f, enterStartLp.dimAmount, 0.0001f)
    }

    @Test
    fun `updateAssistantOverlayBackdrop updates active overlay layout params cancels blur animation and skips redundant updates`() {
        DeviceProfile.testOverride = DeviceProfile.AYN_THOR
        val manager = ScreenOverlayManager(
            context = context,
            repository = mockRepository,
            telemetryMonitor = mockTelemetryMonitor,
            overviewProxyClient = mockOverviewProxyClient
        )

        val mockWm = mockk<WindowManager>(relaxed = true)
        val dummyView = androidx.compose.ui.platform.ComposeView(context)
        val lp = manager.createAssistantOverlayLayoutParams(
            width = 1240,
            height = 1080,
            useLocalFocusMode = true,
            blurBehindRadiusPx = 0
        )

        fun setField(name: String, value: Any?) {
            ScreenOverlayManager::class.java.getDeclaredField(name).apply {
                isAccessible = true
            }.set(manager, value)
        }
        @Suppress("UNCHECKED_CAST")
        val wmCache = ScreenOverlayManager::class.java.getDeclaredField("windowManagerCache").apply {
            isAccessible = true
        }.get(manager) as MutableMap<Int, WindowManager>
        wmCache[DeviceProfile.AYN_THOR.bottomDisplayId] = mockWm
        val localeField = ScreenOverlayManager::class.java.getDeclaredField("cachedLocaleTags").apply {
            isAccessible = true
        }
        localeField.set(manager, context.resources.configuration.locales.toLanguageTags())
        val mockAnim = mockk<android.animation.ValueAnimator>(relaxed = true)
        setField("assistantView", dummyView)
        setField("assistantLayoutParams", lp)
        setField("assistantBlurAnimator", mockAnim)
        setField("isAssistantShowing", true)

        // Enable 50% transparency + 50% blur (internal 50) -> 75px on Thor (1.5x) with keep-alive dim
        manager.updateAssistantOverlayBackdrop(transparencyPercent = 50, blurPercent = 50)
        ShadowLooper.idleMainLooper()
        verify(exactly = 1) { mockAnim.cancel() }
        assertTrue((lp.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND) != 0)
        assertTrue((lp.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0)
        assertEquals(ScreenOverlayManager.BLUR_KEEP_ALIVE_DIM_AMOUNT, lp.dimAmount, 0.0001f)
        assertEquals(75, lp.blurBehindRadius)
        verify(exactly = 1) { mockWm.updateViewLayout(dummyView, lp) }

        // Identical effective blur -> no redundant updateViewLayout
        manager.updateAssistantOverlayBackdrop(transparencyPercent = 60, blurPercent = 50)
        ShadowLooper.idleMainLooper()
        verify(exactly = 1) { mockWm.updateViewLayout(dummyView, lp) }

        // Setting blur to 0% clears FLAG_BLUR_BEHIND & FLAG_DIM_BEHIND even while transparent
        manager.updateAssistantOverlayBackdrop(transparencyPercent = 50, blurPercent = 0)
        ShadowLooper.idleMainLooper()
        assertEquals(0, lp.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        assertEquals(0, lp.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        assertEquals(0f, lp.dimAmount, 0.0001f)
        assertEquals(0, lp.blurBehindRadius)
        verify(exactly = 2) { mockWm.updateViewLayout(dummyView, lp) }

        // Re-enable blur and then return to 0% transparency -> also clears blur and dim
        manager.updateAssistantOverlayBackdrop(transparencyPercent = 50, blurPercent = 30)
        ShadowLooper.idleMainLooper()
        assertEquals(45, lp.blurBehindRadius)
        verify(exactly = 3) { mockWm.updateViewLayout(dummyView, lp) }

        manager.updateAssistantOverlayBackdrop(transparencyPercent = 0, blurPercent = 30)
        ShadowLooper.idleMainLooper()
        assertEquals(0, lp.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        assertEquals(0, lp.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        assertEquals(0f, lp.dimAmount, 0.0001f)
        assertEquals(0, lp.blurBehindRadius)
        verify(exactly = 4) { mockWm.updateViewLayout(dummyView, lp) }
    }
}
