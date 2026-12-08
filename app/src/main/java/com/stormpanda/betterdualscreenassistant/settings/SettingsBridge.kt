package com.stormpanda.betterdualscreenassistant.settings

import android.content.ComponentName
import android.content.Context
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import com.stormpanda.betterdualscreenassistant.BetterDualScreenApp
import com.stormpanda.betterdualscreenassistant.plugin.BdsaPluginContract
import com.stormpanda.betterdualscreenassistant.plugin.PluginRegistry
import com.stormpanda.betterdualscreenassistant.plugin.PluginTileDefinition
import com.stormpanda.betterdualscreenassistant.plugin.RegisteredPlugin
import com.stormpanda.betterdualscreenassistant.privileged.PServerClient
import com.stormpanda.betterdualscreenassistant.privileged.PrivilegedBridge
import com.stormpanda.betterdualscreenassistant.system.DeviceProfile
import com.stormpanda.betterdualscreenassistant.system.QuickSettingTileId
import com.stormpanda.betterdualscreenassistant.system.SystemSettingsRepository
import com.stormpanda.betterdualscreenassistant.ui.theme.AppThemeOption
import com.stormpanda.betterdualscreenassistant.ui.theme.DEFAULT_MEGINGIARD_ACCENT_ARGB
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

data class SettingsSnapshot(
    val themeMode: Int = AppThemeOption.STOCK_DARK.id,
    val uiLookMode: Int = 0,
    val retroidReadabilityBoost: Boolean = true,
    val overlayTransparencyPercent: Int = SystemSettingsRepository.OVERLAY_TRANSPARENCY_MIN_PERCENT,
    val overlayCardTransparencyPercent: Int = SystemSettingsRepository.OVERLAY_CARD_TRANSPARENCY_MIN_PERCENT,
    val overlayBlurPercent: Int = SystemSettingsRepository.OVERLAY_BLUR_DEFAULT_PERCENT,
    val customAccentArgb: Int = DEFAULT_MEGINGIARD_ACCENT_ARGB,
    val injectOsTheme: Boolean = false,
    val syncedMegingiardOption: AppThemeOption = AppThemeOption.STOCK_DARK,
    val syncedMegingiardAccentArgb: Int? = null,
    val showCloseBottomScreenTip: Boolean = true,
    val rememberLastTab: Boolean = true,
    val rememberLastQuickTogglePage: Boolean = true,
    val showLedBrightnessSlider: Boolean = true,
    val showSwapScreensButton: Boolean = true,
    val showEditButton: Boolean = true,
    val showTasksButton: Boolean = true,
    val accurateGameFps: Boolean = true,
    val cpuFreqScalingMode: Boolean = false,
    val tempFahrenheit: Boolean = false,
    val screenshotTargetMode: Int = SystemSettingsRepository.SCREENSHOT_TARGET_ASK,
    val screenshotCombineBoth: Boolean = false,
    val broadcastIntentsEnabled: Boolean = false,
    val broadcastIntentsToastEnabled: Boolean = true,
    val hardwareButtonShortPressEnabled: Boolean = true,
    val hardwareButtonLongPressEnabled: Boolean = true,
    val promotedToManager: Boolean = false,
    val isMegingiardProviderAvailable: Boolean = false,
    val isClusterTuneInstalled: Boolean = false,
    val quickTileOrder: List<QuickSettingTileId> = QuickSettingTileId.defaultOrder,
    val unifiedQuickTileOrder: List<String> = QuickSettingTileId.defaultOrder.map { it.key },
    val disabledQuickTiles: Set<QuickSettingTileId> = QuickSettingTileId.defaultDisabled,
    val registeredPlugins: List<RegisteredPlugin> = emptyList(),
    val enabledPluginTileKeys: Set<String> = emptySet(),
    val helperConnected: Boolean = false
) {
    fun toBundle(): Bundle = Bundle().apply {
        putInt(KEY_THEME_MODE, themeMode)
        putInt(KEY_UI_LOOK_MODE, uiLookMode)
        putBoolean(KEY_RETROID_READABILITY_BOOST, retroidReadabilityBoost)
        putInt(KEY_OVERLAY_TRANSPARENCY_PERCENT, overlayTransparencyPercent)
        putInt(KEY_OVERLAY_CARD_TRANSPARENCY_PERCENT, overlayCardTransparencyPercent)
        putInt(KEY_OVERLAY_BLUR_PERCENT, overlayBlurPercent)
        putInt(KEY_CUSTOM_ACCENT_ARGB, customAccentArgb)
        putBoolean(KEY_INJECT_OS_THEME, injectOsTheme)
        putInt(KEY_SYNCED_MEGINGIARD_OPTION, syncedMegingiardOption.id)
        if (syncedMegingiardAccentArgb != null) {
            putInt(KEY_SYNCED_MEGINGIARD_ACCENT_ARGB, syncedMegingiardAccentArgb)
        }
        putBoolean(KEY_SHOW_CLOSE_BOTTOM_SCREEN_TIP, showCloseBottomScreenTip)
        putBoolean(KEY_REMEMBER_LAST_TAB, rememberLastTab)
        putBoolean(KEY_REMEMBER_LAST_QUICK_TOGGLE_PAGE, rememberLastQuickTogglePage)
        putBoolean(KEY_SHOW_LED_BRIGHTNESS_SLIDER, showLedBrightnessSlider)
        putBoolean(KEY_SHOW_SWAP_SCREENS_BUTTON, showSwapScreensButton)
        putBoolean(KEY_SHOW_EDIT_BUTTON, showEditButton)
        putBoolean(KEY_SHOW_TASKS_BUTTON, showTasksButton)
        putBoolean(KEY_ACCURATE_GAME_FPS, accurateGameFps)
        putBoolean(KEY_CPU_FREQ_SCALING_MODE, cpuFreqScalingMode)
        putBoolean(KEY_TEMP_FAHRENHEIT, tempFahrenheit)
        putInt(KEY_SCREENSHOT_TARGET_MODE, screenshotTargetMode)
        putBoolean(KEY_SCREENSHOT_COMBINE_BOTH, screenshotCombineBoth)
        putBoolean(KEY_BROADCAST_INTENTS_ENABLED, broadcastIntentsEnabled)
        putBoolean(KEY_BROADCAST_INTENTS_TOAST_ENABLED, broadcastIntentsToastEnabled)
        putBoolean(KEY_HW_SHORT_PRESS_ENABLED, hardwareButtonShortPressEnabled)
        putBoolean(KEY_HW_LONG_PRESS_ENABLED, hardwareButtonLongPressEnabled)
        putBoolean(KEY_PROMOTED_TO_MANAGER, promotedToManager)
        putBoolean(KEY_MEGINGIARD_AVAILABLE, isMegingiardProviderAvailable)
        putBoolean(KEY_CLUSTER_TUNE_INSTALLED, isClusterTuneInstalled)
        putStringArrayList(KEY_QUICK_TILE_ORDER, ArrayList(quickTileOrder.map { it.key }))
        putStringArrayList(KEY_UNIFIED_QUICK_TILE_ORDER, ArrayList(unifiedQuickTileOrder))
        putStringArrayList(KEY_DISABLED_QUICK_TILES, ArrayList(disabledQuickTiles.map { it.key }))
        putString(KEY_REGISTERED_PLUGINS_JSON, encodePluginsJson(registeredPlugins))
        putStringArrayList(KEY_ENABLED_PLUGIN_TILE_KEYS, ArrayList(enabledPluginTileKeys))
        putBoolean(KEY_HELPER_CONNECTED, helperConnected)
    }

    companion object {
        private const val KEY_THEME_MODE = "snap_theme_mode"
        private const val KEY_UI_LOOK_MODE = "snap_ui_look_mode"
        private const val KEY_RETROID_READABILITY_BOOST = "snap_retroid_readability"
        private const val KEY_OVERLAY_TRANSPARENCY_PERCENT = "snap_overlay_transparency_percent"
        private const val KEY_OVERLAY_CARD_TRANSPARENCY_PERCENT = "snap_overlay_card_transparency_percent"
        private const val KEY_OVERLAY_BLUR_PERCENT = "snap_overlay_blur_percent"
        private const val KEY_CUSTOM_ACCENT_ARGB = "snap_custom_accent_argb"
        private const val KEY_INJECT_OS_THEME = "snap_inject_os_theme"
        private const val KEY_SYNCED_MEGINGIARD_OPTION = "snap_synced_megingiard_option"
        private const val KEY_SYNCED_MEGINGIARD_ACCENT_ARGB = "snap_synced_megingiard_accent"
        private const val KEY_SHOW_CLOSE_BOTTOM_SCREEN_TIP = "snap_show_close_tip"
        private const val KEY_REMEMBER_LAST_TAB = "snap_remember_last_tab"
        private const val KEY_REMEMBER_LAST_QUICK_TOGGLE_PAGE = "snap_remember_last_qt_page"
        private const val KEY_SHOW_LED_BRIGHTNESS_SLIDER = "snap_show_led_slider"
        private const val KEY_SHOW_SWAP_SCREENS_BUTTON = "snap_show_swap_screens"
        private const val KEY_SHOW_EDIT_BUTTON = "snap_show_edit_btn"
        private const val KEY_SHOW_TASKS_BUTTON = "snap_show_tasks_btn"
        private const val KEY_ACCURATE_GAME_FPS = "snap_accurate_game_fps"
        private const val KEY_CPU_FREQ_SCALING_MODE = "snap_cpu_freq_scaling"
        private const val KEY_TEMP_FAHRENHEIT = "snap_temp_fahrenheit"
        private const val KEY_SCREENSHOT_TARGET_MODE = "snap_screenshot_target"
        private const val KEY_SCREENSHOT_COMBINE_BOTH = "snap_screenshot_combine_both"
        private const val KEY_BROADCAST_INTENTS_ENABLED = "snap_broadcast_intents_enabled"
        private const val KEY_BROADCAST_INTENTS_TOAST_ENABLED = "snap_broadcast_intents_toast_enabled"
        private const val KEY_HW_SHORT_PRESS_ENABLED = "snap_hw_short_press_enabled"
        private const val KEY_HW_LONG_PRESS_ENABLED = "snap_hw_long_press_enabled"
        private const val KEY_PROMOTED_TO_MANAGER = "snap_promoted_to_manager"
        private const val KEY_MEGINGIARD_AVAILABLE = "snap_megingiard_available"
        private const val KEY_CLUSTER_TUNE_INSTALLED = "snap_cluster_tune_installed"
        private const val KEY_QUICK_TILE_ORDER = "snap_quick_tile_order"
        private const val KEY_UNIFIED_QUICK_TILE_ORDER = "snap_unified_quick_tile_order"
        private const val KEY_DISABLED_QUICK_TILES = "snap_disabled_quick_tiles"
        private const val KEY_REGISTERED_PLUGINS_JSON = "snap_registered_plugins_json"
        private const val KEY_ENABLED_PLUGIN_TILE_KEYS = "snap_enabled_plugin_tile_keys"
        private const val KEY_HELPER_CONNECTED = "snap_helper_connected"

        fun fromBundle(bundle: Bundle): SettingsSnapshot {
            val default = SettingsSnapshot()
            val quickOrderKeys = bundle.getStringArrayList(KEY_QUICK_TILE_ORDER)
            val quickOrder = quickOrderKeys?.mapNotNull { QuickSettingTileId.fromKey(it) }
                ?.takeIf { it.isNotEmpty() }
                ?: default.quickTileOrder
            val unifiedOrder = bundle.getStringArrayList(KEY_UNIFIED_QUICK_TILE_ORDER)?.toList()
                ?: default.unifiedQuickTileOrder
            val disabledKeys = bundle.getStringArrayList(KEY_DISABLED_QUICK_TILES)
            val disabledTiles = disabledKeys?.mapNotNull { QuickSettingTileId.fromKey(it) }?.toSet()
                ?: default.disabledQuickTiles
            val syncedAccent = if (bundle.containsKey(KEY_SYNCED_MEGINGIARD_ACCENT_ARGB)) {
                bundle.getInt(KEY_SYNCED_MEGINGIARD_ACCENT_ARGB)
            } else {
                null
            }
            return SettingsSnapshot(
                themeMode = bundle.getInt(KEY_THEME_MODE, default.themeMode),
                uiLookMode = bundle.getInt(KEY_UI_LOOK_MODE, default.uiLookMode),
                retroidReadabilityBoost = bundle.getBoolean(
                    KEY_RETROID_READABILITY_BOOST,
                    default.retroidReadabilityBoost
                ),
                overlayTransparencyPercent = bundle.getInt(
                    KEY_OVERLAY_TRANSPARENCY_PERCENT,
                    default.overlayTransparencyPercent
                ),
                overlayCardTransparencyPercent = bundle.getInt(
                    KEY_OVERLAY_CARD_TRANSPARENCY_PERCENT,
                    default.overlayCardTransparencyPercent
                ),
                overlayBlurPercent = bundle.getInt(
                    KEY_OVERLAY_BLUR_PERCENT,
                    default.overlayBlurPercent
                ),
                customAccentArgb = bundle.getInt(KEY_CUSTOM_ACCENT_ARGB, default.customAccentArgb),
                injectOsTheme = bundle.getBoolean(KEY_INJECT_OS_THEME, default.injectOsTheme),
                syncedMegingiardOption = AppThemeOption.fromId(
                    bundle.getInt(KEY_SYNCED_MEGINGIARD_OPTION, default.syncedMegingiardOption.id)
                ),
                syncedMegingiardAccentArgb = syncedAccent,
                showCloseBottomScreenTip = bundle.getBoolean(
                    KEY_SHOW_CLOSE_BOTTOM_SCREEN_TIP,
                    default.showCloseBottomScreenTip
                ),
                rememberLastTab = bundle.getBoolean(KEY_REMEMBER_LAST_TAB, default.rememberLastTab),
                rememberLastQuickTogglePage = bundle.getBoolean(
                    KEY_REMEMBER_LAST_QUICK_TOGGLE_PAGE,
                    default.rememberLastQuickTogglePage
                ),
                showLedBrightnessSlider = bundle.getBoolean(
                    KEY_SHOW_LED_BRIGHTNESS_SLIDER,
                    default.showLedBrightnessSlider
                ),
                showSwapScreensButton = bundle.getBoolean(
                    KEY_SHOW_SWAP_SCREENS_BUTTON,
                    default.showSwapScreensButton
                ),
                showEditButton = bundle.getBoolean(KEY_SHOW_EDIT_BUTTON, default.showEditButton),
                showTasksButton = bundle.getBoolean(KEY_SHOW_TASKS_BUTTON, default.showTasksButton),
                accurateGameFps = bundle.getBoolean(KEY_ACCURATE_GAME_FPS, default.accurateGameFps),
                cpuFreqScalingMode = bundle.getBoolean(
                    KEY_CPU_FREQ_SCALING_MODE,
                    default.cpuFreqScalingMode
                ),
                tempFahrenheit = bundle.getBoolean(KEY_TEMP_FAHRENHEIT, default.tempFahrenheit),
                screenshotTargetMode = bundle.getInt(
                    KEY_SCREENSHOT_TARGET_MODE,
                    default.screenshotTargetMode
                ),
                screenshotCombineBoth = bundle.getBoolean(
                    KEY_SCREENSHOT_COMBINE_BOTH,
                    default.screenshotCombineBoth
                ),
                broadcastIntentsEnabled = bundle.getBoolean(
                    KEY_BROADCAST_INTENTS_ENABLED,
                    default.broadcastIntentsEnabled
                ),
                broadcastIntentsToastEnabled = bundle.getBoolean(
                    KEY_BROADCAST_INTENTS_TOAST_ENABLED,
                    default.broadcastIntentsToastEnabled
                ),
                hardwareButtonShortPressEnabled = bundle.getBoolean(
                    KEY_HW_SHORT_PRESS_ENABLED,
                    default.hardwareButtonShortPressEnabled
                ),
                hardwareButtonLongPressEnabled = bundle.getBoolean(
                    KEY_HW_LONG_PRESS_ENABLED,
                    default.hardwareButtonLongPressEnabled
                ),
                promotedToManager = bundle.getBoolean(
                    KEY_PROMOTED_TO_MANAGER,
                    default.promotedToManager
                ),
                isMegingiardProviderAvailable = bundle.getBoolean(
                    KEY_MEGINGIARD_AVAILABLE,
                    default.isMegingiardProviderAvailable
                ),
                isClusterTuneInstalled = bundle.getBoolean(
                    KEY_CLUSTER_TUNE_INSTALLED,
                    default.isClusterTuneInstalled
                ),
                quickTileOrder = quickOrder,
                unifiedQuickTileOrder = unifiedOrder,
                disabledQuickTiles = disabledTiles,
                registeredPlugins = decodePluginsJson(bundle.getString(KEY_REGISTERED_PLUGINS_JSON)),
                enabledPluginTileKeys = bundle.getStringArrayList(KEY_ENABLED_PLUGIN_TILE_KEYS)
                    ?.toSet()
                    ?: emptySet(),
                helperConnected = bundle.getBoolean(KEY_HELPER_CONNECTED, default.helperConnected)
            )
        }

        internal fun captureFrom(
            repo: SystemSettingsRepository,
            pluginRegistry: PluginRegistry
        ): SettingsSnapshot = SettingsSnapshot(
            themeMode = repo.themeMode.value,
            uiLookMode = repo.uiLookMode.value,
            retroidReadabilityBoost = repo.retroidReadabilityBoost.value,
            overlayTransparencyPercent = repo.overlayTransparencyPercent.value,
            overlayCardTransparencyPercent = repo.overlayCardTransparencyPercent.value,
            overlayBlurPercent = repo.overlayBlurPercent.value,
            customAccentArgb = repo.customAccentArgb.value,
            injectOsTheme = repo.injectOsTheme.value,
            syncedMegingiardOption = repo.syncedMegingiardOption.value,
            syncedMegingiardAccentArgb = repo.syncedMegingiardAccentArgb.value,
            showCloseBottomScreenTip = repo.showCloseBottomScreenTip.value,
            rememberLastTab = repo.rememberLastTab.value,
            rememberLastQuickTogglePage = repo.rememberLastQuickTogglePage.value,
            showLedBrightnessSlider = repo.showLedBrightnessSlider.value,
            showSwapScreensButton = repo.showSwapScreensButton.value,
            showEditButton = repo.showEditButton.value,
            showTasksButton = repo.showTasksButton.value,
            accurateGameFps = repo.accurateGameFps.value,
            cpuFreqScalingMode = repo.cpuFreqScalingMode.value,
            tempFahrenheit = repo.tempFahrenheit.value,
            screenshotTargetMode = repo.screenshotTargetMode.value,
            screenshotCombineBoth = repo.screenshotCombineBoth.value,
            broadcastIntentsEnabled = repo.broadcastIntentsEnabled.value,
            broadcastIntentsToastEnabled = repo.broadcastIntentsToastEnabled.value,
            hardwareButtonShortPressEnabled = repo.hardwareButtonShortPressEnabled.value,
            hardwareButtonLongPressEnabled = repo.hardwareButtonLongPressEnabled.value,
            promotedToManager = repo.promotedToManager.value,
            isMegingiardProviderAvailable = repo.isMegingiardProviderAvailable.value,
            isClusterTuneInstalled = repo.isClusterTuneInstalled.value,
            quickTileOrder = repo.quickTileOrder.value,
            unifiedQuickTileOrder = repo.unifiedQuickTileOrder.value,
            disabledQuickTiles = repo.disabledQuickTiles.value,
            registeredPlugins = pluginRegistry.plugins.value,
            enabledPluginTileKeys = pluginRegistry.enabledPluginTileKeys.value,
            helperConnected = PrivilegedBridge.isHelperConnected.value
        )

        internal fun observedFlows(
            repo: SystemSettingsRepository,
            pluginRegistry: PluginRegistry
        ): List<Flow<*>> = listOf(
            repo.themeMode,
            repo.uiLookMode,
            repo.retroidReadabilityBoost,
            repo.overlayTransparencyPercent,
            repo.overlayCardTransparencyPercent,
            repo.overlayBlurPercent,
            repo.customAccentArgb,
            repo.injectOsTheme,
            repo.syncedMegingiardOption,
            repo.syncedMegingiardAccentArgb,
            repo.showCloseBottomScreenTip,
            repo.rememberLastTab,
            repo.rememberLastQuickTogglePage,
            repo.showLedBrightnessSlider,
            repo.showSwapScreensButton,
            repo.showEditButton,
            repo.showTasksButton,
            repo.accurateGameFps,
            repo.cpuFreqScalingMode,
            repo.tempFahrenheit,
            repo.screenshotTargetMode,
            repo.screenshotCombineBoth,
            repo.broadcastIntentsEnabled,
            repo.broadcastIntentsToastEnabled,
            repo.hardwareButtonShortPressEnabled,
            repo.hardwareButtonLongPressEnabled,
            repo.promotedToManager,
            repo.isMegingiardProviderAvailable,
            repo.isClusterTuneInstalled,
            repo.quickTileOrder,
            repo.unifiedQuickTileOrder,
            repo.disabledQuickTiles,
            pluginRegistry.plugins,
            pluginRegistry.enabledPluginTileKeys,
            PrivilegedBridge.isHelperConnected
        )

        private fun encodePluginsJson(plugins: List<RegisteredPlugin>): String {
            if (plugins.isEmpty()) return ""
            val arr = JSONArray()
            for (plugin in plugins) {
                val obj = JSONObject().apply {
                    put("packageName", plugin.packageName)
                    put("appName", plugin.appName)
                    put("versionName", plugin.versionName)
                    put("versionCode", plugin.versionCode)
                    put("author", plugin.author)
                    put("description", plugin.description)
                    put("apiVersion", plugin.apiVersion)
                    put("isPluginEnabled", plugin.isPluginEnabled)
                    put("settingsActivity", plugin.settingsActivity?.flattenToString() ?: "")
                    put("receiverComponent", plugin.receiverComponent.flattenToString())
                    val tilesArr = JSONArray()
                    for (tile in plugin.tiles) {
                        tilesArr.put(
                            JSONObject().apply {
                                put("packageName", tile.packageName)
                                put("tileId", tile.tileId)
                                put("receiverComponent", tile.receiverComponent.flattenToString())
                                put("title", tile.title)
                                put("gridTitle", tile.gridTitle)
                                put("description", tile.description)
                                put("iconResId", tile.iconResId)
                                put("pixelIconResId", tile.pixelIconResId)
                                put("supportsLongPress", tile.supportsLongPress)
                                put("dismissOnClick", tile.dismissOnClick)
                                put("dismissOnLongClick", tile.dismissOnLongClick)
                                put(
                                    "supportedDevices",
                                    JSONArray(tile.supportedDevices.toList())
                                )
                                put("refreshIntervalMs", tile.refreshIntervalMs)
                            }
                        )
                    }
                    put("tiles", tilesArr)
                }
                arr.put(obj)
            }
            return arr.toString()
        }

        private fun decodePluginsJson(raw: String?): List<RegisteredPlugin> {
            if (raw.isNullOrBlank()) return emptyList()
            return try {
                val arr = JSONArray(raw)
                val out = ArrayList<RegisteredPlugin>(arr.length())
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val pkg = obj.optString("packageName")
                    val receiver = ComponentName.unflattenFromString(
                        obj.optString("receiverComponent")
                    ) ?: continue
                    val settingsComp = obj.optString("settingsActivity")
                        .takeIf { it.isNotEmpty() }
                        ?.let { ComponentName.unflattenFromString(it) }
                    val tilesArr = obj.optJSONArray("tiles") ?: JSONArray()
                    val tiles = ArrayList<PluginTileDefinition>(tilesArr.length())
                    for (j in 0 until tilesArr.length()) {
                        val tObj = tilesArr.optJSONObject(j) ?: continue
                        val tReceiver = ComponentName.unflattenFromString(
                            tObj.optString("receiverComponent")
                        ) ?: receiver
                        val devicesArr = tObj.optJSONArray("supportedDevices")
                        val devices = LinkedHashSet<String>()
                        if (devicesArr != null) {
                            for (k in 0 until devicesArr.length()) {
                                devicesArr.optString(k).takeIf { it.isNotEmpty() }?.let {
                                    devices.add(it)
                                }
                            }
                        }
                        if (devices.isEmpty()) {
                            devices.add(BdsaPluginContract.DEVICE_ALL)
                        }
                        tiles.add(
                            PluginTileDefinition(
                                packageName = tObj.optString("packageName", pkg),
                                tileId = tObj.optString("tileId"),
                                receiverComponent = tReceiver,
                                title = tObj.optString("title"),
                                gridTitle = tObj.optString("gridTitle"),
                                description = tObj.optString("description"),
                                iconResId = tObj.optInt("iconResId", 0),
                                pixelIconResId = tObj.optInt("pixelIconResId", 0),
                                supportsLongPress = tObj.optBoolean("supportsLongPress", false),
                                dismissOnClick = tObj.optBoolean("dismissOnClick", false),
                                dismissOnLongClick = tObj.optBoolean("dismissOnLongClick", false),
                                supportedDevices = devices,
                                refreshIntervalMs = tObj.optLong("refreshIntervalMs", 0L)
                            )
                        )
                    }
                    out.add(
                        RegisteredPlugin(
                            packageName = pkg,
                            appName = obj.optString("appName"),
                            versionName = obj.optString("versionName"),
                            versionCode = obj.optLong("versionCode", 0L),
                            author = obj.optString("author"),
                            description = obj.optString("description"),
                            apiVersion = obj.optInt("apiVersion", BdsaPluginContract.API_VERSION),
                            isPluginEnabled = obj.optBoolean("isPluginEnabled", true),
                            settingsActivity = settingsComp,
                            receiverComponent = receiver,
                            tiles = tiles
                        )
                    )
                }
                out
            } catch (_: Throwable) {
                emptyList()
            }
        }
    }
}

