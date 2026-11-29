package com.stormpanda.betterdualscreenassistant

import android.app.Application
import android.content.ComponentCallbacks2
import com.stormpanda.betterdualscreenassistant.plugin.PluginIconLoader
import com.stormpanda.betterdualscreenassistant.privileged.PrivilegedBridge
import com.stormpanda.betterdualscreenassistant.service.AssistantForegroundService

class BetterDualScreenApp : Application() {
    override fun onCreate() {
        super.onCreate()
        PrivilegedBridge.ensureInitialized(this)
        AssistantForegroundService.startService(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
        ) {
            PluginIconLoader.clearCache()
        }
    }
}
