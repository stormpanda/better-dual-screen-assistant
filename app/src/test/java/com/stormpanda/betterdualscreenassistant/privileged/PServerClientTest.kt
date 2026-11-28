package com.stormpanda.betterdualscreenassistant.privileged

import android.app.AppOpsManager
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.PowerManager
import android.os.Process
import androidx.test.core.app.ApplicationProvider
import com.stormpanda.betterdualscreenassistant.system.DeviceProfile
import com.stormpanda.betterdualscreenassistant.system.SystemSettingsRepository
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSettings
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
class PServerClientTest {

    private lateinit var context: Context
    private val executedCommands = CopyOnWriteArrayList<Pair<String, String>>()

    @Volatile
    private var commandResponder: (String) -> String = { "" }

    @Volatile
    private var testThread: Thread? = null

    @Before
    fun setUp() {
        testThread = Thread.currentThread()
        DeviceProfile.testOverride = null
        DeviceProfile.resetCacheForTesting()
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(SystemSettingsRepository.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        executedCommands.clear()
        commandResponder = { "" }
        PrivilegedBridge.resetForTesting()
        PServerClient.stockPollIntervalMs = 0L
        PServerClient.stockStartupSettleMs = 0L
        PServerClient.stockStartupFallbackSleepMs = 0L
        PServerClient.permissionStatusOverride = null
        setCachedBinder(createFakePServerBinder())
    }

    @After
    fun tearDown() {
        testThread = null
        DeviceProfile.testOverride = null
        DeviceProfile.resetCacheForTesting()
        PrivilegedBridge.resetForTesting()
        PServerClient.stockSpawnWaitTimeoutMs = 2_500L
        PServerClient.stockStartupWaitTimeoutMs = 2_500L
        PServerClient.stockPollIntervalMs = 80L
        PServerClient.stockStartupSettleMs = 200L
        PServerClient.stockStartupFallbackSleepMs = 800L
        PServerClient.permissionStatusOverride = null
        setCachedBinder(null)
    }

    private fun setCachedBinder(binder: IBinder?) {
        val field = PServerClient::class.java.getDeclaredField("cachedBinder").apply {
            isAccessible = true
        }
        field.set(PServerClient, binder)
    }

    private fun createFakePServerBinder(throwOnTransact: Boolean = false): IBinder {
        val delegate = Binder()
        return object : IBinder by delegate {
            override fun isBinderAlive(): Boolean = true
            override fun pingBinder(): Boolean = true
            override fun transact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (throwOnTransact) {
                    throw RuntimeException("Simulated binder failure")
                }
                assertEquals(0, code)
                data.setDataPosition(0)
                val args = data.createStringArray()
                val cmd = args?.getOrNull(0) ?: ""
                val waitFlag = args?.getOrNull(1) ?: ""
                val onTestThread = Thread.currentThread() === testThread
                if (onTestThread) {
                    executedCommands.add(cmd to waitFlag)
                }
                val output = if (onTestThread) commandResponder(cmd) else ""
                reply?.writeByteArray(output.toByteArray(Charsets.UTF_8))
                reply?.setDataPosition(0)
                return true
            }
        }
    }

    @Test
    fun `shellQuote wraps in single quotes and escapes embedded single quotes`() {
        assertEquals("'hello'", PServerClient.shellQuote("hello"))
        assertEquals("''", PServerClient.shellQuote(""))
        assertEquals("'it'\\''s a test'", PServerClient.shellQuote("it's a test"))
        assertEquals("'; rm -rf /;'", PServerClient.shellQuote("; rm -rf /;"))
    }

    @Test
    fun `isValidPackageName accepts valid Android package names and rejects injections`() {
        assertTrue(PServerClient.isValidPackageName("com.stormpanda.betterdualscreenassistant"))
        assertTrue(PServerClient.isValidPackageName("com.odin.dualscreen.assistant"))
        assertTrue(PServerClient.isValidPackageName("org.example_app2.sub_pkg"))

        assertFalse(PServerClient.isValidPackageName(""))
        assertFalse(PServerClient.isValidPackageName("singleword"))
        assertFalse(PServerClient.isValidPackageName("123.invalid.start"))
        assertFalse(PServerClient.isValidPackageName("com.example..double"))
        assertFalse(PServerClient.isValidPackageName("com.example;id"))
        assertFalse(PServerClient.isValidPackageName("com.example/.."))
    }