interface SettingsBridge {
    val snapshot: StateFlow<SettingsSnapshot>

    fun attachClient(activityToken: Int)
    fun detachClient(activityToken: Int)

    fun setSettingsUiActive(activityToken: Int, active: Boolean, flushIfInactive: Boolean = true)
    fun setMainActivityStarted(activityToken: Int, started: Boolean, flushIfStopped: Boolean = true)

    fun refreshAll()
    fun refreshMegingiardSyncedTheme()
    fun refreshClusterTuneInstalled()
    fun refreshPlugins(): Int

    fun queryDiagnosticStatus(): Pair<Boolean, Boolean>
    fun setStockAssistantEnabled(enabled: Boolean)
    fun reconnectAndRefresh()

    fun setNoMoreCloseBottomScreenTip(noMore: Boolean)
    fun setRememberLastTab(remember: Boolean)
    fun setRememberLastQuickTogglePage(remember: Boolean)
    fun setShowEditButton(show: Boolean)
    fun setShowTasksButton(show: Boolean)
    fun setShowSwapScreensButton(show: Boolean)
    fun setShowLedBrightnessSlider(show: Boolean)
    fun setAccurateGameFps(accurate: Boolean)
    fun setCpuFreqScalingMode(enabled: Boolean)
    fun setTempFahrenheit(fahrenheit: Boolean)
    fun setScreenshotTargetMode(mode: Int)
    fun setScreenshotCombineBoth(combine: Boolean)
    fun setBroadcastIntentsEnabled(enabled: Boolean)
    fun setBroadcastIntentsToastEnabled(enabled: Boolean)
    fun setHardwareButtonShortPressEnabled(enabled: Boolean)
    fun setHardwareButtonLongPressEnabled(enabled: Boolean)
    fun setPromotedToManager(promoted: Boolean)

