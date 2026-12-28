package com.stormpanda.betterdualscreenassistant.privileged

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.stormpanda.betterdualscreenassistant.system.DeviceProfile
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Root companion process launched via PServerBinder using `app_process`.
 * Delivers an in-memory [IBinder] to [PrivilegedBinderProvider] so our user-installed APK
 * can perform system-level Binder and sysfs operations at 120Hz with sub-millisecond latency.
 *
 * Also acts as an event-driven (`IBinder.linkToDeath`) persistent lifecycle supervisor:
 * - Automatically respawns `AssistantForegroundService` (clearing `FLAG_STOPPED` if set by Recents
 *   "Clear All" or RAM cleaners) while the package remains installed & enabled and stock takeover
 *   is active (`replaceStockPreferred == true`), with a rapid-crash circuit breaker.
 * - Restores Dual-Screen display state, unblanks screens, removes OS theme overlays, and wakes
 *   the stock `com.odin.dualscreen.assistant` if our app is uninstalled, disabled, opted out, or
 *   trips the crash-loop circuit breaker.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi")
object PrivilegedHelperMain {
    private const val TAG = "PrivilegedHelperMain"
    const val APP_PACKAGE_NAME = "com.stormpanda.betterdualscreenassistant"
    const val STOCK_PACKAGE_NAME = DeviceProfile.ODIN_STOCK_ASSISTANT_PACKAGE
    const val RETROID_STOCK_PACKAGE_NAME = DeviceProfile.RETROID_STOCK_ASSISTANT_PACKAGE
    const val AUTHORITY = "com.stormpanda.betterdualscreenassistant.privileged"
    const val METHOD_REGISTER_BINDER = "register_binder"
    const val EXTRA_BINDER = "binder"
    const val DESCRIPTOR = "com.stormpanda.betterdualscreenassistant.IPrivilegedHelper"

    const val TRANSACTION_PING = IBinder.FIRST_CALL_TRANSACTION + 0
    const val TRANSACTION_SET_BRIGHTNESS = IBinder.FIRST_CALL_TRANSACTION + 1
    const val TRANSACTION_GET_BRIGHTNESS = IBinder.FIRST_CALL_TRANSACTION + 2
    const val TRANSACTION_SET_PIN_SCREEN_MODE = IBinder.FIRST_CALL_TRANSACTION + 3
    const val TRANSACTION_SET_SYSTEM_PROP = IBinder.FIRST_CALL_TRANSACTION + 4
    const val TRANSACTION_GET_SYSTEM_PROP = IBinder.FIRST_CALL_TRANSACTION + 5
    const val TRANSACTION_FORCE_STOP_PACKAGE = IBinder.FIRST_CALL_TRANSACTION + 6
    const val TRANSACTION_LOCK_SCREEN = IBinder.FIRST_CALL_TRANSACTION + 7
    const val TRANSACTION_GET_SF_FLIPS = IBinder.FIRST_CALL_TRANSACTION + 8
    const val TRANSACTION_READ_FILE = IBinder.FIRST_CALL_TRANSACTION + 9
    const val TRANSACTION_PUT_SYSTEM_SETTING = IBinder.FIRST_CALL_TRANSACTION + 10
    const val TRANSACTION_REGISTER_CLIENT = IBinder.FIRST_CALL_TRANSACTION + 11
    const val TRANSACTION_UPDATE_WATCHDOG_STATE = IBinder.FIRST_CALL_TRANSACTION + 12
    const val TRANSACTION_SHUTDOWN = IBinder.FIRST_CALL_TRANSACTION + 13
    const val TRANSACTION_APPLY_OS_THEME = IBinder.FIRST_CALL_TRANSACTION + 14
    const val TRANSACTION_CLEAR_OS_THEME = IBinder.FIRST_CALL_TRANSACTION + 15
    const val TRANSACTION_SWAP_DISPLAY_TASKS = IBinder.FIRST_CALL_TRANSACTION + 16
    const val TRANSACTION_SET_TOP_SCREEN_BLANKED = IBinder.FIRST_CALL_TRANSACTION + 17
    const val TRANSACTION_GET_GAME_FPS = IBinder.FIRST_CALL_TRANSACTION + 18
    const val TRANSACTION_SET_STOCK_FROZEN_FOR_BROADCAST = IBinder.FIRST_CALL_TRANSACTION + 19
    const val TRANSACTION_SET_BOTTOM_SCREEN_BLANKED = IBinder.FIRST_CALL_TRANSACTION + 20
    const val TRANSACTION_CLEAR_ALL_RECENT_TASKS = IBinder.FIRST_CALL_TRANSACTION + 21
    const val TRANSACTION_START_SCREEN_RECORD = IBinder.FIRST_CALL_TRANSACTION + 22
    const val TRANSACTION_STOP_SCREEN_RECORD = IBinder.FIRST_CALL_TRANSACTION + 23
    const val TRANSACTION_GET_SCREEN_RECORD_STATE = IBinder.FIRST_CALL_TRANSACTION + 24
    const val TRANSACTION_SET_BACKLIGHT_POWER = IBinder.FIRST_CALL_TRANSACTION + 25
    const val TRANSACTION_WINDOW_SESSION_TRANSACT = IBinder.FIRST_CALL_TRANSACTION + 26
    const val TRANSACTION_CAPTURE_SCREENSHOT = IBinder.FIRST_CALL_TRANSACTION + 27
    const val TRANSACTION_GET_SCREEN_CAST_STATE = IBinder.FIRST_CALL_TRANSACTION + 28
    const val TRANSACTION_DISCONNECT_SCREEN_CAST = IBinder.FIRST_CALL_TRANSACTION + 29
    const val TRANSACTION_IS_STOCK_ASSISTANT_ACTIVE = IBinder.FIRST_CALL_TRANSACTION + 30
    const val TRANSACTION_SUPPRESS_STOCK_ASSISTANT = IBinder.FIRST_CALL_TRANSACTION + 31
    const val TRANSACTION_GET_PIN_SCREEN_MODE = IBinder.FIRST_CALL_TRANSACTION + 32
    const val TRANSACTION_REASSERT_OS_THEME_IF_NEEDED = IBinder.FIRST_CALL_TRANSACTION + 33
    const val TRANSACTION_SET_FPS_TRACKING_ACTIVE = IBinder.FIRST_CALL_TRANSACTION + 34
    const val TRANSACTION_SET_DEVICE_INTERACTIVE = IBinder.FIRST_CALL_TRANSACTION + 35
    const val TRANSACTION_GET_MICROPHONE_PRIVACY = IBinder.FIRST_CALL_TRANSACTION + 36
    const val TRANSACTION_SET_MICROPHONE_PRIVACY = IBinder.FIRST_CALL_TRANSACTION + 37

    const val HELPER_PROTOCOL_VERSION = 33
    private const val SENSOR_PRIVACY_MICROPHONE = 1
    private const val SENSOR_PRIVACY_TOGGLE_TYPE_SOFTWARE = 1
    private const val SENSOR_PRIVACY_SOURCE_QS_TILE = 1
    private const val SENSOR_PRIVACY_USER_SYSTEM = 0
    const val OS_THEME_REASSERT_HEALTHY = 0
    const val OS_THEME_REASSERT_REASSERTED = 1
    const val OS_THEME_REASSERT_INACTIVE = 2
    const val OS_THEME_REASSERT_FAILED = -1
    internal val SYSUI_MONET_OVERLAY_NAMES: Set<String> = setOf("neutral", "accent", "dynamic")
    internal const val OS_THEME_REASSERT_MIN_INTERVAL_MS = 500L
    internal const val OS_THEME_REASSERT_WINDOW_MS = 10_000L
    internal const val OS_THEME_REASSERT_MAX_PER_WINDOW = 5

    internal data class OverlayStackEntry(
        val packageName: String,
        val overlayName: String?,
        val isEnabled: Boolean
    )

    internal fun isOsThemeOverlayHealthy(entries: List<OverlayStackEntry>): Boolean {
        val shellIdx = entries.indexOfLast {
            it.packageName == OS_THEME_OWNING_PACKAGE && it.overlayName == OS_THEME_OVERLAY_NAME
        }
        if (shellIdx < 0 || !entries[shellIdx].isEnabled) {
            return false
        }
        val highestSysUiIdx = entries.indexOfLast {
            it.packageName == SYSUI_PACKAGE &&
                it.overlayName in SYSUI_MONET_OVERLAY_NAMES &&
                it.isEnabled
        }
        return highestSysUiIdx < shellIdx
    }
    const val DESCRIPTOR_WINDOW_SESSION = "android.view.IWindowSession"

    internal val CAST_PROJECTION_PACKAGES: Set<String> = setOf(
        "com.google.android.gms",
        "com.google.android.apps.chromecast.app"
    )
    private val GENERIC_CAST_DISPLAY_NAMES: Set<String> = setOf(
        "castdisplay",
        "virtualdisplay",
        "screencast",
        "screen cast",
        "cast",
        "chromecast virtual display"
    )
    private val NON_CAST_GMS_DISPLAY_KEYWORDS: List<String> = listOf(
        "android auto",
        "carprojection",
        "nearby",
        "companion"
    )

    internal data class HelperCastStatus(
        val isCasting: Boolean = false,
        val isConnecting: Boolean = false,
        val deviceName: String = ""
    )
    internal const val SYSTEM_LIB_SEARCH_PATH =
        "/system/lib64:/system/lib:/system_ext/lib64:/system_ext/lib:/product/lib64:/product/lib"
    const val OS_THEME_OWNING_PACKAGE = "com.android.shell"
    const val OS_THEME_OVERLAY_NAME = "os_theme"
    const val SYSUI_PACKAGE = "com.android.systemui"
    private const val TYPED_VALUE_INT_COLOR_ARGB8 = 0x1c
    private const val KEY_THEME_CUSTOMIZATION_PACKAGES = "theme_customization_overlay_packages"

    private const val SF_TRANSACTION_ADD_FPS_LISTENER = 57
    private const val SF_TRANSACTION_REMOVE_FPS_LISTENER = 58
    private const val DESCRIPTOR_SURFACE_COMPOSER = "android.ui.ISurfaceComposer"
    private const val DESCRIPTOR_FPS_LISTENER = "android.gui.IFpsListener"
    private const val DESCRIPTOR_TASK_FPS_CALLBACK = "android.window.ITaskFpsCallback"
    private const val FPS_TASK_REFRESH_INTERVAL_MS = 1000L
    private const val FPS_STALE_TIMEOUT_MS = 1600L

    // StatusBarManager.DISABLE_* flags that hide top-screen status bar elements without blocking hardware keys
    private const val STATUS_BAR_DISABLE_EXPAND = 0x00010000
    private const val STATUS_BAR_DISABLE_NOTIFICATION_ICONS = 0x00020000
    private const val STATUS_BAR_DISABLE_NOTIFICATION_ALERTS = 0x00040000
    private const val STATUS_BAR_DISABLE_SYSTEM_INFO = 0x00100000
    private const val STATUS_BAR_DISABLE_CLOCK = 0x00800000
    private const val STATUS_BAR_BLANK_MASK =
        STATUS_BAR_DISABLE_EXPAND or
            STATUS_BAR_DISABLE_NOTIFICATION_ICONS or
            STATUS_BAR_DISABLE_NOTIFICATION_ALERTS or
            STATUS_BAR_DISABLE_SYSTEM_INFO or
            STATUS_BAR_DISABLE_CLOCK

    internal const val WATCHDOG_POLL_INTERVAL_MS = 250L
    internal const val WATCHDOG_SLEEP_POLL_INTERVAL_MS = 2_000L
    internal const val WATCHDOG_SLEEP_PAUSED_POLL_INTERVAL_MS = 30_000L
    internal const val RESPAWN_RETRY_INTERVAL_MS = 1500L
    internal const val RESPAWN_SLEEP_WINDOW_MS = 10 * 60 * 1000L
    internal const val MAX_SLEEP_RESPAWNS_PER_WINDOW = 5
    internal val SLEEP_RESPAWN_BACKOFF_MS = longArrayOf(5_000L, 15_000L, 30_000L, 60_000L)
    internal const val RESTART_GRACE_MS = 3000L
    internal const val RAPID_CRASH_UPTIME_THRESHOLD_MS = 3000L
    internal const val MAX_RAPID_CRASHES = 8
    internal const val MAX_UNREGISTERED_RESPAWN_ATTEMPTS = 6
    internal const val STOCK_BROADCAST_UNFREEZE_TIMEOUT_MS = 350L
    internal const val STOCK_BROADCAST_MODERN_REFREEZE_DELAY_MS = 600L
    internal const val STOCK_MONITOR_INTERVAL_MS = 5_000L
    internal const val STOCK_AUTO_RESUPPRESS_COOLDOWN_MS = 3_000L
    internal const val STOCK_RESUPPRESS_ESCALATION_WINDOW_MS = 60_000L
    internal val STOCK_RESUPPRESS_BACKOFF_MS = longArrayOf(3_000L, 3_000L, 15_000L, 60_000L, 300_000L)
    internal const val STOCK_SPAWN_WAIT_TIMEOUT_MS = 2_500L
    internal const val STOCK_STARTUP_WAIT_TIMEOUT_MS = 2_500L
    internal const val STOCK_STARTUP_SETTLE_MS = 200L
    internal const val STOCK_STARTUP_FALLBACK_SLEEP_MS = 800L
    internal const val STOCK_POLL_INTERVAL_MS = 80L
    internal val SIGNAL_KILL: Int =
        android.system.OsConstants.SIGKILL.takeIf { it > 0 } ?: 9
    internal val SIGNAL_CONT: Int =
        android.system.OsConstants.SIGCONT.takeIf { it > 0 } ?: 18
    internal val SIGNAL_STOP: Int =
        android.system.OsConstants.SIGSTOP.takeIf { it > 0 } ?: 19

    @JvmStatic
    fun main(args: Array<String>) {
        try {
            try {
                val vmRuntimeClass = Class.forName("dalvik.system.VMRuntime")
                val runtime = vmRuntimeClass.getDeclaredMethod("getRuntime").invoke(null)
                vmRuntimeClass.getDeclaredMethod("setHiddenApiExemptions", Array<String>::class.java)
                    .invoke(runtime, arrayOf("L"))
            } catch (_: Throwable) {
            }
            if (Looper.myLooper() == null) {
                Looper.prepareMainLooper()
            }
            val mainHandler = Handler(Looper.getMainLooper())
            val workerOnly = args.any { it == "--worker-only" }
            // Defer ActivityThread.systemMain() until an operation actually needs a Context
            // so startup avoids loading framework UI/resource state unless required.
            val binder = HelperBinder(null, mainHandler, workerOnlyMode = workerOnly)
            val bundle = Bundle().apply {
                putBinder(EXTRA_BINDER, binder)
            }
            callProviderExternal(AUTHORITY, METHOD_REGISTER_BINDER, null, bundle)
            Log.i(TAG, "Registered privileged helper binder with app process")
            Looper.loop()
        } catch (t: Throwable) {
            Log.e(TAG, "PrivilegedHelperMain fatal error", t)
        }
    }

    internal fun createSystemContextOnLooperThread(): Context? {
        return try {
            try {
                Class.forName("android.view.ThreadedRenderer")
                    .getMethod("disable", Boolean::class.javaPrimitiveType)
                    .invoke(null, true)
            } catch (_: Throwable) {
            }
            val atClass = Class.forName("android.app.ActivityThread")
            val currentAt = atClass.getMethod("currentActivityThread").invoke(null)
                ?: atClass.getMethod("systemMain").invoke(null)
            val sysCtx = atClass.getMethod("getSystemContext").invoke(currentAt) as? Context
            try {
                sysCtx?.applicationInfo?.let { appInfo ->
                    appInfo.flags = appInfo.flags and ApplicationInfo.FLAG_HARDWARE_ACCELERATED.inv()
                }
            } catch (_: Throwable) {
            }
            sysCtx
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to initialize system context on looper thread", t)
            null
        }
    }

    fun callProviderExternal(
        authority: String,
        method: String,
        arg: String?,
        extras: Bundle?
    ): Bundle? {
        val smClass = Class.forName("android.os.ServiceManager")
        val getService = smClass.getMethod("getService", String::class.java)
        val amBinder = getService.invoke(null, "activity") as IBinder
        val amStubClass = Class.forName("android.app.IActivityManager\$Stub")
        val am = amStubClass.getMethod("asInterface", IBinder::class.java).invoke(null, amBinder)

        val token = Binder()
        val getHolder = am.javaClass.getMethod(
            "getContentProviderExternal",
            String::class.java,
            Int::class.javaPrimitiveType,
            IBinder::class.java,
            String::class.java
        )
        val removeProvider = am.javaClass.getMethod(
            "removeContentProviderExternalAsUser",
            String::class.java,
            IBinder::class.java,
            Int::class.javaPrimitiveType
        )
        val holder = getHolder.invoke(am, authority, 0, token, "*helper*") ?: return null
        try {
            val provider = holder.javaClass.getField("provider").get(holder) ?: return null
            val attrSource = AttributionSource.Builder(Process.myUid())
                .setPackageName("com.android.shell")
                .build()
            val callMethod = provider.javaClass.getMethod(
                "call",
                AttributionSource::class.java,
                String::class.java,
                String::class.java,
                String::class.java,
                Bundle::class.java
            )
            return callMethod.invoke(provider, attrSource, authority, method, arg, extras) as? Bundle
        } finally {
            try {
                removeProvider.invoke(am, authority, token, 0)
            } catch (_: Throwable) {
            }
        }
    }

