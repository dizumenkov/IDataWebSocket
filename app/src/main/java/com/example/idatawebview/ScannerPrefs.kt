package com.example.idatawebview

import android.content.Context

class ScannerPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("scanner_settings", Context.MODE_PRIVATE)

    @Synchronized fun config(): ScannerConfig = ScannerConfig(
        prefs.getString("action", "") ?: "",
        prefs.getString("extra", "") ?: "",
        prefs.getInt("ws_port", 8765)
    )
    val enabled: Boolean get() = prefs.getBoolean("enabled", false)

    @Synchronized fun saveConfig(config: ScannerConfig, enabled: Boolean) {
        check(config.isValid)
        check(prefs.edit().putString("action", config.action)
            .putString("extra", config.extra).putInt("ws_port", config.port)
            .putBoolean("enabled", enabled).commit()) { "Не удалось сохранить настройки." }
    }
    internal fun cameraOptions() = CameraOptions(
        prefs.getBoolean("camera_auto_launch", false),
        prefs.getBoolean("camera_beep", true),
        prefs.getInt("camera_timeout_seconds", 60).coerceIn(5, 120)
    )
    @Synchronized internal fun saveCameraOptions(options: CameraOptions) {
        check(options.isValid)
        check(prefs.edit().putBoolean("camera_auto_launch", options.autoLaunch)
            .putBoolean("camera_beep", options.beep)
            .putInt("camera_timeout_seconds", options.timeoutSeconds).commit()) {
            "Не удалось сохранить настройки камеры."
        }
    }
    @Synchronized internal fun buttonOptions(): ButtonOptions {
        val defaults = ButtonPolicy.defaults
        return ButtonOptions(
            enabled = prefs.getBoolean("buttons_enabled", false),
            automatic = prefs.getBoolean("buttons_auto", false),
            allowBlock = prefs.getBoolean("buttons_block", false),
            profile = ButtonPolicy.groups.associateWith { group ->
                prefs.getString("buttons_mode_$group", defaults[group])?.takeIf { it in ButtonPolicy.modes } ?: "off"
            },
            allowedPackages = prefs.getStringSet("buttons_packages", setOf("com.android.chrome"))?.toSet() ?: emptySet()
        )
    }
    @Synchronized internal fun saveButtonOptions(options: ButtonOptions) {
        val edit = prefs.edit().putBoolean("buttons_enabled", options.enabled)
            .putBoolean("buttons_auto", options.automatic).putBoolean("buttons_block", options.allowBlock)
            .putStringSet("buttons_packages", options.allowedPackages)
        ButtonPolicy.groups.forEach { group -> edit.putString("buttons_mode_$group",
            options.profile[group]?.takeIf { it in ButtonPolicy.modes } ?: "off") }
        check(edit.commit()) { "Не удалось сохранить настройки кнопок." }
    }
    fun setEnabled(enabled: Boolean) {
        check(prefs.edit().putBoolean("enabled", enabled).commit()) {
            "Не удалось сохранить состояние приёма."
        }
    }
}