    @Test
    fun `exec sends transaction code 0 with command and wait flag and decodes stdout`() {
        commandResponder = { cmd -> "output for $cmd" }
        val result = PServerClient.exec("echo hello", wait = true)
        assertTrue(result.isSuccess)
        assertEquals("output for echo hello", result.getOrNull())
        assertEquals(listOf("echo hello" to "1"), executedCommands)

        val asyncResult = PServerClient.exec("echo async", wait = false)
        assertTrue(asyncResult.isSuccess)
        assertEquals("output for echo async", asyncResult.getOrNull())
        assertEquals("echo async" to "0", executedCommands.last())
    }

    @Test
    fun `exec returns failure Result when transact throws`() {
        setCachedBinder(createFakePServerBinder(throwOnTransact = true))
        val result = PServerClient.exec("id")
        assertTrue(result.isFailure)
    }

    @Test
    fun `ensurePermissionsGranted executes grant commands for valid package and skips invalid package`() {
        PServerClient.permissionStatusOverride = { _, _ ->
            PServerClient.PermissionStatus(
                canDrawOverlays = false,
                canWriteSettings = false,
                hasUsageStatsAppOp = false,
                grantedRuntimePermissions = emptySet(),
                ignoringBatteryOptimizations = false
            )
        }
        PServerClient.ensurePermissionsGranted(context)
        val cmds = executedCommands.map { it.first }
        assertEquals(10, cmds.size)
        assertTrue(cmds.any { it.contains("appops set 'com.stormpanda.betterdualscreenassistant' SYSTEM_ALERT_WINDOW allow") })
        assertTrue(cmds.any { it.contains("appops set 'com.stormpanda.betterdualscreenassistant' WRITE_SETTINGS allow") })
        assertTrue(cmds.any { it.contains("appops set 'com.stormpanda.betterdualscreenassistant' GET_USAGE_STATS allow") })
        assertTrue(cmds.any { it.contains("pm grant 'com.stormpanda.betterdualscreenassistant' android.permission.WRITE_SECURE_SETTINGS") })
        assertTrue(cmds.any { it.contains("pm grant 'com.stormpanda.betterdualscreenassistant' android.permission.PACKAGE_USAGE_STATS") })
        assertTrue(cmds.any { it.contains("pm grant 'com.stormpanda.betterdualscreenassistant' android.permission.BLUETOOTH_CONNECT") })
        assertTrue(cmds.any { it.contains("dumpsys deviceidle whitelist +com.stormpanda.betterdualscreenassistant") })

        executedCommands.clear()
        val badContext = mockk<Context>(relaxed = true)
        every { badContext.packageName } returns "bad;pkg"
        PServerClient.ensurePermissionsGranted(badContext)
        assertTrue(executedCommands.isEmpty())
    }

    @Test
    fun `isReplaceStockPreferred defaults to true and persists updates`() {
        assertTrue(PServerClient.isReplaceStockPreferred(context))

        PServerClient.setReplaceStockPreferred(context, false)
        assertFalse(PServerClient.isReplaceStockPreferred(context))

        PServerClient.setReplaceStockPreferred(context, true)
        assertTrue(PServerClient.isReplaceStockPreferred(context))
    }

