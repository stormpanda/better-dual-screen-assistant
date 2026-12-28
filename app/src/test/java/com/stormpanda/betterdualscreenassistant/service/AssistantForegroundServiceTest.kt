package com.stormpanda.betterdualscreenassistant.service

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.Choreographer
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.WindowRecomposerFactory
import androidx.compose.ui.platform.WindowRecomposerPolicy
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.core.os.HandlerCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.coroutines.ContinuationInterceptor
import com.stormpanda.betterdualscreenassistant.MainActivity
import com.stormpanda.betterdualscreenassistant.overlay.ScreenOverlayManager
import com.stormpanda.betterdualscreenassistant.privileged.PServerClient
import com.stormpanda.betterdualscreenassistant.privileged.PrivilegedBridge
import com.stormpanda.betterdualscreenassistant.system.DeviceProfile
import com.stormpanda.betterdualscreenassistant.system.MappingServiceClient
import com.stormpanda.betterdualscreenassistant.system.ScreenRecordingState
import com.stormpanda.betterdualscreenassistant.system.SystemSettingsRepository
import com.stormpanda.megingiard.update.UpdateManager
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-xhdpi")
class AssistantForegroundServiceTest {

    private lateinit var context: Context
    private lateinit var service: AssistantForegroundService
    private lateinit var mockOverlayManager: ScreenOverlayManager
    private lateinit var mockRepository: SystemSettingsRepository
    private lateinit var mockMappingClient: MappingServiceClient
    private val displayModeFlow = MutableStateFlow(0)
    private val hwShortPressEnabledFlow = MutableStateFlow(true)
    private val hwLongPressEnabledFlow = MutableStateFlow(true)

    @Before
    fun setUp() {
        DeviceProfile.testOverride = null
        DeviceProfile.resetCacheForTesting()
        displayModeFlow.value = 0
        hwShortPressEnabledFlow.value = true
        hwLongPressEnabledFlow.value = true
        context = ApplicationProvider.getApplicationContext()
        PServerClient.setReplaceStockPreferred(context, true)

        service = AssistantForegroundService()
        val attachMethod = ContextWrapper::class.java.getDeclaredMethod(
            "attachBaseContext",
            Context::class.java
        ).apply { isAccessible = true }
        attachMethod.invoke(service, context)

        mockOverlayManager = mockk(relaxed = true)
        mockRepository = mockk(relaxed = true)
        mockMappingClient = mockk(relaxed = true)

        every { mockRepository.dualScreenDisplayMode } returns displayModeFlow
        every { mockRepository.hardwareButtonShortPressEnabled } returns hwShortPressEnabledFlow
        every { mockRepository.hardwareButtonLongPressEnabled } returns hwLongPressEnabledFlow
        every { mockOverlayManager.isBottomScreenBlanked } returns false

        setServiceField("overlayManager", mockOverlayManager)
        setServiceField("repository", mockRepository)
        setServiceField("mappingServiceClient", mockMappingClient)
    }

    @After
    fun tearDown() {
        val scopeField = AssistantForegroundService::class.java.getDeclaredField("serviceScope").apply {
            isAccessible = true
        }
        (scopeField.get(service) as? CoroutineScope)?.cancel()
        DeviceProfile.testOverride = null
        DeviceProfile.resetCacheForTesting()
        val instanceField = AssistantForegroundService::class.java.getDeclaredField("instance").apply {
            isAccessible = true
        }
        instanceField.set(null, null)
        service.isDeviceInteractiveOverride = null
    }

    private fun setServiceField(name: String, value: Any?) {
        val field = AssistantForegroundService::class.java.getDeclaredField(name).apply {
            isAccessible = true
        }
        field.set(service, value)
    }

    private fun getBooleanField(name: String): Boolean {
        val field = AssistantForegroundService::class.java.getDeclaredField(name).apply {
            isAccessible = true
        }
        return field.getBoolean(service)
    }

    @Test
    fun `initial key down without long press is a strict no-op`() {
        service.handleTccButtonEvent(keyActionDown = true, isLongPress = false)

        assertFalse(getBooleanField("longPressConsumed"))
        verify(exactly = 0) { mockOverlayManager.toggleAssistantOverlay() }
        verify(exactly = 0) { mockOverlayManager.hideAssistantOverlay(any()) }
        verify(exactly = 0) { mockRepository.setDualScreenDisplayMode(any()) }
    }

