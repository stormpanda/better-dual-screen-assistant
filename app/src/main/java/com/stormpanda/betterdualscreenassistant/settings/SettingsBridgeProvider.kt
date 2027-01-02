package com.stormpanda.betterdualscreenassistant.settings

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import com.stormpanda.betterdualscreenassistant.plugin.PluginRegistry
import com.stormpanda.betterdualscreenassistant.privileged.PServerClient
import com.stormpanda.betterdualscreenassistant.privileged.PrivilegedBridge
import com.stormpanda.betterdualscreenassistant.system.DeviceProfile
import com.stormpanda.betterdualscreenassistant.system.QuickSettingTileId
import com.stormpanda.betterdualscreenassistant.system.SystemSettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Main-process IPC endpoint allowing the `:settings` UI process to observe and mutate settings
 * and plugin state owned by [SystemSettingsRepository] and [PluginRegistry] without hosting
 * duplicate listeners or holding Settings Compose memory in the persistent service process.
 */
class SettingsBridgeProvider : ContentProvider() {

    companion object {
        val AUTHORITY: String = "${com.stormpanda.betterdualscreenassistant.BuildConfig.APPLICATION_ID}.settingsbridge"
        val URI: Uri = Uri.parse("content://$AUTHORITY")

        const val METHOD_GET_SNAPSHOT = "get_snapshot"
        const val METHOD_SUBSCRIBE = "subscribe"
        const val METHOD_UNSUBSCRIBE = "unsubscribe"
        const val METHOD_SET_SETTINGS_UI_ACTIVE = "set_settings_ui_active"
        const val METHOD_SET_MAIN_ACTIVITY_STARTED = "set_main_activity_started"
        const val METHOD_REFRESH_ALL = "refresh_all"
        const val METHOD_REFRESH_MEGINGIARD_THEME = "refresh_megingiard_theme"
        const val METHOD_REFRESH_CLUSTER_TUNE = "refresh_cluster_tune"
        const val METHOD_REFRESH_PLUGINS = "refresh_plugins"
        const val METHOD_QUERY_DIAGNOSTIC_STATUS = "query_diagnostic_status"
        const val METHOD_SET_STOCK_ENABLED = "set_stock_enabled"
        const val METHOD_RECONNECT_AND_REFRESH = "reconnect_and_refresh"
        const val METHOD_SET_NO_MORE_CLOSE_TIP = "set_no_more_close_tip"
        const val METHOD_SET_REMEMBER_LAST_TAB = "set_remember_last_tab"
        const val METHOD_SET_REMEMBER_LAST_QT_PAGE = "set_remember_last_qt_page"
        const val METHOD_SET_SHOW_EDIT_BUTTON = "set_show_edit_button"
        const val METHOD_SET_SHOW_TASKS_BUTTON = "set_show_tasks_button"
        const val METHOD_SET_SHOW_SWAP_SCREENS_BUTTON = "set_show_swap_screens_button"
        const val METHOD_SET_SHOW_LED_SLIDER = "set_show_led_slider"
        const val METHOD_SET_ACCURATE_GAME_FPS = "set_accurate_game_fps"
        const val METHOD_SET_CPU_FREQ_SCALING = "set_cpu_freq_scaling"
        const val METHOD_SET_TEMP_FAHRENHEIT = "set_temp_fahrenheit"
        const val METHOD_SET_SCREENSHOT_TARGET_MODE = "set_screenshot_target_mode"
        const val METHOD_SET_SCREENSHOT_COMBINE_BOTH = "set_screenshot_combine_both"
        const val METHOD_SET_BROADCAST_INTENTS_ENABLED = "set_broadcast_intents_enabled"
        const val METHOD_SET_BROADCAST_INTENTS_TOAST_ENABLED = "set_broadcast_intents_toast_enabled"
        const val METHOD_SET_HW_SHORT_PRESS_ENABLED = "set_hw_short_press_enabled"
        const val METHOD_SET_HW_LONG_PRESS_ENABLED = "set_hw_long_press_enabled"
        const val METHOD_SET_PROMOTED_TO_MANAGER = "set_promoted_to_manager"
        const val METHOD_MOVE_ACTIVE_UNIFIED_TILE = "move_active_unified_tile"
        const val METHOD_RESET_QUICK_TILES = "reset_quick_tiles"
        const val METHOD_SET_THEME_MODE = "set_theme_mode"
        const val METHOD_SET_UI_LOOK_MODE = "set_ui_look_mode"
        const val METHOD_SET_RETROID_READABILITY_BOOST = "set_retroid_readability_boost"
        const val METHOD_SET_OVERLAY_TRANSPARENCY = "set_overlay_transparency"
        const val METHOD_SET_OVERLAY_CARD_TRANSPARENCY = "set_overlay_card_transparency"
        const val METHOD_SET_OVERLAY_BLUR = "set_overlay_blur"
        const val METHOD_SET_CUSTOM_ACCENT_ARGB = "set_custom_accent_argb"
        const val METHOD_SET_INJECT_OS_THEME = "set_inject_os_theme"
        const val METHOD_SET_QUICK_TILE_ENABLED = "set_quick_tile_enabled"
        const val METHOD_SET_PLUGIN_ENABLED = "set_plugin_enabled"
        const val METHOD_SET_PLUGIN_TILE_ENABLED = "set_plugin_tile_enabled"

        const val EXTRA_ACTIVITY_TOKEN = "activity_token"
        const val EXTRA_CALLBACK_BINDER = "callback_binder"
        const val EXTRA_BOOL = "bool_val"
        const val EXTRA_INT = "int_val"
        const val EXTRA_FLUSH = "flush_val"
        const val EXTRA_KEY = "key_val"
        const val EXTRA_IS_DARK_THEME = "is_dark_theme"
        const val EXTRA_FROM_INDEX = "from_index"
        const val EXTRA_TO_INDEX = "to_index"
        const val EXTRA_KEY_LIST = "key_list"
        const val EXTRA_PLUGIN_COUNT = "plugin_count"
        const val EXTRA_PSERVER_AVAILABLE = "pserver_available"
        const val EXTRA_STOCK_ENABLED = "stock_enabled"
    }

