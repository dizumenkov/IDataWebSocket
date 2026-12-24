package com.example.idatawebview

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.os.PowerManager
import android.provider.Settings
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.app.NotificationCompat
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.Executors

class ScannerApplication : Application() {
    // RAM queue, socket delivery and configuration writes are serialized.
    val io = Executors.newSingleThreadScheduledExecutor()
    val main = Handler(Looper.getMainLooper())
    val prefs by lazy { ScannerPrefs(this) }
    val queue by lazy { ScanQueue() }
    internal val cameraRequests = CameraRequests()
    internal fun buttonOptions() = prefs.buttonOptions()
    // Legacy protocol field means actual connection, not the system setting.
    internal fun buttonsPermissionGranted() = ButtonDispatcher.connected
    internal fun buttonsAccessibilityEnabled(): Boolean {
        val component = android.content.ComponentName(this, ButtonAccessibilityService::class.java)
        return Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty().split(':').any { android.content.ComponentName.unflattenFromString(it) == component }
    }
    internal fun hardwareKeyboard() = ButtonGroups.hardwareKeyboard()
    internal fun attachButtonServer(server: LocalScannerServer) = ButtonDispatcher.attach(server)
    internal fun detachButtonServer(server: LocalScannerServer) = ButtonDispatcher.detach(server)
    fun cameraAvailable() = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

    fun cameraPermissionGranted() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    fun overlayPermissionGranted() = Settings.canDrawOverlays(this)
    fun cameraAutoLaunchReady() = cameraAvailable() && prefs.cameraOptions().autoLaunch &&
        cameraPermissionGranted() && overlayPermissionGranted()

    /** Called on main for a newly accepted request only. The FGS never accesses camera frames. */
    fun startCameraRequest(id: String) {
        val state = cameraRequests.get(id)
        if (state.status != "awaiting_launch") return
        if (!state.autoLaunching) { showCameraPrompt(id); return }
        fun fallback(code: String) {
            if (cameraRequests.manualFallback(id, code)) showCameraPrompt(id)
        }
        // Recheck permission, operator settings and lock state immediately before launch.
        if (!cameraAutoLaunchReady()) { fallback("auto_permission_required"); return }
        val interactive = getSystemService(PowerManager::class.java)?.isInteractive == true
        val unlocked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false
        if (!interactive || !unlocked) { fallback("device_locked"); return }
        try {
            startActivity(cameraIntent(id).putExtra(CameraScanActivity.EXTRA_AUTOMATIC, true))
        } catch (e: RuntimeException) {
            Log.w("MyaskoScan", "Automatic camera launch rejected", e)
            fallback("auto_launch_failed")
            return
        }
        // startActivity can return normally even if Android suppressed the launch.
        // Only an actual claim by CameraScanActivity counts as success.
        main.postDelayed({ fallback("auto_launch_timeout") }, CameraRequests.AUTO_LAUNCH_GRACE_MS)
    }

    private fun cameraIntent(id: String) = Intent(this, CameraScanActivity::class.java).apply {
        action = Intent.ACTION_VIEW
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        data = Uri.parse("myaskoscan://camera/$id")
    }

    // Manual fallback when automatic launch is off, not permitted or suppressed by Android.
    fun showCameraPrompt(id: String) {
        if (cameraRequests.get(id).status != "awaiting_launch") return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        try {
            val channel = "camera_request"
            manager.createNotificationChannel(NotificationChannel(channel, "Сканирование камерой", NotificationManager.IMPORTANCE_HIGH))
            val launch = cameraIntent(id)
            val pending = PendingIntent.getActivity(this, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            manager.notify(id, 240, NotificationCompat.Builder(this, channel)
                .setSmallIcon(R.drawable.ic_scan).setContentTitle("МясКо Scan · Камера")
                .setContentText("Нажмите, чтобы считать штрихкод").setContentIntent(pending)
                .setAutoCancel(true).setTimeoutAfter(CameraRequests.LAUNCH_MS).build())
        } catch (_: SecurityException) { /* Chrome intent link remains available. */ }
    }
    fun cancelCameraPrompt(id: String) {
        getSystemService(NotificationManager::class.java)?.cancel(id, 240)
    }

    // UI state is only read/written on main.
    private val observers = mutableSetOf<() -> Unit>()
    var serviceRunning = false
        private set
    var clientCount = 0
        private set
    var activeClient = false
        private set
    var lastError: String? = null
        private set
    var pendingCount = 0L
        private set
    // Distinguish the first Activity in this process from configuration changes.
    var activityCreated = false
    var startRequested = false
    var pendingLaunch = false
    internal val startMinimize = StartMinimize()
    fun markStarted() {
        startRequested = false
        startMinimize.started()
        setRunning(true)
    }
    fun notifyUi() { changed() }

    fun observe(observer: () -> Unit) { observers.add(observer) }
    fun unobserve(observer: () -> Unit) { observers.remove(observer) }
    private fun changed() { observers.toList().forEach { it() } }
    fun setRunning(running: Boolean) {
        serviceRunning = running
        if (!running) { clientCount = 0; activeClient = false }
        changed()
    }
    fun setClients(count: Int, active: Boolean) {
        clientCount = if (serviceRunning) count else 0
        activeClient = active && serviceRunning
        changed()
    }
    fun refreshQueue() { io.execute { updateCount() } }
    fun updateCount() {
        try {
            val count = queue.count()
            main.post { pendingCount = count; changed() }
        } catch (e: Exception) { reportError("Не удалось прочитать очередь.", e) }
    }
    fun clearError() { main.post { lastError = null; changed() } }
    fun reportError(message: String, error: Throwable? = null) {
        Log.e("IDataChromeScanner", message, error)
        main.post { lastError = message; changed() }
    }
}