    @Test
    fun `long press blanks bottom screen hides overlay and subsequent key up is consumed`() {
        // 1. Long press while key is down
        service.handleTccButtonEvent(keyActionDown = true, isLongPress = true)

        assertTrue(getBooleanField("longPressConsumed"))
        verify(exactly = 1) { mockOverlayManager.hideAssistantOverlay(immediate = true) }
        verify(exactly = 1) { mockRepository.setDualScreenDisplayMode(1) }

        // 2. Subsequent key up after long press must reset flag and neither wake screen nor toggle overlay
        displayModeFlow.value = 1
        service.handleTccButtonEvent(keyActionDown = false, isLongPress = false)

        assertFalse(getBooleanField("longPressConsumed"))
        verify(exactly = 0) { mockOverlayManager.wakeBottomScreen() }
        verify(exactly = 0) { mockOverlayManager.toggleAssistantOverlay() }
        verify(exactly = 0) { mockRepository.setDualScreenDisplayMode(0) }
    }

    @Test
    fun `short press key up wakes bottom screen when display mode is 1 or bottom screen is blanked`() {
        displayModeFlow.value = 1

        service.handleTccButtonEvent(keyActionDown = true, isLongPress = false)
        service.handleTccButtonEvent(keyActionDown = false, isLongPress = false)

        verify(exactly = 1) { mockOverlayManager.wakeBottomScreen() }
        verify(exactly = 0) { mockOverlayManager.toggleAssistantOverlay() }
    }

    @Test
    fun `short press key up toggles overlay in dual screen mode and enforces 200ms debounce`() {
        displayModeFlow.value = 0
        every { mockOverlayManager.isBottomScreenBlanked } returns false
        setServiceField("lastTccToggleElapsedMs", -1000L)

        // First short press -> toggles overlay
        service.handleTccButtonEvent(keyActionDown = true, isLongPress = false)
        service.handleTccButtonEvent(keyActionDown = false, isLongPress = false)
        verify(exactly = 1) { mockOverlayManager.toggleAssistantOverlay() }

        // Immediate second key-up within 200ms debounce window -> ignored
        service.handleTccButtonEvent(keyActionDown = false, isLongPress = false)
        verify(exactly = 1) { mockOverlayManager.toggleAssistantOverlay() }

        // Reset lastTccToggleElapsedMs past 200ms window -> toggles again
        setServiceField("lastTccToggleElapsedMs", -1000L)
        service.handleTccButtonEvent(keyActionDown = false, isLongPress = false)
        verify(exactly = 2) { mockOverlayManager.toggleAssistantOverlay() }
    }

    @Test
    fun `disabled short press ignores overlay toggle and bottom screen wake on both devices`() {
        hwShortPressEnabledFlow.value = false
        setServiceField("lastTccToggleElapsedMs", -1000L)

        listOf(DeviceProfile.AYN_THOR, DeviceProfile.RETROID_POCKET_DUO).forEach { profile ->
            DeviceProfile.testOverride = profile

            // Dual screen mode: short press must not toggle overlay
            displayModeFlow.value = 0
            every { mockOverlayManager.isBottomScreenBlanked } returns false
            service.handleTccButtonEvent(keyActionDown = true, isLongPress = false)
            service.handleTccButtonEvent(keyActionDown = false, isLongPress = false)

            // Bottom blanked: short press must not wake bottom screen
            displayModeFlow.value = 1
            every { mockOverlayManager.isBottomScreenBlanked } returns true
            service.handleTccButtonEvent(keyActionDown = true, isLongPress = false)
            service.handleTccButtonEvent(keyActionDown = false, isLongPress = false)
        }

        verify(exactly = 0) { mockOverlayManager.toggleAssistantOverlay() }
        verify(exactly = 0) { mockOverlayManager.wakeBottomScreen() }
    }

    @Test
    fun `disabled long press ignores blank or toggle and consumes release so short press does not fire`() {
        hwShortPressEnabledFlow.value = true
        hwLongPressEnabledFlow.value = false
        setServiceField("lastTccToggleElapsedMs", -1000L)

        listOf(DeviceProfile.AYN_THOR, DeviceProfile.RETROID_POCKET_DUO).forEach { profile ->
            DeviceProfile.testOverride = profile
            displayModeFlow.value = 0
            every { mockOverlayManager.isBottomScreenBlanked } returns false

            service.handleTccButtonEvent(keyActionDown = true, isLongPress = false)
            service.handleTccButtonEvent(keyActionDown = true, isLongPress = true)
            assertTrue(getBooleanField("longPressConsumed"))

            service.handleTccButtonEvent(keyActionDown = false, isLongPress = false)
            assertFalse(getBooleanField("longPressConsumed"))
        }

        verify(exactly = 0) { mockOverlayManager.hideAssistantOverlay(any()) }
        verify(exactly = 0) { mockRepository.setDualScreenDisplayMode(any()) }
        verify(exactly = 0) { mockOverlayManager.wakeBottomScreen() }
        verify(exactly = 0) { mockOverlayManager.toggleAssistantOverlay() }
    }