    class HelperBinder(
        initialSystemContext: Context?,
        private val mainHandler: Handler,
        private val workerOnlyMode: Boolean = false
    ) : Binder() {
        private val systemContextLock = Any()

        @Volatile
        private var systemContext: Context? = initialSystemContext
        private val serviceManagerClass = Class.forName("android.os.ServiceManager")
        private val getServiceMethod =
            serviceManagerClass.getMethod("getService", String::class.java)

        private val displayManagerProxy: Any? = try {
            val binder = getServiceMethod.invoke(null, "display") as? IBinder
            if (binder != null) {
                val stubClass = Class.forName("android.hardware.display.IDisplayManager\$Stub")
                stubClass.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            } else {
                null
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to get IDisplayManager", t)
            null
        }

        private val windowManagerProxy: Any? = try {
            val binder = getServiceMethod.invoke(null, "window") as? IBinder
            if (binder != null) {
                val stubClass = Class.forName("android.view.IWindowManager\$Stub")
                stubClass.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            } else {
                null
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to get IWindowManager", t)
            null
        }

        private val activityManagerProxy: Any? = try {
            val binder = getServiceMethod.invoke(null, "activity") as? IBinder
            if (binder != null) {
                val stubClass = Class.forName("android.app.IActivityManager\$Stub")
                stubClass.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            } else {
                null
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to get IActivityManager", t)
            null
        }

        private val activityTaskManagerProxy: Any? = try {
            val binder = getServiceMethod.invoke(null, "activity_task") as? IBinder
            if (binder != null) {
                val stubClass = Class.forName("android.app.IActivityTaskManager\$Stub")
                stubClass.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            } else {
                null
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to get IActivityTaskManager", t)
            null
        }

        private val packageManagerProxy: Any? = try {
            val binder = getServiceMethod.invoke(null, "package") as? IBinder
            if (binder != null) {
                val stubClass = Class.forName("android.content.pm.IPackageManager\$Stub")
                stubClass.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            } else {
                null
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to get IPackageManager", t)
            null
        }

        private val powerManagerProxy: Any? = try {
            val binder = getServiceMethod.invoke(null, "power") as? IBinder
            if (binder != null) {
                val stubClass = Class.forName("android.os.IPowerManager\$Stub")
                stubClass.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            } else {
                null
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to get IPowerManager", t)
            null
        }

        private val overlayManagerProxy: Any? = try {
            val binder = getServiceMethod.invoke(null, "overlay") as? IBinder
            if (binder != null) {
                val stubClass = Class.forName("android.content.om.IOverlayManager\$Stub")
                stubClass.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            } else {
                null
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to get IOverlayManager", t)
            null
        }

        private val uiModeManagerProxy: Any? = try {
            val binder = getServiceMethod.invoke(null, "uimode") as? IBinder
            if (binder != null) {
                val stubClass = Class.forName("android.app.IUiModeManager\$Stub")
                stubClass.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            } else {
                null
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to get IUiModeManager", t)
            null
        }

        private val statusBarServiceProxy: Any? = try {
            val binder = getServiceMethod.invoke(null, "statusbar") as? IBinder
            if (binder != null) {
                val stubClass = Class.forName("com.android.internal.statusbar.IStatusBarService\$Stub")
                stubClass.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            } else {
                null
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to get IStatusBarService", t)
            null
        }

        private val mediaProjectionManagerProxy: Any? by lazy {
            try {
                val binder = getServiceMethod.invoke(null, "media_projection") as? IBinder
                if (binder != null) {
                    val stubClass =
                        Class.forName("android.media.projection.IMediaProjectionManager\$Stub")
                    stubClass.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
                } else {
                    null
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to get IMediaProjectionManager", t)
                null
            }
        }

        private val mediaRouter2Manager: Any? by lazy {
            createMediaRouter2Manager(resolveSystemContext())
        }

        private val mediaRouterServiceProxy: Any? by lazy {
            try {
                val binder = getServiceMethod.invoke(null, "media_router") as? IBinder
                if (binder != null) {
                    val stubClass = Class.forName("android.media.IMediaRouterService\$Stub")
                    stubClass.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
                } else {
                    null
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to get IMediaRouterService", t)
                null
            }
        }

        private val statusBarDisableToken = Binder()
        private var topDisplayContext: Context? = null
        private var topBootProgressBlankView: View? = null
        private var bottomDisplayContext: Context? = null
        private var bottomBootProgressBlankView: View? = null

        private val pServerBinder: IBinder? = try {
            getServiceMethod.invoke(null, "PServerBinder") as? IBinder
        } catch (_: Throwable) {
            null
        }

        private val sysPropsClass = Class.forName("android.os.SystemProperties")
        private val sysPropsSet =
            sysPropsClass.getMethod("set", String::class.java, String::class.java)
        private val sysPropsGet =
            sysPropsClass.getMethod("get", String::class.java, String::class.java)

        @Volatile
        private var clientBinder: IBinder? = null

        @Volatile
        private var clientPackageName: String = APP_PACKAGE_NAME

        @Volatile
        private var replaceStockPreferred: Boolean = true

        @Volatile
        private var savedTopBrightness: Float = 0.4f

        @Volatile
        private var savedBottomBrightness: Float = 0.4f

        @Volatile
        private var savedStockNightMode: Int = -1

        @Volatile
        private var savedStockThemeJson: String = ""

        @Volatile
        private var osThemeOverlayActive: Boolean = false

        @Volatile
        private var lastOverlayResourceNames: Array<String> = emptyArray()

        @Volatile
        private var lastOverlayColorValues: IntArray = IntArray(0)

        @Volatile
        private var pendingThemeRestoreJson: String = ""

        private val osThemeLock = Any()

        private var lastOsThemeReassertElapsedMs: Long = 0L

        private val recentOsThemeReassertTimestamps = ArrayDeque<Long>()

        private val finishThemeJsonRestoreRunnable = Runnable {
            val json = synchronized(osThemeLock) {
                val j = pendingThemeRestoreJson
                pendingThemeRestoreJson = ""
                if (j.isNotEmpty() && !osThemeOverlayActive && !isShuttingDown) j else ""
            }
            if (json.isNotEmpty()) {
                putSecureSettingInternal(KEY_THEME_CUSTOMIZATION_PACKAGES, json)
            }
        }

        @Volatile
        private var deathElapsedRealtime: Long = 0L

        @Volatile
        private var registeredSourceDir: String = ""

        @Volatile
        private var lastClientRegisteredElapsedMs: Long = 0L

        @Volatile
        private var lastRespawnAttemptElapsedMs: Long = 0L

        @Volatile
        private var unregisteredRespawnAttempts: Int = 0

        @Volatile
        private var rapidCrashCount: Int = 0

        private val recentSleepRespawnTimestamps = ArrayDeque<Long>()

        @Volatile
        private var sleepRespawnPaused: Boolean = false

        internal var packageInfoOverride: ((String) -> ApplicationInfo?)? = null
        internal var appProcessRunningOverride: ((String) -> Boolean)? = null
        internal var respawnServiceOverride: ((String) -> Unit)? = null
        internal var restoreStockOverride: (() -> Unit)? = null
        internal var exitProcessOverride: (() -> Unit)? = null
        internal var resolveStockPidOverride: (() -> Int)? = null
        internal var isPidStoppedOverride: ((Int) -> Boolean)? = null
        internal var sendSignalOverride: ((Int, Int) -> Unit)? = null
        internal var modernBroadcastQueueOverride: Boolean? = null
        internal var isTccServiceRunningOverride: ((String) -> Boolean)? = null
        internal var hasStockReceiverRegisteredOverride: ((Int, String) -> Boolean?)? = null
        internal var suppressStockOverride: (() -> Boolean)? = null
        internal var execRootCommandOverride: ((String) -> String)? = null
        internal var resolveAllStockPidsOverride: ((String) -> List<Int>)? = null
        internal var stockPollIntervalMsOverride: Long? = null
        internal var stockStartupSettleMsOverride: Long? = null
        internal var stockStartupFallbackSleepMsOverride: Long? = null
        internal var stockWorkerExecutorOverride: ((Runnable) -> Unit)? = null
        internal var activityTaskManagerOverride: Any? = null
        internal var packageManagerOverride: Any? = null
        internal var launcherPackagesOverride: (() -> Set<String>)? = null
        internal var windowManagerOverride: Any? = null
        internal var screenRecorderOverride: ScreenRecorderEngine? = null
        internal var backlightWriteOverride: ((Int, Boolean) -> Unit)? = null
        internal var screenshotCaptureOverride: ((Int, String, String, String) -> Boolean)? = null
        internal var screenCastStateOverride: (() -> HelperCastStatus)? = null
        internal var disconnectScreenCastOverride: (() -> Boolean)? = null
        internal var microphonePrivacyStateOverride: (() -> Int)? = null
        internal var setMicrophonePrivacyOverride: ((Boolean) -> Boolean)? = null
        internal var commitOsThemeOverlaysOverride: ((Array<String>, IntArray) -> Boolean)? = null
        internal var androidOverlayInfosOverride: (() -> List<OverlayStackEntry>?)? = null
        internal var elapsedRealtimeProvider: () -> Long = { SystemClock.elapsedRealtime() }
        internal var allowedWindowSessionCodesOverride: Set<Int>? = null
        internal var isDeviceInteractiveOverride: (() -> Boolean)? = null
        internal var broadcastWakeLockOverride: ((Boolean) -> Unit)? = null

        private val allowedWindowSessionCodes: Set<Int> by lazy {
            resolveAllowedWindowSessionCodes()
        }

        @Volatile
        private var panel0BacklightBlanked: Boolean = false

        @Volatile
        private var panel1BacklightBlanked: Boolean = false

        @Volatile
        private var cachedDeviceProfile: DeviceProfile? = null

        private fun resolveActiveDeviceProfile(): DeviceProfile {
            DeviceProfile.testOverride?.let { return it }
            cachedDeviceProfile?.let { return it }
            val sysDetected = DeviceProfile.detectFromSystem()
            val resolved = if (sysDetected == DeviceProfile.RETROID_POCKET_DUO ||
                getApplicationInfoInternal(RETROID_STOCK_PACKAGE_NAME)?.packageName == RETROID_STOCK_PACKAGE_NAME
            ) {
                DeviceProfile.RETROID_POCKET_DUO
            } else {
                sysDetected
            }
            cachedDeviceProfile = resolved
            return resolved
        }

        private fun resolveStockPackageInternal(): String =
            resolveActiveDeviceProfile().stockAssistantPackage

        private fun resolveBottomDisplayIdInternal(): Int =
            resolveActiveDeviceProfile().bottomDisplayId

        private fun isStockAssistantPackage(pkg: String): Boolean =
            pkg in DeviceProfile.allStockAssistantPackages

        @Volatile
        private var screenRecorderInstance: ScreenRecorderEngine? = null

        private val screenRecorderLock = Any()

        private val clientLock = Any()

        @Volatile
        private var activeClientDeathRecipient: IBinder.DeathRecipient? = null

        private val stockSuppressionLock = Any()

        @Volatile
        private var isSuppressingStock: Boolean = false

        private val isVerifyingStockService = AtomicBoolean(false)

        private val resuppressBackoffLock = Any()

        @Volatile
        private var lastAutoResuppressElapsedMs: Long = Long.MIN_VALUE

        private var consecutiveResuppressEscapes: Int = 0

        @Volatile
        private var lastVerifiedWindowlessStockPid: Int = -1

        private val stockFreezeLock = Any()

        private val broadcastWakeLockToken = Binder()

        @Volatile
        private var broadcastWakeLockHeld: Boolean = false

        @Volatile
        private var cachedStockPid: Int = -1

        @Volatile
        private var temporarilyUnfrozenStockPid: Int = -1

        private val refreezeStockSafetyRunnable = Runnable {
            setStockProcessFrozenForBroadcastInternal(true)
        }

        private val broadcastWakeLockSafetyRunnable = Runnable {
            synchronized(stockFreezeLock) {
                releaseBroadcastWakeLockLocked()
            }
        }

        private val stockSuppressionMonitorRunnable: Runnable = object : Runnable {
            override fun run() {
                if (isShuttingDown || !replaceStockPreferred || !deviceInteractiveHint) return
                val activeClient = clientBinder
                if (activeClient == null || !activeClient.isBinderAlive) return
                val unfrozenForBroadcast = synchronized(stockFreezeLock) {
                    temporarilyUnfrozenStockPid > 0
                }
                if (!isSuppressingStock && !unfrozenForBroadcast) {
                    val pid = resolveStockPidInternal()
                    if (pid > 0) {
                        if (!isPidStoppedInternal(pid)) {
                            triggerStockResuppressionAsync("monitor_unfrozen_pid_$pid")
                        } else if (pid != lastVerifiedWindowlessStockPid) {
                            triggerStockTccServiceVerificationAsync(pid)
                        }
                    }
                }
                if (deviceInteractiveHint && !isShuttingDown && replaceStockPreferred) {
                    mainHandler.postDelayed(this, STOCK_MONITOR_INTERVAL_MS)
                }
            }
        }

        @Volatile
        private var isShuttingDown: Boolean = false

        @Volatile
        private var fpsTrackingActive: Boolean = false

        @Volatile
        private var deviceInteractiveHint: Boolean = true

        private val fpsSubscriptionLock = Any()

        @Volatile
        private var trackedFpsTaskId: Int = -1

        @Volatile
        private var lastFpsTaskCheckElapsedMs: Long = 0L

        @Volatile
        private var latestReportedTaskFps: Float = 0f

        @Volatile
        private var latestReportedTaskFpsElapsedMs: Long = 0L

        @Volatile
        private var fpsRegisteredViaSurfaceFlinger: Boolean = false

        @Volatile
        private var fpsRegisteredViaWindowManager: Boolean = false

        @Volatile
        private var fpsListenerBinder: IBinder = createFpsListenerBinder(-1)

        @Volatile
        private var activeTaskFpsCallbackProxy: Any? = null

        private fun createFpsListenerBinder(expectedTaskId: Int): IBinder = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code == INTERFACE_TRANSACTION) {
                    reply?.writeString(
                        if (fpsRegisteredViaWindowManager) {
                            DESCRIPTOR_TASK_FPS_CALLBACK
                        } else {
                            DESCRIPTOR_FPS_LISTENER
                        }
                    )
                    return true
                }
                if (code == FIRST_CALL_TRANSACTION) {
                    val primaryDescriptor = if (fpsRegisteredViaWindowManager) {
                        DESCRIPTOR_TASK_FPS_CALLBACK
                    } else {
                        DESCRIPTOR_FPS_LISTENER
                    }
                    val secondaryDescriptor = if (fpsRegisteredViaWindowManager) {
                        DESCRIPTOR_FPS_LISTENER
                    } else {
                        DESCRIPTOR_TASK_FPS_CALLBACK
                    }
                    return try {
                        data.enforceInterface(primaryDescriptor)
                        val fps = data.readFloat()
                        if (fps.isFinite() && fps >= 0f) {
                            onTaskFpsReported(expectedTaskId, fps)
                        }
                        true
                    } catch (_: Throwable) {
                        try {
                            data.setDataPosition(0)
                            data.enforceInterface(secondaryDescriptor)
                            val fps = data.readFloat()
                            if (fps.isFinite() && fps >= 0f) {
                                onTaskFpsReported(expectedTaskId, fps)
                            }
                            true
                        } catch (_: Throwable) {
                            false
                        }
                    }
                }
                return super.onTransact(code, data, reply, flags)
            }
        }

        private fun createTaskFpsCallbackProxy(listenerBinder: IBinder): Any? {
            return try {
                val stubClass = Class.forName("android.window.ITaskFpsCallback\$Stub")
                stubClass.getMethod("asInterface", IBinder::class.java)
                    .invoke(null, listenerBinder)
            } catch (_: Throwable) {
                null
            }
        }

        private val fpsTrackerMaintenanceRunnable: Runnable = object : Runnable {
            override fun run() {
                if (isShuttingDown || !fpsTrackingActive || !deviceInteractiveHint) {
                    unregisterFpsListenerInternal()
                    return
                }
                val activeClient = clientBinder
                if (activeClient == null || !activeClient.isBinderAlive) {
                    unregisterFpsListenerInternal()
                    return
                }
                ensureTargetTaskFpsSubscriptionInternal()
                if (fpsTrackingActive && deviceInteractiveHint && !isShuttingDown) {
                    mainHandler.postDelayed(this, FPS_TASK_REFRESH_INTERVAL_MS)
                }
            }
        }

        private fun onTaskFpsReported(expectedTaskId: Int, fps: Float) {
            val currentTaskId = trackedFpsTaskId
            if (currentTaskId <= 0) return
            if (expectedTaskId > 0 && expectedTaskId != currentTaskId) return
            latestReportedTaskFps = fps
            latestReportedTaskFpsElapsedMs = SystemClock.elapsedRealtime()
        }

        private fun handleClientBinderDied(deadBinder: IBinder) {
            if (isShuttingDown) return
            Log.w(TAG, "Client app process binder died; starting lifecycle check")
            mainHandler.post {
                if (isShuttingDown) return@post
                synchronized(clientLock) {
                    if (clientBinder !== deadBinder) {
                        return@post
                    }
                    clientBinder = null
                    activeClientDeathRecipient = null
                }
                if (packageManagerProxy != null) {
                    cachedAppUid = -1
                }
                onClientDiedRunnable.run()
            }
        }

        private val onClientDiedRunnable = Runnable {
            if (isShuttingDown) return@Runnable
            synchronized(clientLock) {
                clientBinder = null
                activeClientDeathRecipient = null
            }
            val now = elapsedRealtimeProvider()
            deathElapsedRealtime = now
            lastRespawnAttemptElapsedMs = 0L
            unregisteredRespawnAttempts = 0
            val regTime = lastClientRegisteredElapsedMs
            if (regTime > 0L && (now - regTime) < RAPID_CRASH_UPTIME_THRESHOLD_MS) {
                rapidCrashCount++
            } else {
                rapidCrashCount = 0
            }
            mainHandler.removeCallbacks(stockSuppressionMonitorRunnable)
            lastVerifiedWindowlessStockPid = -1
            if (workerOnlyMode) {
                stopScreenRecordIfActiveInternal("worker_client_died")
                unregisterFpsListenerInternal()
                if (topBootProgressBlankView != null) {
                    setTopScreenBlankedInternal(blank = false, showCoverWindow = false)
                    val topCur = getDisplayBrightnessInternal(0).getOrElse(0) { 0.4f }
                    if (topCur < 0.005f) {
                        val restoreTop = if (savedTopBrightness > 0.01f) savedTopBrightness else 0.4f
                        setDisplayBrightnessInternal(0, restoreTop, false)
                    }
                }
                if (bottomBootProgressBlankView != null) {
                    setBottomScreenBlankedInternal(blank = false, showCoverWindow = false)
                    val bottomId = resolveBottomDisplayIdInternal()
                    val bottomCur = getDisplayBrightnessInternal(bottomId).getOrElse(0) { 0.4f }
                    if (bottomCur < 0.005f) {
                        val restoreBottom = if (savedBottomBrightness > 0.01f) savedBottomBrightness else 0.4f
                        setDisplayBrightnessInternal(bottomId, restoreBottom, false)
                    }
                }
                exitHelperProcess()
                return@Runnable
            }
            mainHandler.removeCallbacks(watchdogCheckRunnable)
            val pollIntervalMs = if (isDeviceInteractiveInternal()) {
                WATCHDOG_POLL_INTERVAL_MS
            } else {
                WATCHDOG_SLEEP_POLL_INTERVAL_MS
            }
            mainHandler.postDelayed(watchdogCheckRunnable, pollIntervalMs)
        }

        private val watchdogCheckRunnable: Runnable = object : Runnable {
            override fun run() {
                if (isShuttingDown) return
                val activeClient = clientBinder
                if (activeClient != null && activeClient.isBinderAlive) {
                    return
                }

                val pkg = clientPackageName
                val appInfo = resolveInstalledApplicationInfo(pkg)
                if (appInfo == null || !appInfo.enabled) {
                    Log.i(
                        TAG,
                        "Package $pkg uninstalled or disabled (installed=${appInfo != null}); " +
                            "restoring Dual-Screen and stock assistant"
                    )
                    performRestoreDisplayAndStockAssistant()
                    exitHelperProcess()
                    return
                }

                val now = elapsedRealtimeProvider()
                val interactive = isDeviceInteractiveInternal()
                val pollIntervalMs = if (interactive) {
                    WATCHDOG_POLL_INTERVAL_MS
                } else {
                    WATCHDOG_SLEEP_POLL_INTERVAL_MS
                }
                if (interactive && sleepRespawnPaused) {
                    recentSleepRespawnTimestamps.clear()
                    sleepRespawnPaused = false
                    unregisteredRespawnAttempts = 0
                    lastRespawnAttemptElapsedMs = 0L
                    deviceInteractiveHint = true
                }

                val currentSourceDir = appInfo.sourceDir.orEmpty()
                val apkUpdated = registeredSourceDir.isNotEmpty() &&
                    currentSourceDir.isNotEmpty() &&
                    currentSourceDir != registeredSourceDir

                if (checkAppProcessRunning(pkg)) {
                    // When the same APK process restarts (e.g. respawned after Recents kill),
                    // re-offer our existing HelperBinder so it reconnects without spawning a duplicate helper.
                    // When the APK path changed (in-place update), let the new APK spawn its updated helper.
                    if (!apkUpdated) {
                        try {
                            val bundle = Bundle().apply {
                                putBinder(EXTRA_BINDER, this@HelperBinder)
                            }
                            callProviderExternal(AUTHORITY, METHOD_REGISTER_BINDER, null, bundle)
                        } catch (_: Throwable) {
                        }
                    }
                    val elapsedAfterRestart = now - deathElapsedRealtime
                    if (elapsedAfterRestart >= RESTART_GRACE_MS && clientBinder == null) {
                        Log.i(TAG, "App process $pkg is running with a new helper; exiting old helper")
                        setTopScreenBlankedInternal(blank = false, showCoverWindow = false)
                        setBottomScreenBlankedInternal(blank = false, showCoverWindow = false)
                        unregisterFpsListenerInternal()
                        exitHelperProcess()
                        return
                    }
                    mainHandler.postDelayed(this, pollIntervalMs)
                    return
                }

                // If the user explicitly toggled OFF "Replace Stock Assistant", do not force-respawn.
                if (!replaceStockPreferred) {
                    val elapsed = now - deathElapsedRealtime
                    val forceStopped = (appInfo.flags and ApplicationInfo.FLAG_STOPPED) != 0
                    if (forceStopped || elapsed >= RESTART_GRACE_MS) {
                        Log.i(
                            TAG,
                            "App $pkg stopped while replaceStockPreferred=false; restoring state and exiting"
                        )
                        performRestoreDisplayAndStockAssistant()
                        exitHelperProcess()
                        return
                    }
                    mainHandler.postDelayed(this, pollIntervalMs)
                    return
                }

                if (!interactive) {
                    while (recentSleepRespawnTimestamps.isNotEmpty() &&
                        (now - recentSleepRespawnTimestamps.first()) >= RESPAWN_SLEEP_WINDOW_MS
                    ) {
                        recentSleepRespawnTimestamps.removeFirst()
                    }
                    if (recentSleepRespawnTimestamps.size >= MAX_SLEEP_RESPAWNS_PER_WINDOW) {
                        if (!sleepRespawnPaused) {
                            sleepRespawnPaused = true
                            Log.w(
                                TAG,
                                "Persistent supervisor pausing sleep respawn for $pkg after " +
                                    "${recentSleepRespawnTimestamps.size} attempts in window until wake"
                            )
                        }
                        mainHandler.postDelayed(this, WATCHDOG_SLEEP_PAUSED_POLL_INTERVAL_MS)
                        return
                    }
                    sleepRespawnPaused = false
                }

                // True persistent mode: auto-respawn AssistantForegroundService unless circuit breaker trips.
                if (rapidCrashCount >= MAX_RAPID_CRASHES ||
                    unregisteredRespawnAttempts >= MAX_UNREGISTERED_RESPAWN_ATTEMPTS
                ) {
                    Log.e(
                        TAG,
                        "App $pkg tripped persistent respawn circuit breaker " +
                            "(rapidCrashCount=$rapidCrashCount, attempts=$unregisteredRespawnAttempts); " +
                            "restoring Dual-Screen and stock assistant"
                    )
                    performRestoreDisplayAndStockAssistant()
                    exitHelperProcess()
                    return
                }

                val shouldRespawn = if (interactive) {
                    lastRespawnAttemptElapsedMs == 0L ||
                        (now - lastRespawnAttemptElapsedMs) >= RESPAWN_RETRY_INTERVAL_MS
                } else {
                    val sleepCount = recentSleepRespawnTimestamps.size
                    if (sleepCount == 0) {
                        lastRespawnAttemptElapsedMs == 0L ||
                            (now - lastRespawnAttemptElapsedMs) >= RESPAWN_RETRY_INTERVAL_MS
                    } else {
                        val backoffMs = SLEEP_RESPAWN_BACKOFF_MS[
                            (sleepCount - 1).coerceAtMost(SLEEP_RESPAWN_BACKOFF_MS.lastIndex)
                        ]
                        val lastSleepAttempt = maxOf(
                            lastRespawnAttemptElapsedMs,
                            recentSleepRespawnTimestamps.last()
                        )
                        (now - lastSleepAttempt) >= backoffMs
                    }
                }
                if (shouldRespawn) {
                    lastRespawnAttemptElapsedMs = now
                    unregisteredRespawnAttempts++
                    if (!interactive) {
                        recentSleepRespawnTimestamps.addLast(now)
                    }
                    val stoppedFlag = (appInfo.flags and ApplicationInfo.FLAG_STOPPED) != 0
                    Log.i(
                        TAG,
                        "Persistent supervisor respawning $pkg/.service.AssistantForegroundService " +
                            "(attempt=$unregisteredRespawnAttempts, rapidCrashes=$rapidCrashCount, " +
                            "stoppedFlag=$stoppedFlag)"
                    )
                    performRespawnAssistantService(pkg)
                }

                mainHandler.postDelayed(this, pollIntervalMs)
            }
        }

        @Volatile
        private var cachedAppUid: Int = -1

        private val allowedPackageRegex =
            Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")

        private val allowedWritableSystemProps = setOf(
            "sys.temp.disabled.touch"
        )

        private fun isAuthorizedCaller(callingUid: Int): Boolean {
            if (callingUid == 0) return true
            val cached = cachedAppUid
            if (cached > 0 && callingUid == cached) return true
            val resolvedUid = getApplicationInfoInternal(APP_PACKAGE_NAME)?.uid ?: -1
            if (resolvedUid > 0) {
                cachedAppUid = resolvedUid
                return callingUid == resolvedUid
            }
            return false
        }

        private val shutdownRunnable = Runnable {
            exitHelperProcess()
        }

        private fun exitHelperProcess() {
            stopScreenRecordIfActiveInternal("helper_exit")
            val hook = exitProcessOverride
            if (hook != null) {
                hook()
            } else {
                System.exit(0)
            }
        }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(DESCRIPTOR)
                return true
            }
            val callingUid = getCallingUid()
            if (!isAuthorizedCaller(callingUid)) {
                Log.w(TAG, "Rejected unauthorized HelperBinder transaction $code from UID $callingUid")
                reply?.writeException(SecurityException("Unauthorized caller UID $callingUid"))
                return true
            }
            return try {
                data.enforceInterface(DESCRIPTOR)
                when (code) {
                    TRANSACTION_PING -> {
                        reply?.writeNoException()
                        reply?.writeInt(HELPER_PROTOCOL_VERSION)
                        true
                    }
                    TRANSACTION_SET_BRIGHTNESS -> {
                        val displayId = data.readInt()
                        val brightness = data.readFloat()
                        val temporary = data.readInt() != 0
                        if (!setDisplayBrightnessInternal(displayId, brightness, temporary)) {
                            throw IllegalStateException("setDisplayBrightness($displayId) failed")
                        }
                        reply?.writeNoException()
                        true
                    }
                    TRANSACTION_GET_BRIGHTNESS -> {
                        val displayId = data.readInt()
                        val info = getDisplayBrightnessInternal(displayId)
                        reply?.writeNoException()
                        reply?.writeFloatArray(info)
                        true
                    }
                    TRANSACTION_SET_PIN_SCREEN_MODE -> {
                        val mode = data.readInt()
                        setPinScreenModeInternal(mode)
                        reply?.writeNoException()
                        true
                    }
                    TRANSACTION_SET_SYSTEM_PROP -> {
                        val key = data.readString() ?: ""
                        val value = data.readString() ?: ""
                        if (key in allowedWritableSystemProps) {
                            sysPropsSet.invoke(null, key, value)
                        } else {
                            Log.w(TAG, "Blocked write to non-allowlisted system property: $key")
                        }
                        reply?.writeNoException()
                        true
                    }
                    TRANSACTION_GET_SYSTEM_PROP -> {
                        val key = data.readString() ?: ""
                        val def = data.readString() ?: ""
                        val result = sysPropsGet.invoke(null, key, def) as? String ?: def
                        reply?.writeNoException()
                        reply?.writeString(result)
                        true
                    }
                    TRANSACTION_FORCE_STOP_PACKAGE -> {
                        val pkg = data.readString() ?: ""
                        if (allowedPackageRegex.matches(pkg)) {
                            forceStopPackageInternal(pkg)
                        } else {
                            Log.w(TAG, "Blocked force-stop of invalid package name: $pkg")
                        }
                        reply?.writeNoException()
                        true
                    }
                    TRANSACTION_LOCK_SCREEN -> {
                        lockScreenInternal()
                        reply?.writeNoException()
                        true
                    }
                    TRANSACTION_GET_SF_FLIPS -> {
                        val flips = getSurfaceFlingerFlipsInternal()
                        reply?.writeNoException()
                        reply?.writeInt(flips)
                        true
                    }
                    TRANSACTION_READ_FILE -> {
                        val path = data.readString() ?: ""
                        val content = if (!path.contains("..") &&
                            (path.startsWith("/sys/") || path == "/proc/stat")
                        ) {
                            try {
                                val file = File(path)
                                val canon = file.canonicalPath
                                if (canon.startsWith("/sys/") || canon == "/proc/stat") {
                                    file.readText().trim()
                                } else {
                                    Log.w(TAG, "Blocked symlink read escaping sysfs: $path -> $canon")
                                    ""
                                }
                            } catch (_: Throwable) {
                                ""
                            }
                        } else {
                            Log.w(TAG, "Blocked read of non-sysfs file path: $path")
                            ""
                        }
                        reply?.writeNoException()
                        reply?.writeString(content)
                        true
                    }
                    TRANSACTION_PUT_SYSTEM_SETTING -> {
                        val type = data.readString() ?: "int"
                        val key = data.readString() ?: ""
                        val value = data.readString() ?: ""
                        if (key.isNotEmpty()) {
                            when (type) {
                                "secure" -> putSecureSettingInternal(key, value)
                                "global" -> putGlobalSettingInternal(key, value)
                                else -> putSystemSettingInternal(key, value)
                            }
                        }
                        reply?.writeNoException()
                        true
                    }
                    TRANSACTION_REGISTER_CLIENT -> {
                        val newClient = data.readStrongBinder()
                        val rawPkg = data.readString() ?: APP_PACKAGE_NAME
                        val pkg = if (rawPkg == APP_PACKAGE_NAME) rawPkg else APP_PACKAGE_NAME
                        val replaceStock = data.readInt() != 0
                        val topBright = data.readFloat()
                        val bottomBright = data.readFloat()
                        registerClientInternal(newClient, pkg, replaceStock, topBright, bottomBright)
                        reply?.writeNoException()
                        true
                    }
                    TRANSACTION_UPDATE_WATCHDOG_STATE -> {
                        val newReplace = data.readInt() != 0
                        replaceStockPreferred = newReplace
                        val topBright = data.readFloat()
                        val bottomBright = data.readFloat()
                        if (topBright > 0f) savedTopBrightness = topBright
                        if (bottomBright > 0f) savedBottomBrightness = bottomBright
                        if (!newReplace) {
                            mainHandler.removeCallbacks(stockSuppressionMonitorRunnable)
                            synchronized(stockFreezeLock) {
                                mainHandler.removeCallbacks(refreezeStockSafetyRunnable)
                                releaseBroadcastWakeLockLocked()
                                temporarilyUnfrozenStockPid = -1
                                lastVerifiedWindowlessStockPid = -1
                            }
                        } else if (!workerOnlyMode && !isShuttingDown) {
                            val activeClient = clientBinder
                            if (activeClient != null && activeClient.isBinderAlive && deviceInteractiveHint) {
                                mainHandler.removeCallbacks(stockSuppressionMonitorRunnable)
                                mainHandler.postDelayed(
                                    stockSuppressionMonitorRunnable,
                                    STOCK_MONITOR_INTERVAL_MS
                                )
                            }
                        }
                        reply?.writeNoException()
                        true
                    }
                    TRANSACTION_SHUTDOWN -> {
                        if (!workerOnlyMode) {
                            setStockProcessFrozenForBroadcastInternal(true)
                            synchronized(stockFreezeLock) {
                                releaseBroadcastWakeLockLocked()
                            }
                        }
                        isShuttingDown = true
                        fpsTrackingActive = false
                        mainHandler.removeCallbacks(refreezeStockSafetyRunnable)
                        mainHandler.removeCallbacks(stockSuppressionMonitorRunnable)
                        lastVerifiedWindowlessStockPid = -1
                        mainHandler.removeCallbacks(watchdogCheckRunnable)
                        mainHandler.removeCallbacks(onClientDiedRunnable)
                        mainHandler.removeCallbacks(fpsTrackerMaintenanceRunnable)
                        mainHandler.removeCallbacks(finishThemeJsonRestoreRunnable)
                        unregisterFpsListenerInternal()
                        stopScreenRecordIfActiveInternal("shutdown")
                        mainHandler.post {
                            setTopScreenBlankedInternal(blank = false, showCoverWindow = false)
                            setBottomScreenBlankedInternal(blank = false, showCoverWindow = false)
                        }
                        unlinkClientDeath()
                        reply?.writeNoException()
                        mainHandler.postDelayed(shutdownRunnable, 80L)
                        true
                    }
                    TRANSACTION_APPLY_OS_THEME -> {
                        val resourceNames = data.createStringArray() ?: emptyArray()
                        val colorValues = data.createIntArray() ?: IntArray(0)
                        val targetNightMode = data.readInt()
                        val savedNightMode = data.readInt()
                        val injectedThemeJson = data.readString() ?: ""
                        val savedThemeJson = data.readString() ?: ""
                        val reconcileOnly = if (data.dataAvail() >= 4) data.readInt() != 0 else false
                        val callingToken = Binder.clearCallingIdentity()
                        val applied = try {
                            applyOsThemeOverlayInternal(
                                resourceNames = resourceNames,
                                colorValues = colorValues,
                                targetNightMode = targetNightMode,
                                savedNightMode = savedNightMode,
                                injectedThemeJson = injectedThemeJson,
                                savedThemeJson = savedThemeJson,
                                reconcileOnly = reconcileOnly
                            )
                        } finally {
                            Binder.restoreCallingIdentity(callingToken)
                        }
                        reply?.writeNoException()
                        reply?.writeInt(if (applied) 1 else 0)
                        true
                    }
                    TRANSACTION_CLEAR_OS_THEME -> {
                        val restoreNightMode = data.readInt()
                        val restoreThemeJson = data.readString() ?: ""
                        val callingToken = Binder.clearCallingIdentity()
                        try {
                            clearOsThemeOverlayInternal(restoreNightMode, restoreThemeJson)
                        } finally {
                            Binder.restoreCallingIdentity(callingToken)
                        }
                        reply?.writeNoException()
                        true
                    }
                    TRANSACTION_SWAP_DISPLAY_TASKS -> {
                        val swapped = swapDisplayTasksInternal()
                        reply?.writeNoException()
                        reply?.writeInt(if (swapped) 1 else 0)
                        true
                    }
                    TRANSACTION_SET_TOP_SCREEN_BLANKED -> {
                        val blank = data.readInt() != 0
                        val showCoverWindow = data.readInt() != 0
                        mainHandler.post {
                            setTopScreenBlankedInternal(blank, showCoverWindow)
                        }
                        reply?.writeNoException()
                        true
                    }
                    TRANSACTION_GET_GAME_FPS -> {
                        val fps = getGameFpsInternal()
                        reply?.writeNoException()
                        reply?.writeFloat(fps)
                        true
                    }
                    TRANSACTION_SET_STOCK_FROZEN_FOR_BROADCAST -> {
                        val freeze = data.readInt() != 0
                        setStockProcessFrozenForBroadcastInternal(freeze)
                        reply?.writeNoException()
                        true
                    }
                    TRANSACTION_SET_BOTTOM_SCREEN_BLANKED -> {
                        val blank = data.readInt() != 0
                        val showCoverWindow = data.readInt() != 0
                        mainHandler.post {
                            setBottomScreenBlankedInternal(blank, showCoverWindow)
                        }
                        reply?.writeNoException()
                        true
                    }
                    TRANSACTION_CLEAR_ALL_RECENT_TASKS -> {
                        val clearedCount = clearAllRecentTasksInternal()
                        reply?.writeNoException()
                        reply?.writeInt(clearedCount)
                        true
                    }
                    TRANSACTION_START_SCREEN_RECORD -> {
                        val targetMode = data.readInt()
                        val includeInternalAudio = data.readInt() != 0
                        val includeMicAudio = data.readInt() != 0
                        val fps = data.readInt()
                        val outputPath = data.readString() ?: ""
                        val callingToken = Binder.clearCallingIdentity()
                        val (started, status) = try {
                            val ok = startScreenRecordInternal(
                                targetMode = targetMode,
                                includeInternalAudio = includeInternalAudio,
                                includeMicAudio = includeMicAudio,
                                fps = fps,
                                outputPath = outputPath
                            )
                            ok to getScreenRecordStatusInternal()
                        } finally {
                            Binder.restoreCallingIdentity(callingToken)
                        }
                        reply?.writeNoException()
                        reply?.writeInt(if (started) 1 else 0)
                        writeScreenRecordStatusToParcel(reply, status)
                        true
                    }
                    TRANSACTION_STOP_SCREEN_RECORD -> {
                        val reason = data.readString()?.takeIf { it.isNotBlank() } ?: "user"
                        val callingToken = Binder.clearCallingIdentity()
                        val status = try {
                            stopScreenRecordInternal(reason)
                        } finally {
                            Binder.restoreCallingIdentity(callingToken)
                        }
                        reply?.writeNoException()
                        writeScreenRecordStatusToParcel(reply, status)
                        true
                    }
                    TRANSACTION_GET_SCREEN_RECORD_STATE -> {
                        val status = getScreenRecordStatusInternal()
                        reply?.writeNoException()
                        writeScreenRecordStatusToParcel(reply, status)
                        true
                    }
                    TRANSACTION_SET_BACKLIGHT_POWER -> {
                        val panelIndex = data.readInt()
                        val blanked = data.readInt() != 0
                        if (!setBacklightPowerInternal(panelIndex, blanked)) {
                            throw IllegalStateException("setBacklightPower($panelIndex) failed")
                        }
                        reply?.writeNoException()
                        true
                    }
                    TRANSACTION_WINDOW_SESSION_TRANSACT -> {
                        val sessionBinder = data.readStrongBinder()
                        val targetCode = data.readInt()
                        val targetFlags = data.readInt()
                        val forwardData = Parcel.obtain()
                        val forwardReply = Parcel.obtain()
                        try {
                            val rem = data.dataAvail()
                            if (rem > 0) {
                                forwardData.appendFrom(data, data.dataPosition(), rem)
                            }
                            if (!isAuthorizedWindowSessionCall(sessionBinder, targetCode, forwardData)) {
                                Log.w(
                                    TAG,
                                    "Rejected unauthorized TRANSACTION_WINDOW_SESSION_TRANSACT (code=$targetCode)"
                                )
                                reply?.writeNoException()
                                reply?.writeInt(0)
                                return true
                            }
                            val callingToken = Binder.clearCallingIdentity()
                            val ok = try {
                                sessionBinder != null &&
                                    sessionBinder.transact(targetCode, forwardData, forwardReply, targetFlags)
                            } finally {
                                Binder.restoreCallingIdentity(callingToken)
                            }
                            reply?.writeNoException()
                            reply?.writeInt(if (ok) 1 else 0)
                            if (ok && reply != null && forwardReply.dataSize() > 0) {
                                reply.appendFrom(forwardReply, 0, forwardReply.dataSize())
                            }
                        } catch (t: Throwable) {
                            Log.w(TAG, "TRANSACTION_WINDOW_SESSION_TRANSACT failed (code=$targetCode)", t)
                            reply?.writeNoException()
                            reply?.writeInt(0)
                        } finally {
                            forwardData.recycle()
                            forwardReply.recycle()
                        }
                        true
                    }
                    TRANSACTION_CAPTURE_SCREENSHOT -> {
                        val targetMode = data.readInt()
                        val topPath = data.readString() ?: ""
                        val bottomPath = data.readString() ?: ""
                        val combinedPath = if (data.dataAvail() > 0) data.readString() ?: "" else ""
                        val callingToken = Binder.clearCallingIdentity()
                        val ok = try {
                            captureScreenshotInternal(targetMode, topPath, bottomPath, combinedPath)
                        } finally {
                            Binder.restoreCallingIdentity(callingToken)
                        }
                        reply?.writeNoException()
                        reply?.writeInt(if (ok) 1 else 0)
                        true
                    }
                    TRANSACTION_GET_SCREEN_CAST_STATE -> {
                        val callingToken = Binder.clearCallingIdentity()
                        val status = try {
                            getScreenCastStateInternal()
                        } finally {
                            Binder.restoreCallingIdentity(callingToken)
                        }
                        reply?.writeNoException()
                        writeScreenCastStatusToParcel(reply, status)
                        true
                    }
                    TRANSACTION_DISCONNECT_SCREEN_CAST -> {
                        val callingToken = Binder.clearCallingIdentity()
                        val ok = try {
                            disconnectScreenCastInternal()
                        } finally {
                            Binder.restoreCallingIdentity(callingToken)
                        }
                        reply?.writeNoException()
                        reply?.writeInt(if (ok) 1 else 0)
                        true
                    }
                    TRANSACTION_IS_STOCK_ASSISTANT_ACTIVE -> {
                        val callingToken = Binder.clearCallingIdentity()
                        val active = try {
                            isStockAssistantActiveInternal()
                        } finally {
                            Binder.restoreCallingIdentity(callingToken)
                        }
                        reply?.writeNoException()
                        reply?.writeInt(if (active) 1 else 0)
                        true
                    }
                    TRANSACTION_SUPPRESS_STOCK_ASSISTANT -> {
                        val callingToken = Binder.clearCallingIdentity()
                        val ok = try {
                            suppressStockAssistantInternal()
                        } finally {
                            Binder.restoreCallingIdentity(callingToken)
                        }
                        reply?.writeNoException()
                        reply?.writeInt(if (ok) 1 else 0)
                        true
                    }
                    TRANSACTION_GET_PIN_SCREEN_MODE -> {
                        val mode = getPinScreenModeInternal()
                        reply?.writeNoException()
                        reply?.writeInt(mode)
                        true
                    }
                    TRANSACTION_REASSERT_OS_THEME_IF_NEEDED -> {
                        val callingToken = Binder.clearCallingIdentity()
                        val status = try {
                            reassertOsThemeIfNeededInternal()
                        } finally {
                            Binder.restoreCallingIdentity(callingToken)
                        }
                        reply?.writeNoException()
                        reply?.writeInt(status)
                        true
                    }
                    TRANSACTION_SET_FPS_TRACKING_ACTIVE -> {
                        val active = data.readInt() != 0
                        setFpsTrackingActiveInternal(active)
                        reply?.writeNoException()
                        true
                    }
                    TRANSACTION_SET_DEVICE_INTERACTIVE -> {
                        val interactive = data.readInt() != 0
                        setDeviceInteractiveInternal(interactive)
                        reply?.writeNoException()
                        true
                    }
                    TRANSACTION_GET_MICROPHONE_PRIVACY -> {
                        val callingToken = Binder.clearCallingIdentity()
                        val state = try {
                            getMicrophonePrivacyEnabledInternal()
                        } finally {
                            Binder.restoreCallingIdentity(callingToken)
                        }
                        reply?.writeNoException()
                        reply?.writeInt(state)
                        true
                    }
                    TRANSACTION_SET_MICROPHONE_PRIVACY -> {
                        val muted = data.readInt() != 0
                        val callingToken = Binder.clearCallingIdentity()
                        val ok = try {
                            setMicrophonePrivacyEnabledInternal(muted)
                        } finally {
                            Binder.restoreCallingIdentity(callingToken)
                        }
                        reply?.writeNoException()
                        reply?.writeInt(if (ok) 1 else 0)
                        true
                    }
                    else -> super.onTransact(code, data, reply, flags)
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Error in HelperBinder transaction $code", t)
                reply?.writeException(Exception(t.message ?: "HelperBinder error"))
                true
            }
        }

        private fun registerClientInternal(
            newClient: IBinder?,
            pkg: String,
            replaceStock: Boolean,
            topBright: Float,
            bottomBright: Float
        ) {
            val installedSourceDir = resolveInstalledApplicationInfo(pkg)?.sourceDir.orEmpty()
            var linkFailed = false
            synchronized(clientLock) {
                unlinkClientDeathLocked()
                clientPackageName = pkg
                replaceStockPreferred = replaceStock
                if (topBright > 0f) savedTopBrightness = topBright
                if (bottomBright > 0f) savedBottomBrightness = bottomBright
                registeredSourceDir = installedSourceDir
                clientBinder = newClient
                unregisteredRespawnAttempts = 0
                lastRespawnAttemptElapsedMs = 0L
                synchronized(resuppressBackoffLock) {
                    consecutiveResuppressEscapes = 0
                    lastAutoResuppressElapsedMs = Long.MIN_VALUE
                }
                mainHandler.removeCallbacks(watchdogCheckRunnable)
                mainHandler.removeCallbacks(onClientDiedRunnable)
                mainHandler.removeCallbacks(fpsTrackerMaintenanceRunnable)
                mainHandler.removeCallbacks(stockSuppressionMonitorRunnable)
                if (newClient != null) {
                    lastClientRegisteredElapsedMs = elapsedRealtimeProvider()
                    sleepRespawnPaused = false
                    val recipient = IBinder.DeathRecipient { handleClientBinderDied(newClient) }
                    try {
                        newClient.linkToDeath(recipient, 0)
                        activeClientDeathRecipient = recipient
                    } catch (_: Throwable) {
                        clientBinder = null
                        activeClientDeathRecipient = null
                        linkFailed = true
                    }
                }
            }
            if (newClient != null) {
                if (linkFailed) {
                    mainHandler.post(onClientDiedRunnable)
                } else {
                    if (fpsTrackingActive && deviceInteractiveHint) {
                        mainHandler.post(fpsTrackerMaintenanceRunnable)
                    } else {
                        unregisterFpsListenerInternal()
                    }
                    if (!workerOnlyMode && replaceStockPreferred && deviceInteractiveHint) {
                        mainHandler.postDelayed(
                            stockSuppressionMonitorRunnable,
                            STOCK_MONITOR_INTERVAL_MS
                        )
                    }
                }
            } else {
                unregisterFpsListenerInternal()
            }
        }

        private fun setFpsTrackingActiveInternal(active: Boolean) {
            fpsTrackingActive = active
            mainHandler.removeCallbacks(fpsTrackerMaintenanceRunnable)
            if (active && !isShuttingDown && deviceInteractiveHint) {
                val activeClient = clientBinder
                if (activeClient != null && activeClient.isBinderAlive) {
                    mainHandler.post(fpsTrackerMaintenanceRunnable)
                    return
                }
            }
            unregisterFpsListenerInternal()
        }

        private fun setDeviceInteractiveInternal(interactive: Boolean) {
            deviceInteractiveHint = interactive
            if (!interactive) {
                mainHandler.removeCallbacks(stockSuppressionMonitorRunnable)
                mainHandler.removeCallbacks(fpsTrackerMaintenanceRunnable)
                unregisterFpsListenerInternal()
            } else if (!isShuttingDown) {
                recentSleepRespawnTimestamps.clear()
                sleepRespawnPaused = false
                synchronized(resuppressBackoffLock) {
                    consecutiveResuppressEscapes = 0
                    lastAutoResuppressElapsedMs = Long.MIN_VALUE
                }
                val activeClient = clientBinder
                if (activeClient != null && activeClient.isBinderAlive) {
                    if (!workerOnlyMode && replaceStockPreferred) {
                        mainHandler.removeCallbacks(stockSuppressionMonitorRunnable)
                        mainHandler.postDelayed(
                            stockSuppressionMonitorRunnable,
                            STOCK_MONITOR_INTERVAL_MS
                        )
                    }
                    if (fpsTrackingActive) {
                        mainHandler.removeCallbacks(fpsTrackerMaintenanceRunnable)
                        mainHandler.post(fpsTrackerMaintenanceRunnable)
                    }
                } else if (!workerOnlyMode && replaceStockPreferred && deathElapsedRealtime > 0L) {
                    unregisteredRespawnAttempts = 0
                    lastRespawnAttemptElapsedMs = 0L
                    mainHandler.removeCallbacks(watchdogCheckRunnable)
                    mainHandler.post(watchdogCheckRunnable)
                }
            }
        }

        private fun unlinkClientDeath() {
            synchronized(clientLock) {
                unlinkClientDeathLocked()
            }
        }

        private fun unlinkClientDeathLocked() {
            val old = clientBinder
            val oldRecipient = activeClientDeathRecipient
            clientBinder = null
            activeClientDeathRecipient = null
            if (old != null && oldRecipient != null) {
                try {
                    old.unlinkToDeath(oldRecipient, 0)
                } catch (_: Throwable) {
                }
            }
        }

        private fun putSystemSettingInternal(key: String, value: String) {
            try {
                val extras = Bundle().apply {
                    putString("value", value)
                    putInt("_user", 0)
                }
                callProviderExternal("settings", "PUT_system", key, extras)
            } catch (_: Throwable) {
            }
        }

        private fun putSecureSettingInternal(key: String, value: String) {
            try {
                val extras = Bundle().apply {
                    putString("value", value)
                    putInt("_user", 0)
                }
                callProviderExternal("settings", "PUT_secure", key, extras)
            } catch (_: Throwable) {
            }
        }

        private fun getSecureSettingInternal(key: String): String {
            return try {
                val extras = Bundle().apply {
                    putInt("_user", 0)
                }
                callProviderExternal("settings", "GET_secure", key, extras)
                    ?.getString("value")
                    .orEmpty()
            } catch (_: Throwable) {
                ""
            }
        }

        private fun putGlobalSettingInternal(key: String, value: String) {
            try {
                val extras = Bundle().apply {
                    putString("value", value)
                    putInt("_user", 0)
                }
                callProviderExternal("settings", "PUT_global", key, extras)
            } catch (_: Throwable) {
            }
        }

        private fun swapDisplayTasksInternal(): Boolean {
            val atm = activityTaskManagerProxy ?: return false
            val bottomDisplayId = resolveBottomDisplayIdInternal()
            return try {
                val getTasksMethod = atm.javaClass.getMethod(
                    "getAllRootTaskInfosOnDisplay",
                    Int::class.javaPrimitiveType
                )
                val moveTaskMethod = atm.javaClass.getMethod(
                    "moveRootTaskToDisplay",
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType
                )
                val topTasks = getTasksMethod.invoke(atm, 0) as? List<*> ?: emptyList<Any?>()
                val bottomTasks = getTasksMethod.invoke(atm, bottomDisplayId) as? List<*> ?: emptyList<Any?>()

                val topTaskId = findTopStandardTaskId(topTasks)
                val bottomTaskId = findTopStandardTaskId(bottomTasks)

                when {
                    topTaskId > 0 && bottomTaskId > 0 -> {
                        moveTaskMethod.invoke(atm, topTaskId, bottomDisplayId)
                        moveTaskMethod.invoke(atm, bottomTaskId, 0)
                        true
                    }
                    topTaskId > 0 -> {
                        moveTaskMethod.invoke(atm, topTaskId, bottomDisplayId)
                        true
                    }
                    bottomTaskId > 0 -> {
                        moveTaskMethod.invoke(atm, bottomTaskId, 0)
                        true
                    }
                    else -> false
                }
            } catch (t: Throwable) {
                Log.w(TAG, "swapDisplayTasksInternal failed", t)
                false
            }
        }

        private fun findTopStandardTaskId(tasks: List<*>): Int {
            var fallbackId = -1
            for (task in tasks) {
                if (task == null) continue
                try {
                    val taskId = task.javaClass.getField("taskId").getInt(task)
                    if (taskId <= 0) continue
                    val topActivity =
                        task.javaClass.getField("topActivity").get(task) as? android.content.ComponentName
                            ?: continue
                    val pkg = topActivity.packageName
                    if (pkg == APP_PACKAGE_NAME ||
                        isStockAssistantPackage(pkg) ||
                        pkg == SYSUI_PACKAGE
                    ) {
                        continue
                    }
                    val config = task.javaClass.getField("configuration").get(task)
                    val winConfig = config?.javaClass?.getField("windowConfiguration")?.get(config)
                    val actType = winConfig?.javaClass?.getMethod("getActivityType")?.invoke(winConfig) as? Int ?: 0
                    if (actType != 1) {
                        // 1 == WindowConfiguration.ACTIVITY_TYPE_STANDARD (excludes home/recents)
                        continue
                    }
                    val visible = try {
                        task.javaClass.getField("visible").getBoolean(task)
                    } catch (_: Throwable) {
                        true
                    }
                    if (visible) {
                        return taskId
                    }
                    if (fallbackId < 0) {
                        fallbackId = taskId
                    }
                } catch (_: Throwable) {
                }
            }
            return fallbackId
        }

        /**
         * Closes all visible recent non-launcher app tasks via per-task
         * `IActivityTaskManager.removeTask(taskId)`, skipping any package that declares an
         * Android Home / Secondary Home launcher activity (`CATEGORY_HOME` /
         * `CATEGORY_SECONDARY_HOME`) so dual-screen launchers running a standard task on the
         * secondary display are never terminated.
         *
         * Returns the number of cleared tasks (`>= 0`) or `-1` on error.
         */
        private fun clearAllRecentTasksInternal(): Int {
            val atm = activityTaskManagerOverride ?: activityTaskManagerProxy ?: return -1
            return try {
                val launcherPackages = resolveLauncherPackagesInternal()
                val queryResult = queryClearableRecentTasks(atm, launcherPackages)
                val removeTaskMethod = atm.javaClass.methods.firstOrNull { m ->
                    m.name == "removeTask" &&
                        m.parameterTypes.size == 1 &&
                        m.parameterTypes[0] == Int::class.javaPrimitiveType
                }
                if (removeTaskMethod != null) {
                    var removed = 0
                    for (taskId in queryResult.clearableTaskIds) {
                        val ok = removeTaskMethod.invoke(atm, taskId) as? Boolean ?: false
                        if (ok) removed++
                    }
                    return removed
                }
                if (queryResult.skippedLauncherTask) {
                    return 0
                }
                val removeAllMethod = atm.javaClass.methods.firstOrNull { m ->
                    m.name == "removeAllVisibleRecentTasks" && m.parameterTypes.isEmpty()
                } ?: return -1
                removeAllMethod.invoke(atm)
                queryResult.clearableTaskIds.size
            } catch (t: Throwable) {
                Log.w(TAG, "clearAllRecentTasksInternal failed", t)
                -1
            }
        }

        private data class ClearableRecentTasksResult(
            val clearableTaskIds: List<Int>,
            val skippedLauncherTask: Boolean
        )

        private fun resolveLauncherPackagesInternal(): Set<String> {
            launcherPackagesOverride?.let { return it() }
            val pm = packageManagerOverride ?: packageManagerProxy ?: return emptySet()
            val queryMethod = pm.javaClass.methods.firstOrNull { m ->
                m.name == "queryIntentActivities" && m.parameterTypes.size == 4
            } ?: return emptySet()
            val flagsParam: Any = if (queryMethod.parameterTypes[2] == Long::class.javaPrimitiveType) {
                0L
            } else {
                0
            }
            val categories = listOf(
                android.content.Intent.CATEGORY_HOME,
                android.content.Intent.CATEGORY_SECONDARY_HOME
            )
            val packages = LinkedHashSet<String>()
            for (category in categories) {
                try {
                    val intent = android.content.Intent(android.content.Intent.ACTION_MAIN)
                        .addCategory(category)
                    val rawResult = queryMethod.invoke(pm, intent, null, flagsParam, 0) ?: continue
                    val resolveInfos: List<*> = when (rawResult) {
                        is List<*> -> rawResult
                        else -> {
                            val getList = rawResult.javaClass.methods.firstOrNull { m ->
                                m.name == "getList" && m.parameterTypes.isEmpty()
                            }
                            getList?.invoke(rawResult) as? List<*> ?: emptyList<Any?>()
                        }
                    }
                    for (info in resolveInfos) {
                        val ri = info as? android.content.pm.ResolveInfo ?: continue
                        val pkg = ri.activityInfo?.packageName
                        if (!pkg.isNullOrEmpty()) {
                            packages.add(pkg)
                        }
                    }
                } catch (_: Throwable) {
                }
            }
            return packages
        }

        private fun queryClearableRecentTasks(
            atm: Any,
            launcherPackages: Set<String>
        ): ClearableRecentTasksResult {
            return try {
                val getRecentMethod = atm.javaClass.methods.firstOrNull { m ->
                    m.name == "getRecentTasks" && m.parameterTypes.size == 3
                } ?: return ClearableRecentTasksResult(emptyList(), false)
                // ActivityManager.RECENT_IGNORE_UNAVAILABLE == 2 (returns tasks visible in Recents)
                val rawResult = getRecentMethod.invoke(atm, 256, 2, 0)
                    ?: return ClearableRecentTasksResult(emptyList(), false)
                val tasks: List<*> = when (rawResult) {
                    is List<*> -> rawResult
                    else -> {
                        val getList = rawResult.javaClass.methods.firstOrNull { m ->
                            m.name == "getList" && m.parameterTypes.isEmpty()
                        }
                        getList?.invoke(rawResult) as? List<*> ?: emptyList<Any?>()
                    }
                }
                val ids = LinkedHashSet<Int>()
                var skippedLauncherTask = false
                for (task in tasks) {
                    if (task == null) continue
                    try {
                        val taskId = task.javaClass.getField("taskId").getInt(task)
                        if (taskId <= 0) continue
                        val pkg = extractTaskPackageName(task)
                        if (pkg == APP_PACKAGE_NAME ||
                            isStockAssistantPackage(pkg) ||
                            pkg == SYSUI_PACKAGE
                        ) {
                            continue
                        }
                        if (pkg.isNotEmpty() && pkg in launcherPackages) {
                            skippedLauncherTask = true
                            continue
                        }
                        val actType = try {
                            val config = task.javaClass.getField("configuration").get(task)
                            val winConfig = config?.javaClass?.getField("windowConfiguration")?.get(config)
                            winConfig?.javaClass?.getMethod("getActivityType")?.invoke(winConfig) as? Int ?: 1
                        } catch (_: Throwable) {
                            1
                        }
                        if (actType != 0 && actType != 1) {
                            continue
                        }
                        ids.add(taskId)
                    } catch (_: Throwable) {
                    }
                }
                ClearableRecentTasksResult(ids.toList(), skippedLauncherTask)
            } catch (_: Throwable) {
                ClearableRecentTasksResult(emptyList(), false)
            }
        }

        private fun extractTaskPackageName(task: Any): String {
            val componentFields = arrayOf("topActivity", "baseActivity", "realActivity", "origActivity")
            for (fieldName in componentFields) {
                val pkg = try {
                    (task.javaClass.getField(fieldName).get(task) as? android.content.ComponentName)
                        ?.packageName
                } catch (_: Throwable) {
                    null
                }
                if (!pkg.isNullOrEmpty()) return pkg
            }
            return try {
                val intent = task.javaClass.getField("baseIntent").get(task) as? android.content.Intent
                intent?.component?.packageName ?: intent?.`package` ?: ""
            } catch (_: Throwable) {
                ""
            }
        }

        private fun resolveInstalledApplicationInfo(pkg: String): ApplicationInfo? {
            packageInfoOverride?.let { return it(pkg) }
            if (!allowedPackageRegex.matches(pkg)) return null
            if (!File("/data/data/$pkg").exists()) {
                return null
            }
            return getApplicationInfoInternal(pkg)
        }

        private fun checkAppProcessRunning(pkg: String): Boolean {
            appProcessRunningOverride?.let { return it(pkg) }
            return isAppProcessRunningInternal(pkg)
        }

        private fun performRespawnAssistantService(pkg: String) {
            val hook = respawnServiceOverride
            if (hook != null) {
                hook(pkg)
            } else {
                respawnAssistantServiceInternal(pkg)
            }
        }

        private fun performRestoreDisplayAndStockAssistant() {
            val hook = restoreStockOverride
            if (hook != null) {
                hook()
            } else {
                restoreDisplayAndStockAssistant()
            }
        }

        private fun respawnAssistantServiceInternal(pkg: String) {
            if (!allowedPackageRegex.matches(pkg)) return
            // 1. Explicitly clear ApplicationInfo.FLAG_STOPPED in PackageManager so service starts
            //    and manifest receivers work immediately even after forceStopPackage.
            val pm = packageManagerProxy
            if (pm != null) {
                try {
                    val setStopped = pm.javaClass.methods.firstOrNull { m ->
                        m.name == "setPackageStoppedState" && m.parameterTypes.size == 3
                    }
                    setStopped?.invoke(pm, pkg, false, 0)
                } catch (t: Throwable) {
                    Log.w(TAG, "setPackageStoppedState($pkg, false) failed", t)
                }
            }

            // 2. Fast path: direct IActivityManager.startService(..., requireForeground = true, ...)
            val am = activityManagerProxy
            if (am != null) {
                try {
                    val startServiceMethod = am.javaClass.methods.firstOrNull { m ->
                        m.name == "startService" && m.parameterTypes.size == 7
                    }
                    if (startServiceMethod != null) {
                        val callingPkg = when (Process.myUid()) {
                            0 -> "root"
                            Process.SYSTEM_UID -> "android"
                            else -> "com.android.shell"
                        }
                        val serviceIntent = android.content.Intent().apply {
                            setClassName(pkg, "$pkg.service.AssistantForegroundService")
                            action = "$pkg.action.START"
                        }
                        val cn = startServiceMethod.invoke(
                            am,
                            null,
                            serviceIntent,
                            null,
                            true, // requireForeground
                            callingPkg,
                            null,
                            0 // userId
                        ) as? android.content.ComponentName
                        if (cn != null && cn.packageName == pkg) {
                            return
                        }
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "Direct IActivityManager.startService failed, falling back to shell", t)
                }
            }

            // 3. Fallback path: `am start-foreground-service` via root shell
            val qPkg = pkg.replace("'", "'\\''")
            execRootCommand(
                "am start-foreground-service --user 0 -a '$qPkg.action.START' -n '$qPkg/.service.AssistantForegroundService'"
            )
        }

        private fun getApplicationInfoInternal(pkg: String): ApplicationInfo? {
            if (!allowedPackageRegex.matches(pkg)) return null
            val pm = packageManagerProxy ?: return null
            return try {
                val method = pm.javaClass.methods.firstOrNull { m ->
                    m.name == "getApplicationInfo" && m.parameterTypes.size == 3
                } ?: return null
                val flagsParam: Any = if (method.parameterTypes[1] == Long::class.javaPrimitiveType) {
                    0L
                } else {
                    0
                }
                method.invoke(pm, pkg, flagsParam, 0) as? ApplicationInfo
            } catch (_: Throwable) {
                null
            }
        }

        private fun isAppProcessRunningInternal(pkg: String): Boolean {
            if (!allowedPackageRegex.matches(pkg)) return false
            val am = activityManagerProxy
            if (am != null) {
                try {
                    @Suppress("UNCHECKED_CAST")
                    val procs = am.javaClass.getMethod("getRunningAppProcesses")
                        .invoke(am) as? List<ActivityManager.RunningAppProcessInfo>
                    if (procs != null) {
                        return procs.any { it.processName == pkg }
                    }
                } catch (_: Throwable) {
                }
            }
            return execRootCommand("pidof '${pkg.replace("'", "'\\''")}'").trim().isNotEmpty()
        }

        private fun execRootCommand(command: String): String {
            execRootCommandOverride?.let { return it(command) }
            val ps = pServerBinder
            if (ps != null && ps.isBinderAlive) {
                val data = Parcel.obtain()
                val reply = Parcel.obtain()
                try {
                    data.writeStringArray(arrayOf(command, "1"))
                    ps.transact(0, data, reply, 0)
                    val bytes = reply.createByteArray()
                    if (bytes != null) {
                        return String(bytes, StandardCharsets.UTF_8).trimEnd()
                    }
                } catch (_: Throwable) {
                } finally {
                    data.recycle()
                    reply.recycle()
                }
            }
            return runProcessWithTimeout(
                args = listOf("/system/bin/sh", "-c", command),
                timeoutMs = 5_000L,
                captureOutput = true
            ).second.trimEnd()
        }

        private fun runProcessWithTimeout(
            args: List<String>,
            timeoutMs: Long,
            captureOutput: Boolean
        ): Pair<Boolean, String> {
            var proc: java.lang.Process? = null
            return try {
                val started = ProcessBuilder(args).redirectErrorStream(true).start()
                proc = started
                var output = ""
                val drainThread = Thread({
                    try {
                        if (captureOutput) {
                            output = started.inputStream.bufferedReader().use { it.readText() }
                        } else {
                            started.inputStream.use { stream ->
                                val buf = ByteArray(4096)
                                while (stream.read(buf) != -1) {
                                    // discard stdout/stderr without blocking child pipe
                                }
                            }
                        }
                    } catch (_: Throwable) {
                    }
                }, "BDSA-HelperProcDrain").apply {
                    isDaemon = true
                    start()
                }
                val completed = started.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
                if (!completed) {
                    started.destroyForcibly()
                }
                drainThread.join(250L)
                val ok = completed && started.exitValue() == 0
                ok to output
            } catch (_: Throwable) {
                try {
                    proc?.destroyForcibly()
                } catch (_: Throwable) {
                }
                false to ""
            }
        }

        private fun doesPidMatchStockPackage(pid: Int): Boolean {
            if (pid <= 0) return false
            return try {
                val raw = File("/proc/$pid/cmdline").readBytes()
                val end = raw.indexOf(0.toByte()).let { if (it >= 0) it else raw.size }
                val cmdline = String(raw, 0, end, StandardCharsets.UTF_8).trim()
                isStockAssistantPackage(cmdline)
            } catch (_: Throwable) {
                false
            }
        }

        private fun resolveStockPidInternal(): Int {
            resolveStockPidOverride?.let { return it() }
            val cached = cachedStockPid
            if (cached > 0 && doesPidMatchStockPackage(cached)) {
                return cached
            }
            val stockPkg = resolveStockPackageInternal()
            val am = activityManagerProxy
            if (am != null) {
                try {
                    @Suppress("UNCHECKED_CAST")
                    val procs = am.javaClass.getMethod("getRunningAppProcesses")
                        .invoke(am) as? List<ActivityManager.RunningAppProcessInfo>
                    val match = procs?.firstOrNull {
                        (it.processName == stockPkg || isStockAssistantPackage(it.processName)) && it.pid > 0
                    }
                    if (match != null) {
                        cachedStockPid = match.pid
                        return match.pid
                    }
                } catch (_: Throwable) {
                }
            }
            val resolved = execRootCommand("pidof $stockPkg")
                .trim()
                .split(Regex("\\s+"))
                .firstOrNull { it.isNotEmpty() && it.all(Char::isDigit) }
                ?.toIntOrNull()
                ?: -1
            if (resolved > 0) {
                cachedStockPid = resolved
            }
            return resolved
        }

        private fun isPidStoppedInternal(pid: Int): Boolean {
            isPidStoppedOverride?.let { return it(pid) }
            if (pid <= 0) return false
            return try {
                File("/proc/$pid/stat").readText().contains(") T ")
            } catch (_: Throwable) {
                false
            }
        }

        private fun sendSignalToStockPidInternal(pid: Int, sig: Int) {
            val hook = sendSignalOverride
            if (hook != null) {
                hook(pid, sig)
                return
            }
            try {
                android.system.Os.kill(pid, sig)
                return
            } catch (_: Throwable) {
            }
            val sigArg = when (sig) {
                SIGNAL_CONT -> "-CONT"
                SIGNAL_KILL -> "-9"
                else -> "-STOP"
            }
            execRootCommand("kill $sigArg $pid")
        }

        private fun resolveBroadcastUnfreezeDelayMs(): Long {
            val modern = modernBroadcastQueueOverride ?: (android.os.Build.VERSION.SDK_INT >= 34)
            return if (modern) {
                STOCK_BROADCAST_MODERN_REFREEZE_DELAY_MS
            } else {
                STOCK_BROADCAST_UNFREEZE_TIMEOUT_MS
            }
        }

        private fun runStockWorker(task: Runnable) {
            val hook = stockWorkerExecutorOverride
            if (hook != null) {
                hook(task)
            } else {
                Thread(task, "BDSA-StockSupervisor").apply {
                    isDaemon = true
                    start()
                }
            }
        }

        private fun triggerStockResuppressionAsync(reason: String) {
            if (!replaceStockPreferred || isShuttingDown || isSuppressingStock) return
            synchronized(resuppressBackoffLock) {
                val now = elapsedRealtimeProvider()
                val last = lastAutoResuppressElapsedMs
                if (last != Long.MIN_VALUE && (now - last) >= STOCK_RESUPPRESS_ESCALATION_WINDOW_MS) {
                    consecutiveResuppressEscapes = 0
                }
                val cooldownMs = STOCK_RESUPPRESS_BACKOFF_MS[
                    consecutiveResuppressEscapes.coerceAtMost(STOCK_RESUPPRESS_BACKOFF_MS.lastIndex)
                ]
                if (last != Long.MIN_VALUE && (now - last) in 0L until cooldownMs) {
                    return
                }
                lastAutoResuppressElapsedMs = now
                consecutiveResuppressEscapes++
            }
            runStockWorker {
                if (!replaceStockPreferred || isShuttingDown) return@runStockWorker
                Log.w(TAG, "Stock assistant escaped ($reason); re-suppressing ephemerally")
                suppressStockAssistantInternal()
            }
        }

        private fun triggerStockTccServiceVerificationAsync(pid: Int) {
            if (!replaceStockPreferred || isShuttingDown || isSuppressingStock) return
            if (!isVerifyingStockService.compareAndSet(false, true)) return
            runStockWorker {
                try {
                    if (!replaceStockPreferred || isShuttingDown || isSuppressingStock) {
                        return@runStockWorker
                    }
                    val stockPkg = resolveStockPackageInternal()
                    if (isTccServiceRunningInternal(stockPkg)) {
                        triggerStockResuppressionAsync("monitor_tcc_service_pid_$pid")
                    } else {
                        lastVerifiedWindowlessStockPid = pid
                    }
                } finally {
                    isVerifyingStockService.set(false)
                }
            }
        }

        private fun resolveAllStockPidsInternal(stockPkg: String): List<Int> {
            resolveAllStockPidsOverride?.let { return it(stockPkg) }
            val am = activityManagerProxy
            if (am != null) {
                try {
                    @Suppress("UNCHECKED_CAST")
                    val procs = am.javaClass.getMethod("getRunningAppProcesses")
                        .invoke(am) as? List<ActivityManager.RunningAppProcessInfo>
                    if (procs != null) {
                        return procs.filter {
                            (it.processName == stockPkg || isStockAssistantPackage(it.processName)) &&
                                it.pid > 0
                        }.map { it.pid }.distinct()
                    }
                } catch (_: Throwable) {
                }
            }
            return execRootCommand("pidof $stockPkg")
                .trim()
                .split(Regex("\\s+"))
                .mapNotNull { token ->
                    token.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }?.toIntOrNull()
                }
                .filter { it > 0 }
                .distinct()
        }

        private fun isTccServiceRunningInternal(stockPkg: String): Boolean {
            isTccServiceRunningOverride?.let { return it(stockPkg) }
            val am = activityManagerProxy
            if (am != null) {
                try {
                    val getServices = am.javaClass.methods.firstOrNull { m ->
                        m.name == "getServices" && m.parameterTypes.size == 2
                    }
                    if (getServices != null) {
                        @Suppress("UNCHECKED_CAST")
                        val services = getServices.invoke(am, 200, 0)
                            as? List<ActivityManager.RunningServiceInfo>
                        if (services != null) {
                            return services.any { info ->
                                info.service?.packageName == stockPkg &&
                                    info.service?.className?.endsWith(".TccServices") == true
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
            }
            val out = execRootCommand("dumpsys activity services $stockPkg | grep -c 'TccServices'")
                .trim()
            return (out.toIntOrNull() ?: 0) > 0
        }

        private fun hasStockReceiverRegisteredInternal(pid: Int, stockPkg: String): Boolean? {
            hasStockReceiverRegisteredOverride?.let { return it(pid, stockPkg) }
            val out = execRootCommand("dumpsys activity broadcasts | grep -cF ' $pid $stockPkg/'")
                .trim()
            return out.toIntOrNull()?.let { it > 0 }
        }

        private fun isStockAssistantActiveInternal(): Boolean {
            val stockPkg = resolveStockPackageInternal()
            val pid = resolveStockPidInternal()
            if (pid > 0) {
                if (isTccServiceRunningInternal(stockPkg)) {
                    return true
                }
                val tempUnfrozen = synchronized(stockFreezeLock) {
                    temporarilyUnfrozenStockPid == pid
                }
                if (tempUnfrozen) {
                    return false
                }
                return !isPidStoppedInternal(pid)
            }
            return getApplicationInfoInternal(stockPkg)?.enabled ?: true
        }

        /**
         * Deterministically suppresses the persistent stock DualScreenAssistant ephemerally:
         * 1. Transiently disables `TccServices` and kills existing stock PIDs.
         * 2. Waits for the respawned persistent process to appear and finish startup
         *    (`ScreenReceiver` registration in `ActivityManager`) before sending `SIGSTOP`,
         *    preventing `failed to complete startup` ANRs on Android 16.
         * 3. Always re-enables the stock package and `TccServices` on disk in `finally`, then
         *    verifies the frozen PID stayed unchanged without `TccServices` running (retrying once
         *    if a race spawned a new PID).
         */
        private fun suppressStockAssistantInternal(): Boolean = synchronized(stockSuppressionLock) {
            isSuppressingStock = true
            try {
                synchronized(stockFreezeLock) {
                    mainHandler.removeCallbacks(refreezeStockSafetyRunnable)
                    releaseBroadcastWakeLockLocked()
                    temporarilyUnfrozenStockPid = -1
                    cachedStockPid = -1
                    lastVerifiedWindowlessStockPid = -1
                }
                suppressStockOverride?.let { return it() }

                val stockPkg = resolveStockPackageInternal()
                val serviceComponent = "$stockPkg/.services.TccServices"
                val pollMs = (stockPollIntervalMsOverride ?: STOCK_POLL_INTERVAL_MS).coerceAtLeast(0L)
                val settleMs = (stockStartupSettleMsOverride ?: STOCK_STARTUP_SETTLE_MS)
                    .coerceAtLeast(0L)
                val fallbackSleepMs =
                    (stockStartupFallbackSleepMsOverride ?: STOCK_STARTUP_FALLBACK_SLEEP_MS)
                        .coerceAtLeast(0L)

                repeat(2) {
                    var newPid = -1
                    try {
                        execRootCommand("am stopservice -n $serviceComponent")
                        execRootCommand("pm disable $serviceComponent")
                        execRootCommand("pm enable $stockPkg")

                        val oldPids = resolveAllStockPidsInternal(stockPkg).toSet()
                        for (oldPid in oldPids) {
                            sendSignalToStockPidInternal(oldPid, SIGNAL_KILL)
                        }

                        val spawnDeadline = SystemClock.elapsedRealtime() + STOCK_SPAWN_WAIT_TIMEOUT_MS
                        var spawnPolls = 0
                        while (true) {
                            val currentPids = resolveAllStockPidsInternal(stockPkg)
                            val candidate = currentPids.firstOrNull { it !in oldPids && it > 0 }
                            if (candidate != null) {
                                newPid = candidate
                                break
                            }
                            spawnPolls++
                            if (SystemClock.elapsedRealtime() >= spawnDeadline || spawnPolls >= 40) {
                                break
                            }
                            if (pollMs > 0L) {
                                try {
                                    Thread.sleep(pollMs)
                                } catch (_: InterruptedException) {
                                    break
                                }
                            }
                        }

                        if (newPid > 0) {
                            val startupDeadline =
                                SystemClock.elapsedRealtime() + STOCK_STARTUP_WAIT_TIMEOUT_MS
                            var startupPolls = 0
                            while (true) {
                                val registered = hasStockReceiverRegisteredInternal(newPid, stockPkg)
                                if (registered == true) {
                                    if (settleMs > 0L) {
                                        try {
                                            Thread.sleep(settleMs)
                                        } catch (_: InterruptedException) {
                                        }
                                    }
                                    break
                                }
                                if (registered == null) {
                                    if (fallbackSleepMs > 0L) {
                                        try {
                                            Thread.sleep(fallbackSleepMs)
                                        } catch (_: InterruptedException) {
                                        }
                                    }
                                    break
                                }
                                if (resolveAllStockPidsOverride == null &&
                                    !doesPidMatchStockPackage(newPid)
                                ) {
                                    break
                                }
                                startupPolls++
                                if (SystemClock.elapsedRealtime() >= startupDeadline ||
                                    startupPolls >= 40
                                ) {
                                    break
                                }
                                if (pollMs > 0L) {
                                    try {
                                        Thread.sleep(pollMs)
                                    } catch (_: InterruptedException) {
                                        break
                                    }
                                }
                            }
                            sendSignalToStockPidInternal(newPid, SIGNAL_STOP)
                        }
                    } finally {
                        execRootCommand("pm enable $stockPkg")
                        execRootCommand("pm enable $serviceComponent")
                        execRootCommand("pm enable $stockPkg/.receivers.BootBroadcastReceiver")
                    }

                    val verifyPids = resolveAllStockPidsInternal(stockPkg)
                    if (newPid > 0 && verifyPids.contains(newPid) && verifyPids.all { it == newPid }) {
                        if (!isPidStoppedInternal(newPid)) {
                            sendSignalToStockPidInternal(newPid, SIGNAL_STOP)
                        }
                        if (!isTccServiceRunningInternal(stockPkg)) {
                            synchronized(stockFreezeLock) {
                                cachedStockPid = newPid
                                lastVerifiedWindowlessStockPid = newPid
                            }
                            return true
                        }
                    }
                }
                return false
            } finally {
                isSuppressingStock = false
            }
        }

        /**
         * Temporarily wakes (`SIGCONT`) or re-freezes (`SIGSTOP`) the windowless stock
         * assistant process around screen/power broadcasts
         * (`ACTION_SCREEN_ON`, `ACTION_SCREEN_OFF`, `ACTION_SHUTDOWN`, `REBOOT`).
         *
         * Because the stock assistant registers a dynamic `ScreenReceiver` in
         * `ThisApplication.onCreate()`, leaving it in `T` (`SIGSTOP`) state during screen
         * broadcasts stalls delivery and triggers a 10s ANR kill-and-respawn with `TccServices`
         * re-bound. On Android 14+ (`BroadcastQueueModernImpl`), screen broadcasts dispatch in
         * parallel per-process queues, so re-freezing relies on the safety timeout
         * ([STOCK_BROADCAST_MODERN_REFREEZE_DELAY_MS]) rather than `postOrderedScreenReceiver`.
         */
        private fun acquireBroadcastWakeLockLocked() {
            mainHandler.removeCallbacks(broadcastWakeLockSafetyRunnable)
            mainHandler.postDelayed(
                broadcastWakeLockSafetyRunnable,
                resolveBroadcastUnfreezeDelayMs() + 500L
            )
            if (broadcastWakeLockHeld) return
            broadcastWakeLockHeld = true
            val override = broadcastWakeLockOverride
            if (override != null) {
                override(true)
                return
            }
            val pm = powerManagerProxy ?: return
            try {
                val methods = pm.javaClass.methods
                val sixArg = methods.firstOrNull {
                    it.name == "acquireWakeLock" && it.parameterCount == 6
                }
                val sevenArg = methods.firstOrNull {
                    it.name == "acquireWakeLock" && it.parameterCount == 7
                }
                val callingPkg = if (Process.myUid() == 0) "android" else APP_PACKAGE_NAME
                if (sevenArg != null) {
                    sevenArg.invoke(
                        pm,
                        broadcastWakeLockToken,
                        1, // PARTIAL_WAKE_LOCK
                        "BDSA:StockBroadcastWindow",
                        callingPkg,
                        null,
                        null,
                        -1
                    )
                } else {
                    sixArg?.invoke(
                        pm,
                        broadcastWakeLockToken,
                        1, // PARTIAL_WAKE_LOCK
                        "BDSA:StockBroadcastWindow",
                        callingPkg,
                        null,
                        null
                    )
                }
            } catch (_: Throwable) {
            }
        }

        private fun releaseBroadcastWakeLockLocked() {
            mainHandler.removeCallbacks(broadcastWakeLockSafetyRunnable)
            if (!broadcastWakeLockHeld) return
            broadcastWakeLockHeld = false
            val override = broadcastWakeLockOverride
            if (override != null) {
                override(false)
                return
            }
            val pm = powerManagerProxy ?: return
            try {
                val releaseMethod = pm.javaClass.methods.firstOrNull {
                    it.name == "releaseWakeLock" && it.parameterCount == 2
                }
                releaseMethod?.invoke(pm, broadcastWakeLockToken, 0)
            } catch (_: Throwable) {
            }
        }

        private fun setStockProcessFrozenForBroadcastInternal(freeze: Boolean) {
            var escapedPid = -1
            synchronized(stockFreezeLock) {
                if (!freeze) {
                    if (!replaceStockPreferred || isShuttingDown || isSuppressingStock) return
                    val pid = resolveStockPidInternal()
                    if (pid <= 0) return
                    if (temporarilyUnfrozenStockPid == pid || isPidStoppedInternal(pid)) {
                        temporarilyUnfrozenStockPid = pid
                        acquireBroadcastWakeLockLocked()
                        sendSignalToStockPidInternal(pid, SIGNAL_CONT)
                        mainHandler.removeCallbacks(refreezeStockSafetyRunnable)
                        mainHandler.postDelayed(
                            refreezeStockSafetyRunnable,
                            resolveBroadcastUnfreezeDelayMs()
                        )
                    } else if (clientBinder?.isBinderAlive == true) {
                        escapedPid = pid
                    }
                } else {
                    mainHandler.removeCallbacks(refreezeStockSafetyRunnable)
                    val pid = temporarilyUnfrozenStockPid
                    temporarilyUnfrozenStockPid = -1
                    try {
                        if (!replaceStockPreferred || isShuttingDown || pid <= 0) return
                        if (resolveStockPidInternal() == pid) {
                            sendSignalToStockPidInternal(pid, SIGNAL_STOP)
                        }
                    } finally {
                        releaseBroadcastWakeLockLocked()
                    }
                }
            }
            if (escapedPid > 0) {
                triggerStockResuppressionAsync("broadcast_escaped_pid_$escapedPid")
            }
        }

        internal fun setBacklightPowerInternal(panelIndex: Int, blanked: Boolean): Boolean {
            if (panelIndex != 0 && panelIndex != 1) return true
            if (panelIndex == 0) {
                panel0BacklightBlanked = blanked
            } else {
                panel1BacklightBlanked = blanked
            }
            val hook = backlightWriteOverride
            if (hook != null) {
                hook(panelIndex, blanked)
                return true
            }
            val path = "/sys/class/backlight/panel$panelIndex-backlight/bl_power"
            val valStr = if (blanked) "1" else "0"
            val file = File(path)
            if (!file.exists()) {
                return false
            }
            try {
                file.writeText(valStr)
                return true
            } catch (t: Throwable) {
                Log.w(TAG, "Direct sysfs write to $path failed, trying shell", t)
            }
            execRootCommand("echo $valStr > $path")
            return try {
                file.readText().trim() == valStr
            } catch (_: Throwable) {
                true
            }
        }

        /**
         * Restores Dual-Screen mode (`0`), unblanks any display whose brightness was set to `-1.0f`
         * or whose kernel backlight power (`bl_power`) was set to `1`, re-enables touch on both
         * screens, and ensures the stock DualScreenAssistant is enabled and running.
         */
        private fun restoreDisplayAndStockAssistant() {
            try {
                synchronized(stockFreezeLock) {
                    mainHandler.removeCallbacks(refreezeStockSafetyRunnable)
                    releaseBroadcastWakeLockLocked()
                    mainHandler.removeCallbacks(stockSuppressionMonitorRunnable)
                    temporarilyUnfrozenStockPid = -1
                    cachedStockPid = -1
                    lastVerifiedWindowlessStockPid = -1
                }
                val bottomDisplayId = resolveBottomDisplayIdInternal()
                val stockPkg = resolveStockPackageInternal()

                // 0. Finalize any active screen recording, remove cover windows, re-enable status bar, and unregister FPS listener
                stopScreenRecordIfActiveInternal("restore_stock")
                unregisterFpsListenerInternal()
                setTopScreenBlankedInternal(blank = false, showCoverWindow = false)
                setBottomScreenBlankedInternal(blank = false, showCoverWindow = false)

                // 0.5. Restore hardware backlight power on both panels if supported or previously blanked
                if (resolveActiveDeviceProfile().blankViaBacklightSysfs ||
                    panel0BacklightBlanked ||
                    panel1BacklightBlanked
                ) {
                    setBacklightPowerInternal(0, blanked = false)
                    setBacklightPowerInternal(1, blanked = false)
                }

                // 1. Restore top (0) and bottom (4 / 2) display brightness if blanked (< 0.005f)
                val topCur = getDisplayBrightnessInternal(0).getOrElse(0) { 0.4f }
                if (topCur < 0.005f) {
                    val restoreTop = if (savedTopBrightness > 0.01f) savedTopBrightness else 0.4f
                    setDisplayBrightnessInternal(0, restoreTop, false)
                }
                val bottomCur = getDisplayBrightnessInternal(bottomDisplayId).getOrElse(0) { 0.4f }
                if (bottomCur < 0.005f) {
                    val restoreBottom = if (savedBottomBrightness > 0.01f) savedBottomBrightness else 0.4f
                    setDisplayBrightnessInternal(bottomDisplayId, restoreBottom, false)
                }

                // 2. Reset Dual-Screen mode (0), focus lock (0), and touch disable ("0,0")
                putSystemSettingInternal("dual_screen_display_mode", "0")
                putSystemSettingInternal("enable_system_key_focus_lock", "0")
                putSystemSettingInternal("screen_focus_lock", "0")
                try {
                    sysPropsSet.invoke(null, "sys.temp.disabled.touch", "0,0")
                } catch (_: Throwable) {
                }

                // 2.5. Restore stock OS theme overlay and night mode if injected
                clearOsThemeOverlayInternal(
                    restoreNightMode = savedStockNightMode,
                    restoreThemeJson = savedStockThemeJson,
                    synchronous = true
                )

                // 3. Re-enable and start stock DualScreenAssistant
                execRootCommand("pm enable $stockPkg")
                execRootCommand("pm enable $stockPkg/.services.TccServices")
                execRootCommand("pm enable $stockPkg/.receivers.BootBroadcastReceiver")
                val pids = execRootCommand("pidof $stockPkg")
                    .trim()
                    .split(Regex("\\s+"))
                    .filter { it.isNotEmpty() && it.all(Char::isDigit) }
                if (pids.isNotEmpty()) {
                    val firstPid = pids.first()
                    val statOut = try {
                        File("/proc/$firstPid/stat").readText()
                    } catch (_: Throwable) {
                        ""
                    }
                    if (replaceStockPreferred || statOut.contains(") T ")) {
                        execRootCommand("kill -9 ${pids.joinToString(" ")}")
                    }
                }
                execRootCommand("am startservice -n $stockPkg/.services.TccServices")
            } catch (t: Throwable) {
                Log.e(TAG, "Failed during restoreDisplayAndStockAssistant", t)
            }
        }

        private fun applyOsThemeOverlayInternal(
            resourceNames: Array<String>,
            colorValues: IntArray,
            targetNightMode: Int,
            savedNightMode: Int,
            @Suppress("UNUSED_PARAMETER") injectedThemeJson: String,
            savedThemeJson: String,
            reconcileOnly: Boolean = false
        ): Boolean = synchronized(osThemeLock) {
            mainHandler.removeCallbacks(finishThemeJsonRestoreRunnable)
            pendingThemeRestoreJson = ""
            lastOsThemeReassertElapsedMs = 0L
            recentOsThemeReassertTimestamps.clear()
            if (savedNightMode == 1 || savedNightMode == 2) {
                savedStockNightMode = savedNightMode
            }
            if (savedThemeJson.isNotBlank() && !savedThemeJson.contains("\"999\"")) {
                try {
                    savedStockThemeJson = org.json.JSONObject(savedThemeJson).toString()
                } catch (_: Throwable) {
                }
            }
            if (targetNightMode == 1 || targetNightMode == 2) {
                setNightModeInternal(targetNightMode)
            }
            if (resourceNames.isNotEmpty() && resourceNames.size == colorValues.size) {
                lastOverlayResourceNames = resourceNames
                lastOverlayColorValues = colorValues
                if (reconcileOnly) {
                    val entries = getAndroidOverlayStackInternal()
                    if (entries != null && isOsThemeOverlayHealthy(entries)) {
                        osThemeOverlayActive = true
                        return@synchronized true
                    }
                }
                val committed = commitOsThemeFabricatedOverlays(resourceNames, colorValues)
                osThemeOverlayActive = committed
                return@synchronized committed
            } else {
                lastOverlayResourceNames = emptyArray()
                lastOverlayColorValues = IntArray(0)
                val hadOverlay = hasRegisteredBdsaThemeOverlay()
                if (hadOverlay) {
                    unregisterOsThemeOverlayOnly()
                } else {
                    osThemeOverlayActive = false
                }
                val currentThemeJson = getSecureSettingInternal(KEY_THEME_CUSTOMIZATION_PACKAGES)
                val needsRestoreJson = if (reconcileOnly) {
                    hadOverlay || currentThemeJson.contains("\"999\"")
                } else {
                    hadOverlay ||
                        currentThemeJson.contains("\"999\"") ||
                        savedStockThemeJson.isNotBlank() ||
                        savedThemeJson.isNotBlank()
                }
                if (needsRestoreJson) {
                    restoreStockThemeJsonInternal(savedThemeJson)
                }
                return@synchronized true
            }
        }

        private fun commitOsThemeFabricatedOverlays(
            resourceNames: Array<String>,
            colorValues: IntArray
        ): Boolean {
            commitOsThemeOverlaysOverride?.let {
                return it(resourceNames, colorValues)
            }
            val om = overlayManagerProxy ?: return false
            try {
                val sysRes = android.content.res.Resources.getSystem()
                val builderClass = Class.forName("android.content.om.FabricatedOverlay\$Builder")
                val builderCtor = builderClass.getConstructor(
                    String::class.java,
                    String::class.java,
                    String::class.java
                )
                val setTargetOverlayable = builderClass.getMethod(
                    "setTargetOverlayable",
                    String::class.java
                )
                val setResourceValue = builderClass.getMethod(
                    "setResourceValue",
                    String::class.java,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType
                )
                val buildOverlay = builderClass.getMethod("build")

                val shellBuilder = builderCtor.newInstance(
                    OS_THEME_OWNING_PACKAGE,
                    OS_THEME_OVERLAY_NAME,
                    "android"
                )
                val neutralBuilder = builderCtor.newInstance(
                    SYSUI_PACKAGE,
                    "neutral",
                    "android"
                )
                val accentBuilder = builderCtor.newInstance(
                    SYSUI_PACKAGE,
                    "accent",
                    "android"
                )
                val includeDynamicOverlay = android.os.Build.VERSION.SDK_INT >= 34
                val dynamicBuilder = if (includeDynamicOverlay) {
                    builderCtor.newInstance(
                        SYSUI_PACKAGE,
                        "dynamic",
                        "android"
                    )
                } else {
                    null
                }
                setTargetOverlayable.invoke(shellBuilder, "")
                setTargetOverlayable.invoke(neutralBuilder, "")
                setTargetOverlayable.invoke(accentBuilder, "")
                if (dynamicBuilder != null) {
                    setTargetOverlayable.invoke(dynamicBuilder, "")
                }

                var shellCount = 0
                var neutralCount = 0
                var accentCount = 0
                var dynamicCount = 0
                for (i in resourceNames.indices) {
                    val resName = resourceNames[i]
                    val shortName = resName.substringAfter('/')
                    if (sysRes.getIdentifier(shortName, "color", "android") == 0) {
                        continue
                    }
                    val colorVal = colorValues[i]
                    setResourceValue.invoke(
                        shellBuilder,
                        resName,
                        TYPED_VALUE_INT_COLOR_ARGB8,
                        colorVal
                    )
                    shellCount++
                    if (shortName.startsWith("system_neutral")) {
                        setResourceValue.invoke(
                            neutralBuilder,
                            resName,
                            TYPED_VALUE_INT_COLOR_ARGB8,
                            colorVal
                        )
                        neutralCount++
                    } else if (shortName.startsWith("system_accent")) {
                        setResourceValue.invoke(
                            accentBuilder,
                            resName,
                            TYPED_VALUE_INT_COLOR_ARGB8,
                            colorVal
                        )
                        accentCount++
                    } else if (dynamicBuilder != null) {
                        setResourceValue.invoke(
                            dynamicBuilder,
                            resName,
                            TYPED_VALUE_INT_COLOR_ARGB8,
                            colorVal
                        )
                        dynamicCount++
                    }
                }
                if (shellCount == 0) {
                    return false
                }
                val shellOverlay = buildOverlay.invoke(shellBuilder)
                val neutralOverlay = if (neutralCount > 0) buildOverlay.invoke(neutralBuilder) else null
                val accentOverlay = if (accentCount > 0) buildOverlay.invoke(accentBuilder) else null
                val dynamicOverlay = if (dynamicBuilder != null && dynamicCount > 0) {
                    buildOverlay.invoke(dynamicBuilder)
                } else {
                    null
                }

                val getIdentifier = shellOverlay.javaClass.getMethod("getIdentifier")
                val shellId = getIdentifier.invoke(shellOverlay)
                val neutralId = neutralOverlay?.let { getIdentifier.invoke(it) }
                val accentId = accentOverlay?.let { getIdentifier.invoke(it) }
                val dynamicId = dynamicOverlay?.let { getIdentifier.invoke(it) }

                val idClass = Class.forName("android.content.om.OverlayIdentifier")
                val idCtor = idClass.getConstructor(String::class.java, String::class.java)
                val legacyOverlayId = idCtor.newInstance(APP_PACKAGE_NAME, OS_THEME_OVERLAY_NAME)

                val txBuilderClass = Class.forName(
                    "android.content.om.OverlayManagerTransaction\$Builder"
                )
                val txBuilder = txBuilderClass.getConstructor().newInstance()
                val unregMethod = txBuilderClass.getMethod(
                    "unregisterFabricatedOverlay",
                    idClass
                )
                val regMethod = txBuilderClass.getMethod(
                    "registerFabricatedOverlay",
                    shellOverlay.javaClass
                )
                val setEnabledMethod = txBuilderClass.getMethod(
                    "setEnabled",
                    idClass,
                    Boolean::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType
                )
                val buildTx = txBuilderClass.getMethod("build")

                unregMethod.invoke(txBuilder, legacyOverlayId)
                if (neutralOverlay != null) {
                    regMethod.invoke(txBuilder, neutralOverlay)
                }
                if (accentOverlay != null) {
                    regMethod.invoke(txBuilder, accentOverlay)
                }
                if (dynamicOverlay != null && dynamicId != null) {
                    regMethod.invoke(txBuilder, dynamicOverlay)
                    setEnabledMethod.invoke(txBuilder, dynamicId, true, 0)
                }
                // Register shellOverlay last so com.android.shell:os_theme always sits at the
                // end of the overlay priority list.
                regMethod.invoke(txBuilder, shellOverlay)
                if (neutralId != null) {
                    setEnabledMethod.invoke(txBuilder, neutralId, true, 0)
                }
                if (accentId != null) {
                    setEnabledMethod.invoke(txBuilder, accentId, true, 0)
                }
                setEnabledMethod.invoke(txBuilder, shellId, true, 0)
                val tx = buildTx.invoke(txBuilder)

                val commitMethod = om.javaClass.getMethod("commit", tx.javaClass)
                commitMethod.invoke(om, tx)
                return true
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to commit FabricatedOverlay for OS theme", t)
                return false
            }
        }

        private fun getAndroidOverlayStackInternal(): List<OverlayStackEntry>? {
            androidOverlayInfosOverride?.let { return it() }
            val om = overlayManagerProxy ?: return null
            return try {
                val method = om.javaClass.getMethod(
                    "getOverlayInfosForTarget",
                    String::class.java,
                    Int::class.javaPrimitiveType
                )
                val list = method.invoke(om, "android", 0) as? List<*> ?: return null
                val entries = ArrayList<OverlayStackEntry>(list.size)
                for (item in list) {
                    if (item == null) continue
                    val cls = item.javaClass
                    val pkg = try {
                        cls.getMethod("getPackageName").invoke(item) as? String
                    } catch (_: Throwable) {
                        cls.getField("packageName").get(item) as? String
                    } ?: continue
                    val overlayName = try {
                        cls.getMethod("getOverlayName").invoke(item) as? String
                    } catch (_: Throwable) {
                        try {
                            cls.getField("overlayName").get(item) as? String
                        } catch (_: Throwable) {
                            null
                        }
                    }
                    val enabled = try {
                        cls.getMethod("isEnabled").invoke(item) as? Boolean ?: false
                    } catch (_: Throwable) {
                        false
                    }
                    entries.add(OverlayStackEntry(pkg, overlayName, enabled))
                }
                entries
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to inspect android overlay stack", t)
                null
            }
        }

        private fun reassertOsThemeIfNeededInternal(): Int = synchronized(osThemeLock) {
            if (isShuttingDown) return@synchronized OS_THEME_REASSERT_HEALTHY
            if (!osThemeOverlayActive) return@synchronized OS_THEME_REASSERT_INACTIVE
            val names = lastOverlayResourceNames
            val values = lastOverlayColorValues
            if (names.isEmpty() || names.size != values.size) {
                return@synchronized OS_THEME_REASSERT_INACTIVE
            }
            val entries = getAndroidOverlayStackInternal() ?: return@synchronized OS_THEME_REASSERT_FAILED
            if (isOsThemeOverlayHealthy(entries)) {
                return@synchronized OS_THEME_REASSERT_HEALTHY
            }
            val now = elapsedRealtimeProvider()
            while (recentOsThemeReassertTimestamps.isNotEmpty() &&
                now - recentOsThemeReassertTimestamps.first() >= OS_THEME_REASSERT_WINDOW_MS
            ) {
                recentOsThemeReassertTimestamps.removeFirst()
            }
            if ((lastOsThemeReassertElapsedMs > 0L &&
                    now - lastOsThemeReassertElapsedMs in 0L until OS_THEME_REASSERT_MIN_INTERVAL_MS) ||
                recentOsThemeReassertTimestamps.size >= OS_THEME_REASSERT_MAX_PER_WINDOW
            ) {
                Log.w(TAG, "Rate-limited OS theme overlay re-assertion")
                return@synchronized OS_THEME_REASSERT_FAILED
            }
            lastOsThemeReassertElapsedMs = now
            recentOsThemeReassertTimestamps.addLast(now)
            return@synchronized if (commitOsThemeFabricatedOverlays(names, values)) {
                OS_THEME_REASSERT_REASSERTED
            } else {
                OS_THEME_REASSERT_FAILED
            }
        }

        private fun hasRegisteredBdsaThemeOverlay(): Boolean {
            if (osThemeOverlayActive) return true
            val om = overlayManagerProxy ?: return false
            return try {
                val idClass = Class.forName("android.content.om.OverlayIdentifier")
                val idCtor = idClass.getConstructor(String::class.java, String::class.java)
                val getInfo = om.javaClass.methods.firstOrNull { m ->
                    m.name == "getOverlayInfoByIdentifier" && m.parameterTypes.size == 2
                } ?: return false
                val shellId = idCtor.newInstance(OS_THEME_OWNING_PACKAGE, OS_THEME_OVERLAY_NAME)
                if (getInfo.invoke(om, shellId, 0) != null) return true
                val legacyId = idCtor.newInstance(APP_PACKAGE_NAME, OS_THEME_OVERLAY_NAME)
                getInfo.invoke(om, legacyId, 0) != null
            } catch (_: Throwable) {
                false
            }
        }

        private fun clearOsThemeOverlayInternal(
            restoreNightMode: Int,
            restoreThemeJson: String,
            synchronous: Boolean = false
        ) = synchronized(osThemeLock) {
            mainHandler.removeCallbacks(finishThemeJsonRestoreRunnable)
            pendingThemeRestoreJson = ""
            lastOsThemeReassertElapsedMs = 0L
            recentOsThemeReassertTimestamps.clear()
            lastOverlayResourceNames = emptyArray()
            lastOverlayColorValues = IntArray(0)
            val hadOverlay = hasRegisteredBdsaThemeOverlay()
            if (hadOverlay) {
                unregisterOsThemeOverlayOnly()
            } else {
                osThemeOverlayActive = false
            }
            val currentThemeJson = getSecureSettingInternal(KEY_THEME_CUSTOMIZATION_PACKAGES)
            if (hadOverlay ||
                currentThemeJson.contains("\"999\"") ||
                savedStockThemeJson.isNotBlank() ||
                restoreThemeJson.isNotBlank()
            ) {
                restoreStockThemeJsonInternal(restoreThemeJson, synchronous = synchronous)
            }
            savedStockThemeJson = ""
            val nightToRestore = if (restoreNightMode == 1 || restoreNightMode == 2) {
                restoreNightMode
            } else {
                savedStockNightMode
            }
            if (nightToRestore == 1 || nightToRestore == 2) {
                setNightModeInternal(nightToRestore)
            }
            savedStockNightMode = -1
        }

        private fun restoreStockThemeJsonInternal(
            candidateJson: String,
            synchronous: Boolean = false
        ) {
            val raw = if (candidateJson.isNotBlank() && !candidateJson.contains("\"999\"")) {
                candidateJson
            } else {
                savedStockThemeJson
            }
            val now = System.currentTimeMillis()
            val fallback = if (android.os.Build.VERSION.SDK_INT >= 34) {
                """{"_applied_timestamp":$now,"android.theme.customization.color_index":"1","android.theme.customization.color_source":"home_wallpaper","android.theme.customization.theme_style":"TONAL_SPOT","android.theme.customization.color_both":"1"}"""
            } else {
                """{"_applied_timestamp":$now,"android.theme.customization.color_index":"5","android.theme.customization.system_palette":"96CBFF","android.theme.customization.accent_color":"96CBFF","android.theme.customization.color_source":"preset","android.theme.customization.theme_style":"RAINBOW"}"""
            }
            val jsonToApply = if (raw.isNotBlank() && !raw.contains("\"999\"")) {
                try {
                    val obj = org.json.JSONObject(raw)
                    obj.put("_applied_timestamp", now)
                    obj.toString()
                } catch (_: Throwable) {
                    fallback
                }
            } else {
                fallback
            }
            var nudged = false
            try {
                val nudgeObj = org.json.JSONObject(jsonToApply)
                val curStyle = nudgeObj.optString("android.theme.customization.theme_style", "TONAL_SPOT")
                nudgeObj.put(
                    "android.theme.customization.theme_style",
                    if (curStyle == "EXPRESSIVE") "SPRITZ" else "EXPRESSIVE"
                )
                nudgeObj.put("_applied_timestamp", now - 1L)
                putSecureSettingInternal(KEY_THEME_CUSTOMIZATION_PACKAGES, nudgeObj.toString())
                nudged = true
                if (synchronous) {
                    Thread.sleep(75L)
                }
            } catch (_: Throwable) {
            }
            if (nudged && !synchronous && !isShuttingDown) {
                pendingThemeRestoreJson = jsonToApply
                mainHandler.postDelayed(finishThemeJsonRestoreRunnable, 75L)
            } else {
                putSecureSettingInternal(KEY_THEME_CUSTOMIZATION_PACKAGES, jsonToApply)
            }
        }

        private fun unregisterOsThemeOverlayOnly() {
            mainHandler.removeCallbacks(finishThemeJsonRestoreRunnable)
            pendingThemeRestoreJson = ""
            val om = overlayManagerProxy ?: return
            try {
                val idClass = Class.forName("android.content.om.OverlayIdentifier")
                val idCtor = idClass.getConstructor(String::class.java, String::class.java)
                val shellOverlayId = idCtor.newInstance(OS_THEME_OWNING_PACKAGE, OS_THEME_OVERLAY_NAME)
                val legacyOverlayId = idCtor.newInstance(APP_PACKAGE_NAME, OS_THEME_OVERLAY_NAME)

                val txBuilderClass = Class.forName(
                    "android.content.om.OverlayManagerTransaction\$Builder"
                )
                val unregMethod = txBuilderClass.getMethod(
                    "unregisterFabricatedOverlay",
                    idClass
                )
                val buildTx = txBuilderClass.getMethod("build")

                val txBuilder = txBuilderClass.getConstructor().newInstance()
                unregMethod.invoke(txBuilder, shellOverlayId)
                unregMethod.invoke(txBuilder, legacyOverlayId)
                val tx = buildTx.invoke(txBuilder)

                val commitMethod = om.javaClass.getMethod("commit", tx.javaClass)
                commitMethod.invoke(om, tx)
                osThemeOverlayActive = false

                // Also unregister our fabricated com.android.systemui overlays so residual palettes
                // never linger if SystemUI's ThemeOverlayController short-circuits regeneration.
                try {
                    val sysUiTxBuilder = txBuilderClass.getConstructor().newInstance()
                    unregMethod.invoke(sysUiTxBuilder, idCtor.newInstance(SYSUI_PACKAGE, "neutral"))
                    unregMethod.invoke(sysUiTxBuilder, idCtor.newInstance(SYSUI_PACKAGE, "accent"))
                    if (android.os.Build.VERSION.SDK_INT >= 34) {
                        unregMethod.invoke(sysUiTxBuilder, idCtor.newInstance(SYSUI_PACKAGE, "dynamic"))
                    }
                    commitMethod.invoke(om, buildTx.invoke(sysUiTxBuilder))
                } catch (t: Throwable) {
                    Log.w(TAG, "unregisterOsThemeOverlayOnly sysui cleanup skipped", t)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "unregisterOsThemeOverlayOnly failed", t)
            }
        }

        private fun setNightModeInternal(mode: Int): Boolean {
            val uim = uiModeManagerProxy
            if (uim != null) {
                try {
                    val getNightMode = uim.javaClass.getMethod("getNightMode")
                    val current = getNightMode.invoke(uim) as? Int ?: -1
                    if (current == mode) return false
                    val setNightMode = uim.javaClass.getMethod(
                        "setNightMode",
                        Int::class.javaPrimitiveType
                    )
                    setNightMode.invoke(uim, mode)
                    return true
                } catch (t: Throwable) {
                    Log.w(TAG, "IUiModeManager.setNightMode($mode) failed, using fallback", t)
                }
            }
            val cmdArg = if (mode == 2) "yes" else "no"
            execRootCommand("cmd uimode night $cmdArg")
            return true
        }

        private fun setDisplayBrightnessInternal(
            displayId: Int,
            brightness: Float,
            temporary: Boolean
        ): Boolean {
            val dm = displayManagerProxy ?: return false
            return try {
                val methodName = if (temporary) "setTemporaryBrightness" else "setBrightness"
                val method = dm.javaClass.getMethod(
                    methodName,
                    Int::class.javaPrimitiveType,
                    Float::class.javaPrimitiveType
                )
                method.invoke(dm, displayId, brightness)
                true
            } catch (t: Throwable) {
                Log.w(TAG, "setDisplayBrightnessInternal($displayId, $brightness) failed", t)
                false
            }
        }

        private fun getDisplayBrightnessInternal(displayId: Int): FloatArray {
            val dm = displayManagerProxy ?: return floatArrayOf(0.5f, 0.0f, 1.0f, 0.5f)
            return try {
                val getB = dm.javaClass.getMethod("getBrightness", Int::class.javaPrimitiveType)
                val settingB = (getB.invoke(dm, displayId) as? Float) ?: Float.NaN
                val getInfoMethod = dm.javaClass.getMethod(
                    "getBrightnessInfo",
                    Int::class.javaPrimitiveType
                )
                val info = getInfoMethod.invoke(dm, displayId)
                if (info != null) {
                    val infoB = info.javaClass.getField("brightness").getFloat(info)
                    val min = info.javaClass.getField("brightnessMinimum").getFloat(info)
                    val max = info.javaClass.getField("brightnessMaximum").getFloat(info)
                    val adj = try {
                        info.javaClass.getField("adjustedBrightness").getFloat(info)
                    } catch (_: Throwable) {
                        infoB
                    }
                    val committed = if (!settingB.isNaN()) settingB else infoB
                    floatArrayOf(committed, min, max, adj)
                } else {
                    val b = if (!settingB.isNaN()) settingB else 0.5f
                    floatArrayOf(b, 0.0f, 1.0f, b)
                }
            } catch (_: Throwable) {
                floatArrayOf(0.5f, 0.0f, 1.0f, 0.5f)
            }
        }

        private fun getPinScreenModeInternal(): Int {
            val wm = windowManagerOverride ?: windowManagerProxy ?: return -1
            return try {
                val method = wm.javaClass.getMethod("getPinScreenMode")
                (method.invoke(wm) as? Number)?.toInt() ?: -1
            } catch (_: NoSuchMethodException) {
                -1
            } catch (t: Throwable) {
                Log.w(TAG, "getPinScreenMode() failed", t)
                -1
            }
        }

        private fun setPinScreenModeInternal(mode: Int) {
            val wm = windowManagerOverride ?: windowManagerProxy ?: return
            try {
                val method = wm.javaClass.getMethod("setPinScreenMode", Int::class.javaPrimitiveType)
                method.invoke(wm, mode)
            } catch (_: NoSuchMethodException) {
                // Not available on devices without vendor IME pin screen mode API (e.g. Retroid Pocket Duo)
            } catch (t: Throwable) {
                Log.w(TAG, "setPinScreenMode($mode) failed", t)
            }
        }

        private fun forceStopPackageInternal(pkg: String) {
            val am = activityManagerProxy ?: return
            try {
                val method = am.javaClass.getMethod(
                    "forceStopPackage",
                    String::class.java,
                    Int::class.javaPrimitiveType
                )
                method.invoke(am, pkg, 0)
            } catch (t: Throwable) {
                Log.w(TAG, "forceStopPackage($pkg) failed", t)
            }
        }

        private fun lockScreenInternal() {
            val pm = powerManagerProxy ?: return
            try {
                val method = pm.javaClass.getMethod(
                    "goToSleep",
                    Long::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType
                )
                method.invoke(pm, SystemClock.uptimeMillis(), 0, 0)
            } catch (t: Throwable) {
                Log.w(TAG, "goToSleep failed", t)
            }
        }

        private fun getSurfaceFlingerFlipsInternal(): Int {
            val sf = getServiceMethod.invoke(null, "SurfaceFlinger") as? IBinder ?: return -1
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            return try {
                data.writeInterfaceToken(DESCRIPTOR_SURFACE_COMPOSER)
                sf.transact(1013, data, reply, 0)
                reply.readInt()
            } catch (_: Throwable) {
                -1
            } finally {
                data.recycle()
                reply.recycle()
            }
        }

        private fun getGameFpsInternal(): Float {
            val now = SystemClock.elapsedRealtime()
            if (trackedFpsTaskId <= 0 || now - lastFpsTaskCheckElapsedMs >= FPS_TASK_REFRESH_INTERVAL_MS) {
                ensureTargetTaskFpsSubscriptionInternal()
            }
            if (trackedFpsTaskId <= 0) {
                return -1f
            }
            val sampleElapsed = latestReportedTaskFpsElapsedMs
            if (sampleElapsed <= 0L || now - sampleElapsed > FPS_STALE_TIMEOUT_MS) {
                return 0f
            }
            return latestReportedTaskFps
        }

        private fun isDeviceInteractiveInternal(): Boolean {
            isDeviceInteractiveOverride?.let { return it() }
            val pm = powerManagerProxy
            if (pm != null) {
                try {
                    val method = pm.javaClass.getMethod("isInteractive")
                    val interactive = method.invoke(pm) as? Boolean
                    if (interactive != null) return interactive
                } catch (_: Throwable) {
                }
            }
            return deviceInteractiveHint
        }

        private fun ensureTargetTaskFpsSubscriptionInternal() {
            synchronized(fpsSubscriptionLock) {
                val now = SystemClock.elapsedRealtime()
                lastFpsTaskCheckElapsedMs = now
                if (isShuttingDown || !isDeviceInteractiveInternal()) {
                    unregisterFpsListenerInternal()
                    return
                }
                val targetTaskId = findTargetTaskIdForFpsInternal()
                if (targetTaskId <= 0) {
                    unregisterFpsListenerInternal()
                    return
                }
                if (targetTaskId != trackedFpsTaskId) {
                    // SurfaceFlinger's C++ FpsReporter::addListener uses std::unordered_map::insert
                    // keyed by wp<IBinder>, which is a no-op if the same IBinder is already present.
                    // Always unregister the previous listener and allocate a fresh Binder per taskId.
                    unregisterFpsListenerInternal()
                    registerFpsListenerForTaskInternal(targetTaskId)
                }
            }
        }

        private fun tryRegisterFpsViaSurfaceFlinger(taskId: Int, listenerBinder: IBinder): Boolean {
            try {
                val sf = getServiceMethod.invoke(null, "SurfaceFlinger") as? IBinder
                if (sf != null) {
                    val data = Parcel.obtain()
                    val reply = Parcel.obtain()
                    try {
                        data.writeInterfaceToken(DESCRIPTOR_SURFACE_COMPOSER)
                        data.writeInt(taskId)
                        data.writeStrongBinder(listenerBinder)
                        if (sf.transact(SF_TRANSACTION_ADD_FPS_LISTENER, data, reply, 0)) {
                            fpsRegisteredViaSurfaceFlinger = true
                            fpsRegisteredViaWindowManager = false
                            activeTaskFpsCallbackProxy = null
                            return true
                        }
                    } finally {
                        data.recycle()
                        reply.recycle()
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "SurfaceFlinger addFpsListener($taskId) failed", t)
            }
            return false
        }

        private fun tryRegisterFpsViaWindowManager(taskId: Int, listenerBinder: IBinder): Boolean {
            val wm = windowManagerProxy
            val proxy = createTaskFpsCallbackProxy(listenerBinder)
            if (wm != null && proxy != null) {
                try {
                    val regMethod = wm.javaClass.methods.firstOrNull { m ->
                        m.name == "registerTaskFpsCallback" && m.parameterTypes.size == 2
                    }
                    if (regMethod != null) {
                        regMethod.invoke(wm, taskId, proxy)
                        activeTaskFpsCallbackProxy = proxy
                        fpsRegisteredViaWindowManager = true
                        fpsRegisteredViaSurfaceFlinger = false
                        return true
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "IWindowManager.registerTaskFpsCallback($taskId) failed", t)
                }
            }
            return false
        }

        private fun registerFpsListenerForTaskInternal(taskId: Int): Boolean {
            if (taskId <= 0) return false
            val newListenerBinder = createFpsListenerBinder(taskId)
            fpsListenerBinder = newListenerBinder
            trackedFpsTaskId = taskId
            latestReportedTaskFps = 0f
            latestReportedTaskFpsElapsedMs = 0L

            // On Android 14+ (SDK >= 34, including Retroid Pocket Duo Android 16), raw C++
            // ISurfaceComposer transaction codes shift; prefer the stable AIDL IWindowManager API first.
            val registered = if (android.os.Build.VERSION.SDK_INT >= 34) {
                tryRegisterFpsViaWindowManager(taskId, newListenerBinder) ||
                    tryRegisterFpsViaSurfaceFlinger(taskId, newListenerBinder)
            } else {
                tryRegisterFpsViaSurfaceFlinger(taskId, newListenerBinder) ||
                    tryRegisterFpsViaWindowManager(taskId, newListenerBinder)
            }

            if (registered) return true

            trackedFpsTaskId = -1
            return false
        }

        private fun unregisterFpsListenerInternal() {
            synchronized(fpsSubscriptionLock) {
                val hadTask = trackedFpsTaskId > 0
                val oldListenerBinder = fpsListenerBinder
                val oldProxy = activeTaskFpsCallbackProxy
                trackedFpsTaskId = -1
                activeTaskFpsCallbackProxy = null
                latestReportedTaskFps = 0f
                latestReportedTaskFpsElapsedMs = 0L
                if (!hadTask && !fpsRegisteredViaSurfaceFlinger && !fpsRegisteredViaWindowManager) {
                    return
                }
                if (fpsRegisteredViaSurfaceFlinger) {
                    fpsRegisteredViaSurfaceFlinger = false
                    try {
                        val sf = getServiceMethod.invoke(null, "SurfaceFlinger") as? IBinder
                        if (sf != null) {
                            val data = Parcel.obtain()
                            val reply = Parcel.obtain()
                            try {
                                data.writeInterfaceToken(DESCRIPTOR_SURFACE_COMPOSER)
                                data.writeStrongBinder(oldListenerBinder)
                                sf.transact(SF_TRANSACTION_REMOVE_FPS_LISTENER, data, reply, 0)
                            } finally {
                                data.recycle()
                                reply.recycle()
                            }
                        }
                    } catch (_: Throwable) {
                    }
                }
                if (fpsRegisteredViaWindowManager) {
                    fpsRegisteredViaWindowManager = false
                    val wm = windowManagerProxy
                    if (wm != null && oldProxy != null) {
                        try {
                            val unregMethod = wm.javaClass.methods.firstOrNull { m ->
                                m.name == "unregisterTaskFpsCallback" && m.parameterTypes.size == 1
                            }
                            unregMethod?.invoke(wm, oldProxy)
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
        }

        private fun findTargetTaskIdForFpsInternal(): Int {
            val atm = activityTaskManagerProxy ?: return -1
            val bottomDisplayId = resolveBottomDisplayIdInternal()
            return try {
                val getTasksMethod = atm.javaClass.getMethod(
                    "getAllRootTaskInfosOnDisplay",
                    Int::class.javaPrimitiveType
                )
                val topTasks = getTasksMethod.invoke(atm, 0) as? List<*> ?: emptyList<Any?>()
                val bottomTasks = getTasksMethod.invoke(atm, bottomDisplayId) as? List<*> ?: emptyList<Any?>()

                // Screen blanking sets brightness to -1.0f (< 0f) on AYN Thor or panel0BacklightBlanked on Retroid.
                val isTopBlanked = topBootProgressBlankView != null ||
                    panel0BacklightBlanked ||
                    getDisplayBrightnessInternal(0).getOrElse(0) { 0.4f } < 0f

                if (!isTopBlanked) {
                    findVisibleTaskIdForFps(topTasks, requireStandardActivity = true).takeIf { it > 0 }
                        ?.let { return it }
                    findVisibleTaskIdForFps(topTasks, requireStandardActivity = false).takeIf { it > 0 }
                        ?.let { return it }
                    findVisibleTaskIdForFps(bottomTasks, requireStandardActivity = true).takeIf { it > 0 }
                        ?.let { return it }
                    findVisibleTaskIdForFps(bottomTasks, requireStandardActivity = false).takeIf { it > 0 }
                        ?.let { return it }
                    findTopStandardTaskId(topTasks)
                } else {
                    findVisibleTaskIdForFps(bottomTasks, requireStandardActivity = true).takeIf { it > 0 }
                        ?.let { return it }
                    findVisibleTaskIdForFps(bottomTasks, requireStandardActivity = false).takeIf { it > 0 }
                        ?.let { return it }
                    findVisibleTaskIdForFps(topTasks, requireStandardActivity = true).takeIf { it > 0 }
                        ?.let { return it }
                    findTopStandardTaskId(bottomTasks)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "findTargetTaskIdForFpsInternal failed", t)
                -1
            }
        }

        private fun findVisibleTaskIdForFps(tasks: List<*>, requireStandardActivity: Boolean): Int {
            for (task in tasks) {
                if (task == null) continue
                try {
                    val taskId = task.javaClass.getField("taskId").getInt(task)
                    if (taskId <= 0) continue
                    val visible = try {
                        task.javaClass.getField("visible").getBoolean(task)
                    } catch (_: Throwable) {
                        try {
                            task.javaClass.getField("isVisible").getBoolean(task)
                        } catch (_: Throwable) {
                            true
                        }
                    }
                    if (!visible) continue
                    val topActivity =
                        task.javaClass.getField("topActivity").get(task) as? android.content.ComponentName
                    val pkg = topActivity?.packageName ?: ""
                    if (pkg == APP_PACKAGE_NAME ||
                        isStockAssistantPackage(pkg) ||
                        pkg == SYSUI_PACKAGE
                    ) {
                        continue
                    }
                    val config = task.javaClass.getField("configuration").get(task)
                    val winConfig = config?.javaClass?.getField("windowConfiguration")?.get(config)
                    val actType = winConfig?.javaClass?.getMethod("getActivityType")?.invoke(winConfig) as? Int ?: 0
                    if (requireStandardActivity && actType != 1) {
                        continue
                    }
                    if (!requireStandardActivity && actType == 3) {
                        // Exclude Recents activity (3 == ACTIVITY_TYPE_RECENTS)
                        continue
                    }
                    return taskId
                } catch (_: Throwable) {
                }
            }
            return -1
        }

        private fun resolveSystemContext(): Context? {
            systemContext?.let { return it }
            return synchronized(systemContextLock) {
                systemContext?.let { return@synchronized it }
                try {
                    val atClass = Class.forName("android.app.ActivityThread")
                    val existingAt = atClass.getMethod("currentActivityThread").invoke(null)
                    val resolved = if (existingAt != null) {
                        atClass.getMethod("getSystemContext").invoke(existingAt) as? Context
                    } else if (Looper.myLooper() == mainHandler.looper) {
                        createSystemContextOnLooperThread()
                    } else {
                        var mainResolved: Context? = null
                        val latch = java.util.concurrent.CountDownLatch(1)
                        mainHandler.post {
                            try {
                                mainResolved = createSystemContextOnLooperThread()
                            } finally {
                                latch.countDown()
                            }
                        }
                        latch.await(1500L, java.util.concurrent.TimeUnit.MILLISECONDS)
                        mainResolved
                    }
                    if (resolved != null) {
                        systemContext = resolved
                    }
                    resolved
                } catch (t: Throwable) {
                    Log.w(TAG, "Failed to resolve system context in helper", t)
                    null
                }
            }
        }

        private fun getOrCreateDisplay0Context(): Context? {
            topDisplayContext?.let { return it }
            val callingToken = Binder.clearCallingIdentity()
            return try {
                val sysCtx = resolveSystemContext() ?: return null
                val dm = sysCtx.getSystemService(DisplayManager::class.java)
                val display0 = dm?.getDisplay(0)
                val ctx = if (display0 != null) sysCtx.createDisplayContext(display0) else sysCtx
                topDisplayContext = ctx
                ctx
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to obtain Display 0 context in helper", t)
                null
            } finally {
                Binder.restoreCallingIdentity(callingToken)
            }
        }

        private fun setStatusBarBlankDisabledInternal(disabled: Boolean) {
            val sbs = statusBarServiceProxy ?: return
            try {
                val flags = if (disabled) STATUS_BAR_BLANK_MASK else 0
                val disableMethod = sbs.javaClass.methods.firstOrNull { m ->
                    m.name == "disable" && m.parameterTypes.size == 3
                }
                if (disableMethod != null) {
                    disableMethod.invoke(sbs, flags, statusBarDisableToken, "android")
                }
            } catch (t: Throwable) {
                Log.w(TAG, "setStatusBarBlankDisabledInternal($disabled) failed", t)
            }
        }

        /**
         * Ensures the top screen (Display 0) has all status bar and gesture bar elements hidden:
         * 1. Disables status bar clock, notification icons, system icons, and heads-up alerts via `IStatusBarService`.
         * 2. Attaches a `type = 2021` (`TYPE_BOOT_PROGRESS`, Layer 27 — above `TYPE_STATUS_BAR` Layer 15 and
         *    `TYPE_NAVIGATION_BAR` Layer 24, matching stock `ScreenUtil.c()`) solid black cover window when
         *    [showCoverWindow] is true.
         */
        private fun setTopScreenBlankedInternal(blank: Boolean, showCoverWindow: Boolean) {
            setStatusBarBlankDisabledInternal(blank)
            val ctx = getOrCreateDisplay0Context() ?: return
            val wm = ctx.getSystemService(WindowManager::class.java) ?: return
            if (blank && showCoverWindow) {
                if (topBootProgressBlankView != null) return
                val view = object : View(ctx) {
                    override fun onAttachedToWindow() {
                        super.onAttachedToWindow()
                        @Suppress("DEPRECATION")
                        systemUiVisibility = 4102 or
                            SYSTEM_UI_FLAG_LAYOUT_STABLE or
                            SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                            SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    }

                    override fun onDraw(canvas: Canvas) {
                        canvas.drawColor(Color.BLACK)
                    }
                }.apply {
                    setBackgroundColor(Color.BLACK)
                }
                val lp = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    2021, // TYPE_BOOT_PROGRESS (Layer 27, above StatusBar & NavigationBar)
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_FULLSCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                        WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR,
                    PixelFormat.OPAQUE
                ).apply {
                    gravity = Gravity.CENTER
                    title = "primaryScreenTopLayout"
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
                try {
                    wm.addView(view, lp)
                    topBootProgressBlankView = view
                } catch (t: Throwable) {
                    Log.w(TAG, "Failed to attach type=2021 top blank cover window", t)
                }
            } else {
                val existing = topBootProgressBlankView ?: return
                topBootProgressBlankView = null
                try {
                    wm.removeViewImmediate(existing)
                } catch (_: Throwable) {
                }
            }
        }

        private fun getOrCreateDisplay4Context(): Context? {
            bottomDisplayContext?.let { return it }
            val callingToken = Binder.clearCallingIdentity()
            val bottomDisplayId = resolveBottomDisplayIdInternal()
            return try {
                val sysCtx = resolveSystemContext() ?: return null
                val dm = sysCtx.getSystemService(DisplayManager::class.java)
                val bottomDisplay = dm?.getDisplay(bottomDisplayId)
                    ?: dm?.displays?.firstOrNull { it.displayId != 0 }
                    ?: return null
                val ctx = sysCtx.createDisplayContext(bottomDisplay)
                bottomDisplayContext = ctx
                ctx
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to obtain bottom display ($bottomDisplayId) context in helper", t)
                null
            } finally {
                Binder.restoreCallingIdentity(callingToken)
            }
        }

        internal fun createBottomCoverLayoutParams(width: Int, height: Int): WindowManager.LayoutParams {
            // Never set FLAG_LAYOUT_NO_LIMITS on bottom display (prevents WMS laying out at Display 0's 1920px width).
            // Set fitInsetsTypes = 0 so DisplayPolicy applies zero navigation/gesture bar insets.
            return WindowManager.LayoutParams(
                width,
                height,
                2021, // TYPE_BOOT_PROGRESS (Layer 27, above TYPE_NAVIGATION_BAR Layer 24)
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_FULLSCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR,
                PixelFormat.OPAQUE
            ).apply {
                gravity = Gravity.CENTER
                title = "secondaryScreenBottomLayout"
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        /**
         * Covers the bottom screen (Display 4 `1240x1080` on AYN Thor, Display 2 `1280x960` on Retroid)
         * with a `type = 2021` (`TYPE_BOOT_PROGRESS`, Layer 27 — above `TYPE_NAVIGATION_BAR` Layer 24,
         * matching stock `ScreenUtil.d()`) solid black cover window when [blank] and [showCoverWindow]
         * are true so the white gesture/swipe bar is completely hidden while the bottom screen is turned off.
         */
        private fun setBottomScreenBlankedInternal(blank: Boolean, showCoverWindow: Boolean) {
            val ctx = getOrCreateDisplay4Context() ?: return
            val wm = ctx.getSystemService(WindowManager::class.java) ?: return
            if (blank && showCoverWindow) {
                if (bottomBootProgressBlankView != null) return
                val profile = resolveActiveDeviceProfile()
                val point = Point(profile.bottomFallbackWidth, profile.bottomFallbackHeight)
                try {
                    val dm = ctx.getSystemService(DisplayManager::class.java)
                    val bottomDisplay = dm?.getDisplay(profile.bottomDisplayId)
                        ?: dm?.displays?.firstOrNull { it.displayId != 0 }
                    if (bottomDisplay != null) {
                        @Suppress("DEPRECATION")
                        bottomDisplay.getRealSize(point)
                    }
                } catch (_: Throwable) {
                }
                val view = object : View(ctx) {
                    override fun onAttachedToWindow() {
                        super.onAttachedToWindow()
                        @Suppress("DEPRECATION")
                        systemUiVisibility = 4102 or
                            SYSTEM_UI_FLAG_LAYOUT_STABLE or
                            SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                            SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    }

                    override fun onDraw(canvas: Canvas) {
                        canvas.drawColor(Color.BLACK)
                    }
                }.apply {
                    setBackgroundColor(Color.BLACK)
                }
                val lp = createBottomCoverLayoutParams(point.x, point.y)
                try {
                    wm.addView(view, lp)
                    bottomBootProgressBlankView = view
                } catch (t: Throwable) {
                    Log.w(TAG, "Failed to attach type=2021 bottom blank cover window", t)
                }
            } else {
                val existing = bottomBootProgressBlankView ?: return
                bottomBootProgressBlankView = null
                try {
                    wm.removeViewImmediate(existing)
                } catch (_: Throwable) {
                }
            }
        }

        private fun getOrCreateScreenRecorder(): ScreenRecorderEngine {
            screenRecorderOverride?.let { return it }
            screenRecorderInstance?.let { return it }
            return synchronized(screenRecorderLock) {
                screenRecorderOverride ?: screenRecorderInstance ?: ScreenRecorderEngine(
                    contextProvider = { resolveSystemContext() ?: getOrCreateDisplay0Context() },
                    displayManagerProxy = displayManagerProxy,
                    profileProvider = { resolveActiveDeviceProfile() }
                ).also {
                    screenRecorderInstance = it
                }
            }
        }

        private fun startScreenRecordInternal(
            targetMode: Int,
            includeInternalAudio: Boolean,
            includeMicAudio: Boolean,
            fps: Int,
            outputPath: String
        ): Boolean {
            return try {
                getOrCreateScreenRecorder().startRecording(
                    ScreenRecorderEngine.Config(
                        targetMode = targetMode,
                        includeInternalAudio = includeInternalAudio,
                        includeMicAudio = includeMicAudio,
                        fps = fps,
                        outputPath = outputPath
                    )
                )
            } catch (t: Throwable) {
                Log.e(TAG, "startScreenRecordInternal failed", t)
                false
            }
        }

        private fun stopScreenRecordInternal(reason: String): ScreenRecorderEngine.Status {
            return try {
                getOrCreateScreenRecorder().stopRecording(reason)
            } catch (t: Throwable) {
                Log.e(TAG, "stopScreenRecordInternal($reason) failed", t)
                ScreenRecorderEngine.Status()
            }
        }

        private fun stopScreenRecordIfActiveInternal(reason: String) {
            val recorder = screenRecorderOverride ?: screenRecorderInstance ?: return
            try {
                if (recorder.getStatus().isRecording) {
                    recorder.stopRecording(reason)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "stopScreenRecordIfActiveInternal($reason) failed", t)
            }
        }

        private fun getScreenRecordStatusInternal(): ScreenRecorderEngine.Status {
            val recorder = screenRecorderOverride ?: screenRecorderInstance
                ?: return ScreenRecorderEngine.Status()
            return try {
                recorder.getStatus()
            } catch (_: Throwable) {
                ScreenRecorderEngine.Status()
            }
        }

        private fun writeScreenRecordStatusToParcel(
            reply: Parcel?,
            status: ScreenRecorderEngine.Status
        ) {
            if (reply == null) return
            reply.writeInt(if (status.isRecording) 1 else 0)
            reply.writeInt(status.targetMode)
            reply.writeLong(status.startedElapsedRealtimeMs)
            reply.writeString(status.outputPath)
            reply.writeString(status.lastCompletedPath)
            reply.writeString(status.lastStopReason)
        }

        private fun getScreenCastStateInternal(): HelperCastStatus {
            screenCastStateOverride?.let { return it() }
            return resolveScreenCastStateFromProxies(
                dmProxy = displayManagerProxy,
                projectionProxy = mediaProjectionManagerProxy,
                routerProxy = mediaRouter2Manager,
                fallbackRouterProxy = mediaRouterServiceProxy
            )
        }

        private fun disconnectScreenCastInternal(): Boolean {
            disconnectScreenCastOverride?.let { return it() }
            return disconnectScreenCastViaProxies(
                dmProxy = displayManagerProxy,
                projectionProxy = mediaProjectionManagerProxy,
                routerProxy = mediaRouter2Manager,
                fallbackRouterProxy = mediaRouterServiceProxy
            )
        }

        private fun resolveSensorPrivacyManagerProxy(): Any? {
            return try {
                val binder = getServiceMethod.invoke(null, "sensor_privacy") as? IBinder ?: return null
                val stubClass = Class.forName("android.hardware.ISensorPrivacyManager\$Stub")
                stubClass.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to resolve ISensorPrivacyManager", t)
                null
            }
        }

        private fun getMicrophonePrivacyEnabledInternal(): Int {
            microphonePrivacyStateOverride?.let { return it() }
            val proxy = resolveSensorPrivacyManagerProxy() ?: return -1
            val cls = proxy.javaClass
            try {
                val combined = cls.getMethod(
                    "isCombinedToggleSensorPrivacyEnabled",
                    Int::class.javaPrimitiveType
                )
                val muted = combined.invoke(proxy, SENSOR_PRIVACY_MICROPHONE) as? Boolean
                if (muted != null) return if (muted) 1 else 0
            } catch (_: NoSuchMethodException) {
            } catch (t: Throwable) {
                Log.w(TAG, "isCombinedToggleSensorPrivacyEnabled failed", t)
            }
            try {
                val twoArg = cls.getMethod(
                    "isToggleSensorPrivacyEnabled",
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType
                )
                val muted = twoArg.invoke(
                    proxy,
                    SENSOR_PRIVACY_TOGGLE_TYPE_SOFTWARE,
                    SENSOR_PRIVACY_MICROPHONE
                ) as? Boolean
                if (muted != null) return if (muted) 1 else 0
            } catch (_: NoSuchMethodException) {
            } catch (t: Throwable) {
                Log.w(TAG, "isToggleSensorPrivacyEnabled(int, int) failed", t)
            }
            try {
                val oneArg = cls.getMethod(
                    "isToggleSensorPrivacyEnabled",
                    Int::class.javaPrimitiveType
                )
                val muted = oneArg.invoke(proxy, SENSOR_PRIVACY_MICROPHONE) as? Boolean
                if (muted != null) return if (muted) 1 else 0
            } catch (t: Throwable) {
                Log.w(TAG, "isToggleSensorPrivacyEnabled(int) failed", t)
            }
            return -1
        }

        private fun setMicrophonePrivacyEnabledInternal(muted: Boolean): Boolean {
            setMicrophonePrivacyOverride?.let { return it(muted) }
            val proxy = resolveSensorPrivacyManagerProxy() ?: return false
            val cls = proxy.javaClass
            try {
                val forProfileGroup = cls.getMethod(
                    "setToggleSensorPrivacyForProfileGroup",
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Boolean::class.javaPrimitiveType
                )
                forProfileGroup.invoke(
                    proxy,
                    SENSOR_PRIVACY_USER_SYSTEM,
                    SENSOR_PRIVACY_SOURCE_QS_TILE,
                    SENSOR_PRIVACY_MICROPHONE,
                    muted
                )
                return true
            } catch (_: NoSuchMethodException) {
            } catch (t: Throwable) {
                Log.w(TAG, "setToggleSensorPrivacyForProfileGroup failed", t)
            }
            return try {
                val direct = cls.getMethod(
                    "setToggleSensorPrivacy",
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Boolean::class.javaPrimitiveType
                )
                direct.invoke(
                    proxy,
                    SENSOR_PRIVACY_USER_SYSTEM,
                    SENSOR_PRIVACY_SOURCE_QS_TILE,
                    SENSOR_PRIVACY_MICROPHONE,
                    muted
                )
                true
            } catch (t: Throwable) {
                Log.w(TAG, "setToggleSensorPrivacy failed", t)
                false
            }
        }

        private fun writeScreenCastStatusToParcel(
            reply: Parcel?,
            status: HelperCastStatus
        ) {
            if (reply == null) return
            reply.writeInt(if (status.isCasting) 1 else 0)
            reply.writeInt(if (status.isConnecting) 1 else 0)
            reply.writeString(status.deviceName)
        }

        private fun captureScreenshotInternal(
            targetMode: Int,
            topPath: String,
            bottomPath: String,
            combinedPath: String = ""
        ): Boolean {
            screenshotCaptureOverride?.let { return it(targetMode, topPath, bottomPath, combinedPath) }
            val wantTop = targetMode == 0 || targetMode == 2
            val wantBottom = targetMode == 1 || targetMode == 2
            if (!wantTop && !wantBottom) return false

            if (targetMode == 2 && combinedPath.isNotEmpty()) {
                if (!isValidScreenshotOutputPath(combinedPath)) {
                    Log.w(TAG, "Rejected invalid combined screenshot output path: $combinedPath")
                    return false
                }
                val outFile = File(combinedPath)
                try {
                    outFile.parentFile?.mkdirs()
                    if (outFile.exists()) {
                        outFile.delete()
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "Failed preparing combined screenshot output file ${outFile.absolutePath}", t)
                    return false
                }

                var topBitmap: Bitmap? = null
                var bottomBitmap: Bitmap? = null
                return try {
                    topBitmap = captureSingleDisplayToBitmapInternal(0)
                    if (topBitmap == null) return false
                    val bottomDisplayId = resolveBottomDisplayIdInternal()
                    bottomBitmap = captureSingleDisplayToBitmapInternal(bottomDisplayId)
                    if (bottomBitmap == null) return false
                    val stitched = stitchDualScreenBitmaps(topBitmap, bottomBitmap)
                    writeBitmapToPngFile(stitched, outFile)
                } catch (t: Throwable) {
                    Log.w(TAG, "Failed capturing/stitching combined dual-screen screenshot", t)
                    deleteEmptyFileQuietly(outFile)
                    false
                } finally {
                    try {
                        topBitmap?.recycle()
                    } catch (_: Throwable) {
                    }
                    try {
                        bottomBitmap?.recycle()
                    } catch (_: Throwable) {
                    }
                }
            }

            if (wantTop && !isValidScreenshotOutputPath(topPath)) {
                Log.w(TAG, "Rejected invalid top screenshot output path: $topPath")
                return false
            }
            if (wantBottom && !isValidScreenshotOutputPath(bottomPath)) {
                Log.w(TAG, "Rejected invalid bottom screenshot output path: $bottomPath")
                return false
            }

            var allOk = true
            var topOk = false
            var bottomOk = false
            if (wantTop) {
                topOk = captureSingleDisplayToFileInternal(0, File(topPath))
                if (!topOk) allOk = false
            }
            if (wantBottom) {
                val bottomDisplayId = resolveBottomDisplayIdInternal()
                bottomOk = captureSingleDisplayToFileInternal(bottomDisplayId, File(bottomPath))
                if (!bottomOk) allOk = false
            }
            if (!allOk && wantTop && wantBottom) {
                if (topOk) {
                    try {
                        File(topPath).delete()
                    } catch (_: Throwable) {
                    }
                }
                if (bottomOk) {
                    try {
                        File(bottomPath).delete()
                    } catch (_: Throwable) {
                    }
                }
            }
            return allOk
        }

        private fun captureSingleDisplayToBitmapInternal(logicalDisplayId: Int): Bitmap? {
            val physId = resolvePhysicalDisplayIdInternal(logicalDisplayId)

            // Tier 1: Native /system/bin/screencap into a private temp file (invisible to MediaStore)
            val tempDir = File("/data/local/tmp").takeIf { it.isDirectory && it.canWrite() }
                ?: File(System.getProperty("java.io.tmpdir") ?: "/tmp")
            var tempFile: File? = null
            try {
                tempFile = File.createTempFile("bdsa_sc_${logicalDisplayId}_", ".png", tempDir)
                if (captureDisplayViaScreencap(logicalDisplayId, physId, tempFile)) {
                    val opts = BitmapFactory.Options().apply {
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    val decoded = BitmapFactory.decodeFile(tempFile.absolutePath, opts)
                    if (decoded != null) {
                        return decoded
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Screencap bitmap decode failed for display $logicalDisplayId", t)
            } finally {
                try {
                    tempFile?.delete()
                } catch (_: Throwable) {
                }
            }

            // Tier 2: Android 14-16 IWindowManager.captureDisplay(logicalDisplayId, captureArgs, syncListener)
            captureDisplayBitmapViaWindowManager(logicalDisplayId)?.let { return it }

            // Tier 3: Android 13 SurfaceControl.captureDisplay(DisplayCaptureArgs)
            if (!physId.isNullOrEmpty()) {
                captureDisplayBitmapViaSurfaceControl(physId)?.let { return it }
            }

            return null
        }

        private fun captureSingleDisplayToFileInternal(
            logicalDisplayId: Int,
            outFile: File
        ): Boolean {
            try {
                outFile.parentFile?.mkdirs()
                if (outFile.exists()) {
                    outFile.delete()
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Failed preparing screenshot output file ${outFile.absolutePath}", t)
                return false
            }

            val physId = resolvePhysicalDisplayIdInternal(logicalDisplayId)

            // Tier 1: Native /system/bin/screencap with 64-bit physical display ID
            if (captureDisplayViaScreencap(logicalDisplayId, physId, outFile)) {
                return true
            }

            // Tier 2: Android 14-16 IWindowManager.captureDisplay(logicalDisplayId, captureArgs, syncListener)
            if (captureDisplayViaWindowManager(logicalDisplayId, outFile)) {
                return true
            }

            // Tier 3: Android 13 SurfaceControl.captureDisplay(DisplayCaptureArgs)
            if (!physId.isNullOrEmpty() && captureDisplayViaSurfaceControl(physId, outFile)) {
                return true
            }

            deleteEmptyFileQuietly(outFile)
            return false
        }

        private fun resolvePhysicalDisplayIdInternal(logicalDisplayId: Int): String? {
            // 1. Query IDisplayManager.getDisplayInfo(logicalDisplayId) (uniqueId / address)
            val dm = displayManagerProxy
            if (dm != null) {
                try {
                    val getInfo = dm.javaClass.getMethod("getDisplayInfo", Int::class.javaPrimitiveType)
                    val info = getInfo.invoke(dm, logicalDisplayId)
                    if (info != null) {
                        val infoClass = info.javaClass
                        val uniqueId = try {
                            infoClass.getField("uniqueId").get(info) as? String
                        } catch (_: Throwable) {
                            null
                        }
                        extractPhysicalDisplayIdFromUniqueId(uniqueId)?.let { return it }

                        val address = try {
                            infoClass.getField("address").get(info)
                        } catch (_: Throwable) {
                            null
                        }
                        extractPhysicalDisplayIdFromAddress(address)?.let { return it }
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "getDisplayInfo($logicalDisplayId) failed while resolving physical display ID", t)
                }
            }

            // 2. Query DisplayManager.getDisplay(logicalDisplayId) (VMRuntime hidden-API exemptions active in UID 0)
            val ctx = resolveSystemContext() ?: getOrCreateDisplay0Context()
            if (ctx != null) {
                try {
                    val display = ctx.getSystemService(DisplayManager::class.java)?.getDisplay(logicalDisplayId)
                    if (display != null) {
                        val uniqueId = try {
                            display.javaClass.getMethod("getUniqueId").invoke(display) as? String
                        } catch (_: Throwable) {
                            null
                        }
                        extractPhysicalDisplayIdFromUniqueId(uniqueId)?.let { return it }

                        val address = try {
                            display.javaClass.getMethod("getAddress").invoke(display)
                        } catch (_: Throwable) {
                            null
                        }
                        extractPhysicalDisplayIdFromAddress(address)?.let { return it }
                    }
                } catch (_: Throwable) {
                }
            }

            // 3. Fallback: dumpsys SurfaceFlinger --display-id (flattened to single line for pservice fgets)
            val sfOut = runProcessWithTimeout(
                args = listOf("/system/bin/dumpsys", "SurfaceFlinger", "--display-id"),
                timeoutMs = 2_000L,
                captureOutput = true
            ).second.ifBlank {
                execRootCommand("dumpsys SurfaceFlinger --display-id | tr '\\n' ' '")
            }

            if (sfOut.isNotBlank()) {
                val profile = resolveActiveDeviceProfile()
                val (topByProfile, bottomByProfile) = parseSurfaceFlingerDisplayIds(
                    sfOut = sfOut,
                    topPorts = setOf(profile.topSfPort),
                    bottomPorts = setOf(profile.bottomSfPort)
                )
                val (topAll, bottomAll) = parseSurfaceFlingerDisplayIds(sfOut)
                return if (logicalDisplayId == 0) {
                    topByProfile ?: topAll
                } else {
                    bottomByProfile ?: bottomAll
                }
            }
            return null
        }

        private fun captureDisplayViaScreencap(
            logicalDisplayId: Int,
            physId: String?,
            outFile: File
        ): Boolean {
            if (physId.isNullOrEmpty() && logicalDisplayId != 0) {
                return false
            }
            val args = if (!physId.isNullOrEmpty()) {
                listOf("/system/bin/screencap", "-p", "-d", physId, outFile.absolutePath)
            } else {
                listOf("/system/bin/screencap", "-p", outFile.absolutePath)
            }
            val (procOk, _) = runProcessWithTimeout(
                args = args,
                timeoutMs = 5_000L,
                captureOutput = false
            )
            if (procOk && outFile.exists() && outFile.length() > 0L) {
                return true
            }
            if (outFile.exists() && outFile.length() > 0L) {
                return true
            }
            deleteEmptyFileQuietly(outFile)

            try {
                val dArg = if (!physId.isNullOrEmpty()) "-d $physId" else ""
                val quotedPath = PServerClient.shellQuote(outFile.absolutePath)
                execRootCommand("/system/bin/screencap -p $dArg $quotedPath")
                if (outFile.exists() && outFile.length() > 0L) {
                    return true
                }
            } catch (_: Throwable) {
            }
            deleteEmptyFileQuietly(outFile)
            return false
        }

        private fun captureDisplayBitmapViaWindowManager(logicalDisplayId: Int): Bitmap? {
            val wm = windowManagerProxy ?: return null
            return try {
                val captureArgsBuilderClass = Class.forName("android.window.ScreenCapture\$CaptureArgs\$Builder")
                val builder = captureArgsBuilderClass.getConstructor().newInstance()
                val captureArgs = captureArgsBuilderClass.getMethod("build").invoke(builder)
                val screenCaptureClass = Class.forName("android.window.ScreenCapture")
                val syncListener = screenCaptureClass.getMethod("createSyncCaptureListener").invoke(null)
                    ?: return null
                val captureMethod = wm.javaClass.methods.firstOrNull { m ->
                    m.name == "captureDisplay" && m.parameterTypes.size == 3
                } ?: return null
                captureMethod.invoke(wm, logicalDisplayId, captureArgs, syncListener)
                val buffer = syncListener.javaClass.getMethod("getBuffer").invoke(syncListener) ?: return null
                buffer.javaClass.getMethod("asBitmap").invoke(buffer) as? Bitmap
            } catch (t: Throwable) {
                Log.w(TAG, "IWindowManager.captureDisplay($logicalDisplayId) fallback failed", t)
                null
            }
        }

        private fun captureDisplayViaWindowManager(
            logicalDisplayId: Int,
            outFile: File
        ): Boolean {
            val bitmap = captureDisplayBitmapViaWindowManager(logicalDisplayId) ?: run {
                deleteEmptyFileQuietly(outFile)
                return false
            }
            return writeBitmapToPngFile(bitmap, outFile)
        }

        private fun captureDisplayBitmapViaSurfaceControl(physId: String): Bitmap? {
            return try {
                val physIdLong = java.lang.Long.parseUnsignedLong(physId)
                val scClass = Class.forName("android.view.SurfaceControl")
                val displayToken = try {
                    scClass.getMethod("getPhysicalDisplayToken", Long::class.javaPrimitiveType)
                        .invoke(null, physIdLong) as? IBinder
                } catch (_: NoSuchMethodException) {
                    val dcClass = loadDisplayControlClassWithJni()
                    dcClass?.getMethod("getPhysicalDisplayToken", Long::class.javaPrimitiveType)
                        ?.invoke(null, physIdLong) as? IBinder
                } ?: return null

                val buffer = try {
                    val screenCaptureClass = Class.forName("android.window.ScreenCapture")
                    val builderClass = Class.forName(
                        "android.window.ScreenCapture\$DisplayCaptureArgs\$Builder"
                    )
                    val builder = builderClass.getConstructor(IBinder::class.java)
                        .newInstance(displayToken)
                    val args = builderClass.getMethod("build").invoke(builder)
                    val captureMethod = screenCaptureClass.methods.firstOrNull { m ->
                        m.name == "captureDisplay" && m.parameterTypes.size == 1
                    }
                    captureMethod?.invoke(null, args)
                } catch (_: Throwable) {
                    null
                } ?: run {
                    val builderClass = Class.forName(
                        "android.view.SurfaceControl\$DisplayCaptureArgs\$Builder"
                    )
                    val builder = builderClass.getConstructor(IBinder::class.java)
                        .newInstance(displayToken)
                    val args = builderClass.getMethod("build").invoke(builder)
                    val captureMethod = scClass.methods.firstOrNull { m ->
                        m.name == "captureDisplay" && m.parameterTypes.size == 1
                    } ?: return null
                    captureMethod.invoke(null, args)
                } ?: return null

                buffer.javaClass.getMethod("asBitmap").invoke(buffer) as? Bitmap
            } catch (t: Throwable) {
                Log.w(TAG, "SurfaceControl.captureDisplay($physId) fallback failed", t)
                null
            }
        }

        private fun captureDisplayViaSurfaceControl(
            physId: String,
            outFile: File
        ): Boolean {
            val bitmap = captureDisplayBitmapViaSurfaceControl(physId) ?: run {
                deleteEmptyFileQuietly(outFile)
                return false
            }
            return writeBitmapToPngFile(bitmap, outFile)
        }

        private fun writeBitmapToPngFile(bitmap: Bitmap, outFile: File): Boolean {
            var swBitmap: Bitmap? = null
            return try {
                val targetBitmap = if (bitmap.config == Bitmap.Config.HARDWARE) {
                    bitmap.copy(Bitmap.Config.ARGB_8888, false)?.also { swBitmap = it } ?: bitmap
                } else {
                    bitmap
                }
                FileOutputStream(outFile).use { fos ->
                    if (!targetBitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)) {
                        return false
                    }
                    fos.flush()
                    try {
                        fos.fd.sync()
                    } catch (_: Throwable) {
                    }
                }
                val ok = outFile.exists() && outFile.length() > 0L
                if (!ok) {
                    deleteEmptyFileQuietly(outFile)
                }
                ok
            } catch (t: Throwable) {
                Log.w(TAG, "Failed writing screenshot bitmap to ${outFile.absolutePath}", t)
                deleteEmptyFileQuietly(outFile)
                false
            } finally {
                try {
                    swBitmap?.recycle()
                } catch (_: Throwable) {
                }
                try {
                    if (bitmap !== swBitmap) {
                        bitmap.recycle()
                    }
                } catch (_: Throwable) {
                }
            }
        }

        private fun isAuthorizedWindowSessionCall(
            sessionBinder: IBinder?,
            targetCode: Int,
            forwardData: Parcel
        ): Boolean {
            if (sessionBinder == null) return false
            val descriptor = try {
                sessionBinder.interfaceDescriptor
            } catch (_: Throwable) {
                null
            }
            if (descriptor != DESCRIPTOR_WINDOW_SESSION) return false

            val allowedCodes = allowedWindowSessionCodesOverride ?: allowedWindowSessionCodes
            val codeAllowed = allowedCodes.isNotEmpty() && targetCode in allowedCodes
            if (!codeAllowed) return false

            if (forwardData.dataSize() <= 0) return false
            val savedPos = forwardData.dataPosition()
            return try {
                forwardData.setDataPosition(0)
                forwardData.enforceInterface(DESCRIPTOR_WINDOW_SESSION)
                true
            } catch (_: Throwable) {
                false
            } finally {
                forwardData.setDataPosition(savedPos)
            }
        }

        private fun deleteEmptyFileQuietly(file: File) {
            try {
                if (file.exists() && file.length() == 0L) {
                    file.delete()
                }
            } catch (_: Throwable) {
            }
        }
    }

    internal fun resolveAllowedWindowSessionCodes(): Set<Int> {
        return try {
            val stubClass = Class.forName("android.view.IWindowSession\$Stub")
            stubClass.declaredFields.mapNotNull { field ->
                if (field.type == Int::class.javaPrimitiveType &&
                    field.name.startsWith("TRANSACTION_addToDisplay")
                ) {
                    field.isAccessible = true
                    field.getInt(null)
                } else {
                    null
                }
            }.toSet()
        } catch (_: Throwable) {
            emptySet()
        }
    }

    private val displayControlClassLock = Any()

    @Volatile
    private var cachedDisplayControlClass: Class<*>? = null

    internal fun resetCachedDisplayControlClassForTest() {
        synchronized(displayControlClassLock) {
            cachedDisplayControlClass = null
        }
    }

    internal fun loadDisplayControlClassWithJni(): Class<*>? {
        return loadDisplayControlClassWithJni(
            createClassLoader = {
                val factoryClass = Class.forName("com.android.internal.os.ClassLoaderFactory")
                val createLoader = factoryClass.getDeclaredMethod(
                    "createClassLoader",
                    String::class.java,
                    String::class.java,
                    String::class.java,
                    ClassLoader::class.java,
                    Int::class.javaPrimitiveType,
                    Boolean::class.javaPrimitiveType,
                    String::class.java
                ).apply { isAccessible = true }
                createLoader.invoke(
                    null,
                    "/system/framework/services.jar",
                    SYSTEM_LIB_SEARCH_PATH,
                    SYSTEM_LIB_SEARCH_PATH,
                    ClassLoader.getSystemClassLoader(),
                    0,
                    true,
                    null
                ) as? ClassLoader
            },
            loadClass = { loader, className ->
                loader.loadClass(className)
            },
            loadNativeLibraryForClass = { loadedClass, loader, libName ->
                val runtime = Runtime.getRuntime()
                try {
                    val loadLib0ByClass = runtime.javaClass.getDeclaredMethod(
                        "loadLibrary0",
                        Class::class.java,
                        String::class.java
                    ).apply { isAccessible = true }
                    loadLib0ByClass.invoke(runtime, loadedClass, libName)
                } catch (_: NoSuchMethodException) {
                    val loadLib0ByLoader = runtime.javaClass.getDeclaredMethod(
                        "loadLibrary0",
                        ClassLoader::class.java,
                        String::class.java
                    ).apply { isAccessible = true }
                    loadLib0ByLoader.invoke(runtime, loader, libName)
                }
            }
        )
    }

    internal fun loadDisplayControlClassWithJni(
        createClassLoader: () -> ClassLoader?,
        loadClass: (ClassLoader, String) -> Class<*>,
        loadNativeLibraryForClass: (Class<*>, ClassLoader, String) -> Unit
    ): Class<*>? {
        cachedDisplayControlClass?.let { return it }
        return synchronized(displayControlClassLock) {
            cachedDisplayControlClass?.let { return@synchronized it }
            try {
                val loader = createClassLoader() ?: return@synchronized null
                // IMPORTANT: Load DisplayControl BEFORE loading libandroid_servers.so.
                // On Android 14-16 (ART), a fresh PathClassLoader has
                // class_loader_allocator == nullptr until its first class is loaded; calling
                // Runtime.loadLibrary0() earlier aborts ART with SIGABRT
                // ("Check failed: class_loader_allocator != nullptr").
                val displayControlClass = loadClass(
                    loader,
                    "com.android.server.display.DisplayControl"
                )
                try {
                    loadNativeLibraryForClass(displayControlClass, loader, "android_servers")
                } catch (t: Throwable) {
                    try {
                        Log.w(TAG, "Failed to load libandroid_servers.so for DisplayControl", t)
                    } catch (_: Throwable) {
                    }
                    return@synchronized null
                }
                cachedDisplayControlClass = displayControlClass
                displayControlClass
            } catch (t: Throwable) {
                try {
                    Log.w(TAG, "Failed to load DisplayControl class", t)
                } catch (_: Throwable) {
                }
                null
            }
        }
    }

    internal data class DualScreenStitchLayout(
        val canvasWidth: Int,
        val canvasHeight: Int,
        val topLeftX: Int,
        val topTopY: Int,
        val bottomLeftX: Int,
        val bottomTopY: Int
    )

    internal fun computeDualScreenStitchLayout(
        topWidth: Int,
        topHeight: Int,
        bottomWidth: Int,
        bottomHeight: Int
    ): DualScreenStitchLayout {
        val canvasWidth = maxOf(topWidth, bottomWidth)
        val canvasHeight = topHeight + bottomHeight
        return DualScreenStitchLayout(
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight,
            topLeftX = (canvasWidth - topWidth) / 2,
            topTopY = 0,
            bottomLeftX = (canvasWidth - bottomWidth) / 2,
            bottomTopY = topHeight
        )
    }

    internal fun stitchDualScreenBitmaps(topBitmap: Bitmap, bottomBitmap: Bitmap): Bitmap {
        val layout = computeDualScreenStitchLayout(
            topWidth = topBitmap.width,
            topHeight = topBitmap.height,
            bottomWidth = bottomBitmap.width,
            bottomHeight = bottomBitmap.height
        )
        var topSw: Bitmap? = null
        var bottomSw: Bitmap? = null
        val result = Bitmap.createBitmap(
            layout.canvasWidth,
            layout.canvasHeight,
            Bitmap.Config.ARGB_8888
        )
        try {
            val drawTop = if (topBitmap.config == Bitmap.Config.HARDWARE) {
                topBitmap.copy(Bitmap.Config.ARGB_8888, false)?.also { topSw = it } ?: topBitmap
            } else {
                topBitmap
            }
            val drawBottom = if (bottomBitmap.config == Bitmap.Config.HARDWARE) {
                bottomBitmap.copy(Bitmap.Config.ARGB_8888, false)?.also { bottomSw = it } ?: bottomBitmap
            } else {
                bottomBitmap
            }
            result.eraseColor(Color.BLACK)
            val canvas = Canvas(result)
            canvas.drawBitmap(drawTop, layout.topLeftX.toFloat(), layout.topTopY.toFloat(), null)
            canvas.drawBitmap(drawBottom, layout.bottomLeftX.toFloat(), layout.bottomTopY.toFloat(), null)
            return result
        } catch (t: Throwable) {
            try {
                result.recycle()
            } catch (_: Throwable) {
            }
            throw t
        } finally {
            try {
                topSw?.recycle()
            } catch (_: Throwable) {
            }
            try {
                bottomSw?.recycle()
            } catch (_: Throwable) {
            }
        }
    }

    internal fun isValidScreenshotOutputPath(path: String): Boolean {
        return isValidScopedMediaOutputPath(
            path = path,
            subDirs = listOf("Pictures", "Screenshots"),
            requiredExtension = ".png"
        )
    }

    internal fun isValidScopedMediaOutputPath(
        path: String,
        subDirs: List<String>,
        requiredExtension: String
    ): Boolean {
        if (path.isBlank() ||
            path.contains("..") ||
            path.contains('\u0000') ||
            !path.endsWith(requiredExtension)
        ) {
            return false
        }
        val storageRoot = when {
            path.startsWith("/sdcard/") -> "/sdcard"
            path.startsWith("/storage/emulated/0/") -> "/storage/emulated/0"
            else -> return false
        }
        val expectedPrefix = "$storageRoot/${subDirs.joinToString("/")}/"
        if (!path.startsWith(expectedPrefix)) return false
        val leafName = path.removePrefix(expectedPrefix)
        if (leafName.length <= requiredExtension.length ||
            leafName.contains('/') ||
            leafName.contains('\\') ||
            leafName.startsWith(".")
        ) {
            return false
        }
        // Check each component below storageRoot (never storageRoot itself, since /sdcard is an OS symlink)
        var current = storageRoot
        for (segment in subDirs + leafName) {
            current = "$current/$segment"
            try {
                if (Files.isSymbolicLink(File(current).toPath())) {
                    return false
                }
            } catch (_: Throwable) {
                return false
            }
        }
        return true
    }

    internal fun extractPhysicalDisplayIdFromUniqueId(uniqueId: String?): String? {
        val raw = uniqueId?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val candidate = raw.removePrefix("local:").trim()
        return candidate.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
    }

    internal fun extractPhysicalDisplayIdFromAddress(address: Any?): String? {
        if (address == null) return null
        return try {
            val physId = address.javaClass.getMethod("getPhysicalDisplayId").invoke(address) as? Long
                ?: return null
            java.lang.Long.toUnsignedString(physId).takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
        } catch (_: Throwable) {
            null
        }
    }

    internal fun parseSurfaceFlingerDisplayIds(
        sfOut: String,
        topPorts: Set<String> = DeviceProfile.allTopSfPorts,
        bottomPorts: Set<String> = DeviceProfile.allBottomSfPorts
    ): Pair<String?, String?> {
        var topPhysId: String? = null
        var bottomPhysId: String? = null
        val regex = Regex("""Display\s+(\d+)\s+\([^\n\rD]*?port=(\d+)""")
        for (match in regex.findAll(sfOut)) {
            val physId = match.groupValues[1]
            val port = match.groupValues[2]
            if (port in topPorts && topPhysId.isNullOrEmpty()) {
                topPhysId = physId
            }
            if (port in bottomPorts && bottomPhysId.isNullOrEmpty()) {
                bottomPhysId = physId
            }
        }
        return topPhysId to bottomPhysId
    }

    internal fun isWirelessCastProjectionPackage(packageName: String?): Boolean {
        val pkg = packageName?.trim().orEmpty()
        return pkg in CAST_PROJECTION_PACKAGES
    }

    internal fun sanitizeCastDeviceName(rawName: String?): String {
        val trimmed = rawName?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        if (trimmed.lowercase( java.util.Locale.US) in GENERIC_CAST_DISPLAY_NAMES) return ""
        return trimmed
    }

    internal fun isNonCastGmsDisplayName(rawName: String?): Boolean {
        val lower = rawName?.trim()?.lowercase(java.util.Locale.US).orEmpty()
        if (lower.isEmpty()) return false
        return NON_CAST_GMS_DISPLAY_KEYWORDS.any { lower.contains(it) }
    }

    private fun createMediaRouter2Manager(sysCtx: Context?): Any? {
        val baseCtx = sysCtx ?: return null
        val mgrClass = try {
            Class.forName("android.media.MediaRouter2Manager")
        } catch (_: Throwable) {
            return null
        }
        val candidatePackageNames = if (Process.myUid() == 0) {
            listOf("root", baseCtx.packageName)
        } else {
            listOf(baseCtx.packageName)
        }
        for (pkg in candidatePackageNames.distinct()) {
            try {
                val wrapped = object : ContextWrapper(baseCtx) {
                    override fun getApplicationContext(): Context = this
                    override fun getPackageName(): String = pkg
                }
                val ctor = mgrClass.getDeclaredConstructor(Context::class.java).apply {
                    isAccessible = true
                }
                val instance = ctor.newInstance(wrapped)
                mgrClass.getMethod("getRemoteSessions").invoke(instance)
                return instance
            } catch (_: Throwable) {
            }
        }
        return try {
            val wrapped = object : ContextWrapper(baseCtx) {
                override fun getApplicationContext(): Context = this
            }
            mgrClass.getMethod("getInstance", Context::class.java).invoke(null, wrapped)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to initialize MediaRouter2Manager", t)
            null
        }
    }

    internal fun invokeStopActiveProjection(projectionManager: Any?): Boolean {
        val pm = projectionManager ?: return false
        return try {
            val methods = pm.javaClass.methods
            val zeroArg = methods.firstOrNull {
                it.name == "stopActiveProjection" && it.parameterCount == 0
            }
            if (zeroArg != null) {
                zeroArg.invoke(pm)
                return true
            }
            val oneArg = methods.firstOrNull {
                it.name == "stopActiveProjection" &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == Int::class.javaPrimitiveType
            }
            if (oneArg != null) {
                oneArg.invoke(pm, 0)
                return true
            }
            false
        } catch (t: Throwable) {
            Log.w(TAG, "invokeStopActiveProjection failed", t)
            false
        }
    }

    internal fun resolveScreenCastStateFromProxies(
        dmProxy: Any?,
        projectionProxy: Any?,
        routerProxy: Any? = null,
        fallbackRouterProxy: Any? = null
    ): HelperCastStatus {
        // 1. Miracast / Wi-Fi Display via IDisplayManager.getWifiDisplayStatus()
        if (dmProxy != null) {
            try {
                val wfdStatus = dmProxy.javaClass.getMethod("getWifiDisplayStatus").invoke(dmProxy)
                if (wfdStatus != null) {
                    val activeState =
                        wfdStatus.javaClass.getMethod("getActiveDisplayState").invoke(wfdStatus) as? Int ?: 0
                    val activeDisplay =
                        wfdStatus.javaClass.getMethod("getActiveDisplay").invoke(wfdStatus)
                    val rawFriendly = try {
                        activeDisplay?.javaClass?.getMethod("getFriendlyDisplayName")
                            ?.invoke(activeDisplay) as? String
                    } catch (_: Throwable) {
                        null
                    }
                    val rawDevice = try {
                        activeDisplay?.javaClass?.getMethod("getDeviceName")
                            ?.invoke(activeDisplay) as? String
                    } catch (_: Throwable) {
                        null
                    }
                    val cleanName = sanitizeCastDeviceName(rawFriendly).ifEmpty {
                        sanitizeCastDeviceName(rawDevice)
                    }
                    if (activeState == 2) {
                        return HelperCastStatus(
                            isCasting = true,
                            isConnecting = false,
                            deviceName = cleanName
                        )
                    }
                    if (activeState == 1) {
                        return HelperCastStatus(
                            isCasting = false,
                            isConnecting = true,
                            deviceName = cleanName
                        )
                    }
                }
            } catch (_: Throwable) {
            }
        }

        // 2. Google Cast / Chromecast MediaProjection + Cast VirtualDisplay / Wi-Fi Display
        var castProjectionActive = false
        if (projectionProxy != null) {
            try {
                val projInfo = projectionProxy.javaClass
                    .getMethod("getActiveProjectionInfo")
                    .invoke(projectionProxy)
                val projPkg = projInfo?.javaClass
                    ?.getMethod("getPackageName")
                    ?.invoke(projInfo) as? String
                if (isWirelessCastProjectionPackage(projPkg)) {
                    castProjectionActive = true
                }
            } catch (_: Throwable) {
            }
        }

        val primarySessions = findMatchingRemoteCastSessions(routerProxy)
        val activeRouterSource: Any?
        val matchingRemoteSessions: List<Any>
        if (primarySessions.isNotEmpty()) {
            activeRouterSource = routerProxy
            matchingRemoteSessions = primarySessions
        } else {
            activeRouterSource = fallbackRouterProxy
            matchingRemoteSessions = findMatchingRemoteCastSessions(fallbackRouterProxy)
        }
        val hasRouterInspection = routerProxy != null || fallbackRouterProxy != null

        var wifiDisplayActive = false
        var gmsVirtualDisplayActive = false
        var castDisplayName = ""
        if (dmProxy != null) {
            try {
                val ids = invokeGetDisplayIds(dmProxy)
                val getInfo = dmProxy.javaClass.getMethod("getDisplayInfo", Int::class.javaPrimitiveType)
                for (id in ids) {
                    if (id == 0) continue
                    val info = getInfo.invoke(dmProxy, id) ?: continue
                    val type = try {
                        info.javaClass.getField("type").getInt(info)
                    } catch (_: Throwable) {
                        0
                    }
                    val ownerPkg = try {
                        info.javaClass.getField("ownerPackageName").get(info) as? String
                    } catch (_: Throwable) {
                        null
                    }
                    val rawInfoName = try {
                        info.javaClass.getField("name").get(info) as? String
                    } catch (_: Throwable) {
                        null
                    }
                    if (type == 3) {
                        wifiDisplayActive = true
                        val sanitized = sanitizeCastDeviceName(rawInfoName)
                        if (sanitized.isNotEmpty() && castDisplayName.isEmpty()) {
                            castDisplayName = sanitized
                        }
                    } else if (type == 5 &&
                        isWirelessCastProjectionPackage(ownerPkg) &&
                        !isNonCastGmsDisplayName(rawInfoName) &&
                        (castProjectionActive || matchingRemoteSessions.isNotEmpty() || !hasRouterInspection)
                    ) {
                        gmsVirtualDisplayActive = true
                        val sanitized = sanitizeCastDeviceName(rawInfoName)
                        if (sanitized.isNotEmpty() && castDisplayName.isEmpty()) {
                            castDisplayName = sanitized
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }

        if (castProjectionActive || wifiDisplayActive || gmsVirtualDisplayActive) {
            val sessionName = extractRemoteCastSessionDeviceName(
                sessions = matchingRemoteSessions,
                routerSource = activeRouterSource
            )
            return HelperCastStatus(
                isCasting = true,
                isConnecting = false,
                deviceName = sessionName.ifEmpty { castDisplayName }
            )
        }

        return HelperCastStatus()
    }

    internal fun disconnectScreenCastViaProxies(
        dmProxy: Any?,
        projectionProxy: Any?,
        routerProxy: Any? = null,
        fallbackRouterProxy: Any? = null
    ): Boolean {
        var disconnectedAny = false
        var hadCastVirtualDisplay = false
        if (dmProxy != null) {
            try {
                val wfdStatus = try {
                    dmProxy.javaClass.getMethod("getWifiDisplayStatus").invoke(dmProxy)
                } catch (_: Throwable) {
                    null
                }
                val activeState = try {
                    wfdStatus?.javaClass?.getMethod("getActiveDisplayState")
                        ?.invoke(wfdStatus) as? Int ?: 0
                } catch (_: Throwable) {
                    0
                }
                var hasWifiDisplay = false
                try {
                    val ids = invokeGetDisplayIds(dmProxy)
                    val getInfo = dmProxy.javaClass.getMethod("getDisplayInfo", Int::class.javaPrimitiveType)
                    for (id in ids) {
                        if (id == 0) continue
                        val info = getInfo.invoke(dmProxy, id) ?: continue
                        val type = try {
                            info.javaClass.getField("type").getInt(info)
                        } catch (_: Throwable) {
                            0
                        }
                        val ownerPkg = try {
                            info.javaClass.getField("ownerPackageName").get(info) as? String
                        } catch (_: Throwable) {
                            null
                        }
                        val rawInfoName = try {
                            info.javaClass.getField("name").get(info) as? String
                        } catch (_: Throwable) {
                            null
                        }
                        if (type == 3) {
                            hasWifiDisplay = true
                        } else if (type == 5 &&
                            isWirelessCastProjectionPackage(ownerPkg) &&
                            !isNonCastGmsDisplayName(rawInfoName)
                        ) {
                            hadCastVirtualDisplay = true
                        }
                    }
                } catch (_: Throwable) {
                }
                if (activeState == 1 || activeState == 2 || hasWifiDisplay) {
                    dmProxy.javaClass.getMethod("disconnectWifiDisplay").invoke(dmProxy)
                    disconnectedAny = true
                }
            } catch (t: Throwable) {
                Log.w(TAG, "disconnectWifiDisplay failed", t)
            }
        }
        var stoppedCastProjection = false
        if (projectionProxy != null) {
            try {
                val projInfo = projectionProxy.javaClass
                    .getMethod("getActiveProjectionInfo")
                    .invoke(projectionProxy)
                val projPkg = projInfo?.javaClass
                    ?.getMethod("getPackageName")
                    ?.invoke(projInfo) as? String
                if (isWirelessCastProjectionPackage(projPkg)) {
                    if (invokeStopActiveProjection(projectionProxy)) {
                        stoppedCastProjection = true
                        disconnectedAny = true
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "stopActiveProjection for cast failed", t)
            }
        }
        if (stoppedCastProjection || hadCastVirtualDisplay) {
            if (releaseMatchingRemoteCastSessions(routerProxy) ||
                releaseMatchingRemoteCastSessions(fallbackRouterProxy)
            ) {
                disconnectedAny = true
            }
        }
        return disconnectedAny
    }

    private fun invokeGetDisplayIds(dmProxy: Any): IntArray {
        val methods = dmProxy.javaClass.methods
        val zeroArg = methods.firstOrNull {
            it.name == "getDisplayIds" && it.parameterCount == 0
        }
        if (zeroArg != null) {
            return (zeroArg.invoke(dmProxy) as? IntArray) ?: IntArray(0)
        }
        val oneArg = methods.firstOrNull {
            it.name == "getDisplayIds" &&
                it.parameterCount == 1 &&
                it.parameterTypes[0] == Boolean::class.javaPrimitiveType
        }
        if (oneArg != null) {
            return (oneArg.invoke(dmProxy, false) as? IntArray) ?: IntArray(0)
        }
        return IntArray(0)
    }

    private fun isMatchingRemoteCastSession(session: Any): Boolean {
        val isSystem = try {
            session.javaClass.getMethod("isSystemSession").invoke(session) as? Boolean ?: false
        } catch (_: Throwable) {
            false
        }
        if (isSystem) return false
        val ownerPkg = try {
            session.javaClass.getMethod("getOwnerPackageName").invoke(session) as? String
        } catch (_: Throwable) {
            null
        }
        val clientPkg = try {
            session.javaClass.getMethod("getClientPackageName").invoke(session) as? String
        } catch (_: Throwable) {
            null
        }
        return isWirelessCastProjectionPackage(ownerPkg) || isWirelessCastProjectionPackage(clientPkg)
    }

    private fun findMatchingRemoteCastSessions(routerProxy: Any?): List<Any> {
        val router = routerProxy ?: return emptyList()
        return try {
            val methods = router.javaClass.methods
            val zeroArg = methods.firstOrNull {
                it.name == "getRemoteSessions" && it.parameterCount == 0
            }
            val rawSessions: List<*>? = if (zeroArg != null) {
                zeroArg.invoke(router) as? List<*>
            } else {
                invokeServiceWithTemporaryRouter2Manager(router) { getSessions, managerProxy ->
                    getSessions.invoke(router, managerProxy) as? List<*>
                }
            }
            rawSessions?.filterNotNull()?.filter { isMatchingRemoteCastSession(it) }.orEmpty()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun extractRemoteCastSessionDeviceName(
        sessions: List<Any>,
        routerSource: Any?
    ): String {
        for (session in sessions) {
            val rawSessionName = try {
                (session.javaClass.getMethod("getName").invoke(session) as? CharSequence)?.toString()
            } catch (_: Throwable) {
                null
            }
            val cleanSessionName = sanitizeCastDeviceName(rawSessionName)
            if (cleanSessionName.isNotEmpty()) return cleanSessionName

            if (routerSource != null) {
                val selectedRoutes = try {
                    val getSelectedRoutes = routerSource.javaClass.methods.firstOrNull {
                        it.name == "getSelectedRoutes" &&
                            it.parameterCount == 1 &&
                            it.parameterTypes[0].isAssignableFrom(session.javaClass)
                    }
                    getSelectedRoutes?.invoke(routerSource, session) as? List<*>
                } catch (_: Throwable) {
                    null
                }
                if (selectedRoutes != null) {
                    for (route in selectedRoutes) {
                        if (route == null) continue
                        val rawRouteName = try {
                            (route.javaClass.getMethod("getName").invoke(route) as? CharSequence)
                                ?.toString()
                        } catch (_: Throwable) {
                            null
                        }
                        val cleanRouteName = sanitizeCastDeviceName(rawRouteName)
                        if (cleanRouteName.isNotEmpty()) return cleanRouteName
                    }
                }
            }
        }
        return ""
    }

    private fun releaseMatchingRemoteCastSessions(routerProxy: Any?): Boolean {
        val router = routerProxy ?: return false
        var releasedAny = false
        try {
            val releaseMethod = router.javaClass.methods.firstOrNull {
                it.name == "releaseSession" && it.parameterCount == 1
            }
            if (releaseMethod != null) {
                val sessions = findMatchingRemoteCastSessions(router)
                for (session in sessions) {
                    if (releaseMethod.parameterTypes[0].isAssignableFrom(session.javaClass)) {
                        releaseMethod.invoke(router, session)
                        releasedAny = true
                    }
                }
                return releasedAny
            }

            val releaseWithManager = router.javaClass.methods.firstOrNull {
                it.name == "releaseSessionWithManager" && it.parameterCount == 3
            }
            if (releaseWithManager != null) {
                releasedAny = invokeServiceWithTemporaryRouter2Manager(router) { getSessions, managerProxy ->
                    val sessions = (getSessions.invoke(router, managerProxy) as? List<*>)
                        ?.filterNotNull()
                        ?.filter { isMatchingRemoteCastSession(it) }
                        .orEmpty()
                    var released = false
                    var reqId = 1
                    for (session in sessions) {
                        val sessionId = try {
                            session.javaClass.getMethod("getId").invoke(session) as? String
                        } catch (_: Throwable) {
                            null
                        } ?: continue
                        val firstType = releaseWithManager.parameterTypes[0]
                        if (firstType == Long::class.javaPrimitiveType) {
                            releaseWithManager.invoke(router, reqId.toLong(), managerProxy, sessionId)
                        } else {
                            releaseWithManager.invoke(router, reqId, managerProxy, sessionId)
                        }
                        reqId++
                        released = true
                    }
                    released
                } ?: false
            }
        } catch (t: Throwable) {
            Log.w(TAG, "releaseMatchingRemoteCastSessions failed", t)
        }
        return releasedAny
    }

    private fun <T> invokeServiceWithTemporaryRouter2Manager(
        routerService: Any,
        block: (java.lang.reflect.Method, Any) -> T
    ): T? {
        val methods = routerService.javaClass.methods
        val getRemoteSessions = methods.firstOrNull {
            it.name == "getRemoteSessions" &&
                it.parameterCount == 1 &&
                it.parameterTypes[0].isInterface
        } ?: return null
        val managerInterface = getRemoteSessions.parameterTypes[0]
        val registerManager = methods.firstOrNull {
            it.name == "registerManager" &&
                it.parameterCount == 2 &&
                it.parameterTypes[0] == managerInterface &&
                it.parameterTypes[1] == String::class.java
        } ?: return null
        val unregisterManager = methods.firstOrNull {
            it.name == "unregisterManager" &&
                it.parameterCount == 1 &&
                it.parameterTypes[0] == managerInterface
        }
        val callbackBinder = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                return if (code == IBinder.INTERFACE_TRANSACTION) {
                    reply?.writeString(managerInterface.name)
                    true
                } else {
                    true
                }
            }
        }
        val managerProxy = java.lang.reflect.Proxy.newProxyInstance(
            managerInterface.classLoader,
            arrayOf(managerInterface, android.os.IInterface::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "asBinder" -> callbackBinder
                "hashCode" -> System.identityHashCode(callbackBinder)
                "equals" -> false
                "toString" -> "TempMediaRouter2ManagerProxy"
                else -> when (method.returnType) {
                    Boolean::class.javaPrimitiveType -> false
                    Int::class.javaPrimitiveType -> 0
                    Long::class.javaPrimitiveType -> 0L
                    else -> null
                }
            }
        }
        val candidatePackages = listOf("root", "android", OS_THEME_OWNING_PACKAGE)
        var registered = false
        for (pkg in candidatePackages) {
            try {
                registerManager.invoke(routerService, managerProxy, pkg)
                registered = true
                break
            } catch (_: Throwable) {
            }
        }
        if (!registered) return null
        return try {
            block(getRemoteSessions, managerProxy)
        } finally {
            try {
                unregisterManager?.invoke(routerService, managerProxy)
            } catch (_: Throwable) {
            }
        }
    }
}