    fun moveActiveUnifiedQuickTile(
        fromActiveIndex: Int,
        toActiveIndex: Int,
        activeOrderedKeys: List<String>
    )

    fun resetQuickTilesToDefault()
    fun setThemeMode(themeId: Int)
    fun setUiLookMode(mode: Int)
    fun setRetroidReadabilityBoost(enabled: Boolean)
    fun setOverlayTransparencyPercent(percent: Int)
    fun setOverlayCardTransparencyPercent(percent: Int)
    fun setOverlayBlurPercent(percent: Int)
    fun setCustomAccentArgb(argb: Int)
    fun setInjectOsTheme(enabled: Boolean)

    fun setQuickTileEnabled(tile: QuickSettingTileId, enabled: Boolean)
    fun setPluginEnabled(packageName: String, enabled: Boolean)
    fun setPluginTileEnabled(tileKey: String, enabled: Boolean, isDarkTheme: Boolean)

    companion object {
        internal const val CALLBACK_DESCRIPTOR =
            "com.stormpanda.betterdualscreenassistant.settings.ISettingsCallback"
        internal const val TRANSACTION_ON_SNAPSHOT = IBinder.FIRST_CALL_TRANSACTION

        fun create(context: Context): SettingsBridge {
            val appCtx = context.applicationContext ?: context
            return if (BetterDualScreenApp.isSettingsProcess(appCtx)) {
                RemoteSettingsBridge(appCtx)
            } else {
                InProcessSettingsBridge(appCtx)
            }
        }
    }
}