    @Test
    fun `Retroid with short press disabled and long press enabled still toggles bottom screen off and on`() {
        DeviceProfile.testOverride = DeviceProfile.RETROID_POCKET_DUO
        hwShortPressEnabledFlow.value = false
        hwLongPressEnabledFlow.value = true
        displayModeFlow.value = 0
        every { mockOverlayManager.isBottomScreenBlanked } returns false

        // Long press blanks bottom screen
        service.handleTccButtonEvent(keyActionDown = true, isLongPress = true)
        service.handleTccButtonEvent(keyActionDown = false, isLongPress = false)
        verify(exactly = 1) { mockOverlayManager.hideAssistantOverlay(immediate = true) }
        verify(exactly = 1) { mockRepository.setDualScreenDisplayMode(1) }

        // Second long press wakes bottom screen
        displayModeFlow.value = 1
        every { mockOverlayManager.isBottomScreenBlanked } returns true
        service.handleTccButtonEvent(keyActionDown = true, isLongPress = true)
        service.handleTccButtonEvent(keyActionDown = false, isLongPress = false)
        verify(exactly = 1) { mockOverlayManager.wakeBottomScreen() }
    }

    @Test
    fun `both hardware gestures disabled ignores both short and long press cleanly`() {
        hwShortPressEnabledFlow.value = false
        hwLongPressEnabledFlow.value = false
        setServiceField("lastTccToggleElapsedMs", -1000L)

        listOf(DeviceProfile.AYN_THOR, DeviceProfile.RETROID_POCKET_DUO).forEach { profile ->
            DeviceProfile.testOverride = profile
            displayModeFlow.value = 0
            every { mockOverlayManager.isBottomScreenBlanked } returns false

            service.handleTccButtonEvent(keyActionDown = true, isLongPress = false)
            service.handleTccButtonEvent(keyActionDown = false, isLongPress = false)

            service.handleTccButtonEvent(keyActionDown = true, isLongPress = true)
            service.handleTccButtonEvent(keyActionDown = false, isLongPress = false)
        }

        verify(exactly = 0) { mockOverlayManager.toggleAssistantOverlay() }
        verify(exactly = 0) { mockOverlayManager.hideAssistantOverlay(any()) }
        verify(exactly = 0) { mockOverlayManager.wakeBottomScreen() }
        verify(exactly = 0) { mockRepository.setDualScreenDisplayMode(any()) }
    }

    @Test
    fun `show overlay service actions wake blanked bottom screen as lockout escape hatch`() {
        mockkObject(PrivilegedBridge)
        mockkObject(PServerClient)
        try {
            every { PrivilegedBridge.ensureInitialized(any()) } just runs
            every { PrivilegedBridge.setReplaceStockPreferred(any()) } just runs
            every { PServerClient.isReplaceStockPreferred(any()) } returns false

            displayModeFlow.value = 1
            every { mockOverlayManager.isBottomScreenBlanked } returns true

            service.onStartCommand(
                Intent(context, AssistantForegroundService::class.java).apply {
                    action = AssistantForegroundService.ACTION_SHOW_OVERLAY
                },
                0,
                1
            )
            service.onStartCommand(
                Intent(context, AssistantForegroundService::class.java).apply {
                    action = AssistantForegroundService.ACTION_SHOW_MODE
                },
                0,
                2
            )
            service.onStartCommand(
                Intent(context, AssistantForegroundService::class.java).apply {
                    action = AssistantForegroundService.ACTION_SHOW_SETTINGS
                },
                0,
                3
            )

            verify(exactly = 3) { mockOverlayManager.wakeBottomScreen() }
            verify(exactly = 1) { mockOverlayManager.showAssistantOverlay() }
            verify(exactly = 1) { mockOverlayManager.showAssistantOverlay(initialTab = 0) }
            verify(exactly = 1) { mockOverlayManager.showAssistantOverlay(initialTab = 1) }
        } finally {
            unmockkAll()
        }
    }

