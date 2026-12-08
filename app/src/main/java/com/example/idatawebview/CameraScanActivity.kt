package com.example.idatawebview

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.TextView
import com.journeyapps.barcodescanner.ScanOptions
import com.journeyapps.barcodescanner.ScanIntentResult
import com.google.zxing.client.android.Intents

/** Visible native camera screen, launched automatically when the operator granted
 * permissions, otherwise via the existing user-tapped link/notification. */
class CameraScanActivity : Activity() {
    private val app get() = application as ScannerApplication
    private var requestId = ""
    private var ownsRequest = false
    private var completed = false
    private var automatic = false
    private val handler = Handler(Looper.getMainLooper())
    private val watchdog = object : Runnable {
        override fun run() {
            if (!ownsRequest || completed) return
            if (app.cameraRequests.get(requestId).status != "scanning") {
                // If the service stopped or the request expired, close our child as well.
                finishActivity(SCAN_REQUEST)
                completed = true
                closeCameraTask()
            } else handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        requestId = uri?.pathSegments?.singleOrNull().orEmpty()
        if (uri?.scheme != "myaskoscan" || uri.host != "camera" ||
            !CameraRequests.validId(requestId)) { finish(); return }
        automatic = intent.getBooleanExtra(EXTRA_AUTOMATIC, false)
        val restored = savedInstanceState?.getBoolean("ownsRequest") == true
        ownsRequest = if (restored) app.cameraRequests.get(requestId).status == "scanning"
                      else app.cameraRequests.claim(requestId, automatic)
        if (!ownsRequest) { closeCameraTask(); return }
        app.cancelCameraPrompt(requestId)
        setContentView(TextView(this).apply {
            text = "МясКо Scan · Открытие камеры…"
            textSize = 18f
            setPadding(24, 48, 24, 24)
        })
        handler.post(watchdog)
        if (restored) return // Android restores the permission/result delivery, not a second capture.
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
            finishWith("error", code = "no_camera")
        } else if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            if (automatic) finishWith("error", code = "permission_denied")
            else requestPermissions(arrayOf(Manifest.permission.CAMERA), PERMISSION_REQUEST)
        } else launchCapture()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("ownsRequest", ownsRequest && !completed)
        super.onSaveInstanceState(outState)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != PERMISSION_REQUEST || !ownsRequest || completed) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) launchCapture()
        else finishWith("error", code = "permission_denied")
    }

    @Suppress("DEPRECATION")
    private fun launchCapture() {
        if (app.cameraRequests.get(requestId).status != "scanning") { closeCameraTask(); return }
        try {
            val settings = app.prefs.cameraOptions()
            val options = ScanOptions()
                .setPrompt("Наведите камеру на штрихкод")
                .setOrientationLocked(true)
                .setBarcodeImageEnabled(false)
                .setBeepEnabled(settings.beep)
                .setTimeout(settings.timeoutSeconds * 1000L)
            // All formats supported by ZXing; one result per request, no photos saved.
            startActivityForResult(options.createScanIntent(this), SCAN_REQUEST)
        } catch (_: RuntimeException) {
            finishWith("error", code = "camera_unavailable")
        }
    }

    @Deprecated("Activity result is handled with a fixed internal request code")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != SCAN_REQUEST || !ownsRequest || completed) return
        if (resultCode == RESULT_OK && data == null) { finishWith("error", code = "invalid_scan"); return }
        val result = ScanIntentResult.parseActivityResult(resultCode, data)
        val text = result.contents
        when {
            data?.getBooleanExtra(Intents.Scan.MISSING_CAMERA_PERMISSION, false) == true -> finishWith("error", code = "permission_denied")
            data?.getBooleanExtra(Intents.Scan.TIMEOUT, false) == true -> finishWith("timeout", code = "scan_timeout")
            resultCode != RESULT_OK || text == null -> finishWith("cancelled", code = "capture_cancelled")
            text.isEmpty() || text.toByteArray(Charsets.UTF_8).size > 65_536 ->
                finishWith("error", code = "invalid_scan")
            else -> finishWith("ok", text, result.formatName ?: "UNKNOWN")
        }
    }

    private fun finishWith(status: String, text: String? = null, format: String? = null, code: String? = null) {
        if (completed || !ownsRequest) return
        completed = true
        app.cameraRequests.complete(requestId, status, text, format, code)
        closeCameraTask()
    }

    private fun closeCameraTask() {
        // The automatic launch is the root of the dedicated camera task. Removing it
        // restores the previous task (normally Chrome) without reopening/reloading a URL.
        // A manual link can instead be embedded in a different task: never remove that task.
        if (automatic && isTaskRoot) finishAndRemoveTask() else finish()
    }

    override fun onDestroy() {
        handler.removeCallbacks(watchdog)
        if (ownsRequest && !completed && !isChangingConfigurations) {
            app.cameraRequests.complete(requestId, "cancelled", code = "activity_closed")
        }
        super.onDestroy()
    }

    companion object {
        internal const val EXTRA_AUTOMATIC = "com.example.idatawebview.AUTOMATIC_CAMERA"
        private const val PERMISSION_REQUEST = 51
        private const val SCAN_REQUEST = 52
    }
}