internal class InProcessSettingsBridge(
    private val appContext: Context
) : SettingsBridge {
    private val repo = SystemSettingsRepository.getInstance(appContext).also { it.register() }
    private val pluginRegistry = PluginRegistry.getInstance(appContext)
    private val profile = DeviceProfile.current(appContext)
    private val _snapshot = MutableStateFlow(SettingsSnapshot.captureFrom(repo, pluginRegistry))
    override val snapshot: StateFlow<SettingsSnapshot> = _snapshot.asStateFlow()

    private var scope: CoroutineScope? = null
    private var collectorJob: Job? = null

    private fun refreshSnapshotNow() {
        _snapshot.value = SettingsSnapshot.captureFrom(repo, pluginRegistry)
    }

    override fun attachClient(activityToken: Int) {
        repo.register()
        refreshSnapshotNow()
        if (collectorJob?.isActive == true) return
        val newScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = newScope
        collectorJob = newScope.launch {
            combine(SettingsSnapshot.observedFlows(repo, pluginRegistry)) {
                SettingsSnapshot.captureFrom(repo, pluginRegistry)
            }.distinctUntilChanged().collect { snap ->
                _snapshot.value = snap
            }
        }
    }

    override fun detachClient(activityToken: Int) {
        collectorJob?.cancel()
        collectorJob = null
        scope?.cancel()
        scope = null
    }

    override fun setSettingsUiActive(
        activityToken: Int,
        active: Boolean,
        flushIfInactive: Boolean
    ) {
        repo.setSettingsUiActive(activityToken, active, flushIfInactive)
    }

    override fun setMainActivityStarted(
        activityToken: Int,
        started: Boolean,
        flushIfStopped: Boolean
    ) {
        repo.setMainActivityStarted(activityToken, started, flushIfStopped)
    }

    override fun refreshAll() {
        repo.refreshAll()
        refreshSnapshotNow()
    }

    override fun refreshMegingiardSyncedTheme() {
        repo.refreshMegingiardSyncedTheme()
    }

    override fun refreshClusterTuneInstalled() {
        repo.refreshClusterTuneInstalled()
        refreshSnapshotNow()
    }

    override fun refreshPlugins(): Int {
        pluginRegistry.refreshPlugins()
        refreshSnapshotNow()
        return pluginRegistry.plugins.value.size
    }

    override fun queryDiagnosticStatus(): Pair<Boolean, Boolean> {
        return PServerClient.isAvailable() to PServerClient.isStockAssistantEnabled(appContext)
    }

    override fun setStockAssistantEnabled(enabled: Boolean) {
        PServerClient.setStockAssistantEnabled(enabled, appContext)
        refreshSnapshotNow()
    }

    override fun reconnectAndRefresh() {
        PrivilegedBridge.ensureInitialized(appContext)
        PServerClient.ensurePermissionsGranted(appContext)
        repo.refreshAll()
        refreshSnapshotNow()
    }

    override fun setNoMoreCloseBottomScreenTip(noMore: Boolean) {
        repo.setNoMoreCloseBottomScreenTip(noMore)
        refreshSnapshotNow()
    }

    override fun setRememberLastTab(remember: Boolean) {
        repo.setRememberLastTab(remember)
        refreshSnapshotNow()
    }

    override fun setRememberLastQuickTogglePage(remember: Boolean) {
        repo.setRememberLastQuickTogglePage(remember)
        refreshSnapshotNow()
    }

    override fun setShowEditButton(show: Boolean) {
        repo.setShowEditButton(show)
        refreshSnapshotNow()
    }

    override fun setShowTasksButton(show: Boolean) {
        repo.setShowTasksButton(show)
        refreshSnapshotNow()
    }

    override fun setShowSwapScreensButton(show: Boolean) {
        repo.setShowSwapScreensButton(show)
        refreshSnapshotNow()
    }

    override fun setShowLedBrightnessSlider(show: Boolean) {
        repo.setShowLedBrightnessSlider(show)
        refreshSnapshotNow()
    }

    override fun setAccurateGameFps(accurate: Boolean) {
        repo.setAccurateGameFps(accurate)
        refreshSnapshotNow()
    }

    override fun setCpuFreqScalingMode(enabled: Boolean) {
        repo.setCpuFreqScalingMode(enabled)
        refreshSnapshotNow()
    }

    override fun setTempFahrenheit(fahrenheit: Boolean) {
        repo.setTempFahrenheit(fahrenheit)
        refreshSnapshotNow()
    }

    override fun setScreenshotTargetMode(mode: Int) {
        repo.setScreenshotTargetMode(mode)
        refreshSnapshotNow()
    }

    override fun setScreenshotCombineBoth(combine: Boolean) {
        repo.setScreenshotCombineBoth(combine)
        refreshSnapshotNow()
    }

    override fun setBroadcastIntentsEnabled(enabled: Boolean) {
        repo.setBroadcastIntentsEnabled(enabled)
        refreshSnapshotNow()
    }

    override fun setBroadcastIntentsToastEnabled(enabled: Boolean) {
        repo.setBroadcastIntentsToastEnabled(enabled)
        refreshSnapshotNow()
    }

    override fun setHardwareButtonShortPressEnabled(enabled: Boolean) {
        repo.setHardwareButtonShortPressEnabled(enabled)
        refreshSnapshotNow()
    }

    override fun setHardwareButtonLongPressEnabled(enabled: Boolean) {
        repo.setHardwareButtonLongPressEnabled(enabled)
        refreshSnapshotNow()
    }

    override fun setPromotedToManager(promoted: Boolean) {
        repo.setPromotedToManager(promoted)
        refreshSnapshotNow()
    }

    override fun moveActiveUnifiedQuickTile(
        fromActiveIndex: Int,
        toActiveIndex: Int,
        activeOrderedKeys: List<String>
    ) {
        repo.moveActiveUnifiedQuickTile(fromActiveIndex, toActiveIndex, activeOrderedKeys)
        refreshSnapshotNow()
    }

    override fun resetQuickTilesToDefault() {
        repo.resetQuickTilesToDefault()
        refreshSnapshotNow()
    }

    override fun setThemeMode(themeId: Int) {
        repo.setThemeMode(themeId)
        refreshSnapshotNow()
    }

    override fun setUiLookMode(mode: Int) {
        repo.setUiLookMode(mode)
        refreshSnapshotNow()
    }

    override fun setRetroidReadabilityBoost(enabled: Boolean) {
        repo.setRetroidReadabilityBoost(enabled)
        refreshSnapshotNow()
    }

    override fun setOverlayTransparencyPercent(percent: Int) {
        repo.setOverlayTransparencyPercent(percent)
        refreshSnapshotNow()
    }

    override fun setOverlayCardTransparencyPercent(percent: Int) {
        repo.setOverlayCardTransparencyPercent(percent)
        refreshSnapshotNow()
    }

    override fun setOverlayBlurPercent(percent: Int) {
        repo.setOverlayBlurPercent(percent)
        refreshSnapshotNow()
    }

    override fun setCustomAccentArgb(argb: Int) {
        repo.setCustomAccentArgb(argb)
        refreshSnapshotNow()
    }

    override fun setInjectOsTheme(enabled: Boolean) {
        repo.setInjectOsTheme(enabled)
        refreshSnapshotNow()
    }

    override fun setQuickTileEnabled(tile: QuickSettingTileId, enabled: Boolean) {
        val activePluginCount = pluginRegistry.activePluginTilesMap(profile).size
        repo.setQuickTileEnabled(tile, enabled, activePluginCount)
        refreshSnapshotNow()
    }

    override fun setPluginEnabled(packageName: String, enabled: Boolean) {
        pluginRegistry.setPluginEnabled(packageName, enabled)
        val activePluginCount = pluginRegistry.activePluginTilesMap(profile).size
        repo.ensureAtLeastOneTileEnabled(activePluginCount)
        refreshSnapshotNow()
    }

    override fun setPluginTileEnabled(tileKey: String, enabled: Boolean, isDarkTheme: Boolean) {
        if (pluginRegistry.setPluginTileEnabled(tileKey, enabled, isDarkTheme = isDarkTheme) &&
            enabled
        ) {
            repo.ensureQuickTileKeyInOrder(tileKey)
        }
        val activePluginCount = pluginRegistry.activePluginTilesMap(profile).size
        repo.ensureAtLeastOneTileEnabled(activePluginCount)
        refreshSnapshotNow()
    }
}