    @Test
    fun `MappingServiceClient dismisses overlay on HOME for both devices and on BACK only for Retroid Pocket Duo`() {
        var dismissCalls = 0
        val client = MappingServiceClient(context) {
            dismissCalls++
            true
        }
        val listenerField = MappingServiceClient::class.java.getDeclaredField("keyListenerBinder").apply {
            isAccessible = true
        }
        val listenerBinder = listenerField.get(client) as android.os.IBinder

        fun sendMappedInputEvent(inputId: String, pressed: Boolean): Boolean {
            val data = android.os.Parcel.obtain().apply {
                writeInterfaceToken(MappingServiceClient.LISTENER_DESCRIPTOR)
                writeInt(1) // hasEvent
                writeString(inputId)
                writeInt(if (pressed) 1 else 0) // value1
                writeInt(0) // value2
                writeInt(0) // fd
                writeInt(0) // type
                writeInt(0) // code
                writeInt(0) // value
            }
            val reply = android.os.Parcel.obtain()
            assertTrue(listenerBinder.transact(android.os.IBinder.FIRST_CALL_TRANSACTION, data, reply, 0))
            reply.setDataPosition(0)
            reply.readException()
            val consumed = reply.readInt() != 0
            data.recycle()
            reply.recycle()
            return consumed
        }

        // AYN Thor: HOME dismisses, BACK does not
        DeviceProfile.testOverride = DeviceProfile.AYN_THOR
        assertTrue(sendMappedInputEvent("HOME", pressed = true))
        assertEquals(1, dismissCalls)
        assertFalse(sendMappedInputEvent("BACK", pressed = true))
        assertEquals(1, dismissCalls)

        // Retroid Pocket Duo: both HOME and BACK dismiss
        DeviceProfile.testOverride = DeviceProfile.RETROID_POCKET_DUO
        assertTrue(sendMappedInputEvent("BACK", pressed = true))
        assertEquals(2, dismissCalls)
    }

    @Test
    fun `manifest marks MainActivity excludeFromRecents and AssistantForegroundService stopWithTask false`() {
        val pm = context.packageManager
        val activityInfo = pm.getActivityInfo(ComponentName(context, MainActivity::class.java), 0)
        assertTrue((activityInfo.flags and ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS) != 0)
        assertTrue(
            "MainActivity should run in :settings process, got ${activityInfo.processName}",
            activityInfo.processName.endsWith(":settings")
        )

        val assistantAlias = ComponentName(
            context.packageName,
            SystemSettingsRepository.LAUNCHER_ALIAS_ASSISTANT
        )
        val managerAlias = ComponentName(
            context.packageName,
            SystemSettingsRepository.LAUNCHER_ALIAS_MANAGER
        )
        val assistantAliasInfo = pm.getActivityInfo(assistantAlias, 0)
        assertTrue(assistantAliasInfo.enabled)
        assertEquals("Better Dual Screen Assistant", assistantAliasInfo.loadLabel(pm).toString())

        val managerAliasInfo = pm.getActivityInfo(
            managerAlias,
            android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS
        )
        assertFalse(managerAliasInfo.enabled)
        assertEquals("Better Dual Screen Manager", managerAliasInfo.loadLabel(pm).toString())

        val serviceInfo = pm.getServiceInfo(ComponentName(context, AssistantForegroundService::class.java), 0)
        assertEquals(0, serviceInfo.flags and ServiceInfo.FLAG_STOP_WITH_TASK)
    }

    @Test
    fun `createForegroundNotification reflects Assistant vs promoted Manager title and channel name`() {
        val nm = context.getSystemService(android.app.NotificationManager::class.java)

        val defaultNotification = service.createForegroundNotification(promoted = false)
        assertEquals(
            "Better Dual Screen Assistant",
            defaultNotification.extras.getString(android.app.Notification.EXTRA_TITLE)
        )
        assertEquals(
            "Dual Screen Assistant Service",
            nm.getNotificationChannel("better_dsa_service_channel")?.name?.toString()
        )

        val promotedNotification = service.createForegroundNotification(promoted = true)
        assertEquals(
            "Better Dual Screen Manager",
            promotedNotification.extras.getString(android.app.Notification.EXTRA_TITLE)
        )
        assertEquals(
            "Dual Screen Manager Service",
            nm.getNotificationChannel("better_dsa_service_channel")?.name?.toString()
        )
    }

    @Test
    fun `onTaskRemoved keeps service alive without throwing`() {
        service.onTaskRemoved(Intent(context, MainActivity::class.java))
        assertFalse(getBooleanField("longPressConsumed"))
    }

