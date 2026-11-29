# Preserve line numbers for crash diagnostics (R8 retrace) while hiding original source filenames
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Keep PrivilegedHelperMain entry point launched via app_process
-keep class com.stormpanda.betterdualscreenassistant.privileged.PrivilegedHelperMain {
    public static void main(java.lang.String[]);
    *;
}
-keep class com.stormpanda.betterdualscreenassistant.privileged.PrivilegedHelperMain$* { *; }
-keep class com.stormpanda.betterdualscreenassistant.privileged.ScreenRecorderEngine { *; }
-keep class com.stormpanda.betterdualscreenassistant.privileged.ScreenRecorderEngine$* { *; }

# Keep component class names targeted explicitly via shell `am start` / `content call`
# and `Intent.setClassName` from PrivilegedHelperMain's persistent supervisor
-keepnames class com.stormpanda.betterdualscreenassistant.MainActivity
-keepnames class com.stormpanda.betterdualscreenassistant.privileged.PrivilegedBinderProvider
-keepnames class com.stormpanda.betterdualscreenassistant.settings.SettingsBridgeProvider
-keepnames class com.stormpanda.betterdualscreenassistant.service.AssistantForegroundService