internal class RemoteSettingsBridge(
    private val appContext: Context
) : SettingsBridge {
    private val _snapshot = MutableStateFlow(SettingsSnapshot())
    override val snapshot: StateFlow<SettingsSnapshot> = _snapshot.asStateFlow()

    private val callbackBinder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == SettingsBridge.TRANSACTION_ON_SNAPSHOT) {
                data.enforceInterface(SettingsBridge.CALLBACK_DESCRIPTOR)
                val bundle = data.readBundle(SettingsBridge::class.java.classLoader)
                if (bundle != null) {
                    _snapshot.value = SettingsSnapshot.fromBundle(bundle)
                }
                reply?.writeNoException()
                return true
            }
            return super.onTransact(code, data, reply, flags)
        }
    }

    private fun callProvider(method: String, extras: Bundle? = null): Bundle? {
        return try {
            val result = appContext.contentResolver.call(
                SettingsBridgeProvider.URI,
                method,
                null,
                extras
            )
            if (result != null && result.containsKey("snap_theme_mode")) {
                _snapshot.value = SettingsSnapshot.fromBundle(result)
            }
            result
        } catch (_: Throwable) {
            null
        }
    }

    override fun attachClient(activityToken: Int) {
        callProvider(
            SettingsBridgeProvider.METHOD_SUBSCRIBE,
            Bundle().apply {
                putInt(SettingsBridgeProvider.EXTRA_ACTIVITY_TOKEN, activityToken)
                putBinder(SettingsBridgeProvider.EXTRA_CALLBACK_BINDER, callbackBinder)
            }
        )
    }

    override fun detachClient(activityToken: Int) {
        callProvider(
            SettingsBridgeProvider.METHOD_UNSUBSCRIBE,
            Bundle().apply {
                putInt(SettingsBridgeProvider.EXTRA_ACTIVITY_TOKEN, activityToken)
                putBinder(SettingsBridgeProvider.EXTRA_CALLBACK_BINDER, callbackBinder)
            }
        )
    }

    override fun setSettingsUiActive(
        activityToken: Int,
        active: Boolean,
        flushIfInactive: Boolean
    ) {
        callProvider(
            SettingsBridgeProvider.METHOD_SET_SETTINGS_UI_ACTIVE,
            Bundle().apply {
                putInt(SettingsBridgeProvider.EXTRA_ACTIVITY_TOKEN, activityToken)
                putBoolean(SettingsBridgeProvider.EXTRA_BOOL, active)
                putBoolean(SettingsBridgeProvider.EXTRA_FLUSH, flushIfInactive)
            }
        )
    }

    override fun setMainActivityStarted(
        activityToken: Int,
        started: Boolean,
        flushIfStopped: Boolean
    ) {
        callProvider(
            SettingsBridgeProvider.METHOD_SET_MAIN_ACTIVITY_STARTED,
            Bundle().apply {
                putInt(SettingsBridgeProvider.EXTRA_ACTIVITY_TOKEN, activityToken)
                putBoolean(SettingsBridgeProvider.EXTRA_BOOL, started)
                putBoolean(SettingsBridgeProvider.EXTRA_FLUSH, flushIfStopped)
            }
        )
    }

    override fun refreshAll() {
        callProvider(SettingsBridgeProvider.METHOD_REFRESH_ALL)
    }

    override fun refreshMegingiardSyncedTheme() {
        callProvider(SettingsBridgeProvider.METHOD_REFRESH_MEGINGIARD_THEME)
    }

    override fun refreshClusterTuneInstalled() {
        callProvider(SettingsBridgeProvider.METHOD_REFRESH_CLUSTER_TUNE)
    }

    override fun refreshPlugins(): Int {
        val res = callProvider(SettingsBridgeProvider.METHOD_REFRESH_PLUGINS)
        return res?.getInt(
            SettingsBridgeProvider.EXTRA_PLUGIN_COUNT,
            _snapshot.value.registeredPlugins.size
        ) ?: _snapshot.value.registeredPlugins.size
    }

    override fun queryDiagnosticStatus(): Pair<Boolean, Boolean> {
        val res = callProvider(SettingsBridgeProvider.METHOD_QUERY_DIAGNOSTIC_STATUS)
        val pAvail = res?.getBoolean(SettingsBridgeProvider.EXTRA_PSERVER_AVAILABLE, false) ?: false
        val stockEnabled = res?.getBoolean(SettingsBridgeProvider.EXTRA_STOCK_ENABLED, false) ?: false
        return pAvail to stockEnabled
    }

    override fun setStockAssistantEnabled(enabled: Boolean) {
        callProvider(
            SettingsBridgeProvider.METHOD_SET_STOCK_ENABLED,
            Bundle().apply { putBoolean(SettingsBridgeProvider.EXTRA_BOOL, enabled) }
        )
    }

    override fun reconnectAndRefresh() {
        callProvider(SettingsBridgeProvider.METHOD_RECONNECT_AND_REFRESH)
    }

    override fun setNoMoreCloseBottomScreenTip(noMore: Boolean) {
        callBoolMutator(SettingsBridgeProvider.METHOD_SET_NO_MORE_CLOSE_TIP, noMore)
    }

    override fun setRememberLastTab(remember: Boolean) {
        callBoolMutator(SettingsBridgeProvider.METHOD_SET_REMEMBER_LAST_TAB, remember)
    }

    override fun setRememberLastQuickTogglePage(remember: Boolean) {
        callBoolMutator(SettingsBridgeProvider.METHOD_SET_REMEMBER_LAST_QT_PAGE, remember)
    }

    override fun setShowEditButton(show: Boolean) {
        callBoolMutator(SettingsBridgeProvider.METHOD_SET_SHOW_EDIT_BUTTON, show)
    }

    override fun setShowTasksButton(show: Boolean) {
        callBoolMutator(SettingsBridgeProvider.METHOD_SET_SHOW_TASKS_BUTTON, show)
    }

    override fun setShowSwapScreensButton(show: Boolean) {
        callBoolMutator(SettingsBridgeProvider.METHOD_SET_SHOW_SWAP_SCREENS_BUTTON, show)
    }

    override fun setShowLedBrightnessSlider(show: Boolean) {
        callBoolMutator(SettingsBridgeProvider.METHOD_SET_SHOW_LED_SLIDER, show)
    }

    override fun setAccurateGameFps(accurate: Boolean) {
        callBoolMutator(SettingsBridgeProvider.METHOD_SET_ACCURATE_GAME_FPS, accurate)
    }

    override fun setCpuFreqScalingMode(enabled: Boolean) {
        callBoolMutator(SettingsBridgeProvider.METHOD_SET_CPU_FREQ_SCALING, enabled)
    }

    override fun setTempFahrenheit(fahrenheit: Boolean) {
        callBoolMutator(SettingsBridgeProvider.METHOD_SET_TEMP_FAHRENHEIT, fahrenheit)
    }

    override fun setScreenshotTargetMode(mode: Int) {
        callIntMutator(SettingsBridgeProvider.METHOD_SET_SCREENSHOT_TARGET_MODE, mode)
    }

    override fun setScreenshotCombineBoth(combine: Boolean) {
        callBoolMutator(SettingsBridgeProvider.METHOD_SET_SCREENSHOT_COMBINE_BOTH, combine)
    }

    override fun setBroadcastIntentsEnabled(enabled: Boolean) {
        callBoolMutator(SettingsBridgeProvider.METHOD_SET_BROADCAST_INTENTS_ENABLED, enabled)
    }

    override fun setBroadcastIntentsToastEnabled(enabled: Boolean) {
        callBoolMutator(SettingsBridgeProvider.METHOD_SET_BROADCAST_INTENTS_TOAST_ENABLED, enabled)
    }

    override fun setHardwareButtonShortPressEnabled(enabled: Boolean) {
        callBoolMutator(SettingsBridgeProvider.METHOD_SET_HW_SHORT_PRESS_ENABLED, enabled)
    }

    override fun setHardwareButtonLongPressEnabled(enabled: Boolean) {
        callBoolMutator(SettingsBridgeProvider.METHOD_SET_HW_LONG_PRESS_ENABLED, enabled)
    }

    override fun setPromotedToManager(promoted: Boolean) {
        callBoolMutator(SettingsBridgeProvider.METHOD_SET_PROMOTED_TO_MANAGER, promoted)
    }

    override fun moveActiveUnifiedQuickTile(
        fromActiveIndex: Int,
        toActiveIndex: Int,
        activeOrderedKeys: List<String>
    ) {
        callProvider(
            SettingsBridgeProvider.METHOD_MOVE_ACTIVE_UNIFIED_TILE,
            Bundle().apply {
                putInt(SettingsBridgeProvider.EXTRA_FROM_INDEX, fromActiveIndex)
                putInt(SettingsBridgeProvider.EXTRA_TO_INDEX, toActiveIndex)
                putStringArrayList(SettingsBridgeProvider.EXTRA_KEY_LIST, ArrayList(activeOrderedKeys))
            }
        )
    }

    override fun resetQuickTilesToDefault() {
        callProvider(SettingsBridgeProvider.METHOD_RESET_QUICK_TILES)
    }

    override fun setThemeMode(themeId: Int) {
        callIntMutator(SettingsBridgeProvider.METHOD_SET_THEME_MODE, themeId)
    }

    override fun setUiLookMode(mode: Int) {
        callIntMutator(SettingsBridgeProvider.METHOD_SET_UI_LOOK_MODE, mode)
    }

    override fun setRetroidReadabilityBoost(enabled: Boolean) {
        callBoolMutator(SettingsBridgeProvider.METHOD_SET_RETROID_READABILITY_BOOST, enabled)
    }

    override fun setOverlayTransparencyPercent(percent: Int) {
        callIntMutator(SettingsBridgeProvider.METHOD_SET_OVERLAY_TRANSPARENCY, percent)
    }

    override fun setOverlayCardTransparencyPercent(percent: Int) {
        callIntMutator(SettingsBridgeProvider.METHOD_SET_OVERLAY_CARD_TRANSPARENCY, percent)
    }

    override fun setOverlayBlurPercent(percent: Int) {
        callIntMutator(SettingsBridgeProvider.METHOD_SET_OVERLAY_BLUR, percent)
    }

    override fun setCustomAccentArgb(argb: Int) {
        callIntMutator(SettingsBridgeProvider.METHOD_SET_CUSTOM_ACCENT_ARGB, argb)
    }

    override fun setInjectOsTheme(enabled: Boolean) {
        callBoolMutator(SettingsBridgeProvider.METHOD_SET_INJECT_OS_THEME, enabled)
    }

    override fun setQuickTileEnabled(tile: QuickSettingTileId, enabled: Boolean) {
        callProvider(
            SettingsBridgeProvider.METHOD_SET_QUICK_TILE_ENABLED,
            Bundle().apply {
                putString(SettingsBridgeProvider.EXTRA_KEY, tile.key)
                putBoolean(SettingsBridgeProvider.EXTRA_BOOL, enabled)
            }
        )
    }

    override fun setPluginEnabled(packageName: String, enabled: Boolean) {
        callProvider(
            SettingsBridgeProvider.METHOD_SET_PLUGIN_ENABLED,
            Bundle().apply {
                putString(SettingsBridgeProvider.EXTRA_KEY, packageName)
                putBoolean(SettingsBridgeProvider.EXTRA_BOOL, enabled)
            }
        )
    }

    override fun setPluginTileEnabled(tileKey: String, enabled: Boolean, isDarkTheme: Boolean) {
        callProvider(
            SettingsBridgeProvider.METHOD_SET_PLUGIN_TILE_ENABLED,
            Bundle().apply {
                putString(SettingsBridgeProvider.EXTRA_KEY, tileKey)
                putBoolean(SettingsBridgeProvider.EXTRA_BOOL, enabled)
                putBoolean(SettingsBridgeProvider.EXTRA_IS_DARK_THEME, isDarkTheme)
            }
        )
    }

    private fun callBoolMutator(method: String, value: Boolean) {
        callProvider(method, Bundle().apply { putBoolean(SettingsBridgeProvider.EXTRA_BOOL, value) })
    }

    private fun callIntMutator(method: String, value: Int) {
        callProvider(method, Bundle().apply { putInt(SettingsBridgeProvider.EXTRA_INT, value) })
    }
}
