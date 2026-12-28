package com.stormpanda.betterdualscreenassistant.privileged

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.os.IBinder
import android.os.Parcel
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PrivilegedBridgeTest {

    private lateinit var context: Context
    private val pServerCommands = java.util.concurrent.CopyOnWriteArrayList<String>()
    private var pServerResponder: (String) -> String = { "" }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        pServerCommands.clear()
        pServerResponder = { "" }
        setHelperBinder(null)
        setPServerCachedBinder(createFakePServerBinder())
    }

    @After
    fun tearDown() {
        PrivilegedBridge.resetForTesting()
        setHelperBinder(null)
        setPServerCachedBinder(null)
    }

    private fun setHelperBinder(binder: IBinder?) {
        val field = PrivilegedBridge::class.java.getDeclaredField("helperBinder").apply {
            isAccessible = true
        }
        field.set(PrivilegedBridge, binder)
    }

    private fun setPServerCachedBinder(binder: IBinder?) {
        val field = PServerClient::class.java.getDeclaredField("cachedBinder").apply {
            isAccessible = true
        }
        field.set(PServerClient, binder)
    }

    private fun createFakePServerBinder(): IBinder {
        val binder = mockk<IBinder>(relaxed = true)
        every { binder.isBinderAlive } returns true
        every { binder.transact(0, any(), any(), any()) } answers {
            val data = secondArg<Parcel>()
            val reply = thirdArg<Parcel?>()
            data.setDataPosition(0)
            val cmd = data.createStringArray()?.firstOrNull() ?: ""
            pServerCommands.add(cmd)
            val out = pServerResponder(cmd)
            reply?.writeByteArray(out.toByteArray(Charsets.UTF_8))
            reply?.setDataPosition(0)
            true
        }
        return binder
    }

    private fun createMockHelperBinder(
        version: Int = PrivilegedHelperMain.HELPER_PROTOCOL_VERSION,
        handler: (code: Int, data: Parcel, reply: Parcel) -> Unit = { _, _, _ -> }
    ): IBinder {
        val binder = mockk<IBinder>(relaxed = true)
        every { binder.isBinderAlive } returns true
        every { binder.transact(any(), any(), any(), any()) } answers {
            val code = firstArg<Int>()
            val data = secondArg<Parcel>()
            val reply = thirdArg<Parcel?>()
            data.setDataPosition(0)
            if (reply != null) {
                if (code == PrivilegedHelperMain.TRANSACTION_PING) {
                    reply.writeNoException()
                    reply.writeInt(version)
                } else {
                    handler(code, data, reply)
                }
                reply.setDataPosition(0)
            }
            true
        }
        return binder
    }

    @Test
    fun `onHelperBinderReceived accepts matching version and rejects outdated helper`() {
        var shutdownCalled = false
        val outdatedBinder = createMockHelperBinder(version = 1) { code, _, reply ->
            if (code == PrivilegedHelperMain.TRANSACTION_SHUTDOWN) {
                shutdownCalled = true
                reply.writeNoException()
            }
        }
        PrivilegedBridge.onHelperBinderReceived(outdatedBinder)
        assertTrue(shutdownCalled)
        assertFalse(PrivilegedBridge.ping())

        var registeredClient = false
        val validBinder = createMockHelperBinder(version = PrivilegedHelperMain.HELPER_PROTOCOL_VERSION) { code, _, reply ->
            when (code) {
                PrivilegedHelperMain.TRANSACTION_REGISTER_CLIENT -> {
                    registeredClient = true
                    reply.writeNoException()
                }
                PrivilegedHelperMain.TRANSACTION_UPDATE_WATCHDOG_STATE -> {
                    reply.writeNoException()
                }
            }
        }
        PrivilegedBridge.onHelperBinderReceived(validBinder)
        assertTrue(registeredClient)
        assertTrue(PrivilegedBridge.ping())
    }

    @Test
    fun `setDisplayBrightness clamps brightness and delegates to helper binder or PServer fallback`() {
        var receivedDisplayId = -1
        var receivedBrightness = 0f
        var receivedTemporary = false
        val helper = createMockHelperBinder { code, data, reply ->
            if (code == PrivilegedHelperMain.TRANSACTION_SET_BRIGHTNESS) {
                data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                receivedDisplayId = data.readInt()
                receivedBrightness = data.readFloat()
                receivedTemporary = data.readInt() != 0
                reply.writeNoException()
            }
        }
        setHelperBinder(helper)

        // Clamping > 1.0f to 1.0f
        PrivilegedBridge.setDisplayBrightness(context, 0, 1.5f, temporary = true)
        assertEquals(0, receivedDisplayId)
        assertEquals(1.0f, receivedBrightness, 0.0001f)
        assertTrue(receivedTemporary)

        // Clamping negative value to -1.0f (screen blanking)
        PrivilegedBridge.setDisplayBrightness(context, 4, -5.0f, temporary = false)
        assertEquals(4, receivedDisplayId)
        assertEquals(-1.0f, receivedBrightness, 0.0001f)
        assertFalse(receivedTemporary)

        // Fallback to PServerClient when helper binder is absent and DisplayManager reflection is unavailable
        setHelperBinder(null)
        val noDmContext = mockk<Context>(relaxed = true)
        every { noDmContext.getSystemService(DisplayManager::class.java) } throws SecurityException("No permission")
        every { noDmContext.applicationContext } returns context
        PrivilegedBridge.setDisplayBrightness(noDmContext, 0, 0.5f, temporary = false)
        assertTrue(pServerCommands.any { it.contains("cmd display set-brightness 0.5") })
    }

    @Test
    fun `getDisplayBrightnessInfo normalizes 4-float and 3-float helper responses and falls back to Settings`() {
        val helper4 = createMockHelperBinder { code, data, reply ->
            if (code == PrivilegedHelperMain.TRANSACTION_GET_BRIGHTNESS) {
                data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                reply.writeNoException()
                reply.writeFloatArray(floatArrayOf(0.42f, 0.05f, 1.0f, 0.40f))
            }
        }
        setHelperBinder(helper4)
        val info4 = PrivilegedBridge.getDisplayBrightnessInfo(context, 4)
        assertEquals(0.42f, info4[0], 0.001f)
        assertEquals(0.05f, info4[1], 0.001f)
        assertEquals(1.0f, info4[2], 0.001f)
        assertEquals(0.40f, info4[3], 0.001f)

        // 3-float response from helper gets normalized to 4 elements
        val helper3 = createMockHelperBinder { code, data, reply ->
            if (code == PrivilegedHelperMain.TRANSACTION_GET_BRIGHTNESS) {
                data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                reply.writeNoException()
                reply.writeFloatArray(floatArrayOf(0.75f, 0.0f, 1.0f))
            }
        }
        setHelperBinder(helper3)
        val info3 = PrivilegedBridge.getDisplayBrightnessInfo(context, 0)
        assertEquals(4, info3.size)
        assertEquals(0.75f, info3[0], 0.001f)
        assertEquals(0.75f, info3[3], 0.001f)

        // Fallback to Settings.System.SCREEN_BRIGHTNESS when helper is disconnected
        setHelperBinder(null)
        Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 255)
        val fallbackInfo = PrivilegedBridge.getDisplayBrightnessInfo(context, 0)
        assertEquals(1.0f, fallbackInfo[0], 0.01f)
    }

    @Test
    fun `forceStopPackage blocks invalid package names and allows valid ones`() {
        PrivilegedBridge.forceStopPackage("invalid;package")
        assertTrue(pServerCommands.isEmpty())

        PrivilegedBridge.forceStopPackage("com.example.validapp")
        assertTrue(pServerCommands.any { it.contains("am force-stop 'com.example.validapp'") })
    }

    @Test
    fun `getSurfaceFlingerFlips uses helper binder or parses service call SurfaceFlinger 1013 hex output`() {
        val helper = createMockHelperBinder { code, data, reply ->
            if (code == PrivilegedHelperMain.TRANSACTION_GET_SF_FLIPS) {
                data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                reply.writeNoException()
                reply.writeInt(123456)
            }
        }
        setHelperBinder(helper)
        assertEquals(123456, PrivilegedBridge.getSurfaceFlingerFlips())

        // Fallback to PServerClient hex output parsing: Result: Parcel(000003e8 ...) -> 1000
        setHelperBinder(null)
        pServerResponder = { cmd ->
            if (cmd.contains("SurfaceFlinger 1013")) {
                "Result: Parcel(000003e8 00000000 '........')"
            } else {
                ""
            }
        }
        assertEquals(1000, PrivilegedBridge.getSurfaceFlingerFlips())
    }

    @Test
    fun `getGameFps queries helper binder and returns -1f when disconnected`() {
        assertEquals(-1f, PrivilegedBridge.getGameFps(), 0.001f)

        val helper = createMockHelperBinder { code, data, reply ->
            if (code == PrivilegedHelperMain.TRANSACTION_GET_GAME_FPS) {
                data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                reply.writeNoException()
                reply.writeFloat(58.6f)
            }
        }
        setHelperBinder(helper)
        assertEquals(58.6f, PrivilegedBridge.getGameFps(), 0.001f)
    }

    @Test
    fun `readSysfsFile and readSysfsLong enforce path security and read via helper`() {
        assertEquals("", PrivilegedBridge.readSysfsFile("/sys/class/../etc/passwd"))
        assertEquals("", PrivilegedBridge.readSysfsFile("/data/local/tmp/secret"))
        assertEquals("", PrivilegedBridge.readSysfsFile("/proc/self/maps"))

        val helper = createMockHelperBinder { code, data, reply ->
            if (code == PrivilegedHelperMain.TRANSACTION_READ_FILE) {
                data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                val path = data.readString()
                reply.writeNoException()
                if (path == "/sys/class/thermal/thermal_zone0/temp") {
                    reply.writeString("45600")
                } else if (path == "/proc/stat") {
                    reply.writeString("cpu  100 0 50 850 0 0 0 0 0 0")
                } else {
                    reply.writeString("")
                }
            }
        }
        setHelperBinder(helper)

        assertEquals(45600L, PrivilegedBridge.readSysfsLong("/sys/class/thermal/thermal_zone0/temp"))
        assertEquals("cpu  100 0 50 850 0 0 0 0 0 0", PrivilegedBridge.readSysfsFile("/proc/stat"))
        assertEquals(0L, PrivilegedBridge.readSysfsLong("/sys/class/unknown"))
    }

    @Test
    fun `putSystemSettingInt putGlobalSettingInt and putSecureSettingInt write to Settings`() {
        PrivilegedBridge.putSystemSettingInt(context, "test_sys_int", 7)
        assertEquals(7, Settings.System.getInt(context.contentResolver, "test_sys_int", -1))

        PrivilegedBridge.putSystemSettingFloat(context, "test_sys_float", 0.75f)
        assertEquals(0.75f, Settings.System.getFloat(context.contentResolver, "test_sys_float", 0f), 0.001f)

        PrivilegedBridge.putSystemSettingString(context, "test_sys_str", "hello")
        assertEquals("hello", Settings.System.getString(context.contentResolver, "test_sys_str"))

        PrivilegedBridge.putGlobalSettingInt(context, "test_global_int", 3)
        assertEquals(3, Settings.Global.getInt(context.contentResolver, "test_global_int", -1))

        PrivilegedBridge.putSecureSettingInt(context, "test_secure_int", 9)
        assertEquals(9, Settings.Secure.getInt(context.contentResolver, "test_secure_int", -1))
    }

    @Test
    fun `setStockProcessFrozenForBroadcast delegates to helper binder or falls back to PServerClient`() {
        PrivilegedBridge.setReplaceStockPreferred(true)
        val helperFreezeCalls = mutableListOf<Boolean>()
        val helper = createMockHelperBinder { code, data, reply ->
            if (code == PrivilegedHelperMain.TRANSACTION_SET_STOCK_FROZEN_FOR_BROADCAST) {
                data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                helperFreezeCalls.add(data.readInt() != 0)
                reply.writeNoException()
            }
        }
        setHelperBinder(helper)

        PrivilegedBridge.setStockProcessFrozenForBroadcast(freeze = false)
        PrivilegedBridge.setStockProcessFrozenForBroadcast(freeze = true)
        assertEquals(listOf(false, true), helperFreezeCalls)

        // Fallback to PServerClient when helper binder is absent
        setHelperBinder(null)
        pServerCommands.clear()
        pServerResponder = { cmd ->
            when {
                cmd.startsWith("pidof com.odin.dualscreen.assistant") -> "7788"
                cmd.startsWith("cat /proc/7788/stat") -> "7788 (reen.assistant) T 1 7788 1 0"
                else -> ""
            }
        }
        PrivilegedBridge.setStockProcessFrozenForBroadcast(freeze = false)
        assertTrue(pServerCommands.contains("kill -CONT 7788"))

        PrivilegedBridge.setStockProcessFrozenForBroadcast(freeze = true)
        assertTrue(pServerCommands.contains("kill -STOP 7788"))
    }

    @Test
    fun `isStockAssistantActive and suppressStockAssistant delegate to helper binder and return null when disconnected`() {
        setHelperBinder(null)
        assertEquals(null, PrivilegedBridge.isStockAssistantActive())
        assertEquals(null, PrivilegedBridge.suppressStockAssistant())

        var activeResult = true
        var suppressCalls = 0
        val helper = createMockHelperBinder { code, data, reply ->
            data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
            when (code) {
                PrivilegedHelperMain.TRANSACTION_IS_STOCK_ASSISTANT_ACTIVE -> {
                    reply.writeNoException()
                    reply.writeInt(if (activeResult) 1 else 0)
                }
                PrivilegedHelperMain.TRANSACTION_SUPPRESS_STOCK_ASSISTANT -> {
                    suppressCalls++
                    activeResult = false
                    reply.writeNoException()
                    reply.writeInt(1)
                }
            }
        }
        setHelperBinder(helper)

        assertEquals(true, PrivilegedBridge.isStockAssistantActive())
        assertEquals(true, PrivilegedBridge.suppressStockAssistant())
        assertEquals(1, suppressCalls)
        assertEquals(false, PrivilegedBridge.isStockAssistantActive())
    }

    @Test
    fun `captureScreenshot parses SurfaceFlinger display IDs for port 131 and 132`() {
        pServerResponder = { cmd ->
            if (cmd.contains("dumpsys SurfaceFlinger --display-id")) {
                """
                Display 4630946746060242051 (HWC display 0, port=131)
                Display 4630946883500138628 (HWC display 1, port=132)
                """.trimIndent()
            } else {
                ""
            }
        }

        // targetMode = 0 (Top)
        assertTrue(PrivilegedBridge.captureScreenshot(context, 0))
        assertTrue(pServerCommands.any { it.contains("screencap -p -d 4630946746060242051") })

        // targetMode = 1 (Bottom)
        pServerCommands.clear()
        assertTrue(PrivilegedBridge.captureScreenshot(context, 1))
        assertTrue(pServerCommands.any { it.contains("screencap -p -d 4630946883500138628") })

        // targetMode = 2 (Both) — each screencap must run in its own short pservice command
        pServerCommands.clear()
        assertTrue(PrivilegedBridge.captureScreenshot(context, 2))
        val screencapCmds = pServerCommands.filter { it.contains("screencap -p") }
        assertTrue(screencapCmds.any { it.contains("screencap -p -d 4630946746060242051") })
        assertTrue(screencapCmds.any { it.contains("screencap -p -d 4630946883500138628") })
        assertTrue(
            "Fallback screencap commands must not chain with && to avoid pservice buffer truncation: $screencapCmds",
            screencapCmds.none { it.contains("&&") }
        )
    }

    @Test
    fun `captureScreenshot with combineBoth dispatches combinedPath to helper binder`() {
        var capturedMode = -1
        var capturedTop = "unset"
        var capturedBottom = "unset"
        var capturedCombined = "unset"
        val helper = createMockHelperBinder { code, data, reply ->
            if (code == PrivilegedHelperMain.TRANSACTION_CAPTURE_SCREENSHOT) {
                data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                capturedMode = data.readInt()
                capturedTop = data.readString() ?: ""
                capturedBottom = data.readString() ?: ""
                capturedCombined = data.readString() ?: ""
                reply.writeNoException()
                reply.writeInt(1)
            }
        }
        setHelperBinder(helper)

        assertTrue(PrivilegedBridge.captureScreenshot(context, 2, combineBoth = true))
        assertEquals(2, capturedMode)
        assertEquals("", capturedTop)
        assertEquals("", capturedBottom)
        assertTrue(
            "Expected Screenshot_*_Both.png path, got $capturedCombined",
            capturedCombined.startsWith("/sdcard/Pictures/Screenshots/Screenshot_") &&
                capturedCombined.endsWith("_Both.png")
        )
    }

    @Test
    fun `captureScreenshot with combineBoth fallback stitches temp PNGs and cleans up`() {
        var verifiedStitchedWidth = -1
        var verifiedStitchedHeight = -1
        var sawCopyToBoth = false

        pServerResponder = { cmd ->
            when {
                cmd.contains("dumpsys SurfaceFlinger --display-id") -> {
                    """
                    Display 4630946746060242051 (HWC display 0, port=131)
                    Display 4630946883500138628 (HWC display 1, port=132)
                    """.trimIndent()
                }
                cmd.contains("screencap -p") -> {
                    val pathRegex = Regex("'([^']+bdsa_sc_[^']+\\.png)'")
                    val path = pathRegex.find(cmd)!!.groupValues[1]
                    val bmp = if (path.endsWith("_top.png")) {
                        Bitmap.createBitmap(20, 10, Bitmap.Config.ARGB_8888).apply {
                            eraseColor(Color.RED)
                        }
                    } else {
                        Bitmap.createBitmap(12, 8, Bitmap.Config.ARGB_8888).apply {
                            eraseColor(Color.BLUE)
                        }
                    }
                    java.io.FileOutputStream(path).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    bmp.recycle()
                    ""
                }
                cmd.contains("cp ") && cmd.contains("_Both.png") -> {
                    sawCopyToBoth = true
                    val srcMatch = Regex("cp '([^']+bdsa_sc_[^']+_both\\.png)'").find(cmd)
                    val srcPath = srcMatch!!.groupValues[1]
                    val decoded = BitmapFactory.decodeFile(srcPath)
                    verifiedStitchedWidth = decoded.width
                    verifiedStitchedHeight = decoded.height
                    decoded.recycle()
                    ""
                }
                else -> ""
            }
        }

        assertTrue(PrivilegedBridge.captureScreenshot(context, 2, combineBoth = true))
        assertTrue(sawCopyToBoth)
        assertEquals(20, verifiedStitchedWidth)
        assertEquals(18, verifiedStitchedHeight)
        val fallbackCmds = pServerCommands.filter {
            it.contains("screencap -p") || (it.contains("cp ") && it.contains("_Both.png"))
        }
        assertTrue(
            "Fallback combineBoth commands must not chain with &&: $fallbackCmds",
            fallbackCmds.none { it.contains("&&") }
        )
        val leftoverTemps = context.cacheDir.listFiles().orEmpty().filter { it.name.startsWith("bdsa_sc_") }
        assertTrue("Expected temp files to be deleted, found: $leftoverTemps", leftoverTemps.isEmpty())
    }

    @Test
    fun `setBottomScreenBlanked dispatches helper transaction and replays on helper reconnect`() {
        val recordedCalls = mutableListOf<Pair<Boolean, Boolean>>()
        val helper1 = createMockHelperBinder { code, data, reply ->
            if (code == PrivilegedHelperMain.TRANSACTION_SET_BOTTOM_SCREEN_BLANKED) {
                data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                val blank = data.readInt() != 0
                val showCover = data.readInt() != 0
                recordedCalls.add(blank to showCover)
                reply.writeNoException()
            }
        }
        setHelperBinder(helper1)

        PrivilegedBridge.setBottomScreenBlanked(context, blank = true, showCoverWindow = true)
        assertEquals(listOf(true to true), recordedCalls)

        // Reconnecting a new helper binder replays active bottom cover window state
        val replayedCalls = mutableListOf<Pair<Boolean, Boolean>>()
        val helper2 = createMockHelperBinder { code, data, reply ->
            when (code) {
                PrivilegedHelperMain.TRANSACTION_REGISTER_CLIENT,
                PrivilegedHelperMain.TRANSACTION_SHUTDOWN -> reply.writeNoException()
                PrivilegedHelperMain.TRANSACTION_SET_BOTTOM_SCREEN_BLANKED -> {
                    data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                    val blank = data.readInt() != 0
                    val showCover = data.readInt() != 0
                    replayedCalls.add(blank to showCover)
                    reply.writeNoException()
                }
            }
        }
        PrivilegedBridge.onHelperBinderReceived(helper2)
        assertEquals(listOf(true to true), replayedCalls)

        // Reset state so subsequent tests start unblanked
        PrivilegedBridge.setBottomScreenBlanked(context, blank = false, showCoverWindow = false)
        assertEquals(listOf(true to true, false to false), replayedCalls)
    }

    @Test
    fun `clearAllRecentTasks delegates to helper binder or falls back to PServerClient shell`() {
        val helper = createMockHelperBinder { code, data, reply ->
            if (code == PrivilegedHelperMain.TRANSACTION_CLEAR_ALL_RECENT_TASKS) {
                data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                reply.writeNoException()
                reply.writeInt(4)
            }
        }
        setHelperBinder(helper)
        assertEquals(4, PrivilegedBridge.clearAllRecentTasks(context))

        // Fallback to PServerClient when helper binder is absent (excludes CATEGORY_HOME launchers)
        setHelperBinder(null)
        val shadowPm = org.robolectric.Shadows.shadowOf(context.packageManager)
        val homeIntent = android.content.Intent(android.content.Intent.ACTION_MAIN)
            .addCategory(android.content.Intent.CATEGORY_HOME)
        shadowPm.addResolveInfoForIntent(
            homeIntent,
            android.content.pm.ResolveInfo().apply {
                activityInfo = android.content.pm.ActivityInfo().apply {
                    packageName = "com.example.customlauncher"
                }
            }
        )
        pServerCommands.clear()
        pServerResponder = { cmd ->
            if (cmd.contains("dumpsys activity recents")) "CLEARED:2\n" else ""
        }
        assertEquals(2, PrivilegedBridge.clearAllRecentTasks(context))
        assertTrue(pServerCommands.any { it.contains("am stack remove") })
        assertTrue(
            "Fallback shell script must exclude installed CATEGORY_HOME launcher packages",
            pServerCommands.any { it.contains("""com\.example\.customlauncher""") }
        )
    }

    @Test
    fun `startScreenRecording stopScreenRecording and getScreenRecordingState marshal Parcel fields accurately`() {
        val testPath = "/sdcard/Movies/ScreenRecordings/ScreenRecord_Test_Bottom.mp4"
        var capturedMode = -1
        var capturedInternal = false
        var capturedMic = false
        var capturedFps = -1
        var capturedStopReason = ""

        val helper = createMockHelperBinder { code, data, reply ->
            when (code) {
                PrivilegedHelperMain.TRANSACTION_START_SCREEN_RECORD -> {
                    data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                    capturedMode = data.readInt()
                    capturedInternal = data.readInt() != 0
                    capturedMic = data.readInt() != 0
                    capturedFps = data.readInt()
                    val path = data.readString().orEmpty()
                    reply.writeNoException()
                    reply.writeInt(1)
                    reply.writeInt(1)
                    reply.writeInt(capturedMode)
                    reply.writeLong(7777L)
                    reply.writeString(path)
                    reply.writeString("")
                    reply.writeString("")
                }
                PrivilegedHelperMain.TRANSACTION_GET_SCREEN_RECORD_STATE -> {
                    data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                    reply.writeNoException()
                    reply.writeInt(1)
                    reply.writeInt(ScreenRecorderEngine.TARGET_BOTTOM)
                    reply.writeLong(7777L)
                    reply.writeString(testPath)
                    reply.writeString("")
                    reply.writeString("")
                }
                PrivilegedHelperMain.TRANSACTION_STOP_SCREEN_RECORD -> {
                    data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                    capturedStopReason = data.readString().orEmpty()
                    reply.writeNoException()
                    reply.writeInt(0)
                    reply.writeInt(0)
                    reply.writeLong(0L)
                    reply.writeString("")
                    reply.writeString(testPath)
                    reply.writeString(capturedStopReason)
                }
            }
        }
        setHelperBinder(helper)

        val (started, startStatus) = PrivilegedBridge.startScreenRecording(
            context = context,
            targetMode = ScreenRecorderEngine.TARGET_BOTTOM,
            includeInternalAudio = true,
            includeMicAudio = true,
            fps = 60,
            outputPath = testPath
        )
        assertTrue(started)
        assertEquals(ScreenRecorderEngine.TARGET_BOTTOM, capturedMode)
        assertTrue(capturedInternal)
        assertTrue(capturedMic)
        assertEquals(60, capturedFps)
        assertTrue(startStatus.isRecording)
        assertEquals(testPath, startStatus.outputPath)

        val queried = PrivilegedBridge.getScreenRecordingState()
        assertTrue(queried.isRecording)
        assertEquals(7777L, queried.startedElapsedRealtimeMs)

        val stopped = PrivilegedBridge.stopScreenRecording(context, reason = "user")
        assertFalse(stopped.isRecording)
        assertEquals(testPath, stopped.lastCompletedPath)
        assertEquals("user", stopped.lastStopReason)
    }

    @Test
    fun `getScreenCastState and disconnectScreenCast marshal Parcel fields accurately`() {
        var disconnectCalled = false
        var activeCast = true

        val helper = createMockHelperBinder { code, data, reply ->
            when (code) {
                PrivilegedHelperMain.TRANSACTION_GET_SCREEN_CAST_STATE -> {
                    data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                    reply.writeNoException()
                    reply.writeInt(if (activeCast) 1 else 0)
                    reply.writeInt(0)
                    reply.writeString(if (activeCast) "Bedroom Chromecast" else "")
                }
                PrivilegedHelperMain.TRANSACTION_DISCONNECT_SCREEN_CAST -> {
                    data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                    disconnectCalled = true
                    activeCast = false
                    reply.writeNoException()
                    reply.writeInt(1)
                }
            }
        }
        setHelperBinder(helper)

        val castStatus = PrivilegedBridge.getScreenCastState(context)
        assertTrue(castStatus.isCasting)
        assertFalse(castStatus.isConnecting)
        assertEquals("Bedroom Chromecast", castStatus.deviceName)

        assertTrue(PrivilegedBridge.disconnectScreenCast(context))
        assertTrue(disconnectCalled)

        val afterDisconnect = PrivilegedBridge.getScreenCastState(context)
        assertFalse(afterDisconnect.isCasting)
        assertEquals("", afterDisconnect.deviceName)
    }

    @Test
    fun `getPinScreenMode and setPinScreenMode delegate to helper binder and return fallback when disconnected`() {
        assertEquals(-1, PrivilegedBridge.getPinScreenMode(context))
        assertFalse(PrivilegedBridge.setPinScreenMode(context, 2))

        var currentPinMode = 2
        val helper = createMockHelperBinder { code, data, reply ->
            when (code) {
                PrivilegedHelperMain.TRANSACTION_GET_PIN_SCREEN_MODE -> {
                    data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                    reply.writeNoException()
                    reply.writeInt(currentPinMode)
                }
                PrivilegedHelperMain.TRANSACTION_SET_PIN_SCREEN_MODE -> {
                    data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                    currentPinMode = data.readInt()
                    reply.writeNoException()
                }
            }
        }
        setHelperBinder(helper)

        assertEquals(2, PrivilegedBridge.getPinScreenMode(context))
        assertTrue(PrivilegedBridge.setPinScreenMode(context, 0))
        assertEquals(0, currentPinMode)
        assertEquals(0, PrivilegedBridge.getPinScreenMode(context))
    }

    @Test
    fun `getMicrophonePrivacyEnabled and setMicrophonePrivacyEnabled use helper binder and shell fallback without spawning worker`() {
        var micMuted = false
        val helper = createMockHelperBinder { code, data, reply ->
            when (code) {
                PrivilegedHelperMain.TRANSACTION_GET_MICROPHONE_PRIVACY -> {
                    data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                    reply.writeNoException()
                    reply.writeInt(if (micMuted) 1 else 0)
                }
                PrivilegedHelperMain.TRANSACTION_SET_MICROPHONE_PRIVACY -> {
                    data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                    micMuted = data.readInt() != 0
                    reply.writeNoException()
                    reply.writeInt(1)
                }
            }
        }
        setHelperBinder(helper)

        assertEquals(false, PrivilegedBridge.getMicrophonePrivacyEnabled())
        assertTrue(PrivilegedBridge.setMicrophonePrivacyEnabled(true))
        assertTrue(micMuted)
        assertEquals(true, PrivilegedBridge.getMicrophonePrivacyEnabled())
        assertTrue(PrivilegedBridge.setMicrophonePrivacyEnabled(false))
        assertFalse(micMuted)

        // Disconnect helper binder -> falls back directly to PServerClient without spawning Java worker
        setHelperBinder(null)
        pServerCommands.clear()
        pServerResponder = { cmd ->
            when {
                cmd == "dumpsys sensor_privacy" -> """
                    users {
                      id=0
                      toggles {
                        sensor=1
                        is_enabled=true
                        toggle_type=1
                      }
                    }
                """.trimIndent()
                else -> ""
            }
        }

        assertEquals(true, PrivilegedBridge.getMicrophonePrivacyEnabled())
        assertTrue(PrivilegedBridge.setMicrophonePrivacyEnabled(true))
        assertTrue(PrivilegedBridge.setMicrophonePrivacyEnabled(false))
        assertTrue(pServerCommands.contains("dumpsys sensor_privacy"))
        assertTrue(pServerCommands.contains("cmd sensor_privacy enable 0 microphone"))
        assertTrue(pServerCommands.contains("cmd sensor_privacy disable 0 microphone"))
        // Ensure shell fallback did not attempt to spawn PrivilegedHelperMain
        assertFalse(pServerCommands.any { it.contains("launch_helper.sh") || it.contains("app_process") })
    }

    @Test
    fun `parseSensorPrivacyMicMuted parses Android 13, Android 16, multi-user, and malformed dumps`() {
        // Android 13 style (is_enabled=true/false)
        val android13Muted = """
            users {
              id=0
              toggles {
                sensor=2
                is_enabled=false
                toggle_type=1
              }
              toggles {
                sensor=1
                is_enabled=true
                toggle_type=1
              }
            }
        """.trimIndent()
        assertEquals(true, PrivilegedBridge.parseSensorPrivacyMicMuted(android13Muted))

        // Android 14-16 style (state_type=1 ENABLED, state_type=2 DISABLED)
        val android16Unmuted = """
            users {
              user_id=0
              toggles {
                sensor=MICROPHONE
                state_type=2
                toggle_type=1
              }
            }
            users {
              user_id=10
              toggles {
                sensor=MICROPHONE
                state_type=1
                toggle_type=1
              }
            }
        """.trimIndent()
        assertEquals(false, PrivilegedBridge.parseSensorPrivacyMicMuted(android16Unmuted))

        val android16Muted = """
            users {
              user_id=0
              toggles {
                sensor=1
                state_type=ENABLED
              }
            }
        """.trimIndent()
        assertEquals(true, PrivilegedBridge.parseSensorPrivacyMicMuted(android16Muted))

        // Empty / malformed outputs return null
        assertEquals(null, PrivilegedBridge.parseSensorPrivacyMicMuted(null))
        assertEquals(null, PrivilegedBridge.parseSensorPrivacyMicMuted(""))
        assertEquals(null, PrivilegedBridge.parseSensorPrivacyMicMuted("unrelated dump output"))
    }

    private fun awaitCondition(timeoutMs: Long = 1500L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            Thread.sleep(15L)
        }
        assertTrue("Timed out waiting for async condition", predicate())
    }

    @Test
    fun `OS theme state survives helper reconnect, retries failed applies, and handles reassert responses`() {
        PrivilegedBridge.resetForTesting()
        var applyCalls = 0
        val applyReconcileFlags = java.util.Collections.synchronizedList(mutableListOf<Boolean>())
        var clearCalls = 0
        var reassertCalls = 0
        var applyResult = 0
        var reassertResult = PrivilegedHelperMain.OS_THEME_REASSERT_HEALTHY

        fun makeHelper(): IBinder = createMockHelperBinder { code, data, reply ->
            when (code) {
                PrivilegedHelperMain.TRANSACTION_REGISTER_CLIENT,
                PrivilegedHelperMain.TRANSACTION_UPDATE_WATCHDOG_STATE -> {
                    reply.writeNoException()
                }
                PrivilegedHelperMain.TRANSACTION_APPLY_OS_THEME -> {
                    data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                    data.createStringArray()
                    data.createIntArray()
                    data.readInt()
                    data.readInt()
                    data.readString()
                    data.readString()
                    val reconcileOnly = if (data.dataAvail() >= 4) data.readInt() != 0 else false
                    applyReconcileFlags.add(reconcileOnly)
                    applyCalls++
                    reply.writeNoException()
                    reply.writeInt(applyResult)
                }
                PrivilegedHelperMain.TRANSACTION_CLEAR_OS_THEME -> {
                    data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                    clearCalls++
                    reply.writeNoException()
                }
                PrivilegedHelperMain.TRANSACTION_REASSERT_OS_THEME_IF_NEEDED -> {
                    data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                    reassertCalls++
                    reply.writeNoException()
                    reply.writeInt(reassertResult)
                }
            }
        }

        val helper1 = makeHelper()
        setHelperBinder(helper1)

        // 1. Failed apply (reply 0) keeps request undelivered so reassertOsThemeIfNeeded retries full apply
        PrivilegedBridge.applyOsThemeOverlay(
            context = context,
            resourceNames = arrayOf("android:color/system_accent1_100"),
            colorValues = intArrayOf(0xFFCC0000.toInt()),
            targetNightMode = 2,
            savedNightMode = 2,
            injectedThemeJson = "",
            savedThemeJson = ""
        )
        awaitCondition { applyCalls == 1 }
        assertTrue(PrivilegedBridge.hasActiveOsThemeRequest())
        assertEquals(listOf(false), applyReconcileFlags.toList())

        // Helper reconnect while active request is still undelivered performs a full apply (reconcileOnly = false)
        val helper1b = makeHelper()
        PrivilegedBridge.onHelperBinderReceived(helper1b)
        awaitCondition { applyCalls == 2 }
        assertEquals(listOf(false, false), applyReconcileFlags.toList())

        applyResult = 1
        var reassertCallbackCount = 0
        PrivilegedBridge.reassertOsThemeIfNeeded(context) { reassertCallbackCount++ }
        awaitCondition { applyCalls == 3 && reassertCallbackCount == 1 }
        assertEquals(0, reassertCalls)
        assertEquals(listOf(false, false, false), applyReconcileFlags.toList())

        // 2. HEALTHY -> callback not invoked; REASSERTED -> callback invoked; INACTIVE -> reconcile-only re-hydrate
        reassertResult = PrivilegedHelperMain.OS_THEME_REASSERT_HEALTHY
        PrivilegedBridge.reassertOsThemeIfNeeded(context) { reassertCallbackCount++ }
        awaitCondition { reassertCalls == 1 }
        assertEquals(1, reassertCallbackCount)

        reassertResult = PrivilegedHelperMain.OS_THEME_REASSERT_REASSERTED
        PrivilegedBridge.reassertOsThemeIfNeeded(context) { reassertCallbackCount++ }
        awaitCondition { reassertCalls == 2 && reassertCallbackCount == 2 }

        reassertResult = PrivilegedHelperMain.OS_THEME_REASSERT_INACTIVE
        PrivilegedBridge.reassertOsThemeIfNeeded(context) { reassertCallbackCount++ }
        awaitCondition { reassertCalls == 3 && applyCalls == 4 && reassertCallbackCount == 3 }
        assertEquals(true, applyReconcileFlags.last())

        // 3. Helper restart/reconnect for an already-delivered active OS theme sends reconcileOnly = true
        val helper2 = makeHelper()
        PrivilegedBridge.onHelperBinderReceived(helper2)
        awaitCondition { applyCalls == 5 }
        assertEquals(true, applyReconcileFlags.last())

        // 4. Delivered clearOsThemeOverlay clears desired state and is NOT replayed on subsequent reconnects
        PrivilegedBridge.clearOsThemeOverlay(context, 2, "")
        awaitCondition { clearCalls == 1 && !PrivilegedBridge.hasActiveOsThemeRequest() }

        val helper3 = makeHelper()
        PrivilegedBridge.onHelperBinderReceived(helper3)
        Thread.sleep(60L)
        assertEquals(1, clearCalls)
        assertEquals(5, applyCalls)
    }

    @Test
    fun `setFpsTrackingActive and setDeviceInteractive dispatch transactions and resync on reconnect`() {
        PrivilegedBridge.resetForTesting()
        val fpsStates = mutableListOf<Boolean>()
        val interactiveStates = mutableListOf<Boolean>()

        fun makeHelper(): IBinder = createMockHelperBinder { code, data, reply ->
            when (code) {
                PrivilegedHelperMain.TRANSACTION_REGISTER_CLIENT,
                PrivilegedHelperMain.TRANSACTION_UPDATE_WATCHDOG_STATE -> {
                    reply.writeNoException()
                }
                PrivilegedHelperMain.TRANSACTION_SET_FPS_TRACKING_ACTIVE -> {
                    data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                    fpsStates.add(data.readInt() != 0)
                    reply.writeNoException()
                }
                PrivilegedHelperMain.TRANSACTION_SET_DEVICE_INTERACTIVE -> {
                    data.enforceInterface(PrivilegedHelperMain.DESCRIPTOR)
                    interactiveStates.add(data.readInt() != 0)
                    reply.writeNoException()
                }
            }
        }

        val helper1 = makeHelper()
        setHelperBinder(helper1)

        PrivilegedBridge.setFpsTrackingActive(true)
        PrivilegedBridge.setDeviceInteractive(false)
        assertEquals(listOf(true), fpsStates)
        assertEquals(listOf(false), interactiveStates)

        // Reconnect while non-interactive replays interactive=false and does not enable FPS while asleep
        val helper2 = makeHelper()
        PrivilegedBridge.onHelperBinderReceived(helper2)
        assertEquals(listOf(true), fpsStates)
        assertEquals(listOf(false, false), interactiveStates)

        // Reconnect while interactive + fpsTrackingActive replays fpsTrackingActive=true
        PrivilegedBridge.setDeviceInteractive(true)
        val helper3 = makeHelper()
        PrivilegedBridge.onHelperBinderReceived(helper3)
        assertEquals(listOf(true, true), fpsStates)
    }

    @Test
    fun `ensureStarted launches PrivilegedHelperMain with lean ART flags`() {
        PrivilegedBridge.resetForTesting()
        setPServerCachedBinder(createFakePServerBinder())
        PServerClient.permissionStatusOverride = { _, _ ->
            PServerClient.PermissionStatus(
                canDrawOverlays = true,
                canWriteSettings = true,
                hasUsageStatsAppOp = true,
                grantedRuntimePermissions = setOf(
                    android.Manifest.permission.WRITE_SECURE_SETTINGS,
                    android.Manifest.permission.PACKAGE_USAGE_STATS,
                    android.Manifest.permission.POST_NOTIFICATIONS,
                    android.Manifest.permission.BLUETOOTH_CONNECT
                ),
                ignoringBatteryOptimizations = true
            )
        }
        val spawningField = PrivilegedBridge::class.java
            .getDeclaredField("isSpawning").apply { isAccessible = true }
        val spawningFlag = spawningField.get(PrivilegedBridge) as java.util.concurrent.atomic.AtomicBoolean
        try {
            PrivilegedBridge.ensureStarted(context)
            val deadline = System.currentTimeMillis() + 2_000L
            while (System.currentTimeMillis() < deadline &&
                (spawningFlag.get() || pServerCommands.none { it.contains("launch_helper.sh") })
            ) {
                Thread.sleep(15L)
            }
            val spawnCmd = pServerCommands.firstOrNull { it.contains("launch_helper.sh") }
            assertTrue("Expected short script spawn command, got $pServerCommands", spawnCmd != null)
            assertTrue(spawnCmd!!.startsWith("sh '") && spawnCmd.endsWith("/launch_helper.sh' &"))
            assertFalse("Spawn command should not contain inline app_process", spawnCmd.contains("app_process"))
            val storageCtx = context.createDeviceProtectedStorageContext() ?: context
            val script = java.io.File(storageCtx.filesDir, "launch_helper.sh").readText()
            assertTrue(
                script.contains(
                    "exec /system/bin/app_process -Xusejit:false -Xms2m -Xmx48m /system/bin " +
                        "com.stormpanda.betterdualscreenassistant.privileged.PrivilegedHelperMain"
                )
            )
        } finally {
            PServerClient.permissionStatusOverride = null
        }
    }

    private fun connectFakeNativeDaemon(
        opHandler: (op: Int, payload: ByteArray) -> Pair<Int, ByteArray> = { _, _ ->
            NativeHelperClient.STATUS_OK to ByteArray(0)
        }
    ) {
        NativeHelperClient.transportFactory = { _ ->
            object : NativeSocketTransport {
                private var respBytes = ByteArray(0)
                private var respPos = 0
                private val writeBuf = java.io.ByteArrayOutputStream()

                override val outputStream = object : java.io.OutputStream() {
                    override fun write(b: Int) = writeBuf.write(b)
                    override fun write(b: ByteArray, off: Int, len: Int) = writeBuf.write(b, off, len)
                    override fun flush() {
                        val bytes = writeBuf.toByteArray()
                        if (bytes.size < 12) return
                        val bb = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                        val op = bb.int
                        val reqId = bb.int
                        val plen = bb.int
                        val payload = ByteArray(plen)
                        bb.get(payload)
                        writeBuf.reset()
                        val (status, respPayload) = when (op) {
                            NativeHelperClient.OP_REGISTER_CLIENT,
                            NativeHelperClient.OP_PING ->
                                NativeHelperClient.STATUS_OK to java.nio.ByteBuffer.allocate(4)
                                    .order(java.nio.ByteOrder.LITTLE_ENDIAN)
                                    .putInt(NativeHelperClient.PROTOCOL_VERSION)
                                    .array()
                            else -> opHandler(op, payload)
                        }
                        val hdr = java.nio.ByteBuffer.allocate(12)
                            .order(java.nio.ByteOrder.LITTLE_ENDIAN)
                            .putInt(reqId)
                            .putInt(status)
                            .putInt(respPayload.size)
                            .array()
                        respBytes = hdr + respPayload
                        respPos = 0
                    }
                }

                override val inputStream = object : java.io.InputStream() {
                    override fun read(): Int =
                        if (respPos < respBytes.size) respBytes[respPos++].toInt() and 0xff else -1

                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        if (respPos >= respBytes.size) return -1
                        val n = minOf(len, respBytes.size - respPos)
                        System.arraycopy(respBytes, respPos, b, off, n)
                        respPos += n
                        return n
                    }
                }

                override fun close() {}
            }
        }
        assertTrue(
            NativeHelperClient.connectAndRegister(
                appPackageName = PrivilegedHelperMain.APP_PACKAGE_NAME,
                stockPackageName = "com.retroidpocket.dualscreen.assistant",
                replaceStockPreferred = true,
                blankViaBacklightSysfs = true,
                osThemeActiveHint = false
            )
        )
    }

    @Test
    fun `native daemon routes fast and stock RPCs without spawning Java helper`() {
        val nativeOps = java.util.concurrent.CopyOnWriteArrayList<Int>()
        connectFakeNativeDaemon { op, _ ->
            nativeOps.add(op)
            when (op) {
                NativeHelperClient.OP_READ_FILE -> {
                    val v = "41500".toByteArray(Charsets.UTF_8)
                    NativeHelperClient.STATUS_OK to (
                        java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                            .putInt(v.size).array() + v
                        )
                }
                NativeHelperClient.OP_SET_BACKLIGHT_POWER ->
                    NativeHelperClient.STATUS_OK to byteArrayOf(1)
                NativeHelperClient.OP_SET_STOCK_FROZEN_FOR_BROADCAST ->
                    NativeHelperClient.STATUS_OK to byteArrayOf(1)
                NativeHelperClient.OP_SUPPRESS_STOCK_ASSISTANT ->
                    NativeHelperClient.STATUS_OK to byteArrayOf(1)
                NativeHelperClient.OP_IS_STOCK_ASSISTANT_ACTIVE ->
                    NativeHelperClient.STATUS_OK to byteArrayOf(0)
                else -> NativeHelperClient.STATUS_OK to ByteArray(0)
            }
        }
        PrivilegedBridge.nativeBinaryExistsOverride = { true }

        assertEquals("41500", PrivilegedBridge.readSysfsFile("/sys/class/hwmon/hwmon0/temp1_input"))
        PrivilegedBridge.setBacklightPower(context, 1, true)
        PrivilegedBridge.setStockProcessFrozenForBroadcast(false, context)
        assertEquals(true, PrivilegedBridge.suppressStockAssistant())
        assertEquals(false, PrivilegedBridge.isStockAssistantActive())

        assertTrue(NativeHelperClient.OP_READ_FILE in nativeOps)
        assertTrue(NativeHelperClient.OP_SET_BACKLIGHT_POWER in nativeOps)
        assertTrue(NativeHelperClient.OP_SET_STOCK_FROZEN_FOR_BROADCAST in nativeOps)
        assertTrue(NativeHelperClient.OP_SUPPRESS_STOCK_ASSISTANT in nativeOps)
        assertTrue(NativeHelperClient.OP_IS_STOCK_ASSISTANT_ACTIVE in nativeOps)
        assertTrue(pServerCommands.none { it.contains("launch_helper.sh") })
    }

    @Test
    fun `setDeviceInteractive false shuts down unpinned Java worker immediately when native daemon connected`() {
        connectFakeNativeDaemon()
        var workerShutdownCalled = false
        val workerBinder = mockk<IBinder>(relaxed = true)
        every { workerBinder.isBinderAlive } returns true
        every { workerBinder.transact(any(), any(), any(), any()) } answers {
            val code = firstArg<Int>()
            val reply = thirdArg<Parcel?>()
            reply?.writeNoException()
            when (code) {
                PrivilegedHelperMain.TRANSACTION_PING ->
                    reply?.writeInt(PrivilegedHelperMain.HELPER_PROTOCOL_VERSION)
                PrivilegedHelperMain.TRANSACTION_SHUTDOWN ->
                    workerShutdownCalled = true
            }
            true
        }

        PrivilegedBridge.onHelperBinderReceived(workerBinder, context)
        assertFalse(PrivilegedBridge.isJavaWorkerPinned())

        PrivilegedBridge.setDeviceInteractive(false)
        val deadline = System.currentTimeMillis() + 2_000L
        while (System.currentTimeMillis() < deadline && !workerShutdownCalled) {
            Thread.sleep(15L)
        }
        assertTrue("Expected unpinned Java worker to shut down on screen off", workerShutdownCalled)
    }
}
