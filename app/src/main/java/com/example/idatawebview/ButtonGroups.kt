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
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9, in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> "numeric"
        KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_FORWARD_DEL -> "editing"
        in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> "alphabetic"
        KeyEvent.KEYCODE_FUNCTION, KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT,
        KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT, KeyEvent.KEYCODE_CTRL_LEFT,
        KeyEvent.KEYCODE_CTRL_RIGHT, KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_META_RIGHT,
        KeyEvent.KEYCODE_CAPS_LOCK, KeyEvent.KEYCODE_NUM_LOCK -> "modifiers"
        KeyEvent.KEYCODE_STAR, KeyEvent.KEYCODE_POUND, KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_MINUS,
        KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_COMMA, KeyEvent.KEYCODE_PERIOD, KeyEvent.KEYCODE_SLASH,
        KeyEvent.KEYCODE_BACKSLASH, KeyEvent.KEYCODE_SEMICOLON, KeyEvent.KEYCODE_APOSTROPHE,
        KeyEvent.KEYCODE_GRAVE, KeyEvent.KEYCODE_LEFT_BRACKET, KeyEvent.KEYCODE_RIGHT_BRACKET,
        KeyEvent.KEYCODE_AT, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_NUMPAD_DIVIDE,
        KeyEvent.KEYCODE_NUMPAD_MULTIPLY, KeyEvent.KEYCODE_NUMPAD_SUBTRACT, KeyEvent.KEYCODE_NUMPAD_ADD,
        KeyEvent.KEYCODE_NUMPAD_DOT, KeyEvent.KEYCODE_NUMPAD_COMMA, KeyEvent.KEYCODE_NUMPAD_EQUALS,
        KeyEvent.KEYCODE_NUMPAD_LEFT_PAREN, KeyEvent.KEYCODE_NUMPAD_RIGHT_PAREN -> "symbols"
        KeyEvent.KEYCODE_NUMPAD_ENTER -> "confirmation"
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
