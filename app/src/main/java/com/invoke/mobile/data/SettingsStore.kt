package com.invoke.mobile.data

import android.content.Context

enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class AppLanguage { SYSTEM, ENGLISH, ARABIC }

/** Non-sensitive preferences. */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("invoke_mobile_settings", Context.MODE_PRIVATE)

    var theme: ThemeMode
        get() = runCatching { ThemeMode.valueOf(prefs.getString("theme", "SYSTEM")!!) }.getOrDefault(ThemeMode.SYSTEM)
        set(value) = prefs.edit().putString("theme", value.name).apply()

    var dynamicColor: Boolean
        get() = prefs.getBoolean("dynamic_color", true)
        set(value) = prefs.edit().putBoolean("dynamic_color", value).apply()

    var language: AppLanguage
        get() = runCatching { AppLanguage.valueOf(prefs.getString("language", "SYSTEM")!!) }.getOrDefault(AppLanguage.SYSTEM)
        set(value) = prefs.edit().putString("language", value.name).apply()

    var autoSwitch: Boolean
        get() = prefs.getBoolean("auto_switch", true)
        set(value) = prefs.edit().putBoolean("auto_switch", value).apply()

    var webViewZoom: Boolean
        get() = prefs.getBoolean("webview_zoom", false)
        set(value) = prefs.edit().putBoolean("webview_zoom", value).apply()

    var desktopWidth: Boolean
        get() = prefs.getBoolean("desktop_width", false)
        set(value) = prefs.edit().putBoolean("desktop_width", value).apply()

    var landscape: Boolean
        get() = prefs.getBoolean("landscape", false)
        set(value) = prefs.edit().putBoolean("landscape", value).apply()

    var keepScreenOn: Boolean
        get() = prefs.getBoolean("keep_screen_on", false)
        set(value) = prefs.edit().putBoolean("keep_screen_on", value).apply()

    var biometricLock: Boolean
        get() = prefs.getBoolean("biometric_lock", false)
        set(value) = prefs.edit().putBoolean("biometric_lock", value).apply()

    var generationNotifications: Boolean
        get() = prefs.getBoolean("generation_notifications", true)
        set(value) = prefs.edit().putBoolean("generation_notifications", value).apply()

    var backgroundMonitor: Boolean
        get() = prefs.getBoolean("background_monitor", false)
        set(value) = prefs.edit().putBoolean("background_monitor", value).apply()
}
