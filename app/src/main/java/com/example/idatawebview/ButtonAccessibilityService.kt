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
    private var foregroundPackage: String? = null
    private var passwordFocused = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        foregroundPackage = null
        passwordFocused = false
        ButtonDispatcher.setConnected(true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                foregroundPackage = event.packageName?.toString()
                passwordFocused = event.isPassword
            }
            AccessibilityEvent.TYPE_VIEW_FOCUSED -> {
                // Only use package/boolean metadata, never event.text or event.source.
                if (event.packageName?.toString() == foregroundPackage) passwordFocused = event.isPassword
                else foregroundPackage = null
            }
        }
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (!ButtonDispatcher.connected) return false
        val button = ButtonGroups.event(event) ?: return false
        val pkg = foregroundPackage ?: return false
        val options = app.buttonOptions()
        if (!options.enabled || passwordFocused || pkg !in options.allowedPackages) return false
        if (getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false ||
            getSystemService(PowerManager::class.java)?.isInteractive != true) return false
        // true only when the current lease permits block and WS accepted this event.
        return ButtonDispatcher.dispatch(button)
    }

    override fun onInterrupt() { foregroundPackage = null; passwordFocused = false }
    override fun onUnbind(intent: Intent?): Boolean {
        foregroundPackage = null
        ButtonDispatcher.setConnected(false)
        return super.onUnbind(intent)
    }
    override fun onDestroy() {
        foregroundPackage = null
        ButtonDispatcher.setConnected(false)
        super.onDestroy()
    }
}