    @OptIn(
        androidx.compose.ui.InternalComposeUiApi::class,
        androidx.compose.ui.ExperimentalComposeUiApi::class
    )
    @Test
    fun `MainActivity finishes itself when stopped while interactive or on root back press`() {
        mockkObject(PServerClient)
        mockkObject(PrivilegedBridge)
        mockkObject(UpdateManager)
        every { PServerClient.isAvailable() } returns true
        every { PServerClient.isStockAssistantEnabled(any()) } returns false
        every { PServerClient.ensurePermissionsGranted(any()) } just runs
        every { PrivilegedBridge.ensureInitialized(any()) } just runs
        every { UpdateManager.init(any()) } just runs
        every { UpdateManager.checkForUpdates(any(), any()) } just runs

        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        resetComposeUiDispatcher(installFactory = true)
        val controllers = mutableListOf<org.robolectric.android.controller.ActivityController<MainActivity>>()
        try {
            val pm = context.getSystemService(PowerManager::class.java)
            shadowOf(pm).setIsInteractive(true)

            // 1. Navigating away (onStop while interactive) finishes and removes task
            val controller1 = Robolectric.buildActivity(MainActivity::class.java).setup().also { controllers.add(it) }
            assertFalse(controller1.get().isFinishing)
            controller1.pause().stop()
            assertTrue(controller1.get().isFinishing)
            controller1.destroy()
            controllers.remove(controller1)

            // 2. Screen sleep (onStop while non-interactive) keeps Settings open until user returns
            val controller2 = Robolectric.buildActivity(MainActivity::class.java).setup().also { controllers.add(it) }
            shadowOf(pm).setIsInteractive(false)
            controller2.pause().stop()
            assertFalse(controller2.get().isFinishing)
            controller2.destroy()
            controllers.remove(controller2)

            // 3. Root back press finishes and removes task
            shadowOf(pm).setIsInteractive(true)
            val controller3 = Robolectric.buildActivity(MainActivity::class.java).setup().also { controllers.add(it) }
            controller3.get().onBackPressedDispatcher.onBackPressed()
            assertTrue(controller3.get().isFinishing)
            controller3.pause().stop().destroy()
            controllers.remove(controller3)
        } finally {
            controllers.asReversed().forEach { c ->
                try {
                    c.pause().stop().destroy()
                } catch (_: Throwable) {
                }
            }
            InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
            unmockkAll()
            resetComposeUiDispatcher(installFactory = false)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @OptIn(
        androidx.compose.ui.InternalComposeUiApi::class,
        androidx.compose.ui.ExperimentalComposeUiApi::class
    )
    private fun resetComposeUiDispatcher(installFactory: Boolean) {
        try {
            val clazz = Class.forName("androidx.compose.ui.platform.AndroidUiDispatcher")
            val currentThreadField = clazz.getDeclaredField("currentThread").apply { isAccessible = true }
            (currentThreadField.get(null) as? ThreadLocal<*>)?.remove()

            val mainDispatcher = AndroidUiDispatcher.Main[ContinuationInterceptor]
            if (mainDispatcher != null && clazz.isInstance(mainDispatcher)) {
                val newChoreographer = Choreographer.getInstance()
                val newHandler = HandlerCompat.createAsync(Looper.getMainLooper()) as Handler
                clazz.getDeclaredField("choreographer").apply {
                    isAccessible = true
                    set(mainDispatcher, newChoreographer)
                }
                val frameClock = AndroidUiDispatcher.Main[MonotonicFrameClock]
                if (frameClock != null) {
                    frameClock.javaClass.getDeclaredField("choreographer").apply {
                        isAccessible = true
                        set(frameClock, newChoreographer)
                    }
                }
                clazz.getDeclaredField("handler").apply {
                    isAccessible = true
                    set(mainDispatcher, newHandler)
                }
                clazz.getDeclaredField("toRunOnFrame").apply {
                    isAccessible = true
                    (get(mainDispatcher) as? MutableList<*>)?.clear()
                }
                clazz.getDeclaredField("scheduledFrameDispatch").apply {
                    isAccessible = true
                    setBoolean(mainDispatcher, false)
                }
                val scheduledTrampolineField = clazz.getDeclaredField("scheduledTrampolineDispatch").apply {
                    isAccessible = true
                }
                val dispatchCallback = clazz.getDeclaredField("dispatchCallback").apply {
                    isAccessible = true
                }.get(mainDispatcher) as Runnable
                scheduledTrampolineField.setBoolean(mainDispatcher, true)
                newHandler.post(dispatchCallback)
                shadowOf(Looper.getMainLooper()).idle()
            }

            if (installFactory) {
                WindowRecomposerPolicy.setFactory { rootView ->
                    rootView.createLifecycleAwareWindowRecomposer(AndroidUiDispatcher.CurrentThread)
                }
            } else {
                WindowRecomposerPolicy.setFactory(WindowRecomposerFactory.LifecycleAware)
            }
        } catch (_: Throwable) {
        }
    }

    @Test
    fun `createForegroundNotification includes chronometer and Stop Recording action while recording`() {
        val activeState = ScreenRecordingState(
            isRecording = true,
            targetMode = 1,
            startedElapsedRealtimeMs = 1_000L,
            outputPath = "/sdcard/Movies/ScreenRecordings/test.mp4"
        )
        val notification = service.createForegroundNotification(
            promoted = false,
            recordingState = activeState
        )

        assertEquals(
            "Recording Bottom screen — tap Stop to save",
            notification.extras.getString(android.app.Notification.EXTRA_TEXT)
        )
        assertTrue(notification.extras.getBoolean(android.app.Notification.EXTRA_SHOW_CHRONOMETER))
        assertEquals(1, notification.actions?.size ?: 0)
        assertEquals("Stop Recording", notification.actions[0].title.toString())
    }

    @Test
    fun `ACTION_STOP_RECORDING delegates to overlayManager performStopScreenRecordingWithToast`() {
        mockkObject(PrivilegedBridge)
        mockkObject(PServerClient)
        try {
            every { PrivilegedBridge.ensureInitialized(any()) } just runs
            every { PrivilegedBridge.setReplaceStockPreferred(any()) } just runs
            every { PServerClient.isReplaceStockPreferred(any()) } returns false

            val stopIntent = Intent(context, AssistantForegroundService::class.java).apply {
                action = AssistantForegroundService.ACTION_STOP_RECORDING
            }
            service.onStartCommand(stopIntent, 0, 1)

            verify(exactly = 1) {
                mockOverlayManager.performStopScreenRecordingWithToast("notification")
            }
        } finally {
            unmockkAll()
        }
    }

    @Test
    fun `screen off broadcast auto-stops active recording via repository`() {
        mockkObject(PrivilegedBridge)
        try {
            every { PrivilegedBridge.setDeviceInteractive(any()) } just runs
            val recFlow = MutableStateFlow(
                ScreenRecordingState(
                    isRecording = true,
                    targetMode = 0,
                    startedElapsedRealtimeMs = 100L,
                    outputPath = "/tmp/top.mp4"
                )
            )
            every { mockRepository.screenRecordingState } returns recFlow

            val receiverField = AssistantForegroundService::class.java.getDeclaredField("systemEventsReceiver").apply {
                isAccessible = true
            }
            val receiver = receiverField.get(service) as android.content.BroadcastReceiver
            receiver.onReceive(context, Intent(Intent.ACTION_SCREEN_OFF))

            verify(timeout = 1_500L, atLeast = 1) {
                mockRepository.stopScreenRecording("screen_off")
            }
            verify(exactly = 1) {
                mockOverlayManager.onDeviceScreenInteractiveChanged(false)
            }
            verify(exactly = 1) {
                PrivilegedBridge.setDeviceInteractive(false)
            }

            receiver.onReceive(context, Intent(Intent.ACTION_SCREEN_ON))
            verify(exactly = 1) {
                PrivilegedBridge.setDeviceInteractive(true)
            }
        } finally {
            unmockkAll()
        }
    }

    @Test
    fun `long press TCC button wakes blanked bottom screen only on Retroid Pocket Duo`() {
        displayModeFlow.value = 1

        // 1. On AYN Thor, long-pressing while bottom screen is already blanked stays in mode 1 (does not wake)
        DeviceProfile.testOverride = DeviceProfile.AYN_THOR
        service.handleTccButtonEvent(keyActionDown = true, isLongPress = true)
        verify(exactly = 0) { mockOverlayManager.wakeBottomScreen() }
        service.handleTccButtonEvent(keyActionDown = false, isLongPress = false)

        // 2. On Retroid Pocket Duo, long-pressing while bottom screen is blanked wakes bottom screen
        DeviceProfile.testOverride = DeviceProfile.RETROID_POCKET_DUO
        service.handleTccButtonEvent(keyActionDown = true, isLongPress = true)
        assertTrue(getBooleanField("longPressConsumed"))
        verify(exactly = 1) { mockOverlayManager.wakeBottomScreen() }

        // Subsequent key-up is consumed without toggling overlay
        service.handleTccButtonEvent(keyActionDown = false, isLongPress = false)
        assertFalse(getBooleanField("longPressConsumed"))
        verify(exactly = 0) { mockOverlayManager.toggleAssistantOverlay() }
    }

    @Test
    fun `postOrderedScreenReceiver skips immediate refreeze on Android 14+ modern broadcast queue but keeps it on legacy`() {
        mockkObject(PrivilegedBridge)
        try {
            every { PrivilegedBridge.setStockProcessFrozenForBroadcast(any(), any()) } just runs

            val postField = AssistantForegroundService::class.java
                .getDeclaredField("postOrderedScreenReceiver").apply { isAccessible = true }
            val postReceiver = postField.get(service) as android.content.BroadcastReceiver

            // 1. Legacy Android 13 serial queue -> re-freezes immediately in postOrderedScreenReceiver
            service.modernParallelBroadcastQueueOverride = false
            postReceiver.onReceive(context, Intent(Intent.ACTION_SCREEN_ON))
            postReceiver.onReceive(context, Intent(Intent.ACTION_SCREEN_OFF))
            verify(exactly = 2) {
                PrivilegedBridge.setStockProcessFrozenForBroadcast(freeze = true, context = any())
            }
            verify(exactly = 1) { mockOverlayManager.reassertBlankedHardwareStateIfNeeded() }

            // 2. Modern Android 14-16 parallel BroadcastQueueModernImpl -> must NOT re-freeze in postOrderedScreenReceiver
            service.modernParallelBroadcastQueueOverride = true
            postReceiver.onReceive(context, Intent(Intent.ACTION_SCREEN_ON))
            postReceiver.onReceive(context, Intent(Intent.ACTION_SCREEN_OFF))
            verify(exactly = 2) {
                PrivilegedBridge.setStockProcessFrozenForBroadcast(freeze = true, context = any())
            }
            verify(exactly = 2) { mockOverlayManager.reassertBlankedHardwareStateIfNeeded() }
        } finally {
            service.modernParallelBroadcastQueueOverride = null
            unmockkAll()
        }
    }

    @Test
    fun `onConfigurationChanged notifies overlayManager only when locale tags change`() {
        every { mockRepository.promotedToManager } returns MutableStateFlow(false)
        every { mockRepository.screenRecordingState } returns MutableStateFlow(ScreenRecordingState())

        val initialConfig = android.content.res.Configuration(context.resources.configuration).apply {
            setLocales(android.os.LocaleList.forLanguageTags("en"))
        }
        setServiceField("lastLocaleTags", initialConfig.locales.toLanguageTags())

        // Same locale -> no overlay recreation
        service.onConfigurationChanged(initialConfig)
        verify(exactly = 0) { mockOverlayManager.onLocaleChanged() }

        // Different locale -> overlayManager.onLocaleChanged() invoked once
        val updatedConfig = android.content.res.Configuration(context.resources.configuration).apply {
            setLocales(android.os.LocaleList.forLanguageTags("zh-TW"))
        }
        service.onConfigurationChanged(updatedConfig)
        verify(exactly = 1) { mockOverlayManager.onLocaleChanged() }

        // Repeating the same updated locale -> still invoked only once
        service.onConfigurationChanged(updatedConfig)
        verify(exactly = 1) { mockOverlayManager.onLocaleChanged() }
    }

    @Test
    fun `preOrderedScreenReceiver unfreezes stock on ACTION_USER_PRESENT`() {
        mockkObject(PrivilegedBridge)
        try {
            every { PrivilegedBridge.setStockProcessFrozenForBroadcast(any(), any()) } just runs

            val preField = AssistantForegroundService::class.java
                .getDeclaredField("preOrderedScreenReceiver").apply { isAccessible = true }
            val preReceiver = preField.get(service) as android.content.BroadcastReceiver

            preReceiver.onReceive(context, Intent(Intent.ACTION_USER_PRESENT))

            verify(exactly = 1) {
                PrivilegedBridge.setStockProcessFrozenForBroadcast(freeze = false, context = any())
            }
        } finally {
            unmockkAll()
        }
    }

    @Test
    fun `pluginPackageReceiver defers events while non-interactive and flushes on wake`() {
        val mockPluginRegistry = mockk<com.stormpanda.betterdualscreenassistant.plugin.PluginRegistry>(relaxed = true)
        setServiceField("pluginRegistry", mockPluginRegistry)
        var interactive = false
        service.isDeviceInteractiveOverride = { interactive }

        val pkgReceiverField = AssistantForegroundService::class.java
            .getDeclaredField("pluginPackageReceiver").apply { isAccessible = true }
        val pkgReceiver = pkgReceiverField.get(service) as android.content.BroadcastReceiver

        val sysReceiverField = AssistantForegroundService::class.java
            .getDeclaredField("systemEventsReceiver").apply { isAccessible = true }
        val sysReceiver = sysReceiverField.get(service) as android.content.BroadcastReceiver

        pkgReceiver.onReceive(
            context,
            Intent(Intent.ACTION_PACKAGE_ADDED).apply {
                data = android.net.Uri.parse("package:com.example.plugin1")
            }
        )
        pkgReceiver.onReceive(
            context,
            Intent(Intent.ACTION_PACKAGE_CHANGED).apply {
                data = android.net.Uri.parse("package:com.example.plugin2")
                putExtra(Intent.EXTRA_REPLACING, true)
            }
        )
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        verify(exactly = 0) { mockPluginRegistry.onPackageChanged(any(), any(), any()) }

        interactive = true
        sysReceiver.onReceive(context, Intent(Intent.ACTION_SCREEN_ON))
        org.robolectric.shadows.ShadowLooper.idleMainLooper()

        verify(atLeast = 1) { mockRepository.flushPendingWakeRefreshes() }
        verify(timeout = 2_000L, exactly = 1) {
            mockPluginRegistry.onPackageChanged(Intent.ACTION_PACKAGE_ADDED, "com.example.plugin1", false)
        }
        verify(timeout = 2_000L, exactly = 1) {
            mockPluginRegistry.onPackageChanged(Intent.ACTION_PACKAGE_CHANGED, "com.example.plugin2", true)
        }

        // Queue overflow (>32 events) collapses into a full refreshPlugins() on wake
        interactive = false
        for (i in 0..32) {
            pkgReceiver.onReceive(
                context,
                Intent(Intent.ACTION_PACKAGE_CHANGED).apply {
                    data = android.net.Uri.parse("package:com.example.plugin$i")
                }
            )
        }
        interactive = true
        sysReceiver.onReceive(context, Intent(Intent.ACTION_USER_PRESENT))
        org.robolectric.shadows.ShadowLooper.idleMainLooper()

        verify(timeout = 2_000L, exactly = 1) { mockPluginRegistry.refreshPlugins() }
    }

    @Test
    fun `onTrimMemory evicts PluginIconLoader cache and delegates to overlayManager`() {
        val cacheField = com.stormpanda.betterdualscreenassistant.plugin.PluginIconLoader::class.java
            .getDeclaredField("cache").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val cache = cacheField.get(com.stormpanda.betterdualscreenassistant.plugin.PluginIconLoader) as android.util.LruCache<String, Any>
        val missingClass = Class.forName("com.stormpanda.betterdualscreenassistant.plugin.PluginIconLoader\$CachedIcon\$Missing")
        val missingInstance = missingClass.getField("INSTANCE").get(null)
        cache.put("com.example.plugin:1:99", missingInstance)
        assertTrue(com.stormpanda.betterdualscreenassistant.plugin.PluginIconLoader.isCached("com.example.plugin", 1L, 99))

        service.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)

        assertFalse(com.stormpanda.betterdualscreenassistant.plugin.PluginIconLoader.isCached("com.example.plugin", 1L, 99))
        verify(exactly = 1) {
            mockOverlayManager.trimUiMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        }
    }

    @Test
    fun `external broadcast receiver registration tracks broadcastIntentsEnabled and unregisters on destroy`() {
        val syncMethod = AssistantForegroundService::class.java.getDeclaredMethod(
            "syncExternalBroadcastReceiverRegistration",
            Boolean::class.javaPrimitiveType
        ).apply { isAccessible = true }

        assertFalse(service.isExternalBroadcastReceiverRegistered)

        syncMethod.invoke(service, false)
        assertFalse(service.isExternalBroadcastReceiverRegistered)

        syncMethod.invoke(service, true)
        assertTrue(service.isExternalBroadcastReceiverRegistered)

        val registered = shadowOf(context as android.app.Application).registeredReceivers
        val hasScreenshotFilter = registered.any { wrapper ->
            wrapper.intentFilter.hasAction(
                com.stormpanda.betterdualscreenassistant.automation.BroadcastIntentContract.ACTION_SCREENSHOT
            )
        }
        val hasRecentsFilter = registered.any { wrapper ->
            wrapper.intentFilter.hasAction(
                com.stormpanda.betterdualscreenassistant.automation.BroadcastIntentContract.ACTION_RECENTS
            )
        }
        assertTrue(hasScreenshotFilter)
        assertTrue(hasRecentsFilter)

        syncMethod.invoke(service, false)
        assertFalse(service.isExternalBroadcastReceiverRegistered)

        val stillRegistered = shadowOf(context as android.app.Application).registeredReceivers.any { wrapper ->
            wrapper.intentFilter.hasAction(
                com.stormpanda.betterdualscreenassistant.automation.BroadcastIntentContract.ACTION_SCREENSHOT
            ) || wrapper.intentFilter.hasAction(
                com.stormpanda.betterdualscreenassistant.automation.BroadcastIntentContract.ACTION_RECENTS
            )
        }
        assertFalse(stillRegistered)
    }
}
