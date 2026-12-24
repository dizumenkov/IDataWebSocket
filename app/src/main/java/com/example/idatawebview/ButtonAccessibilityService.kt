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

    override fun onCreate() {
        super.onCreate()
        android.util.Log.i("MyaskoButtons", "onCreate")
    }

    override fun onServiceConnected() {
        android.util.Log.i("MyaskoButtons", "onServiceConnected")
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

    override fun onInterrupt() {
        android.util.Log.i("MyaskoButtons", "onInterrupt")
    }
    override fun onUnbind(intent: Intent?): Boolean {
        android.util.Log.i("MyaskoButtons", "onUnbind")
        ButtonDispatcher.setConnected(false)
        return super.onUnbind(intent)
    }
    override fun onDestroy() {
        android.util.Log.i("MyaskoButtons", "onDestroy")
        ButtonDispatcher.setConnected(false)
        super.onDestroy()
    }
}
