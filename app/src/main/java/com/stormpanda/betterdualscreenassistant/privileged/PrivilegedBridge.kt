package com.stormpanda.betterdualscreenassistant.privileged

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.display.DisplayManager
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import android.util.Log
import com.stormpanda.betterdualscreenassistant.system.DeviceProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * High-speed bridge to [PrivilegedHelperMain] with automatic fallback to in-process calls
 * and [PServerClient] shell execution.
 */
@SuppressLint("PrivateApi")
object PrivilegedBridge {
    private const val TAG = "PrivilegedBridge"
    internal const val PRIVILEGED_OVERLAY_WINDOW_TYPE = 2021
    private const val HELPER_SPAWN_COOLDOWN_MS = 1_500L
    private const val DEFAULT_WORKER_IDLE_TIMEOUT_MS = 30_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val isSpawning = AtomicBoolean(false)
    private val isWorkerSpawning = AtomicBoolean(false)
    private val spawnGeneration = AtomicLong(0L)
    private val clientToken = Binder()
    private val restrictedSystemSettingKeys =
        java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var cachedAppContext: Context? = null

    @Volatile
    private var lastSpawnAttemptElapsedMs: Long = 0L

    @Volatile
    private var lastWorkerSpawnAttemptElapsedMs: Long = 0L

    @Volatile
    internal var workerIdleTimeoutMs: Long = DEFAULT_WORKER_IDLE_TIMEOUT_MS

    internal var nativeBinaryExistsOverride: (() -> Boolean)? = null

    @Volatile
    private var workerIdleShutdownJob: Job? = null

    @Volatile
    private var screenRecordingActiveHint: Boolean = false

    @Volatile
    private var helperBinder: IBinder? = null

    @Volatile
    private var replaceStockPreferred: Boolean = true

    @Volatile
    private var savedTopBrightness: Float = 0.4f

    @Volatile
    private var savedBottomBrightness: Float = 0.4f

    @Volatile
    private var topScreenBlanked: Boolean = false

    @Volatile
    private var topScreenShowCoverWindow: Boolean = false

    @Volatile
    private var bottomScreenBlanked: Boolean = false

    @Volatile
    private var bottomScreenShowCoverWindow: Boolean = false

    @Volatile
    private var panel0BacklightBlanked: Boolean = false

    @Volatile
    private var panel1BacklightBlanked: Boolean = false

    @Volatile
    private var fpsTrackingActive: Boolean = false

    @Volatile
    private var deviceInteractive: Boolean = true

    private class OsThemeRequest(
        val apply: Boolean,
        val resourceNames: Array<String>,
        val colorValues: IntArray,
        val targetNightMode: Int,
        val savedNightMode: Int,
        val injectedThemeJson: String,
        val savedThemeJson: String
    )

    @Volatile
    private var desiredOsThemeRequest: OsThemeRequest? = null

    @Volatile
    private var lastDeliveredOsThemeRequest: OsThemeRequest? = null

    private val _isHelperConnected = MutableStateFlow(false)
    val isHelperConnected: StateFlow<Boolean> = _isHelperConnected.asStateFlow()

    private fun updateHelperConnectedState() {
        _isHelperConnected.value =
            NativeHelperClient.isConnected() || (helperBinder?.isBinderAlive == true)
    }

    internal fun isJavaWorkerPinned(): Boolean =
        (fpsTrackingActive && deviceInteractive) ||
            (topScreenBlanked && topScreenShowCoverWindow) ||
            (bottomScreenBlanked && bottomScreenShowCoverWindow) ||
            screenRecordingActiveHint

    private fun touchJavaWorkerActivity() {
        if (!NativeHelperClient.isConnected()) return
        val binder = helperBinder ?: return
        if (!binder.isBinderAlive) return
        if (isJavaWorkerPinned()) {
            workerIdleShutdownJob?.cancel()
            workerIdleShutdownJob = null
            return
        }
        scheduleJavaWorkerIdleShutdown()
    }

    private fun scheduleJavaWorkerIdleShutdown() {
        workerIdleShutdownJob?.cancel()
        val timeout = workerIdleTimeoutMs.coerceAtLeast(100L)
        workerIdleShutdownJob = scope.launch {
            delay(timeout)
            if (NativeHelperClient.isConnected() && !isJavaWorkerPinned()) {
                shutdownJavaWorkerNow()
            }
        }
    }

    private fun shutdownJavaWorkerNow() {
        workerIdleShutdownJob?.cancel()
        workerIdleShutdownJob = null
        val binder = helperBinder ?: return
        if (helperBinder === binder) {
            helperBinder = null
        }
        updateHelperConnectedState()
        if (binder.isBinderAlive) {
            shutdownHelperBinder(binder)
        }
    }