    private data class ClientEntry(
        val activityToken: Int,
        val callbackBinder: IBinder,
        val deathRecipient: IBinder.DeathRecipient
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val subscriberLock = Any()
    private val subscribers = ConcurrentHashMap<IBinder, ClientEntry>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectorJob: Job? = null

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ctx = context?.applicationContext ?: return Bundle()
        val repo = SystemSettingsRepository.getInstance(ctx).also { it.register() }
        val pluginRegistry = PluginRegistry.getInstance(ctx)
        val profile = DeviceProfile.current(ctx)

        return when (method) {
            METHOD_GET_SNAPSHOT -> {
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SUBSCRIBE -> {
                val token = extras?.getInt(EXTRA_ACTIVITY_TOKEN, 0) ?: 0
                val callback = extras?.getBinder(EXTRA_CALLBACK_BINDER)
                if (callback != null) {
                    subscribeClient(ctx, repo, pluginRegistry, token, callback)
                }
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_UNSUBSCRIBE -> {
                val callback = extras?.getBinder(EXTRA_CALLBACK_BINDER)
                if (callback != null) {
                    unsubscribeClient(callback)
                }
                Bundle()
            }
            METHOD_SET_SETTINGS_UI_ACTIVE -> {
                val token = extras?.getInt(EXTRA_ACTIVITY_TOKEN, 0) ?: 0
                val active = extras?.getBoolean(EXTRA_BOOL, false) ?: false
                val flush = extras?.getBoolean(EXTRA_FLUSH, true) ?: true
                repo.setSettingsUiActive(token, active, flushIfInactive = flush)
                Bundle()
            }
            METHOD_SET_MAIN_ACTIVITY_STARTED -> {
                val token = extras?.getInt(EXTRA_ACTIVITY_TOKEN, 0) ?: 0
                val started = extras?.getBoolean(EXTRA_BOOL, false) ?: false
                val flush = extras?.getBoolean(EXTRA_FLUSH, true) ?: true
                repo.setMainActivityStarted(token, started, flushIfStopped = flush)
                Bundle()
            }
            METHOD_REFRESH_ALL -> {
                repo.refreshAll()
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_REFRESH_MEGINGIARD_THEME -> {
                repo.refreshMegingiardSyncedTheme()
                Bundle()
            }
            METHOD_REFRESH_CLUSTER_TUNE -> {
                repo.refreshClusterTuneInstalled()
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_REFRESH_PLUGINS -> {
                pluginRegistry.refreshPlugins()
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle().apply {
                    putInt(EXTRA_PLUGIN_COUNT, pluginRegistry.plugins.value.size)
                }
            }
            METHOD_QUERY_DIAGNOSTIC_STATUS -> {
                val pAvail = PServerClient.isAvailable()
                val stockEnabled = PServerClient.isStockAssistantEnabled(ctx)
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle().apply {
                    putBoolean(EXTRA_PSERVER_AVAILABLE, pAvail)
                    putBoolean(EXTRA_STOCK_ENABLED, stockEnabled)
                }
            }
            METHOD_SET_STOCK_ENABLED -> {
                val enabled = extras?.getBoolean(EXTRA_BOOL, false) ?: false
                PServerClient.setStockAssistantEnabled(enabled, ctx)
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_RECONNECT_AND_REFRESH -> {
                PrivilegedBridge.ensureInitialized(ctx)
                PServerClient.ensurePermissionsGranted(ctx)
                repo.refreshAll()
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_NO_MORE_CLOSE_TIP -> {
                repo.setNoMoreCloseBottomScreenTip(extras?.getBoolean(EXTRA_BOOL, false) ?: false)
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_REMEMBER_LAST_TAB -> {
                repo.setRememberLastTab(extras?.getBoolean(EXTRA_BOOL, true) ?: true)
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_REMEMBER_LAST_QT_PAGE -> {
                repo.setRememberLastQuickTogglePage(extras?.getBoolean(EXTRA_BOOL, true) ?: true)
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_SHOW_EDIT_BUTTON -> {
                repo.setShowEditButton(extras?.getBoolean(EXTRA_BOOL, true) ?: true)
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_SHOW_TASKS_BUTTON -> {
                repo.setShowTasksButton(extras?.getBoolean(EXTRA_BOOL, true) ?: true)
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_SHOW_SWAP_SCREENS_BUTTON -> {
                repo.setShowSwapScreensButton(extras?.getBoolean(EXTRA_BOOL, true) ?: true)
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_SHOW_LED_SLIDER -> {
                repo.setShowLedBrightnessSlider(extras?.getBoolean(EXTRA_BOOL, true) ?: true)
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_ACCURATE_GAME_FPS -> {
                repo.setAccurateGameFps(extras?.getBoolean(EXTRA_BOOL, true) ?: true)
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_CPU_FREQ_SCALING -> {
                repo.setCpuFreqScalingMode(extras?.getBoolean(EXTRA_BOOL, false) ?: false)
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_TEMP_FAHRENHEIT -> {
                repo.setTempFahrenheit(extras?.getBoolean(EXTRA_BOOL, false) ?: false)
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_SCREENSHOT_TARGET_MODE -> {
                repo.setScreenshotTargetMode(
                    extras?.getInt(EXTRA_INT, SystemSettingsRepository.SCREENSHOT_TARGET_ASK)
                        ?: SystemSettingsRepository.SCREENSHOT_TARGET_ASK
                )
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_SCREENSHOT_COMBINE_BOTH -> {
                repo.setScreenshotCombineBoth(extras?.getBoolean(EXTRA_BOOL, false) ?: false)
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_BROADCAST_INTENTS_ENABLED -> {
                repo.setBroadcastIntentsEnabled(extras?.getBoolean(EXTRA_BOOL, false) ?: false)
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_BROADCAST_INTENTS_TOAST_ENABLED -> {
                repo.setBroadcastIntentsToastEnabled(extras?.getBoolean(EXTRA_BOOL, true) ?: true)
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_HW_SHORT_PRESS_ENABLED -> {
                repo.setHardwareButtonShortPressEnabled(extras?.getBoolean(EXTRA_BOOL, true) ?: true)
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_HW_LONG_PRESS_ENABLED -> {
                repo.setHardwareButtonLongPressEnabled(extras?.getBoolean(EXTRA_BOOL, true) ?: true)
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_PROMOTED_TO_MANAGER -> {
                repo.setPromotedToManager(extras?.getBoolean(EXTRA_BOOL, false) ?: false)
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_MOVE_ACTIVE_UNIFIED_TILE -> {
                val from = extras?.getInt(EXTRA_FROM_INDEX, -1) ?: -1
                val to = extras?.getInt(EXTRA_TO_INDEX, -1) ?: -1
                val keys = extras?.getStringArrayList(EXTRA_KEY_LIST)?.toList() ?: emptyList()
                repo.moveActiveUnifiedQuickTile(from, to, keys)
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_RESET_QUICK_TILES -> {
                repo.resetQuickTilesToDefault()
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_THEME_MODE -> {
                repo.setThemeMode(extras?.getInt(EXTRA_INT, 0) ?: 0)
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_UI_LOOK_MODE -> {
                repo.setUiLookMode(extras?.getInt(EXTRA_INT, 0) ?: 0)
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_RETROID_READABILITY_BOOST -> {
                repo.setRetroidReadabilityBoost(extras?.getBoolean(EXTRA_BOOL, true) ?: true)
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_OVERLAY_TRANSPARENCY -> {
                repo.setOverlayTransparencyPercent(
                    extras?.getInt(EXTRA_INT, SystemSettingsRepository.OVERLAY_TRANSPARENCY_MIN_PERCENT)
                        ?: SystemSettingsRepository.OVERLAY_TRANSPARENCY_MIN_PERCENT
                )
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_OVERLAY_CARD_TRANSPARENCY -> {
                repo.setOverlayCardTransparencyPercent(
                    extras?.getInt(
                        EXTRA_INT,
                        SystemSettingsRepository.OVERLAY_CARD_TRANSPARENCY_MIN_PERCENT
                    ) ?: SystemSettingsRepository.OVERLAY_CARD_TRANSPARENCY_MIN_PERCENT
                )
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_OVERLAY_BLUR -> {
                repo.setOverlayBlurPercent(
                    extras?.getInt(EXTRA_INT, SystemSettingsRepository.OVERLAY_BLUR_DEFAULT_PERCENT)
                        ?: SystemSettingsRepository.OVERLAY_BLUR_DEFAULT_PERCENT
                )
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_CUSTOM_ACCENT_ARGB -> {
                repo.setCustomAccentArgb(extras?.getInt(EXTRA_INT, 0) ?: 0)
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_INJECT_OS_THEME -> {
                repo.setInjectOsTheme(extras?.getBoolean(EXTRA_BOOL, false) ?: false)
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_QUICK_TILE_ENABLED -> {
                val tileKey = extras?.getString(EXTRA_KEY).orEmpty()
                val tile = QuickSettingTileId.fromKey(tileKey)
                val enabled = extras?.getBoolean(EXTRA_BOOL, true) ?: true
                if (tile != null) {
                    val activePluginCount = pluginRegistry.activePluginTilesMap(profile).size
                    repo.setQuickTileEnabled(tile, enabled, activePluginCount)
                }
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_PLUGIN_ENABLED -> {
                val pkg = extras?.getString(EXTRA_KEY).orEmpty()
                val enabled = extras?.getBoolean(EXTRA_BOOL, true) ?: true
                if (pkg.isNotEmpty()) {
                    pluginRegistry.setPluginEnabled(pkg, enabled)
                    val activePluginCount = pluginRegistry.activePluginTilesMap(profile).size
                    repo.ensureAtLeastOneTileEnabled(activePluginCount)
                }
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            METHOD_SET_PLUGIN_TILE_ENABLED -> {
                val tileKey = extras?.getString(EXTRA_KEY).orEmpty()
                val enabled = extras?.getBoolean(EXTRA_BOOL, true) ?: true
                val isDarkTheme = extras?.getBoolean(EXTRA_IS_DARK_THEME, false) ?: false
                if (tileKey.isNotEmpty()) {
                    if (pluginRegistry.setPluginTileEnabled(tileKey, enabled, isDarkTheme) && enabled) {
                        repo.ensureQuickTileKeyInOrder(tileKey)
                    }
                    val activePluginCount = pluginRegistry.activePluginTilesMap(profile).size
                    repo.ensureAtLeastOneTileEnabled(activePluginCount)
                }
                SettingsSnapshot.captureFrom(repo, pluginRegistry).toBundle()
            }
            else -> Bundle()
        }
    }

    private fun subscribeClient(
        ctx: Context,
        repo: SystemSettingsRepository,
        pluginRegistry: PluginRegistry,
        activityToken: Int,
        callback: IBinder
    ) {
        synchronized(subscriberLock) {
            subscribers.remove(callback)?.let { prev ->
                try {
                    prev.callbackBinder.unlinkToDeath(prev.deathRecipient, 0)
                } catch (_: Throwable) {
                }
            }
            val deathRecipient = IBinder.DeathRecipient {
                onSubscriberDied(ctx, activityToken, callback)
            }
            val linked = try {
                callback.linkToDeath(deathRecipient, 0)
                true
            } catch (_: Throwable) {
                false
            }
            if (!linked) {
                onSubscriberDied(ctx, activityToken, callback)
                return
            }
            subscribers[callback] = ClientEntry(activityToken, callback, deathRecipient)
            ensureCollectorStartedLocked(repo, pluginRegistry)
        }
    }

    private fun unsubscribeClient(callback: IBinder) {
        synchronized(subscriberLock) {
            val removed = subscribers.remove(callback)
            if (removed != null) {
                try {
                    removed.callbackBinder.unlinkToDeath(removed.deathRecipient, 0)
                } catch (_: Throwable) {
                }
            }
            if (subscribers.isEmpty()) {
                collectorJob?.cancel()
                collectorJob = null
            }
        }
    }

    private fun onSubscriberDied(ctx: Context, activityToken: Int, callback: IBinder) {
        unsubscribeClient(callback)
        val flushAction = Runnable {
            val repo = SystemSettingsRepository.getInstance(ctx)
            repo.setSettingsUiActive(activityToken, active = false, flushIfInactive = true)
            repo.setMainActivityStarted(activityToken, started = false, flushIfStopped = true)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            flushAction.run()
        } else {
            mainHandler.post(flushAction)
        }
    }

    private fun ensureCollectorStartedLocked(
        repo: SystemSettingsRepository,
        pluginRegistry: PluginRegistry
    ) {
        if (collectorJob?.isActive == true) return
        collectorJob = scope.launch {
            combine(SettingsSnapshot.observedFlows(repo, pluginRegistry)) {
                SettingsSnapshot.captureFrom(repo, pluginRegistry)
            }.distinctUntilChanged().collect { snap ->
                pushSnapshotToSubscribers(snap)
            }
        }
    }

    private fun pushSnapshotToSubscribers(snapshot: SettingsSnapshot) {
        if (subscribers.isEmpty()) return
        val bundle = snapshot.toBundle()
        for ((binder, entry) in subscribers.entries) {
            if (!binder.isBinderAlive) {
                unsubscribeClient(binder)
                continue
            }
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(SettingsBridge.CALLBACK_DESCRIPTOR)
                data.writeBundle(bundle)
                entry.callbackBinder.transact(
                    SettingsBridge.TRANSACTION_ON_SNAPSHOT,
                    data,
                    reply,
                    IBinder.FLAG_ONEWAY
                )
            } catch (_: Throwable) {
                unsubscribeClient(binder)
            } finally {
                data.recycle()
                reply.recycle()
            }
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}