    @Test
    fun `isStockAssistantEnabled checks PackageManager state and proc stat for SIGSTOP`() {
        val mockCtx = mockk<Context>(relaxed = true)
        val mockPm = mockk<PackageManager>(relaxed = true)
        every { mockCtx.packageManager } returns mockPm

        // Case 1: Package disabled in PackageManager and no PID running -> false
        every { mockPm.getApplicationEnabledSetting("com.odin.dualscreen.assistant") } returns
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        commandResponder = { "" }
        assertFalse(PServerClient.isStockAssistantEnabled(mockCtx))

        // Case 2: Package enabled in PM, but process is frozen with SIGSTOP (state T) -> false
        every { mockPm.getApplicationEnabledSetting("com.odin.dualscreen.assistant") } returns
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        commandResponder = { cmd ->
            when {
                cmd.startsWith("pidof") -> "4321\n"
                cmd.startsWith("cat /proc/4321/stat") -> "4321 (reen.assistant) T 1 4321 1 0"
                else -> ""
            }
        }
        assertFalse(PServerClient.isStockAssistantEnabled(mockCtx))

        // Case 3: Process is running/sleeping (state S) -> true
        commandResponder = { cmd ->
            when {
                cmd.startsWith("pidof") -> "4321\n"
                cmd.startsWith("cat /proc/4321/stat") -> "4321 (reen.assistant) S 1 4321 1 0"
                else -> ""
            }
        }
        assertTrue(PServerClient.isStockAssistantEnabled(mockCtx))
    }

    @Test
    fun `setStockAssistantEnabled executes ephemeral suppression sequence when disabling and re-enables on disk`() {
        var pidCounter = 1000
        commandResponder = { cmd ->
            if (cmd.startsWith("pidof")) {
                "${pidCounter++}"
            } else {
                ""
            }
        }

        val ok = PServerClient.setStockAssistantEnabled(enabled = false, context = context)
        assertTrue(ok)
        assertTrue(PServerClient.isReplaceStockPreferred(context))

        val cmds = executedCommands.map { it.first }
        // Step 1: stopservice + transient disable TccServices + enable package
        assertTrue(cmds.contains("am stopservice -n com.odin.dualscreen.assistant/.services.TccServices"))
        assertTrue(cmds.contains("pm disable com.odin.dualscreen.assistant/.services.TccServices"))
        // Step 2: kill -9 old PID
        assertTrue(cmds.contains("kill -9 1000"))
        // Step 3: kill -STOP respawned PID
        assertTrue(cmds.contains("kill -STOP 1001"))
        // Step 4: re-enable TccServices on disk so it's never left disabled
        val disableIdx = cmds.indexOf("pm disable com.odin.dualscreen.assistant/.services.TccServices")
        val enableIdx = cmds.lastIndexOf("pm enable com.odin.dualscreen.assistant/.services.TccServices")
        assertTrue(enableIdx > disableIdx)
    }

    @Test
    fun `setStockAssistantEnabled unfreezes and starts TccServices when enabling`() {
        commandResponder = { cmd ->
            if (cmd.startsWith("pidof")) "2222" else ""
        }

        val ok = PServerClient.setStockAssistantEnabled(enabled = true, context = context)
        assertTrue(ok)
        assertFalse(PServerClient.isReplaceStockPreferred(context))

        val cmds = executedCommands.map { it.first }
        assertTrue(cmds.contains("pm enable com.odin.dualscreen.assistant/.services.TccServices"))
        assertTrue(cmds.contains("kill -9 2222"))
        assertTrue(cmds.contains("am startservice -n com.odin.dualscreen.assistant/.services.TccServices"))
    }

    @Test
    fun `ensureStockPackageEnabledOnDisk recovers disabled component and freezes running PID`() {
        val mockCtx = mockk<Context>(relaxed = true)
        val mockPm = mockk<PackageManager>(relaxed = true)
        every { mockCtx.packageManager } returns mockPm
        every { mockPm.getApplicationEnabledSetting("com.odin.dualscreen.assistant") } returns
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED

        commandResponder = { cmd ->
            if (cmd.startsWith("pidof")) "5555" else ""
        }

        PServerClient.ensureStockPackageEnabledOnDisk(mockCtx)
        val cmds = executedCommands.map { it.first }
        assertTrue(cmds.contains("pm enable com.odin.dualscreen.assistant"))
        assertTrue(cmds.contains("pm enable com.odin.dualscreen.assistant/.services.TccServices"))
        assertTrue(cmds.contains("kill -STOP 5555"))
    }