    fun onHelperBinderReceived(binder: IBinder, context: Context? = null) {
        context?.applicationContext?.let { cachedAppContext = it }
        if (!pingBinder(binder)) {
            Log.w(TAG, "Received outdated PrivilegedHelperMain binder; shutting it down")
            shutdownHelperBinder(binder)
            if (context != null) {
                if (NativeHelperClient.isConnected()) {
                    ensureJavaWorkerStarted(context, workerOnly = true)
                } else {
                    ensureStarted(context)
                }
            }
            return
        }
        val oldBinder = helperBinder
        if (oldBinder != null && oldBinder !== binder && oldBinder.isBinderAlive) {
            shutdownHelperBinder(oldBinder)
        }
        try {
            binder.linkToDeath({
                Log.w(TAG, "PrivilegedHelperMain binder died")
                if (helperBinder === binder) {
                    helperBinder = null
                    workerIdleShutdownJob?.cancel()
                    workerIdleShutdownJob = null
                    updateHelperConnectedState()
                }
            }, 0)
        } catch (_: Throwable) {
        }
        helperBinder = binder
        updateHelperConnectedState()
        installPrivilegedWindowSession()
        registerClientWithHelper(binder)
        touchJavaWorkerActivity()
        if (!deviceInteractive) {
            dispatchDeviceInteractiveToBinder(binder, false)
        }
        if (fpsTrackingActive && deviceInteractive) {
            dispatchFpsTrackingActiveToBinder(binder, true)
        }
        if (topScreenBlanked) {
            dispatchTopScreenBlankedToBinder(binder, topScreenBlanked, topScreenShowCoverWindow)
        }
        if (bottomScreenBlanked) {
            dispatchBottomScreenBlankedToBinder(binder, bottomScreenBlanked, bottomScreenShowCoverWindow)
        }
        val syncBacklightSysfs = DeviceProfile.current(context).blankViaBacklightSysfs
        if (panel0BacklightBlanked || syncBacklightSysfs) {
            dispatchBacklightPowerToBinder(binder, 0, panel0BacklightBlanked)
        }
        if (panel1BacklightBlanked || syncBacklightSysfs) {
            dispatchBacklightPowerToBinder(binder, 1, panel1BacklightBlanked)
        }
        desiredOsThemeRequest?.let { req ->
            if (req.apply || lastDeliveredOsThemeRequest !== req) {
                val reconcileOnly = req.apply && lastDeliveredOsThemeRequest === req
                scope.launch {
                    if (dispatchOsThemeRequestToBinder(binder, req, reconcileOnly = reconcileOnly)) {
                        if (desiredOsThemeRequest === req) {
                            if (req.apply) {
                                lastDeliveredOsThemeRequest = req
                            } else {
                                desiredOsThemeRequest = null
                                lastDeliveredOsThemeRequest = null
                            }
                        }
                    }
                }
            }
        }
        if (context != null) {
            val appCtx = context.applicationContext
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                try {
                    val repo = com.stormpanda.betterdualscreenassistant.system.SystemSettingsRepository
                        .getInstance(appCtx)
                    repo.refreshDisplayBrightness()
                    repo.syncScreenRecordingStateFromHelper()
                    repo.refreshScreenCastStateAsync()
                    repo.refreshMicrophoneEnabledAsync()
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun registerClientWithHelper(binder: IBinder) {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
            data.writeStrongBinder(clientToken)
            data.writeString(PrivilegedHelperMain.APP_PACKAGE_NAME)
            data.writeInt(if (replaceStockPreferred) 1 else 0)
            data.writeFloat(savedTopBrightness)
            data.writeFloat(savedBottomBrightness)
            binder.transact(PrivilegedHelperMain.TRANSACTION_REGISTER_CLIENT, data, reply, 0)
            reply.readException()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to register client token with PrivilegedHelperMain", t)
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun shutdownHelperBinder(binder: IBinder) {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
            binder.transact(PrivilegedHelperMain.TRANSACTION_SHUTDOWN, data, reply, 0)
            reply.readException()
        } catch (_: Throwable) {
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    fun setReplaceStockPreferred(replace: Boolean) {
        replaceStockPreferred = replace
        syncWatchdogStateToHelper()
    }

    fun setFpsTrackingActive(active: Boolean) {
        fpsTrackingActive = active
        if (!active) {
            touchJavaWorkerActivity()
        } else {
            workerIdleShutdownJob?.cancel()
            workerIdleShutdownJob = null
        }
        val binder = helperBinder
        if (binder == null || !binder.isBinderAlive) {
            if (active && deviceInteractive) {
                cachedAppContext?.let { ensureJavaWorkerStarted(it) }
            }
            return
        }
        dispatchFpsTrackingActiveToBinder(binder, active)
    }

    fun setDeviceInteractive(interactive: Boolean) {
        deviceInteractive = interactive
        scope.launch {
            NativeHelperClient.setDeviceInteractive(interactive)
        }
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            dispatchDeviceInteractiveToBinder(binder, interactive)
        }
        if (!interactive && NativeHelperClient.isConnected() && !isJavaWorkerPinned() && binder != null) {
            scope.launch {
                if (NativeHelperClient.isConnected() && !isJavaWorkerPinned()) {
                    shutdownJavaWorkerNow()
                }
            }
        }
    }

    private fun dispatchFpsTrackingActiveToBinder(binder: IBinder, active: Boolean) {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
            data.writeInt(if (active) 1 else 0)
            binder.transact(PrivilegedHelperMain.TRANSACTION_SET_FPS_TRACKING_ACTIVE, data, reply, 0)
            reply.readException()
        } catch (_: Throwable) {
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun dispatchDeviceInteractiveToBinder(binder: IBinder, interactive: Boolean) {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
            data.writeInt(if (interactive) 1 else 0)
            binder.transact(PrivilegedHelperMain.TRANSACTION_SET_DEVICE_INTERACTIVE, data, reply, 0)
            reply.readException()
        } catch (_: Throwable) {
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    fun updateSavedBrightness(top: Float? = null, bottom: Float? = null) {
        if (top != null && top > 0f) savedTopBrightness = top
        if (bottom != null && bottom > 0f) savedBottomBrightness = bottom
        syncWatchdogStateToHelper()
    }

    private fun syncWatchdogStateToHelper() {
        val osThemeHint = hasActiveOsThemeRequest()
        if (NativeHelperClient.isConnected()) {
            scope.launch {
                NativeHelperClient.updateWatchdogState(replaceStockPreferred, osThemeHint)
                NativeHelperClient.setStockSuppressionActive(replaceStockPreferred)
            }
        }
        val binder = helperBinder ?: return
        if (!binder.isBinderAlive) return
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
            data.writeInt(if (replaceStockPreferred) 1 else 0)
            data.writeFloat(savedTopBrightness)
            data.writeFloat(savedBottomBrightness)
            binder.transact(PrivilegedHelperMain.TRANSACTION_UPDATE_WATCHDOG_STATE, data, reply, 0)
            reply.readException()
        } catch (_: Throwable) {
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    fun ensureInitialized(context: Context) = ensureStarted(context)

    private fun resolveNativeBinaryFile(appContext: Context): File? {
        val dir = appContext.applicationInfo?.nativeLibraryDir ?: return null
        return File(dir, "libbdsa_helper.so")
    }

    private fun isNativeBinaryAvailable(appContext: Context): Boolean {
        nativeBinaryExistsOverride?.let { return it() }
        return resolveNativeBinaryFile(appContext)?.exists() == true
    }

    private fun shouldKeepJavaWorkerAliveOnBoot(): Boolean {
        val osThemePending = desiredOsThemeRequest?.let {
            it.apply && it.resourceNames.isNotEmpty()
        } == true
        return (fpsTrackingActive && deviceInteractive) ||
            osThemePending ||
            (topScreenBlanked && topScreenShowCoverWindow) ||
            (bottomScreenBlanked && bottomScreenShowCoverWindow)
    }

    private fun syncInitialStateToNativeDaemon(appContext: Context) {
        NativeHelperClient.setDeviceInteractive(deviceInteractive)
        NativeHelperClient.setStockSuppressionActive(replaceStockPreferred)
        val syncBacklightSysfs = DeviceProfile.current(appContext).blankViaBacklightSysfs
        if (panel0BacklightBlanked || syncBacklightSysfs) {
            NativeHelperClient.setBacklightPower(0, panel0BacklightBlanked)
        }
        if (panel1BacklightBlanked || syncBacklightSysfs) {
            NativeHelperClient.setBacklightPower(1, panel1BacklightBlanked)
        }
    }

    fun warmJavaWorkerAsync(context: Context) {
        val appContext = context.applicationContext
        cachedAppContext = appContext
        val current = helperBinder
        if (current != null && current.isBinderAlive) {
            touchJavaWorkerActivity()
            return
        }
        ensureJavaWorkerStarted(appContext, workerOnly = NativeHelperClient.isConnected())
    }

    fun ensureStarted(context: Context) {
        val appContext = context.applicationContext
        cachedAppContext = appContext
        replaceStockPreferred = PServerClient.isReplaceStockPreferred(appContext)
        if (NativeHelperClient.isConnected() && NativeHelperClient.ping()) {
            updateHelperConnectedState()
            syncWatchdogStateToHelper()
            return
        }
        val current = helperBinder
        if (!isNativeBinaryAvailable(appContext) && current != null && current.isBinderAlive && ping()) {
            updateHelperConnectedState()
            syncWatchdogStateToHelper()
            return
        }
        val nowElapsed = android.os.SystemClock.elapsedRealtime()
        if (lastSpawnAttemptElapsedMs > 0L && nowElapsed - lastSpawnAttemptElapsedMs in 0L until HELPER_SPAWN_COOLDOWN_MS) {
            return
        }
        if (!isSpawning.compareAndSet(false, true)) return
        val expectedGeneration = spawnGeneration.get()
        scope.launch {
            try {
                if (spawnGeneration.get() != expectedGeneration) return@launch
                PServerClient.ensurePermissionsGranted(appContext)
                if (spawnGeneration.get() != expectedGeneration) return@launch
                if (isNativeBinaryAvailable(appContext)) {
                    val profile = DeviceProfile.current(appContext)
                    val osThemeHint = hasActiveOsThemeRequest()
                    var nativeReady = if (NativeHelperClient.isConnected()) {
                        NativeHelperClient.ping()
                    } else {
                        NativeHelperClient.connectAndRegister(
                            appPackageName = PrivilegedHelperMain.APP_PACKAGE_NAME,
                            stockPackageName = profile.stockAssistantPackage,
                            replaceStockPreferred = replaceStockPreferred,
                            blankViaBacklightSysfs = profile.blankViaBacklightSysfs,
                            osThemeActiveHint = osThemeHint
                        )
                    }
                    if (!nativeReady) {
                        lastSpawnAttemptElapsedMs = android.os.SystemClock.elapsedRealtime()
                        val binaryPath = resolveNativeBinaryFile(appContext)?.absolutePath.orEmpty()
                        if (binaryPath.isNotEmpty()) {
                            val appUid = Process.myUid()
                            val args = "--app-pkg=${PrivilegedHelperMain.APP_PACKAGE_NAME} " +
                                "--app-uid=$appUid " +
                                "--stock-pkg=${profile.stockAssistantPackage}"
                            val launchCmd = try {
                                val storageCtx = if (appContext.isDeviceProtectedStorage) {
                                    appContext
                                } else {
                                    appContext.createDeviceProtectedStorageContext() ?: appContext
                                }
                                val dir = storageCtx.filesDir
                                if (!dir.exists()) {
                                    dir.mkdirs()
                                }
                                val scriptFile = File(dir, "launch_native_helper.sh")
                                val quotedBin = PServerClient.shellQuote(binaryPath)
                                scriptFile.writeText(
                                    "#!/system/bin/sh\n" +
                                        "chmod 0755 $quotedBin 2>/dev/null\n" +
                                        "exec $quotedBin $args >/dev/null 2>&1\n"
                                )
                                "sh ${PServerClient.shellQuote(scriptFile.absolutePath)} &"
                            } catch (_: Throwable) {
                                "${PServerClient.shellQuote(binaryPath)} $args >/dev/null 2>&1 &"
                            }
                            if (spawnGeneration.get() != expectedGeneration) return@launch
                            PServerClient.exec(launchCmd, wait = false)
                            for (attempt in 0 until 15) {
                                Thread.sleep(50L)
                                if (spawnGeneration.get() != expectedGeneration) return@launch
                                if (NativeHelperClient.connectAndRegister(
                                        appPackageName = PrivilegedHelperMain.APP_PACKAGE_NAME,
                                        stockPackageName = profile.stockAssistantPackage,
                                        replaceStockPreferred = replaceStockPreferred,
                                        blankViaBacklightSysfs = profile.blankViaBacklightSysfs,
                                        osThemeActiveHint = osThemeHint
                                    )
                                ) {
                                    nativeReady = true
                                    break
                                }
                            }
                        }
                    }
                    if (spawnGeneration.get() != expectedGeneration) return@launch
                    if (nativeReady) {
                        NativeHelperClient.onDisconnectedListener = {
                            updateHelperConnectedState()
                        }
                        updateHelperConnectedState()
                        syncInitialStateToNativeDaemon(appContext)
                        if (shouldKeepJavaWorkerAliveOnBoot()) {
                            ensureJavaWorkerStarted(appContext, workerOnly = true)
                        }
                        return@launch
                    }
                    Log.w(TAG, "Native helper failed to start; falling back to standalone Java helper")
                }

                launchJavaHelperProcessLocked(appContext, workerOnly = false, expectedGeneration = expectedGeneration)
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to spawn PrivilegedHelperMain", t)
            } finally {
                isSpawning.set(false)
            }
        }
    }

    private fun ensureJavaWorkerStarted(
        context: Context,
        workerOnly: Boolean = NativeHelperClient.isConnected()
    ) {
        val current = helperBinder
        if (current != null && current.isBinderAlive && pingBinder(current)) {
            updateHelperConnectedState()
            touchJavaWorkerActivity()
            return
        }
        val nowElapsed = android.os.SystemClock.elapsedRealtime()
        if (lastWorkerSpawnAttemptElapsedMs > 0L &&
            nowElapsed - lastWorkerSpawnAttemptElapsedMs in 0L until HELPER_SPAWN_COOLDOWN_MS
        ) {
            return
        }
        if (!isWorkerSpawning.compareAndSet(false, true)) return
        val expectedGeneration = spawnGeneration.get()
        val appContext = context.applicationContext
        cachedAppContext = appContext
        scope.launch {
            try {
                if (spawnGeneration.get() != expectedGeneration) return@launch
                PServerClient.ensurePermissionsGranted(appContext)
                launchJavaHelperProcessLocked(
                    appContext,
                    workerOnly = workerOnly,
                    expectedGeneration = expectedGeneration
                )
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to spawn Java helper worker", t)
            } finally {
                isWorkerSpawning.set(false)
            }
        }
    }

    private fun launchJavaHelperProcessLocked(
        appContext: Context,
        workerOnly: Boolean,
        expectedGeneration: Long
    ) {
        if (spawnGeneration.get() != expectedGeneration) return
        val reconnected = helperBinder
        if (reconnected != null && reconnected.isBinderAlive && pingBinder(reconnected)) {
            updateHelperConnectedState()
            syncWatchdogStateToHelper()
            return
        }
        val nowElapsed = android.os.SystemClock.elapsedRealtime()
        lastSpawnAttemptElapsedMs = nowElapsed
        lastWorkerSpawnAttemptElapsedMs = nowElapsed
        val apkPath = PServerClient.shellQuote(appContext.applicationInfo.sourceDir)
        val workerArg = if (workerOnly) " --worker-only" else ""
        val inlineCmd = "CLASSPATH=$apkPath /system/bin/app_process -Xusejit:false -Xms2m -Xmx48m /system/bin " +
            "com.stormpanda.betterdualscreenassistant.privileged.PrivilegedHelperMain$workerArg >/dev/null 2>&1 &"
        val launchCmd = try {
            val storageCtx = if (appContext.isDeviceProtectedStorage) {
                appContext
            } else {
                appContext.createDeviceProtectedStorageContext() ?: appContext
            }
            val dir = storageCtx.filesDir
            if (!dir.exists()) {
                dir.mkdirs()
            }
            val scriptFile = File(dir, "launch_helper.sh")
            scriptFile.writeText(
                "#!/system/bin/sh\n" +
                    "CLASSPATH=$apkPath exec /system/bin/app_process -Xusejit:false -Xms2m -Xmx48m /system/bin " +
                    "com.stormpanda.betterdualscreenassistant.privileged.PrivilegedHelperMain$workerArg >/dev/null 2>&1\n"
            )
            "sh ${PServerClient.shellQuote(scriptFile.absolutePath)} &"
        } catch (_: Throwable) {
            inlineCmd
        }
        if (spawnGeneration.get() != expectedGeneration) return
        PServerClient.exec(launchCmd, wait = false)
    }

    fun ping(): Boolean {
        if (NativeHelperClient.isConnected() && NativeHelperClient.ping()) {
            return true
        }
        val binder = helperBinder ?: return false
        return pingBinder(binder)
    }

    private fun pingBinder(binder: IBinder): Boolean {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
            binder.transact(PrivilegedHelperMain.TRANSACTION_PING, data, reply, 0)
            reply.readException()
            reply.readInt() == PrivilegedHelperMain.HELPER_PROTOCOL_VERSION
        } catch (_: Throwable) {
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    fun setDisplayBrightness(context: Context, displayId: Int, brightness: Float, temporary: Boolean) {
        val clamped = if (brightness < 0f) -1.0f else brightness.coerceIn(0f, 1f)
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                data.writeInt(displayId)
                data.writeFloat(clamped)
                data.writeInt(if (temporary) 1 else 0)
                binder.transact(PrivilegedHelperMain.TRANSACTION_SET_BRIGHTNESS, data, reply, 0)
                reply.readException()
                touchJavaWorkerActivity()
                return
            } catch (t: Throwable) {
                Log.w(TAG, "Helper setDisplayBrightness failed, trying fallback", t)
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        // Fallback 1: Direct DisplayManager reflection (works if running with permission)
        try {
            val dm = context.getSystemService(DisplayManager::class.java)
            val methodName = if (temporary) "setTemporaryBrightness" else "setBrightness"
            val m = DisplayManager::class.java.getMethod(
                methodName,
                Int::class.javaPrimitiveType,
                Float::class.javaPrimitiveType
            )
            m.invoke(dm, displayId, clamped)
            return
        } catch (_: Throwable) {
        }
        // Fallback 2: Re-trigger Java worker startup and set via settings/cmd if not temporary
        ensureJavaWorkerStarted(context)
        if (!temporary && displayId == 0) {
            PServerClient.exec("cmd display set-brightness $clamped", wait = false)
        }
    }

    /**
     * Returns floatArrayOf(brightness, min, max, adjustedBrightness) for [displayId].
     */
    fun getDisplayBrightnessInfo(context: Context, displayId: Int): FloatArray {
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                data.writeInt(displayId)
                binder.transact(PrivilegedHelperMain.TRANSACTION_GET_BRIGHTNESS, data, reply, 0)
                reply.readException()
                val arr = reply.createFloatArray()
                if (arr != null && arr.size >= 3) {
                    return if (arr.size >= 4) arr else floatArrayOf(arr[0], arr[1], arr[2], arr[0])
                }
            } catch (_: Throwable) {
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        try {
            val dm = context.getSystemService(DisplayManager::class.java)
            val display = dm?.getDisplay(displayId)
            if (display != null) {
                val info = display.javaClass.getMethod("getBrightnessInfo").invoke(display)
                if (info != null) {
                    val b = info.javaClass.getField("brightness").getFloat(info)
                    val min = info.javaClass.getField("brightnessMinimum").getFloat(info)
                    val max = info.javaClass.getField("brightnessMaximum").getFloat(info)
                    val adj = try {
                        info.javaClass.getField("adjustedBrightness").getFloat(info)
                    } catch (_: Throwable) {
                        b
                    }
                    return floatArrayOf(b, min, max, adj)
                }
            }
        } catch (_: Throwable) {
        }
        if (displayId == 0) {
            try {
                val sysB = android.provider.Settings.System.getInt(
                    context.contentResolver,
                    android.provider.Settings.System.SCREEN_BRIGHTNESS,
                    128
                ).coerceIn(0, 255) / 255f
                return floatArrayOf(sysB, 0f, 1f, sysB)
            } catch (_: Throwable) {
            }
        }
        return floatArrayOf(0.5f, 0f, 1f, 0.5f)
    }

    fun getPinScreenMode(context: Context): Int {
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                binder.transact(PrivilegedHelperMain.TRANSACTION_GET_PIN_SCREEN_MODE, data, reply, 0)
                reply.readException()
                touchJavaWorkerActivity()
                return reply.readInt()
            } catch (t: Throwable) {
                Log.w(TAG, "Helper getPinScreenMode failed", t)
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        ensureJavaWorkerStarted(context)
        return -1
    }

    fun setPinScreenMode(context: Context, mode: Int): Boolean {
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                data.writeInt(mode)
                binder.transact(PrivilegedHelperMain.TRANSACTION_SET_PIN_SCREEN_MODE, data, reply, 0)
                reply.readException()
                touchJavaWorkerActivity()
                return true
            } catch (t: Throwable) {
                Log.w(TAG, "Helper setPinScreenMode failed", t)
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        ensureJavaWorkerStarted(context)
        return false
    }

    fun setTopScreenBlanked(
        context: Context,
        blank: Boolean,
        showCoverWindow: Boolean = blank
    ) {
        topScreenBlanked = blank
        topScreenShowCoverWindow = showCoverWindow
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            if (dispatchTopScreenBlankedToBinder(binder, blank, showCoverWindow)) {
                touchJavaWorkerActivity()
                return
            }
        }
        if (blank || showCoverWindow) {
            ensureJavaWorkerStarted(context)
        }
    }

    private fun dispatchTopScreenBlankedToBinder(
        binder: IBinder,
        blank: Boolean,
        showCoverWindow: Boolean
    ): Boolean {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
            data.writeInt(if (blank) 1 else 0)
            data.writeInt(if (showCoverWindow) 1 else 0)
            binder.transact(PrivilegedHelperMain.TRANSACTION_SET_TOP_SCREEN_BLANKED, data, reply, 0)
            reply.readException()
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Helper setTopScreenBlanked failed", t)
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    fun setBottomScreenBlanked(
        context: Context,
        blank: Boolean,
        showCoverWindow: Boolean = blank
    ) {
        bottomScreenBlanked = blank
        bottomScreenShowCoverWindow = showCoverWindow
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            if (dispatchBottomScreenBlankedToBinder(binder, blank, showCoverWindow)) {
                touchJavaWorkerActivity()
                return
            }
        }
        if (blank || showCoverWindow) {
            ensureJavaWorkerStarted(context)
        }
    }

    private fun dispatchBottomScreenBlankedToBinder(
        binder: IBinder,
        blank: Boolean,
        showCoverWindow: Boolean
    ): Boolean {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
            data.writeInt(if (blank) 1 else 0)
            data.writeInt(if (showCoverWindow) 1 else 0)
            binder.transact(PrivilegedHelperMain.TRANSACTION_SET_BOTTOM_SCREEN_BLANKED, data, reply, 0)
            reply.readException()
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Helper setBottomScreenBlanked failed", t)
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    /**
     * Controls hardware kernel backlight power (`/sys/class/backlight/panel{0,1}-backlight/bl_power`)
     * on devices that blank panels via sysfs backlight power ([DeviceProfile.blankViaBacklightSysfs]).
     * `panelIndex`: `0` = Top screen (`panel0-backlight`), `1` = Bottom screen (`panel1-backlight`).
     * `blanked`: `true` writes `"1"` (backlight off), `false` writes `"0"` (backlight on).
     */
    fun setBacklightPower(context: Context, panelIndex: Int, blanked: Boolean) {
        if (panelIndex != 0 && panelIndex != 1) return
        if (panelIndex == 0) {
            panel0BacklightBlanked = blanked
        } else {
            panel1BacklightBlanked = blanked
        }
        if (NativeHelperClient.isConnected() && NativeHelperClient.setBacklightPower(panelIndex, blanked)) {
            return
        }
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            if (dispatchBacklightPowerToBinder(binder, panelIndex, blanked)) {
                return
            }
        }
        val valStr = if (blanked) "1" else "0"
        PServerClient.exec(
            "echo $valStr > /sys/class/backlight/panel$panelIndex-backlight/bl_power",
            wait = true
        )
        ensureStarted(context)
    }

    private fun dispatchBacklightPowerToBinder(
        binder: IBinder,
        panelIndex: Int,
        blanked: Boolean
    ): Boolean {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
            data.writeInt(panelIndex)
            data.writeInt(if (blanked) 1 else 0)
            binder.transact(PrivilegedHelperMain.TRANSACTION_SET_BACKLIGHT_POWER, data, reply, 0)
            reply.readException()
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Helper setBacklightPower($panelIndex, $blanked) failed", t)
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    fun setSystemProperty(key: String, value: String) {
        if (NativeHelperClient.isConnected() && NativeHelperClient.setSystemProperty(key, value)) {
            return
        }
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                data.writeString(key)
                data.writeString(value)
                binder.transact(PrivilegedHelperMain.TRANSACTION_SET_SYSTEM_PROP, data, reply, 0)
                reply.readException()
                return
            } catch (_: Throwable) {
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        PServerClient.exec(
            "setprop ${PServerClient.shellQuote(key)} ${PServerClient.shellQuote(value)}",
            wait = true
        )
    }

    fun getSystemProperty(key: String, defaultValue: String = ""): String {
        try {
            val sysProps = Class.forName("android.os.SystemProperties")
            val get = sysProps.getMethod("get", String::class.java, String::class.java)
            val res = get.invoke(null, key, "") as? String
            if (!res.isNullOrEmpty()) return res
        } catch (_: Throwable) {
        }
        if (NativeHelperClient.isConnected()) {
            NativeHelperClient.getSystemProperty(key, defaultValue)?.let { return it }
        }
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                data.writeString(key)
                data.writeString(defaultValue)
                binder.transact(PrivilegedHelperMain.TRANSACTION_GET_SYSTEM_PROP, data, reply, 0)
                reply.readException()
                return reply.readString() ?: defaultValue
            } catch (_: Throwable) {
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        return defaultValue
    }

    fun forceStopPackage(packageName: String) {
        if (!PServerClient.isValidPackageName(packageName)) return
        if (NativeHelperClient.isConnected() && NativeHelperClient.forceStopPackage(packageName)) {
            return
        }
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                data.writeString(packageName)
                binder.transact(PrivilegedHelperMain.TRANSACTION_FORCE_STOP_PACKAGE, data, reply, 0)
                reply.readException()
                return
            } catch (_: Throwable) {
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        PServerClient.exec("am force-stop ${PServerClient.shellQuote(packageName)}", wait = true)
    }

    fun lockScreen() {
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                binder.transact(PrivilegedHelperMain.TRANSACTION_LOCK_SCREEN, data, reply, 0)
                reply.readException()
                touchJavaWorkerActivity()
                return
            } catch (_: Throwable) {
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        if (NativeHelperClient.isConnected() && NativeHelperClient.lockScreen()) {
            return
        }
        PServerClient.exec("input keyevent 26", wait = false)
    }

    private val sfParcelHexRegex = Regex("""Parcel\(\s*([0-9a-fA-F]{1,8})\b""")

    fun getGameFps(): Float {
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                binder.transact(PrivilegedHelperMain.TRANSACTION_GET_GAME_FPS, data, reply, 0)
                reply.readException()
                val fps = reply.readFloat()
                if (fps.isFinite() && fps >= 0f) return fps
            } catch (_: Throwable) {
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        return -1f
    }

    fun getSurfaceFlingerFlips(): Int {
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                binder.transact(PrivilegedHelperMain.TRANSACTION_GET_SF_FLIPS, data, reply, 0)
                reply.readException()
                val flips = reply.readInt()
                if (flips >= 0) return flips
            } catch (_: Throwable) {
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        if (NativeHelperClient.isConnected()) {
            val nativeFlips = NativeHelperClient.getSurfaceFlingerFlips()
            if (nativeFlips != null && nativeFlips >= 0) return nativeFlips
        }
        // Fallback to parsing `service call SurfaceFlinger 1013` via PServerClient (just like S0.j in stock app)
        val out = PServerClient.exec("service call SurfaceFlinger 1013", wait = true).getOrDefault("")
        val hexMatch = sfParcelHexRegex.find(out)?.groupValues?.getOrNull(1)
        if (!hexMatch.isNullOrEmpty()) {
            return hexMatch.toUIntOrNull(16)?.toInt() ?: -1
        }
        return -1
    }

    fun readSysfsFile(path: String): String {
        if (path.contains("..") || (!path.startsWith("/sys/") && path != "/proc/stat")) {
            return ""
        }
        if (NativeHelperClient.isConnected()) {
            NativeHelperClient.readFile(path)?.let { return it }
        }
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                data.writeString(path)
                val transacted = binder.transact(PrivilegedHelperMain.TRANSACTION_READ_FILE, data, reply, 0)
                if (transacted) {
                    reply.readException()
                    return reply.readString() ?: ""
                }
            } catch (_: Throwable) {
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        try {
            val file = File(path)
            if (file.canRead()) {
                return file.readText().trim()
            }
        } catch (_: Throwable) {
        }
        return PServerClient.exec("cat ${PServerClient.shellQuote(path)}", wait = true).getOrDefault("").trim()
    }

    fun readSysfsLong(path: String): Long {
        val raw = readSysfsFile(path)
        return raw.toLongOrNull() ?: 0L
    }

    fun putSystemSettingInt(context: Context, key: String, value: Int) {
        if (key !in restrictedSystemSettingKeys) {
            try {
                if (android.provider.Settings.System.putInt(context.contentResolver, key, value)) {
                    return
                }
            } catch (t: Throwable) {
                if (t is IllegalArgumentException || t is SecurityException) {
                    restrictedSystemSettingKeys.add(key)
                }
            }
        }
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                data.writeString("int")
                data.writeString(key)
                data.writeString(value.toString())
                binder.transact(PrivilegedHelperMain.TRANSACTION_PUT_SYSTEM_SETTING, data, reply, 0)
                reply.readException()
                return
            } catch (_: Throwable) {
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        if (NativeHelperClient.isConnected() &&
            NativeHelperClient.putSystemSetting("system", key, value.toString())
        ) {
            return
        }
        PServerClient.exec("settings put system ${PServerClient.shellQuote(key)} $value", wait = true)
    }

    fun putSystemSettingFloat(context: Context, key: String, value: Float) {
        if (key !in restrictedSystemSettingKeys) {
            try {
                if (android.provider.Settings.System.putFloat(context.contentResolver, key, value)) {
                    return
                }
            } catch (t: Throwable) {
                if (t is IllegalArgumentException || t is SecurityException) {
                    restrictedSystemSettingKeys.add(key)
                }
            }
        }
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                data.writeString("float")
                data.writeString(key)
                data.writeString(value.toString())
                binder.transact(PrivilegedHelperMain.TRANSACTION_PUT_SYSTEM_SETTING, data, reply, 0)
                reply.readException()
                return
            } catch (_: Throwable) {
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        if (NativeHelperClient.isConnected() &&
            NativeHelperClient.putSystemSetting("system", key, value.toString())
        ) {
            return
        }
        PServerClient.exec("settings put system ${PServerClient.shellQuote(key)} $value", wait = true)
    }

    fun putSystemSettingString(context: Context, key: String, value: String) {
        if (key !in restrictedSystemSettingKeys) {
            try {
                if (android.provider.Settings.System.putString(context.contentResolver, key, value)) {
                    return
                }
            } catch (t: Throwable) {
                if (t is IllegalArgumentException || t is SecurityException) {
                    restrictedSystemSettingKeys.add(key)
                }
            }
        }
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                data.writeString("string")
                data.writeString(key)
                data.writeString(value)
                binder.transact(PrivilegedHelperMain.TRANSACTION_PUT_SYSTEM_SETTING, data, reply, 0)
                reply.readException()
                return
            } catch (_: Throwable) {
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        if (NativeHelperClient.isConnected() &&
            NativeHelperClient.putSystemSetting("system", key, value)
        ) {
            return
        }
        PServerClient.exec(
            "settings put system ${PServerClient.shellQuote(key)} ${PServerClient.shellQuote(value)}",
            wait = true
        )
    }

    fun putGlobalSettingInt(context: Context, key: String, value: Int) {
        try {
            if (android.provider.Settings.Global.putInt(context.contentResolver, key, value)) {
                return
            }
        } catch (_: Throwable) {
        }
        if (NativeHelperClient.isConnected() &&
            NativeHelperClient.putSystemSetting("global", key, value.toString())
        ) {
            return
        }
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                data.writeString("global")
                data.writeString(key)
                data.writeString(value.toString())
                binder.transact(PrivilegedHelperMain.TRANSACTION_PUT_SYSTEM_SETTING, data, reply, 0)
                reply.readException()
                return
            } catch (_: Throwable) {
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        PServerClient.exec("settings put global ${PServerClient.shellQuote(key)} $value", wait = true)
    }

    fun putSecureSettingInt(context: Context, key: String, value: Int) {
        try {
            if (android.provider.Settings.Secure.putInt(context.contentResolver, key, value)) {
                return
            }
        } catch (_: Throwable) {
        }
        if (NativeHelperClient.isConnected() &&
            NativeHelperClient.putSystemSetting("secure", key, value.toString())
        ) {
            return
        }
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                data.writeString("secure")
                data.writeString(key)
                data.writeString(value.toString())
                binder.transact(PrivilegedHelperMain.TRANSACTION_PUT_SYSTEM_SETTING, data, reply, 0)
                reply.readException()
                return
            } catch (_: Throwable) {
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        PServerClient.exec("settings put secure ${PServerClient.shellQuote(key)} $value", wait = true)
    }

    fun swapDisplayTasks(context: Context): Boolean {
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                binder.transact(PrivilegedHelperMain.TRANSACTION_SWAP_DISPLAY_TASKS, data, reply, 0)
                reply.readException()
                touchJavaWorkerActivity()
                return reply.readInt() != 0
            } catch (t: Throwable) {
                Log.w(TAG, "Helper swapDisplayTasks failed, trying fallback", t)
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        ensureJavaWorkerStarted(context)
        val bottomId = DeviceProfile.current(context).bottomDisplayId
        val script = """
            top_task=$(dumpsys activity activities | awk '/Display #0/{d=0} /Display #$bottomId/{d=$bottomId} /Task\{.*type=standard/{if (match($0, /#[0-9]+/)) {id=substr($0, RSTART+1, RLENGTH-1); if (d==0 && t0=="") t0=id; if (d==$bottomId && tb=="") tb=id}} END{print t0 ":" tb}')
            t0=${'$'}{top_task%:*}
            tb=${'$'}{top_task#*:}
            if [ -n "${'$'}t0" ] && [ -n "${'$'}tb" ]; then
                am display move-stack "${'$'}t0" $bottomId
                am display move-stack "${'$'}tb" 0
                echo "OK"
            elif [ -n "${'$'}t0" ]; then
                am display move-stack "${'$'}t0" $bottomId
                echo "OK"
            elif [ -n "${'$'}tb" ]; then
                am display move-stack "${'$'}tb" 0
                echo "OK"
            fi
        """.trimIndent()
        return PServerClient.exec(script, wait = true).getOrDefault("").contains("OK")
    }

    /**
     * Closes all visible recent app tasks cleanly (matching Android Recents' "Clear all" action)
     * without killing background services or live wallpapers.
     * Returns the number of cleared tasks (`>= 0`) or `-1` on failure.
     */
    fun clearAllRecentTasks(context: Context): Int {
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                binder.transact(
                    PrivilegedHelperMain.TRANSACTION_CLEAR_ALL_RECENT_TASKS,
                    data,
                    reply,
                    0
                )
                reply.readException()
                touchJavaWorkerActivity()
                val cleared = reply.readInt()
                if (cleared >= 0) return cleared
            } catch (t: Throwable) {
                Log.w(TAG, "Helper clearAllRecentTasks failed, trying fallback", t)
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        ensureJavaWorkerStarted(context)
        val excludedPackages = LinkedHashSet<String>().apply {
            add(PrivilegedHelperMain.APP_PACKAGE_NAME)
            addAll(DeviceProfile.allStockAssistantPackages)
            add("com.android.systemui")
            addAll(resolveLauncherPackages(context))
        }
        val pkgNameRegex = Regex("^[A-Za-z0-9._]+$")
        val excludedPkgsAwkRegex = excludedPackages
            .filter { pkgNameRegex.matches(it) }
            .joinToString("|") { it.replace(".", """\.""") }
        val script = """
            count=0
            for id in $(dumpsys activity recents | awk '/\* Recent #/{in_rec=1; id=""; skip=0} in_rec && /type=standard/ && match($0, /#[0-9]+/){id=substr($0, RSTART+1, RLENGTH-1)} in_rec && /(autoRemoveRecents=true|${excludedPkgsAwkRegex})/{skip=1} in_rec && /realActivity=/{if (id != "" && !skip) print id; in_rec=0}'); do
                am stack remove "${'$'}id" >/dev/null 2>&1 && count=${'$'}((count + 1))
            done
            echo "CLEARED:${'$'}count"
        """.trimIndent()
        val res = PServerClient.exec(script, wait = true)
        if (res.isFailure) return -1
        val out = res.getOrDefault("")
        val match = Regex("""CLEARED:(\d+)""").find(out) ?: return -1
        return match.groupValues[1].toIntOrNull() ?: 0
    }

    internal fun resolveLauncherPackages(context: Context): Set<String> {
        val pm = context.packageManager ?: return emptySet()
        val packages = LinkedHashSet<String>()
        val categories = listOf(
            android.content.Intent.CATEGORY_HOME,
            android.content.Intent.CATEGORY_SECONDARY_HOME
        )
        for (category in categories) {
            try {
                val intent = android.content.Intent(android.content.Intent.ACTION_MAIN)
                    .addCategory(category)
                val matches = pm.queryIntentActivities(intent, 0)
                for (ri in matches) {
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

    internal fun resolvePhysicalDisplayId(context: Context, logicalDisplayId: Int): String? {
        try {
            val dm = context.getSystemService(DisplayManager::class.java)
            val display = dm?.getDisplay(logicalDisplayId)
            if (display != null) {
                val uniqueId = try {
                    display.javaClass.getMethod("getUniqueId").invoke(display) as? String
                } catch (_: Throwable) {
                    null
                }
                PrivilegedHelperMain.extractPhysicalDisplayIdFromUniqueId(uniqueId)?.let { return it }

                val address = try {
                    display.javaClass.getMethod("getAddress").invoke(display)
                } catch (_: Throwable) {
                    null
                }
                PrivilegedHelperMain.extractPhysicalDisplayIdFromAddress(address)?.let { return it }
            }
        } catch (_: Throwable) {
        }

        return try {
            val smClass = Class.forName("android.os.ServiceManager")
            val dmBinder = smClass.getMethod("getService", String::class.java)
                .invoke(null, "display") as? IBinder ?: return null
            val dmStub = Class.forName("android.hardware.display.IDisplayManager\$Stub")
            val dmProxy = dmStub.getMethod("asInterface", IBinder::class.java).invoke(null, dmBinder)
                ?: return null
            val info = dmProxy.javaClass.getMethod("getDisplayInfo", Int::class.javaPrimitiveType)
                .invoke(dmProxy, logicalDisplayId) ?: return null
            val infoClass = info.javaClass
            val uniqueId = try {
                infoClass.getField("uniqueId").get(info) as? String
            } catch (_: Throwable) {
                null
            }
            PrivilegedHelperMain.extractPhysicalDisplayIdFromUniqueId(uniqueId)?.let { return it }

            val address = try {
                infoClass.getField("address").get(info)
            } catch (_: Throwable) {
                null
            }
            PrivilegedHelperMain.extractPhysicalDisplayIdFromAddress(address)
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Captures a screenshot of the Top screen (`targetMode == 0`), Bottom screen (`targetMode == 1`),
     * or Both screens (`targetMode == 2`) into `/sdcard/Pictures/Screenshots/` and notifies MediaScanner.
     *
     * When `targetMode == 2` and `combineBoth == true`, stitches both displays vertically
     * (top above bottom, horizontally centered on black) into a single `Screenshot_<ts>_Both.png`.
     */
    fun captureScreenshot(
        context: Context,
        targetMode: Int,
        combineBoth: Boolean = false
    ): Boolean {
        val wantTop = targetMode == 0 || targetMode == 2
        val wantBottom = targetMode == 1 || targetMode == 2
        if (!wantTop && !wantBottom) return false

        val shouldCombine = targetMode == 2 && combineBoth
        val dir = "/sdcard/Pictures/Screenshots"
        val ts = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US)
            .format(java.util.Date())
        val topPath = if (wantTop && !shouldCombine) "$dir/Screenshot_${ts}_Top.png" else ""
        val bottomPath = if (wantBottom && !shouldCombine) "$dir/Screenshot_${ts}_Bottom.png" else ""
        val combinedPath = if (shouldCombine) "$dir/Screenshot_${ts}_Both.png" else ""
        val paths = buildList {
            if (shouldCombine) {
                add(combinedPath)
            } else {
                if (wantTop) add(topPath)
                if (wantBottom) add(bottomPath)
            }
        }

        // 1. Primary path: PrivilegedHelperMain (UID 0) with full hidden-API access and multi-tier fallback
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                data.writeInt(targetMode)
                data.writeString(topPath)
                data.writeString(bottomPath)
                data.writeString(combinedPath)
                binder.transact(PrivilegedHelperMain.TRANSACTION_CAPTURE_SCREENSHOT, data, reply, 0)
                reply.readException()
                if (reply.readInt() == 1) {
                    touchJavaWorkerActivity()
                    scanScreenshotFiles(context, paths)
                    return true
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Helper TRANSACTION_CAPTURE_SCREENSHOT failed; falling back", t)
            } finally {
                data.recycle()
                reply.recycle()
            }
        }

        // 2. Fallback path: resolve physical display IDs (flattening newlines for pservice single-line fgets)
        val profile = DeviceProfile.current(context)
        val bottomDisplayId = profile.bottomDisplayId
        var topPhysId: String? = if (wantTop) resolvePhysicalDisplayId(context, 0) else null
        var bottomPhysId: String? = if (wantBottom) resolvePhysicalDisplayId(context, bottomDisplayId) else null

        if ((wantTop && topPhysId.isNullOrEmpty()) || (wantBottom && bottomPhysId.isNullOrEmpty())) {
            val sfOut = PServerClient.exec(
                "dumpsys SurfaceFlinger --display-id | tr '\\n' ' '",
                wait = true
            ).getOrDefault("")
            val (parsedTop, parsedBottom) = PrivilegedHelperMain.parseSurfaceFlingerDisplayIds(
                sfOut = sfOut,
                topPorts = setOf(profile.topSfPort),
                bottomPorts = setOf(profile.bottomSfPort)
            )
            val (allTop, allBottom) = PrivilegedHelperMain.parseSurfaceFlingerDisplayIds(sfOut)
            if (topPhysId.isNullOrEmpty()) {
                topPhysId = parsedTop ?: allTop
            }
            if (bottomPhysId.isNullOrEmpty()) {
                bottomPhysId = parsedBottom ?: allBottom
            }
        }

        if (wantBottom && bottomPhysId.isNullOrEmpty()) {
            Log.w(TAG, "Unable to resolve physical display ID for bottom display $bottomDisplayId")
            return false
        }

        if (shouldCombine) {
            val cacheDir = context.cacheDir
            val topTmp = File(cacheDir, "bdsa_sc_${ts}_top.png")
            val bottomTmp = File(cacheDir, "bdsa_sc_${ts}_bottom.png")
            val combinedTmp = File(cacheDir, "bdsa_sc_${ts}_both.png")
            var topBmp: Bitmap? = null
            var bottomBmp: Bitmap? = null
            var stitchedBmp: Bitmap? = null
            try {
                cacheDir.mkdirs()
                val dArg = if (!topPhysId.isNullOrEmpty()) "-d $topPhysId" else ""
                val topQuoted = PServerClient.shellQuote(topTmp.absolutePath)
                val bottomQuoted = PServerClient.shellQuote(bottomTmp.absolutePath)
                if (!PServerClient.exec("/system/bin/screencap -p $dArg $topQuoted", wait = true).isSuccess) {
                    return false
                }
                if (!PServerClient.exec("/system/bin/screencap -p -d $bottomPhysId $bottomQuoted", wait = true).isSuccess) {
                    return false
                }
                if (!PServerClient.exec("chmod 644 $topQuoted", wait = true).isSuccess) {
                    return false
                }
                if (!PServerClient.exec("chmod 644 $bottomQuoted", wait = true).isSuccess) {
                    return false
                }
                if (!topTmp.exists() || topTmp.length() <= 0L || !bottomTmp.exists() || bottomTmp.length() <= 0L) {
                    return false
                }
                val decodeOpts = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                topBmp = BitmapFactory.decodeFile(topTmp.absolutePath, decodeOpts) ?: return false
                bottomBmp = BitmapFactory.decodeFile(bottomTmp.absolutePath, decodeOpts) ?: return false
                stitchedBmp = PrivilegedHelperMain.stitchDualScreenBitmaps(topBmp, bottomBmp)
                FileOutputStream(combinedTmp).use { fos ->
                    if (!stitchedBmp.compress(Bitmap.CompressFormat.PNG, 100, fos)) {
                        return false
                    }
                    fos.flush()
                }
                if (!combinedTmp.exists() || combinedTmp.length() <= 0L) return false
                val mkdirRes = PServerClient.exec("mkdir -p ${PServerClient.shellQuote(dir)}", wait = true)
                val copyRes = if (mkdirRes.isSuccess) {
                    PServerClient.exec(
                        "cp ${PServerClient.shellQuote(combinedTmp.absolutePath)} ${PServerClient.shellQuote(combinedPath)}",
                        wait = true
                    )
                } else {
                    mkdirRes
                }
                var ok = copyRes.isSuccess
                if (File("/sdcard").exists()) {
                    val outFile = File(combinedPath)
                    if (!outFile.exists() || outFile.length() <= 0L) {
                        ok = false
                        if (outFile.exists() && outFile.length() == 0L) {
                            try {
                                outFile.delete()
                            } catch (_: Throwable) {
                            }
                        }
                    }
                }
                if (ok) {
                    scanScreenshotFiles(context, paths)
                }
                return ok
            } catch (t: Throwable) {
                Log.w(TAG, "Fallback combined screenshot stitch failed", t)
                return false
            } finally {
                try {
                    stitchedBmp?.recycle()
                } catch (_: Throwable) {
                }
                try {
                    topBmp?.recycle()
                } catch (_: Throwable) {
                }
                try {
                    bottomBmp?.recycle()
                } catch (_: Throwable) {
                }
                try {
                    topTmp.delete()
                } catch (_: Throwable) {
                }
                try {
                    bottomTmp.delete()
                } catch (_: Throwable) {
                }
                try {
                    combinedTmp.delete()
                } catch (_: Throwable) {
                }
            }
        }

        var allNonEmpty = PServerClient.exec("mkdir -p ${PServerClient.shellQuote(dir)}", wait = true).isSuccess
        if (allNonEmpty && wantTop) {
            val dArg = if (!topPhysId.isNullOrEmpty()) "-d $topPhysId" else ""
            allNonEmpty = PServerClient.exec(
                "/system/bin/screencap -p $dArg ${PServerClient.shellQuote(topPath)}",
                wait = true
            ).isSuccess
        }
        if (allNonEmpty && wantBottom) {
            allNonEmpty = PServerClient.exec(
                "/system/bin/screencap -p -d $bottomPhysId ${PServerClient.shellQuote(bottomPath)}",
                wait = true
            ).isSuccess
        }
        if (File("/sdcard").exists()) {
            for (p in paths) {
                val f = File(p)
                if (!f.exists() || f.length() <= 0L) {
                    allNonEmpty = false
                    if (f.exists() && f.length() == 0L) {
                        try {
                            f.delete()
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
            if (!allNonEmpty && paths.size > 1) {
                for (p in paths) {
                    try {
                        File(p).delete()
                    } catch (_: Throwable) {
                    }
                }
            }
        }
        if (allNonEmpty) {
            scanScreenshotFiles(context, paths)
        }
        return allNonEmpty
    }

    private fun scanScreenshotFiles(context: Context, paths: List<String>) {
        if (paths.isEmpty()) return
        try {
            android.media.MediaScannerConnection.scanFile(
                context.applicationContext,
                paths.toTypedArray(),
                Array(paths.size) { "image/png" },
                null
            )
        } catch (_: Throwable) {
        }
    }

    fun applyOsThemeOverlay(
        context: Context,
        resourceNames: Array<String>,
        colorValues: IntArray,
        targetNightMode: Int,
        savedNightMode: Int,
        injectedThemeJson: String,
        savedThemeJson: String
    ) {
        val req = OsThemeRequest(
            apply = true,
            resourceNames = resourceNames,
            colorValues = colorValues,
            targetNightMode = targetNightMode,
            savedNightMode = savedNightMode,
            injectedThemeJson = injectedThemeJson,
            savedThemeJson = savedThemeJson
        )
        desiredOsThemeRequest = req
        syncWatchdogStateToHelper()
        val appContext = context.applicationContext
        scope.launch {
            val binder = helperBinder
            if (binder != null && binder.isBinderAlive) {
                if (dispatchOsThemeRequestToBinder(binder, req)) {
                    if (desiredOsThemeRequest === req) {
                        lastDeliveredOsThemeRequest = req
                    }
                    touchJavaWorkerActivity()
                    return@launch
                }
            }
            ensureJavaWorkerStarted(appContext)
        }
    }

    fun clearOsThemeOverlay(context: Context?, restoreNightMode: Int, restoreThemeJson: String = "") {
        val req = OsThemeRequest(
            apply = false,
            resourceNames = emptyArray(),
            colorValues = IntArray(0),
            targetNightMode = restoreNightMode,
            savedNightMode = restoreNightMode,
            injectedThemeJson = "",
            savedThemeJson = restoreThemeJson
        )
        desiredOsThemeRequest = req
        syncWatchdogStateToHelper()
        val appContext = context?.applicationContext
        scope.launch {
            val binder = helperBinder
            if (binder != null && binder.isBinderAlive) {
                if (dispatchOsThemeRequestToBinder(binder, req)) {
                    if (desiredOsThemeRequest === req) {
                        desiredOsThemeRequest = null
                        lastDeliveredOsThemeRequest = null
                        syncWatchdogStateToHelper()
                    }
                    touchJavaWorkerActivity()
                    return@launch
                }
            }
            appContext?.let { ensureJavaWorkerStarted(it) }
        }
    }

    fun hasActiveOsThemeRequest(): Boolean =
        desiredOsThemeRequest?.let { it.apply && it.resourceNames.isNotEmpty() } == true

    fun reassertOsThemeIfNeeded(context: Context, onReasserted: (() -> Unit)? = null) {
        val appContext = context.applicationContext
        scope.launch {
            val req = desiredOsThemeRequest ?: return@launch
            if (!req.apply || req.resourceNames.isEmpty()) return@launch
            val binder = helperBinder
            if (binder == null || !binder.isBinderAlive) {
                ensureJavaWorkerStarted(appContext)
                return@launch
            }
            if (lastDeliveredOsThemeRequest !== req) {
                if (dispatchOsThemeRequestToBinder(binder, req)) {
                    if (desiredOsThemeRequest === req) {
                        lastDeliveredOsThemeRequest = req
                    }
                    touchJavaWorkerActivity()
                    onReasserted?.invoke()
                } else {
                    ensureJavaWorkerStarted(appContext)
                }
                return@launch
            }
            when (queryAndReassertOsThemeOnBinder(binder)) {
                null -> ensureJavaWorkerStarted(appContext)
                PrivilegedHelperMain.OS_THEME_REASSERT_REASSERTED -> {
                    touchJavaWorkerActivity()
                    onReasserted?.invoke()
                }
                PrivilegedHelperMain.OS_THEME_REASSERT_INACTIVE -> {
                    if (dispatchOsThemeRequestToBinder(binder, req, reconcileOnly = true)) {
                        if (desiredOsThemeRequest === req) {
                            lastDeliveredOsThemeRequest = req
                        }
                        touchJavaWorkerActivity()
                        onReasserted?.invoke()
                    }
                }
            }
        }
    }

    private fun queryAndReassertOsThemeOnBinder(binder: IBinder): Int? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
            if (!binder.transact(
                    PrivilegedHelperMain.TRANSACTION_REASSERT_OS_THEME_IF_NEEDED,
                    data,
                    reply,
                    0
                )
            ) {
                return null
            }
            reply.readException()
            reply.readInt()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to reassert OS theme overlay via PrivilegedHelperMain", t)
            null
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun dispatchOsThemeRequestToBinder(
        binder: IBinder,
        req: OsThemeRequest,
        reconcileOnly: Boolean = false
    ): Boolean {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
            if (req.apply) {
                data.writeStringArray(req.resourceNames)
                data.writeIntArray(req.colorValues)
                data.writeInt(req.targetNightMode)
                data.writeInt(req.savedNightMode)
                data.writeString(req.injectedThemeJson)
                data.writeString(req.savedThemeJson)
                data.writeInt(if (reconcileOnly) 1 else 0)
                if (!binder.transact(PrivilegedHelperMain.TRANSACTION_APPLY_OS_THEME, data, reply, 0)) {
                    return false
                }
                reply.readException()
                if (reply.dataAvail() >= 4) reply.readInt() != 0 else true
            } else {
                data.writeInt(req.targetNightMode)
                data.writeString(req.savedThemeJson)
                if (!binder.transact(PrivilegedHelperMain.TRANSACTION_CLEAR_OS_THEME, data, reply, 0)) {
                    return false
                }
                reply.readException()
                true
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to dispatch OS theme request to PrivilegedHelperMain", t)
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    /**
     * Temporarily wakes (`freeze = false`) or re-freezes (`freeze = true`) the suppressed stock
     * `com.odin.dualscreen.assistant` process around foreground ordered screen broadcasts so
     * `system_server`'s `BroadcastQueue` never stalls or ANR-respawns `TccServices`.
     */
    fun setStockProcessFrozenForBroadcast(freeze: Boolean, context: Context? = null) {
        if (freeze && PServerClient.hasFallbackUnfrozenStockPid()) {
            PServerClient.setStockProcessFrozenForBroadcastFallback(true, context)
        }
        if (!replaceStockPreferred) return
        if (NativeHelperClient.isConnected() &&
            NativeHelperClient.setStockFrozenForBroadcast(freeze)
        ) {
            return
        }
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                data.writeInt(if (freeze) 1 else 0)
                binder.transact(
                    PrivilegedHelperMain.TRANSACTION_SET_STOCK_FROZEN_FOR_BROADCAST,
                    data,
                    reply,
                    0
                )
                reply.readException()
                return
            } catch (t: Throwable) {
                Log.w(TAG, "Helper setStockProcessFrozenForBroadcast($freeze) failed", t)
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        PServerClient.setStockProcessFrozenForBroadcastFallback(freeze, context)
    }

    /**
     * Queries [PrivilegedHelperMain] whether the stock DualScreenAssistant is currently active
     * (either `TccServices` is running, or its process is running outside a broadcast unfreeze window).
     * Returns `null` if the privileged helper is not connected or fails to respond.
     */
    fun isStockAssistantActive(): Boolean? {
        if (NativeHelperClient.isConnected()) {
            NativeHelperClient.isStockAssistantActive()?.let { return it }
        }
        val binder = helperBinder ?: return null
        if (!binder.isBinderAlive) return null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
            binder.transact(
                PrivilegedHelperMain.TRANSACTION_IS_STOCK_ASSISTANT_ACTIVE,
                data,
                reply,
                0
            )
            reply.readException()
            reply.readInt() != 0
        } catch (t: Throwable) {
            Log.w(TAG, "Helper isStockAssistantActive failed", t)
            null
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    /**
     * Requests [PrivilegedHelperMain] to run deterministic ephemeral stock assistant suppression.
     * Returns `null` if the privileged helper is not connected or fails to respond.
     */
    fun suppressStockAssistant(): Boolean? {
        if (NativeHelperClient.isConnected()) {
            NativeHelperClient.suppressStockAssistant()?.let { return it }
        }
        val binder = helperBinder ?: return null
        if (!binder.isBinderAlive) return null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
            binder.transact(
                PrivilegedHelperMain.TRANSACTION_SUPPRESS_STOCK_ASSISTANT,
                data,
                reply,
                0
            )
            reply.readException()
            reply.readInt() != 0
        } catch (t: Throwable) {
            Log.w(TAG, "Helper suppressStockAssistant failed", t)
            null
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    data class ScreenRecordHelperStatus(
        val isRecording: Boolean = false,
        val targetMode: Int = 0,
        val startedElapsedRealtimeMs: Long = 0L,
        val outputPath: String = "",
        val lastCompletedPath: String = "",
        val lastStopReason: String = ""
    )

    private fun readScreenRecordHelperStatusFromParcel(reply: Parcel): ScreenRecordHelperStatus {
        val isRecording = reply.readInt() != 0
        val targetMode = reply.readInt()
        val startedElapsedRealtimeMs = reply.readLong()
        val outputPath = reply.readString() ?: ""
        val lastCompletedPath = reply.readString() ?: ""
        val lastStopReason = reply.readString() ?: ""
        return ScreenRecordHelperStatus(
            isRecording = isRecording,
            targetMode = targetMode,
            startedElapsedRealtimeMs = startedElapsedRealtimeMs,
            outputPath = outputPath,
            lastCompletedPath = lastCompletedPath,
            lastStopReason = lastStopReason
        )
    }

    /**
     * Starts hardware screen recording inside [PrivilegedHelperMain].
     * Returns a pair of `(startedOk, currentHelperStatus)`.
     */
    fun startScreenRecording(
        context: Context,
        targetMode: Int,
        includeInternalAudio: Boolean,
        includeMicAudio: Boolean,
        fps: Int,
        outputPath: String
    ): Pair<Boolean, ScreenRecordHelperStatus> {
        var binder = helperBinder
        if (binder == null || !binder.isBinderAlive) {
            ensureJavaWorkerStarted(context)
            var waitedMs = 0L
            while ((binder == null || !binder.isBinderAlive) && waitedMs < 1200L) {
                try {
                    Thread.sleep(60L)
                } catch (_: InterruptedException) {
                    break
                }
                waitedMs += 60L
                binder = helperBinder
            }
        }
        val activeBinder = binder
        if (activeBinder != null && activeBinder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                data.writeInt(targetMode)
                data.writeInt(if (includeInternalAudio) 1 else 0)
                data.writeInt(if (includeMicAudio) 1 else 0)
                data.writeInt(fps)
                data.writeString(outputPath)
                activeBinder.transact(
                    PrivilegedHelperMain.TRANSACTION_START_SCREEN_RECORD,
                    data,
                    reply,
                    0
                )
                reply.readException()
                val started = reply.readInt() != 0
                val status = readScreenRecordHelperStatusFromParcel(reply)
                screenRecordingActiveHint = status.isRecording
                touchJavaWorkerActivity()
                return started to status
            } catch (t: Throwable) {
                Log.e(TAG, "Helper startScreenRecording failed", t)
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        ensureJavaWorkerStarted(context)
        return false to ScreenRecordHelperStatus()
    }

    /**
     * Stops and finalizes any active screen recording inside [PrivilegedHelperMain].
     */
    fun stopScreenRecording(
        context: Context? = null,
        reason: String = "user"
    ): ScreenRecordHelperStatus {
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                data.writeString(reason)
                binder.transact(
                    PrivilegedHelperMain.TRANSACTION_STOP_SCREEN_RECORD,
                    data,
                    reply,
                    0
                )
                reply.readException()
                val status = readScreenRecordHelperStatusFromParcel(reply)
                screenRecordingActiveHint = status.isRecording
                touchJavaWorkerActivity()
                return status
            } catch (t: Throwable) {
                Log.e(TAG, "Helper stopScreenRecording($reason) failed", t)
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        context?.let { ensureJavaWorkerStarted(it) }
        return ScreenRecordHelperStatus()
    }

    /**
     * Queries the current screen recording status from [PrivilegedHelperMain] without spawning
     * any threads or processes if disconnected.
     */
    fun getScreenRecordingState(): ScreenRecordHelperStatus {
        val binder = helperBinder ?: return ScreenRecordHelperStatus()
        if (!binder.isBinderAlive) return ScreenRecordHelperStatus()
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
            binder.transact(
                PrivilegedHelperMain.TRANSACTION_GET_SCREEN_RECORD_STATE,
                data,
                reply,
                0
            )
            reply.readException()
            readScreenRecordHelperStatusFromParcel(reply).also { status ->
                screenRecordingActiveHint = status.isRecording
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Helper getScreenRecordingState failed", t)
            ScreenRecordHelperStatus()
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    data class ScreenCastHelperStatus(
        val isCasting: Boolean = false,
        val isConnecting: Boolean = false,
        val deviceName: String = ""
    )

    private fun readScreenCastHelperStatusFromParcel(reply: Parcel): ScreenCastHelperStatus {
        if (reply.dataAvail() <= 0) return ScreenCastHelperStatus()
        val isCasting = reply.readInt() != 0
        val isConnecting = reply.readInt() != 0
        val deviceName = reply.readString() ?: ""
        return ScreenCastHelperStatus(
            isCasting = isCasting,
            isConnecting = isConnecting,
            deviceName = deviceName
        )
    }

    /**
     * Queries the current wireless screen cast status (Miracast / Wi-Fi Display + Google Cast)
     * from [PrivilegedHelperMain] with in-process [DisplayManager] reflection fallback.
     */
    fun getScreenCastState(context: Context? = null): ScreenCastHelperStatus {
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                binder.transact(
                    PrivilegedHelperMain.TRANSACTION_GET_SCREEN_CAST_STATE,
                    data,
                    reply,
                    0
                )
                reply.readException()
                return readScreenCastHelperStatusFromParcel(reply)
            } catch (t: Throwable) {
                Log.w(TAG, "Helper getScreenCastState failed, using fallback", t)
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        if (context != null) {
            return readScreenCastStateFallback(context)
        }
        return ScreenCastHelperStatus()
    }

    private fun readScreenCastStateFallback(context: Context): ScreenCastHelperStatus {
        val dm = try {
            context.getSystemService(DisplayManager::class.java)
        } catch (_: Throwable) {
            null
        } ?: return ScreenCastHelperStatus()

        try {
            val wfdStatus = dm.javaClass.getMethod("getWifiDisplayStatus").invoke(dm)
            if (wfdStatus != null) {
                val activeState =
                    wfdStatus.javaClass.getMethod("getActiveDisplayState").invoke(wfdStatus) as? Int ?: 0
                val activeDisplay =
                    wfdStatus.javaClass.getMethod("getActiveDisplay").invoke(wfdStatus)
                val friendlyName = try {
                    activeDisplay?.javaClass?.getMethod("getFriendlyDisplayName")
                        ?.invoke(activeDisplay) as? String
                } catch (_: Throwable) {
                    null
                }
                val deviceName = try {
                    activeDisplay?.javaClass?.getMethod("getDeviceName")
                        ?.invoke(activeDisplay) as? String
                } catch (_: Throwable) {
                    null
                }
                val cleanName = PrivilegedHelperMain.sanitizeCastDeviceName(friendlyName).ifEmpty {
                    PrivilegedHelperMain.sanitizeCastDeviceName(deviceName)
                }
                if (activeState == 2) {
                    return ScreenCastHelperStatus(isCasting = true, deviceName = cleanName)
                }
                if (activeState == 1) {
                    return ScreenCastHelperStatus(isConnecting = true, deviceName = cleanName)
                }
            }
        } catch (_: Throwable) {
        }

        try {
            for (display in dm.displays) {
                if (display.displayId == 0) continue
                val type = try {
                    display.javaClass.getMethod("getType").invoke(display) as? Int ?: 0
                } catch (_: Throwable) {
                    0
                }
                val ownerPkg = try {
                    display.javaClass.getMethod("getOwnerPackageName").invoke(display) as? String
                } catch (_: Throwable) {
                    null
                }
                if (type == 3 ||
                    (type == 5 &&
                        PrivilegedHelperMain.isWirelessCastProjectionPackage(ownerPkg) &&
                        !PrivilegedHelperMain.isNonCastGmsDisplayName(display.name))
                ) {
                    val cleanName = PrivilegedHelperMain.sanitizeCastDeviceName(display.name)
                    return ScreenCastHelperStatus(isCasting = true, deviceName = cleanName)
                }
            }
        } catch (_: Throwable) {
        }

        return ScreenCastHelperStatus()
    }

    /**
     * Disconnects any active Miracast (Wi-Fi Display) or Google Cast screen mirroring session
     * via [PrivilegedHelperMain] (`UID 0`), falling back to reflective [DisplayManager.disconnectWifiDisplay].
     */
    fun disconnectScreenCast(context: Context): Boolean {
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                binder.transact(
                    PrivilegedHelperMain.TRANSACTION_DISCONNECT_SCREEN_CAST,
                    data,
                    reply,
                    0
                )
                reply.readException()
                touchJavaWorkerActivity()
                return reply.readInt() != 0
            } catch (t: Throwable) {
                Log.w(TAG, "Helper disconnectScreenCast failed, trying fallback", t)
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        val fallbackOk = try {
            val dm = context.getSystemService(DisplayManager::class.java)
            if (dm != null) {
                dm.javaClass.getMethod("disconnectWifiDisplay").invoke(dm)
                true
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        }
        ensureJavaWorkerStarted(context)
        return fallbackOk
    }

    /**
     * Queries whether system-wide microphone sensor privacy is enabled (`true` = mic muted/blocked,
     * `false` = mic allowed/live, `null` = unavailable). Uses [PrivilegedHelperMain] when alive and
     * falls back directly to `PServerClient.exec("dumpsys sensor_privacy")` without spawning the
     * idle Java worker.
     */
    fun getMicrophonePrivacyEnabled(): Boolean? {
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                binder.transact(
                    PrivilegedHelperMain.TRANSACTION_GET_MICROPHONE_PRIVACY,
                    data,
                    reply,
                    0
                )
                reply.readException()
                touchJavaWorkerActivity()
                when (reply.readInt()) {
                    1 -> return true
                    0 -> return false
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Helper getMicrophonePrivacyEnabled failed, trying shell fallback", t)
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        val output = try {
            PServerClient.exec("dumpsys sensor_privacy", wait = true).getOrNull()
        } catch (t: Throwable) {
            Log.w(TAG, "Shell dumpsys sensor_privacy failed", t)
            null
        }
        return parseSensorPrivacyMicMuted(output)
    }

    /**
     * Sets system-wide microphone sensor privacy (`muted = true` blocks microphone access across
     * all apps; `muted = false` restores microphone access). Uses [PrivilegedHelperMain] when alive
     * and falls back directly to `PServerClient.exec("cmd sensor_privacy ...")` without spawning
     * the idle Java worker.
     */
    fun setMicrophonePrivacyEnabled(muted: Boolean): Boolean {
        val binder = helperBinder
        if (binder != null && binder.isBinderAlive) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
                data.writeInt(if (muted) 1 else 0)
                binder.transact(
                    PrivilegedHelperMain.TRANSACTION_SET_MICROPHONE_PRIVACY,
                    data,
                    reply,
                    0
                )
                reply.readException()
                touchJavaWorkerActivity()
                if (reply.readInt() != 0) return true
            } catch (t: Throwable) {
                Log.w(TAG, "Helper setMicrophonePrivacyEnabled failed, trying shell fallback", t)
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
        val verb = if (muted) "enable" else "disable"
        return try {
            val res = PServerClient.exec("cmd sensor_privacy $verb 0 microphone", wait = true).getOrNull()
            res != null &&
                !res.contains("Exception", ignoreCase = true) &&
                !res.contains("Error", ignoreCase = true) &&
                !res.contains("Unknown command", ignoreCase = true)
        } catch (t: Throwable) {
            Log.w(TAG, "Shell cmd sensor_privacy $verb failed", t)
            false
        }
    }

    internal fun parseSensorPrivacyMicMuted(dumpsysOutput: String?): Boolean? {
        if (dumpsysOutput.isNullOrBlank()) return null

        val userIdRegex = Regex("""\b(?:user_id|id)\s*=\s*(-?\d+)\b""", RegexOption.IGNORE_CASE)
        val sensorRegex = Regex("""\bsensor\s*=\s*([A-Za-z0-9_]+)\b""", RegexOption.IGNORE_CASE)
        val isEnabledRegex = Regex("""\bis_enabled\s*=\s*(true|false)\b""", RegexOption.IGNORE_CASE)
        val stateTypeRegex = Regex("""\bstate_type\s*=\s*([A-Za-z0-9_]+)\b""", RegexOption.IGNORE_CASE)

        var braceDepth = 0
        var userBlockDepth: Int? = null
        var currentUserId: Int? = null
        var toggleBlockDepth: Int? = null
        var toggleSensorIsMic = false
        var toggleMuted: Boolean? = null
        var matchedAny = false
        var anyMuted = false

        fun parseMutedFromLine(line: String): Boolean? {
            isEnabledRegex.find(line)?.groupValues?.get(1)?.let { v ->
                return v.equals("true", ignoreCase = true)
            }
            stateTypeRegex.find(line)?.groupValues?.get(1)?.let { v ->
                return when (v.uppercase()) {
                    "1", "3", "ENABLED", "ENABLED_EXCEPT_ALLOWLISTED_APPS" -> true
                    "2", "DISABLED" -> false
                    else -> null
                }
            }
            return null
        }

        fun isMicSensorToken(token: String): Boolean {
            return token == "1" || token.equals("MICROPHONE", ignoreCase = true)
        }

        fun commitCurrentToggle() {
            if ((currentUserId == null || currentUserId == 0) && toggleSensorIsMic && toggleMuted != null) {
                matchedAny = true
                if (toggleMuted == true) {
                    anyMuted = true
                }
            }
            toggleSensorIsMic = false
            toggleMuted = null
        }

        for (rawLine in dumpsysOutput.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            val opens = line.count { it == '{' }
            val closes = line.count { it == '}' }

            if (line.startsWith("users", ignoreCase = true) && opens > 0) {
                userBlockDepth = braceDepth + 1
                currentUserId = null
            }
            if (line.startsWith("toggles", ignoreCase = true) && opens > 0) {
                if (toggleBlockDepth != null) {
                    commitCurrentToggle()
                }
                toggleBlockDepth = braceDepth + 1
                toggleSensorIsMic = false
                toggleMuted = null
            }

            if (userBlockDepth != null && toggleBlockDepth == null) {
                userIdRegex.find(line)?.groupValues?.get(1)?.toIntOrNull()?.let { uid ->
                    currentUserId = uid
                }
            }

            val sensorMatch = sensorRegex.find(line)?.groupValues?.get(1)
            val mutedMatch = parseMutedFromLine(line)

            if (toggleBlockDepth != null) {
                if (sensorMatch != null && isMicSensorToken(sensorMatch)) {
                    toggleSensorIsMic = true
                }
                if (mutedMatch != null) {
                    toggleMuted = mutedMatch
                }
            } else if (sensorMatch != null && isMicSensorToken(sensorMatch) && mutedMatch != null) {
                if (currentUserId == null || currentUserId == 0) {
                    matchedAny = true
                    if (mutedMatch) anyMuted = true
                }
            }

            braceDepth = (braceDepth + opens - closes).coerceAtLeast(0)
            if (toggleBlockDepth != null && braceDepth < toggleBlockDepth) {
                commitCurrentToggle()
                toggleBlockDepth = null
            }
            if (userBlockDepth != null && braceDepth < userBlockDepth) {
                userBlockDepth = null
                currentUserId = null
            }
        }

        if (toggleBlockDepth != null) {
            commitCurrentToggle()
        }

        return if (matchedAny) anyMuted else null
    }

    @Volatile
    private var windowSessionProxyInstalled: Boolean = false

    /**
     * Wraps `WindowManagerGlobal.sWindowSession` with a dynamic proxy that routes `addToDisplay*`
     * Binder calls through [PrivilegedHelperMain] (`UID 0`) when connected, allowing our overlay
     * windows to use privileged window type `2021` (`TYPE_BOOT_PROGRESS`, matching stock `TccServices.u()`)
     * so they are never hidden by `PRIVATE_FLAG_HIDE_NON_SYSTEM_OVERLAY_WINDOWS` (e.g. Files app).
     *
     * Returns `true` if the privileged window session proxy is installed and [PrivilegedHelperMain]
     * is currently connected.
     */
    fun installPrivilegedWindowSession(): Boolean {
        val helperAlive = helperBinder?.isBinderAlive == true
        if (windowSessionProxyInstalled) {
            return helperAlive
        }
        return try {
            val wmGlobalClass = Class.forName("android.view.WindowManagerGlobal")
            val iWindowSessionClass = Class.forName("android.view.IWindowSession")
            val iWindowSessionStubClass = Class.forName("android.view.IWindowSession\$Stub")
            val getWindowSessionMethod = wmGlobalClass.getDeclaredMethod("getWindowSession")
            getWindowSessionMethod.isAccessible = true
            val sWindowSessionField = wmGlobalClass.getDeclaredField("sWindowSession")
            sWindowSessionField.isAccessible = true

            synchronized(wmGlobalClass) {
                val currentSession = getWindowSessionMethod.invoke(null) ?: return false
                if (java.lang.reflect.Proxy.isProxyClass(currentSession.javaClass)) {
                    windowSessionProxyInstalled = true
                    return helperAlive
                }
                val asBinderMethod = currentSession.javaClass.getMethod("asBinder")
                val realSessionBinder = asBinderMethod.invoke(currentSession) as? IBinder ?: return false

                val proxyBinder = object : Binder() {
                    override fun onTransact(
                        code: Int,
                        data: Parcel,
                        reply: Parcel?,
                        flags: Int
                    ): Boolean {
                        if (windowSessionTransact(realSessionBinder, code, data, reply, flags)) {
                            return true
                        }
                        return realSessionBinder.transact(code, data, reply, flags)
                    }
                }

                val asInterfaceMethod =
                    iWindowSessionStubClass.getMethod("asInterface", IBinder::class.java)
                val bridgedSession = asInterfaceMethod.invoke(null, proxyBinder) ?: return false

                val sessionProxy = java.lang.reflect.Proxy.newProxyInstance(
                    iWindowSessionClass.classLoader,
                    arrayOf(iWindowSessionClass)
                ) { _, method, args ->
                    val lp = args?.firstOrNull { it is android.view.WindowManager.LayoutParams }
                        as? android.view.WindowManager.LayoutParams
                    val target = if (
                        method.name.startsWith("addToDisplay") &&
                        lp?.type == PRIVILEGED_OVERLAY_WINDOW_TYPE &&
                        helperBinder?.isBinderAlive == true
                    ) {
                        bridgedSession
                    } else {
                        currentSession
                    }
                    try {
                        if (args == null) {
                            method.invoke(target)
                        } else {
                            method.invoke(target, *args)
                        }
                    } catch (e: java.lang.reflect.InvocationTargetException) {
                        throw (e.targetException ?: e)
                    }
                }

                sWindowSessionField.set(null, sessionProxy)
                windowSessionProxyInstalled = true
                Log.i(TAG, "Installed privileged IWindowSession proxy in WindowManagerGlobal")
            }
            helperAlive
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to install privileged IWindowSession proxy", t)
            false
        }
    }

    private fun windowSessionTransact(
        realSessionBinder: IBinder,
        code: Int,
        data: Parcel,
        reply: Parcel?,
        flags: Int
    ): Boolean {
        val helper = helperBinder ?: return false
        if (!helper.isBinderAlive) return false
        val helperData = Parcel.obtain()
        val helperReply = Parcel.obtain()
        return try {
            helperData.writeInterfaceToken(PrivilegedHelperMain.DESCRIPTOR)
            helperData.writeStrongBinder(realSessionBinder)
            helperData.writeInt(code)
            helperData.writeInt(flags)
            val dataSize = data.dataSize()
            if (dataSize > 0) {
                helperData.appendFrom(data, 0, dataSize)
            }
            val transacted = helper.transact(
                PrivilegedHelperMain.TRANSACTION_WINDOW_SESSION_TRANSACT,
                helperData,
                helperReply,
                0
            )
            if (!transacted) return false
            helperReply.readException()
            val ok = helperReply.readInt() != 0
            if (!ok) return false
            val rem = helperReply.dataAvail()
            if (rem > 0 && reply != null) {
                reply.appendFrom(helperReply, helperReply.dataPosition(), rem)
            }
            true
        } catch (t: Throwable) {
            Log.w(TAG, "windowSessionTransact(code=$code) via helper failed", t)
            false
        } finally {
            helperData.recycle()
            helperReply.recycle()
        }
    }

    internal fun resetForTesting() {
        spawnGeneration.incrementAndGet()
        scope.coroutineContext.cancelChildren()
        workerIdleShutdownJob?.cancel()
        workerIdleShutdownJob = null
        NativeHelperClient.resetForTesting()
        helperBinder = null
        cachedAppContext = null
        nativeBinaryExistsOverride = null
        workerIdleTimeoutMs = DEFAULT_WORKER_IDLE_TIMEOUT_MS
        screenRecordingActiveHint = false
        replaceStockPreferred = true
        _isHelperConnected.value = false
        lastSpawnAttemptElapsedMs = 0L
        lastWorkerSpawnAttemptElapsedMs = 0L
        isSpawning.set(false)
        isWorkerSpawning.set(false)
        topScreenBlanked = false
        topScreenShowCoverWindow = false
        bottomScreenBlanked = false
        bottomScreenShowCoverWindow = false
        panel0BacklightBlanked = false
        panel1BacklightBlanked = false
        fpsTrackingActive = false
        deviceInteractive = true
        desiredOsThemeRequest = null
        lastDeliveredOsThemeRequest = null
    }
}
