package com.example.idatawebview

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Intent
import android.os.PowerManager
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/** Explicitly enabled in Android Settings. Never reads node trees, text, or window content. */
class ButtonAccessibilityService : AccessibilityService() {
    private val app get() = application as ScannerApplication

    override fun onServiceConnected() {
        super.onServiceConnected()
        ButtonDispatcher.setConnected(true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (KeyDiagnostic.active || !ButtonDispatcher.connected) return false
        val button = ButtonGroups.event(event) ?: return false
        val options = app.buttonOptions()
        if (!options.enabled) return false
        if (getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false ||
            getSystemService(PowerManager::class.java)?.isInteractive != true) return false
        // true only when the current lease permits block and WS accepted this event.
        return ButtonDispatcher.dispatch(button)
    }

    override fun onInterrupt() = Unit
    override fun onUnbind(intent: Intent?): Boolean {
        ButtonDispatcher.setConnected(false)
        return super.onUnbind(intent)
    }
    override fun onDestroy() {
        ButtonDispatcher.setConnected(false)
        super.onDestroy()
    }
}