    @Test
    fun `setStockAssistantEnabled targets com_retroidpocket_dualscreen_assistant on Retroid Pocket Duo`() {
        DeviceProfile.testOverride = DeviceProfile.RETROID_POCKET_DUO
        var pidCounter = 3000
        commandResponder = { cmd ->
            if (cmd.startsWith("pidof")) "${pidCounter++}" else ""
        }

        assertTrue(PServerClient.setStockAssistantEnabled(enabled = false, context = context))
        val suppressCmds = executedCommands.map { it.first }
        assertTrue(suppressCmds.contains("am stopservice -n com.retroidpocket.dualscreen.assistant/.services.TccServices"))
        assertTrue(suppressCmds.contains("pm disable com.retroidpocket.dualscreen.assistant/.services.TccServices"))
        assertTrue(suppressCmds.contains("pm enable com.retroidpocket.dualscreen.assistant/.services.TccServices"))

        executedCommands.clear()
        assertTrue(PServerClient.setStockAssistantEnabled(enabled = true, context = context))
        val restoreCmds = executedCommands.map { it.first }
        assertTrue(restoreCmds.contains("am startservice -n com.retroidpocket.dualscreen.assistant/.services.TccServices"))
    }

    @Test
    fun `setStockProcessFrozenForBroadcastFallback resolves Retroid stock package via context when Build MODEL is spoofed`() {
        val mockPm = mockk<PackageManager>()
        val mockCtx = mockk<Context>()
        every { mockCtx.packageManager } returns mockPm
        every {
            mockPm.getApplicationInfo(
                DeviceProfile.RETROID_STOCK_ASSISTANT_PACKAGE,
                PackageManager.MATCH_UNINSTALLED_PACKAGES
            )
        } returns android.content.pm.ApplicationInfo().apply {
            packageName = DeviceProfile.RETROID_STOCK_ASSISTANT_PACKAGE
        }

        commandResponder = { cmd ->
            when {
                cmd.startsWith("pidof com.retroidpocket.dualscreen.assistant") -> "9123"
                cmd.startsWith("cat /proc/9123/stat") -> "9123 (reen.assistant) T 1 9123 1 0"
                else -> ""
            }
        }

        PServerClient.setStockProcessFrozenForBroadcastFallback(freeze = false, context = mockCtx)
        assertTrue(executedCommands.any { it.first == "kill -CONT 9123" })

        PServerClient.setStockProcessFrozenForBroadcastFallback(freeze = true, context = mockCtx)
        assertTrue(executedCommands.any { it.first == "kill -STOP 9123" })
    }

    @Test
    fun `isStockAssistantEnabled detects TccServices running even when process is SIGSTOPped`() {
        DeviceProfile.testOverride = DeviceProfile.RETROID_POCKET_DUO
        val mockCtx = mockk<Context>(relaxed = true)
        val mockPm = mockk<PackageManager>(relaxed = true)
        every { mockCtx.packageManager } returns mockPm
        every { mockPm.getApplicationEnabledSetting(DeviceProfile.RETROID_STOCK_ASSISTANT_PACKAGE) } returns
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED

        commandResponder = { cmd ->
            when {
                cmd.startsWith("pidof") -> "7001"
                cmd.startsWith("dumpsys activity services") -> "1"
                cmd.startsWith("cat /proc/7001/stat") -> "7001 (reen.assistant) T 1 7001 1 0"
                else -> ""
            }
        }

        assertTrue(PServerClient.isStockAssistantEnabled(mockCtx))
    }

