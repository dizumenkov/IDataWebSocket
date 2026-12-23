package com.example.idatawebview

import android.view.InputDevice
import android.view.KeyEvent

internal object ButtonGroups {
    fun group(key: Int): String? = when (key) {
        in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> "function"
        KeyEvent.KEYCODE_PROG_RED, KeyEvent.KEYCODE_PROG_GREEN,
        KeyEvent.KEYCODE_PROG_YELLOW, KeyEvent.KEYCODE_PROG_BLUE -> "programmable"
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> "navigation"
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER -> "confirmation"
        KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN -> "volume"
        else -> null
    }
    fun hardwareKeyboard(): Boolean = try {
        InputDevice.getDeviceIds().any { id ->
            val device = InputDevice.getDevice(id)
            device != null && !device.isVirtual && (
                device.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC ||
                device.hasKeys(KeyEvent.KEYCODE_F1, KeyEvent.KEYCODE_F2, KeyEvent.KEYCODE_PROG_RED,
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_CENTER).any { it })
        }
    } catch (_: RuntimeException) { false }

    fun event(key: KeyEvent): ButtonEvent? {
        val group = group(key.keyCode) ?: return null
        if (!key.hasNoModifiers()) return null
        val device = key.device ?: return null
        if (device.isVirtual || (!device.supportsSource(InputDevice.SOURCE_KEYBOARD) &&
                !device.supportsSource(InputDevice.SOURCE_DPAD))) return null
        val action = when (key.action) {
            KeyEvent.ACTION_DOWN -> "down"
            KeyEvent.ACTION_UP -> "up"
            else -> return null
        }
        return ButtonEvent(group, key.keyCode, KeyEvent.keyCodeToString(key.keyCode),
            key.scanCode, action, key.repeatCount, System.currentTimeMillis())
    }
}
