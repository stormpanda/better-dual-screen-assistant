package com.stormpanda.betterdualscreenassistant.settings

import android.content.ComponentName
import android.content.Context
import android.os.IBinder
import androidx.test.core.app.ApplicationProvider
import com.stormpanda.betterdualscreenassistant.BetterDualScreenApp
import com.stormpanda.betterdualscreenassistant.plugin.BdsaPluginContract
import com.stormpanda.betterdualscreenassistant.plugin.PluginRegistry
import com.stormpanda.betterdualscreenassistant.plugin.PluginTileDefinition
import com.stormpanda.betterdualscreenassistant.plugin.RegisteredPlugin
import com.stormpanda.betterdualscreenassistant.privileged.PrivilegedBridge
import com.stormpanda.betterdualscreenassistant.system.DeviceProfile
import com.stormpanda.betterdualscreenassistant.system.QuickSettingTileId
import com.stormpanda.betterdualscreenassistant.system.SystemSettingsRepository
import com.stormpanda.betterdualscreenassistant.ui.theme.AppThemeOption
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class SettingsBridgeTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        BetterDualScreenApp.processNameOverride = null
        PrivilegedBridge.resetForTesting()
        PluginRegistry.resetForTesting()
        DeviceProfile.testOverride = null
        DeviceProfile.resetCacheForTesting()
        context = ApplicationProvider.getApplicationContext()
        listOf(SystemSettingsRepository.PREFS_NAME, PluginRegistry.PREFS_NAME).forEach { name ->
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
            context.createDeviceProtectedStorageContext()
                ?.getSharedPreferences(name, Context.MODE_PRIVATE)
                ?.edit()
                ?.clear()
                ?.commit()
        }
    }

    @After
    fun tearDown() {
        BetterDualScreenApp.processNameOverride = null
        PrivilegedBridge.resetForTesting()
        PluginRegistry.resetForTesting()
        DeviceProfile.testOverride = null
        DeviceProfile.resetCacheForTesting()
        unmockkAll()
    }

    @Test
    fun `SettingsSnapshot bundle round-trip preserves all settings and plugins`() {
        val plugin = RegisteredPlugin(
            packageName = "com.example.plugin",
            appName = "Example Plugin",
            versionName = "1.2.3",
            versionCode = 42L,
            author = "StormPanda",
            description = "Test plugin",
            apiVersion = BdsaPluginContract.API_VERSION,
            isPluginEnabled = false,
            settingsActivity = ComponentName("com.example.plugin", "com.example.plugin.Settings"),
            receiverComponent = ComponentName("com.example.plugin", "com.example.plugin.Receiver"),
            tiles = listOf(
                PluginTileDefinition(
                    packageName = "com.example.plugin",
                    tileId = "tile_a",
                    receiverComponent = ComponentName("com.example.plugin", "com.example.plugin.Receiver"),
                    title = "Tile A",
                    gridTitle = "Tile\nA",
                    description = "Desc A",
                    iconResId = 101,
                    pixelIconResId = 202,
                    supportsLongPress = true,
                    dismissOnClick = true,
                    dismissOnLongClick = false,
                    supportedDevices = setOf(BdsaPluginContract.DEVICE_AYN_THOR),
                    refreshIntervalMs = 5_000L
                )
            )
        )
        val original = SettingsSnapshot(
            themeMode = AppThemeOption.VALHALLA.id,
            uiLookMode = 2,
            retroidReadabilityBoost = false,
            overlayTransparencyPercent = 45,
            overlayCardTransparencyPercent = 30,
            overlayBlurPercent = 65,
            customAccentArgb = 0xFF112233.toInt(),
            injectOsTheme = true,
            syncedMegingiardOption = AppThemeOption.AURORA,
            syncedMegingiardAccentArgb = 0xFF445566.toInt(),
            showCloseBottomScreenTip = false,
            rememberLastTab = false,
            rememberLastQuickTogglePage = false,
            showLedBrightnessSlider = false,
            showSwapScreensButton = false,
            showEditButton = false,
            showTasksButton = false,
            accurateGameFps = false,
            cpuFreqScalingMode = true,
            tempFahrenheit = true,
            screenshotTargetMode = SystemSettingsRepository.SCREENSHOT_TARGET_BOTH,
            screenshotCombineBoth = true,
            broadcastIntentsEnabled = true,
            broadcastIntentsToastEnabled = false,
            hardwareButtonShortPressEnabled = false,
            hardwareButtonLongPressEnabled = false,
            promotedToManager = true,
            isMegingiardProviderAvailable = true,
            isClusterTuneInstalled = true,
            quickTileOrder = listOf(QuickSettingTileId.SCREENSHOT, QuickSettingTileId.WIFI),
            unifiedQuickTileOrder = listOf(
                QuickSettingTileId.SCREENSHOT.key,
                "plugin:com.example.plugin:tile_a",
                QuickSettingTileId.WIFI.key
            ),
            disabledQuickTiles = setOf(QuickSettingTileId.WIFI),
            registeredPlugins = listOf(plugin),
            enabledPluginTileKeys = setOf("plugin:com.example.plugin:tile_a"),
            helperConnected = true
        )

        val restored = SettingsSnapshot.fromBundle(original.toBundle())
        assertEquals(original, restored)
    }

    @Test
    fun `RemoteSettingsBridge mutates main-process repo via SettingsBridgeProvider and receives push updates`() {
        val provider = Robolectric.buildContentProvider(SettingsBridgeProvider::class.java)
            .create()
            .get()
        ShadowContentResolver.registerProviderInternal(SettingsBridgeProvider.AUTHORITY, provider)

        val repo = SystemSettingsRepository.getInstance(context).also { it.register() }
        val bridge = RemoteSettingsBridge(context)
        val token = 9876
        bridge.attachClient(token)

        bridge.setTempFahrenheit(true)
        bridge.setThemeMode(AppThemeOption.AURORA.id)
        bridge.setRememberLastTab(false)
        bridge.setScreenshotCombineBoth(true)
        bridge.setBroadcastIntentsEnabled(true)
        bridge.setBroadcastIntentsToastEnabled(false)
        bridge.setHardwareButtonShortPressEnabled(false)
        bridge.setHardwareButtonLongPressEnabled(false)
        bridge.setOverlayTransparencyPercent(50)
        bridge.setOverlayCardTransparencyPercent(35)
        bridge.setOverlayBlurPercent(75)

        assertTrue(repo.tempFahrenheit.value)
        assertEquals(AppThemeOption.AURORA.id, repo.themeMode.value)
        assertFalse(repo.rememberLastTab.value)
        assertTrue(repo.screenshotCombineBoth.value)
        assertTrue(repo.broadcastIntentsEnabled.value)
        assertFalse(repo.broadcastIntentsToastEnabled.value)
        assertFalse(repo.hardwareButtonShortPressEnabled.value)
        assertFalse(repo.hardwareButtonLongPressEnabled.value)
        assertEquals(50, repo.overlayTransparencyPercent.value)
        assertEquals(35, repo.overlayCardTransparencyPercent.value)
        assertEquals(75, repo.overlayBlurPercent.value)
        assertTrue(bridge.snapshot.value.tempFahrenheit)
        assertEquals(AppThemeOption.AURORA.id, bridge.snapshot.value.themeMode)
        assertFalse(bridge.snapshot.value.rememberLastTab)
        assertTrue(bridge.snapshot.value.screenshotCombineBoth)
        assertTrue(bridge.snapshot.value.broadcastIntentsEnabled)
        assertFalse(bridge.snapshot.value.broadcastIntentsToastEnabled)
        assertFalse(bridge.snapshot.value.hardwareButtonShortPressEnabled)
        assertFalse(bridge.snapshot.value.hardwareButtonLongPressEnabled)
        assertEquals(50, bridge.snapshot.value.overlayTransparencyPercent)
        assertEquals(35, bridge.snapshot.value.overlayCardTransparencyPercent)
        assertEquals(75, bridge.snapshot.value.overlayBlurPercent)

        // Mutations originating directly in the main-process repo push to the remote subscriber
        repo.setShowEditButton(false)
        ShadowLooper.idleMainLooper()
        assertFalse(bridge.snapshot.value.showEditButton)

        bridge.detachClient(token)
        repo.unregister()
    }

    @Test
    fun `SettingsBridgeProvider binderDied flushes deferred UI and started flags`() {
        val provider = Robolectric.buildContentProvider(SettingsBridgeProvider::class.java)
            .create()
            .get()
        ShadowContentResolver.registerProviderInternal(SettingsBridgeProvider.AUTHORITY, provider)

        val repo = SystemSettingsRepository.getInstance(context).also { it.register() }
        var deathRecipient: IBinder.DeathRecipient? = null
        val mockCallback = mockk<IBinder>(relaxed = true)
        every { mockCallback.isBinderAlive } returns true
        every { mockCallback.linkToDeath(any(), any()) } answers {
            deathRecipient = firstArg()
        }

        val token = 5555
        val remoteBridge = RemoteSettingsBridge(context)
        val subscribeBundle = android.os.Bundle().apply {
            putInt(SettingsBridgeProvider.EXTRA_ACTIVITY_TOKEN, token)
            putBinder(SettingsBridgeProvider.EXTRA_CALLBACK_BINDER, mockCallback)
        }
        provider.call(SettingsBridgeProvider.METHOD_SUBSCRIBE, null, subscribeBundle)
        remoteBridge.setSettingsUiActive(token, active = true)
        remoteBridge.setMainActivityStarted(token, started = true)
        repo.setPromotedToManager(true)

        val startedTokensField = SystemSettingsRepository::class.java
            .getDeclaredField("startedMainActivityTokens").apply { isAccessible = true }
        val pendingAliasField = SystemSettingsRepository::class.java
            .getDeclaredField("pendingDeferredLauncherAliasSync").apply { isAccessible = true }
        assertFalse((startedTokensField.get(repo) as Set<*>).isEmpty())
        assertTrue(pendingAliasField.getBoolean(repo))

        assertNotNull(deathRecipient)
        // Simulate :settings process crash -> DeathRecipient flushes UI active & started flags
        deathRecipient!!.binderDied()
        ShadowLooper.idleMainLooper()

        assertTrue((startedTokensField.get(repo) as Set<*>).isEmpty())
        assertFalse(pendingAliasField.getBoolean(repo))
        repo.unregister()
    }

    @Test
    fun `BetterDualScreenApp skips helper and service initialization in settings process`() {
        mockkObject(PrivilegedBridge)
        mockkObject(com.stormpanda.betterdualscreenassistant.service.AssistantForegroundService.Companion)
        every { PrivilegedBridge.ensureInitialized(any()) } just runs
        every {
            com.stormpanda.betterdualscreenassistant.service.AssistantForegroundService.startService(any(), any())
        } just runs

        BetterDualScreenApp.processNameOverride = "${context.packageName}:settings"
        assertTrue(BetterDualScreenApp.isSettingsProcess(context))

        val app = BetterDualScreenApp()
        val attachMethod = android.content.ContextWrapper::class.java
            .getDeclaredMethod("attachBaseContext", Context::class.java).apply { isAccessible = true }
        attachMethod.invoke(app, context)
        app.onCreate()

        verify(exactly = 0) { PrivilegedBridge.ensureInitialized(any()) }
        verify(exactly = 0) {
            com.stormpanda.betterdualscreenassistant.service.AssistantForegroundService.startService(any(), any())
        }
    }

    @Test
    fun `RemoteSettingsBridge skips eager get_snapshot IPC and lifecycle calls return empty bundles`() {
        val calledMethods = mutableListOf<String>()
        val realProvider = Robolectric.buildContentProvider(SettingsBridgeProvider::class.java)
            .create()
            .get()
        val recordingProvider = object : android.content.ContentProvider() {
            override fun onCreate(): Boolean = true
            override fun call(
                method: String,
                arg: String?,
                extras: android.os.Bundle?
            ): android.os.Bundle {
                calledMethods.add(method)
                return realProvider.call(method, arg, extras)
            }

            override fun query(
                uri: android.net.Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?
            ) = null

            override fun getType(uri: android.net.Uri) = null
            override fun insert(uri: android.net.Uri, values: android.content.ContentValues?) = null
            override fun delete(uri: android.net.Uri, selection: String?, selectionArgs: Array<out String>?) = 0
            override fun update(
                uri: android.net.Uri,
                values: android.content.ContentValues?,
                selection: String?,
                selectionArgs: Array<out String>?
            ) = 0
        }
        ShadowContentResolver.registerProviderInternal(SettingsBridgeProvider.AUTHORITY, recordingProvider)

        val repo = SystemSettingsRepository.getInstance(context).also { it.register() }
        repo.setTempFahrenheit(true)

        val bridge = RemoteSettingsBridge(context)
        assertTrue(
            "Constructing RemoteSettingsBridge should not call METHOD_GET_SNAPSHOT eagerly, got $calledMethods",
            calledMethods.isEmpty()
        )

        val token = 4321
        bridge.attachClient(token)
        assertEquals(listOf(SettingsBridgeProvider.METHOD_SUBSCRIBE), calledMethods)
        assertTrue("attachClient should populate initial snapshot from subscribe", bridge.snapshot.value.tempFahrenheit)

        val uiActiveBundle = realProvider.call(
            SettingsBridgeProvider.METHOD_SET_SETTINGS_UI_ACTIVE,
            null,
            android.os.Bundle().apply {
                putInt(SettingsBridgeProvider.EXTRA_ACTIVITY_TOKEN, token)
                putBoolean(SettingsBridgeProvider.EXTRA_BOOL, true)
            }
        )
        assertTrue("setSettingsUiActive should return empty bundle", uiActiveBundle.isEmpty)

        val startedBundle = realProvider.call(
            SettingsBridgeProvider.METHOD_SET_MAIN_ACTIVITY_STARTED,
            null,
            android.os.Bundle().apply {
                putInt(SettingsBridgeProvider.EXTRA_ACTIVITY_TOKEN, token)
                putBoolean(SettingsBridgeProvider.EXTRA_BOOL, true)
            }
        )
        assertTrue("setMainActivityStarted should return empty bundle", startedBundle.isEmpty)

        val refreshThemeBundle = realProvider.call(
            SettingsBridgeProvider.METHOD_REFRESH_MEGINGIARD_THEME,
            null,
            null
        )
        assertTrue("refreshMegingiardSyncedTheme should return empty bundle", refreshThemeBundle.isEmpty)

        // Empty plugins fast-path encodes to empty string and round-trips cleanly
        val emptyPluginsBundle = SettingsSnapshot(registeredPlugins = emptyList()).toBundle()
        assertEquals("", emptyPluginsBundle.getString("snap_registered_plugins_json"))
        assertEquals(emptyList<RegisteredPlugin>(), SettingsSnapshot.fromBundle(emptyPluginsBundle).registeredPlugins)

        // Clean up singleton repo tokens so subsequent tests start with empty started/active sets
        realProvider.call(
            SettingsBridgeProvider.METHOD_SET_SETTINGS_UI_ACTIVE,
            null,
            android.os.Bundle().apply {
                putInt(SettingsBridgeProvider.EXTRA_ACTIVITY_TOKEN, token)
                putBoolean(SettingsBridgeProvider.EXTRA_BOOL, false)
            }
        )
        realProvider.call(
            SettingsBridgeProvider.METHOD_SET_MAIN_ACTIVITY_STARTED,
            null,
            android.os.Bundle().apply {
                putInt(SettingsBridgeProvider.EXTRA_ACTIVITY_TOKEN, token)
                putBoolean(SettingsBridgeProvider.EXTRA_BOOL, false)
            }
        )

        bridge.detachClient(token)
        repo.unregister()
    }
}