    @Test
    fun `setStockAssistantEnabled fallback polls receiver registration and retries on TccServices race`() {
        DeviceProfile.testOverride = DeviceProfile.RETROID_POCKET_DUO
        var currentPid = "1000"
        var regPolls = 0
        var tccRunning = false
        var attempt1EnableSeen = false

        commandResponder = { cmd ->
            when {
                cmd.startsWith("pidof") -> currentPid
                cmd.startsWith("kill -9") -> {
                    currentPid = if (currentPid == "1000") "1001" else "1003"
                    ""
                }
                cmd.startsWith("dumpsys activity broadcasts") -> {
                    regPolls++
                    if (currentPid == "1001" && regPolls < 2) "0" else "1"
                }
                cmd == "pm enable com.retroidpocket.dualscreen.assistant/.services.TccServices" -> {
                    if (!attempt1EnableSeen) {
                        attempt1EnableSeen = true
                        currentPid = "1002"
                        tccRunning = true
                    } else {
                        tccRunning = false
                    }
                    ""
                }
                cmd.startsWith("dumpsys activity services") -> if (tccRunning) "1" else "0"
                else -> ""
            }
        }

        assertTrue(PServerClient.setStockAssistantEnabled(enabled = false, context = context))
        val cmds = executedCommands.map { it.first }
        // Attempt 1 polled receiver registration twice before freezing 1001, and did NOT blindly freeze 1002
        assertFalse(cmds.contains("kill -STOP 1002"))
        // Attempt 2 killed 1002 and cleanly froze 1003 before re-enabling on disk
        val stop1003Idx = cmds.indexOf("kill -STOP 1003")
        val finalEnableIdx = cmds.lastIndexOf("pm enable com.retroidpocket.dualscreen.assistant/.services.TccServices")
        assertTrue(stop1003Idx >= 0)
        assertTrue(finalEnableIdx > stop1003Idx)
    }

    @Test
    fun `ensurePermissionsGranted skips already-granted permissions and executes only missing commands`() {
        val app = context.applicationContext as Application
        val pkg = context.packageName
        val appOps = context.getSystemService(AppOpsManager::class.java)
        val pm = context.getSystemService(PowerManager::class.java)
        val allRuntimePerms = setOf(
            android.Manifest.permission.WRITE_SECURE_SETTINGS,
            android.Manifest.permission.PACKAGE_USAGE_STATS,
            android.Manifest.permission.POST_NOTIFICATIONS,
            android.Manifest.permission.BLUETOOTH_CONNECT
        )

        // 1. All permissions granted via override -> zero shell commands
        PServerClient.permissionStatusOverride = { _, _ ->
            PServerClient.PermissionStatus(
                canDrawOverlays = true,
                canWriteSettings = true,
                hasUsageStatsAppOp = true,
                grantedRuntimePermissions = allRuntimePerms,
                ignoringBatteryOptimizations = true
            )
        }
        executedCommands.clear()
        PServerClient.ensurePermissionsGranted(context)
        assertTrue("Expected zero shell commands when all permissions are already granted", executedCommands.isEmpty())

        // 2. Only WRITE_SETTINGS and battery optimization exemption missing -> only those 3 commands run
        PServerClient.permissionStatusOverride = { _, _ ->
            PServerClient.PermissionStatus(
                canDrawOverlays = true,
                canWriteSettings = false,
                hasUsageStatsAppOp = true,
                grantedRuntimePermissions = allRuntimePerms,
                ignoringBatteryOptimizations = false
            )
        }
        PServerClient.ensurePermissionsGranted(context)
        assertEquals(
            listOf(
                "appops set '$pkg' WRITE_SETTINGS allow",
                "appops set --uid '$pkg' WRITE_SETTINGS allow",
                "dumpsys deviceidle whitelist +$pkg"
            ),
            executedCommands.map { it.first }
        )

        // 3. Live readPermissionStatus path under Robolectric shadows
        PServerClient.permissionStatusOverride = null
        executedCommands.clear()
        try {
            ShadowSettings.setCanDrawOverlays(true)
            shadowOf(appOps).setMode(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                pkg,
                AppOpsManager.MODE_ALLOWED
            )
            shadowOf(app).grantPermissions(*allRuntimePerms.toTypedArray())
            shadowOf(pm).setIgnoringBatteryOptimizations(pkg, true)

            PServerClient.ensurePermissionsGranted(context)
            assertTrue(
                "Expected zero shell commands from live readPermissionStatus when Robolectric shadows are granted",
                executedCommands.isEmpty()
            )
        } finally {
            ShadowSettings.setCanDrawOverlays(false)
        }
    }
}
