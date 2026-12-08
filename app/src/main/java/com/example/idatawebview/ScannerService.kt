package com.example.idatawebview

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.UUID

class ScannerService : Service() {
    private val app get() = application as ScannerApplication
    private val notifications get() = requireNotNull(getSystemService(NotificationManager::class.java))
    private var receiver: BroadcastReceiver? = null
    private var registeredConfig: ScannerConfig? = null
    private var latestStartId = 0
    @Volatile private var server: LocalScannerServer? = null
    private var serverConfig: ScannerConfig? = null
    private var generation = 0

    override fun onCreate() {
        super.onCreate()
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Приём сканера", NotificationManager.IMPORTANCE_LOW)
        )
        // Promote immediately; do not wait for disk I/O or the first scan.
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification("Запуск приёма…"),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        if (intent?.action == ACTION_STOP) {
            stopScanner(startId)
            return START_NOT_STICKY
        }
        if (!app.prefs.enabled) {
            stopSelf()
            return START_NOT_STICKY
        }
        val config = try { app.prefs.config() } catch (e: Exception) {
            failAndStop("Не удалось прочитать настройки.", startId, e)
            return START_NOT_STICKY
        }
        if (!config.isValid) {
            failAndStop("Задайте Action и Extra в настройках приложения.", startId)
            return START_NOT_STICKY
        }
        try {
            if (server != null && serverConfig == config) {
                if (app.serviceRunning) app.markStarted() else app.notifyUi()
                return START_STICKY
            }
            stopServer()
            registerScanner(config)
            val currentGeneration = generation
            val next = LocalScannerServer(app, config,
                onReady = {
                    if (generation == currentGeneration) {
                        notifications.notify(NOTIFICATION_ID, notification("WebSocket: ${config.port}. Приём включён."))
                        app.markStarted()
                    }
                },
                onClients = { count, active -> if (generation == currentGeneration) app.setClients(count, active) },
                onFailure = { message, error ->
                    if (generation == currentGeneration) failAndStop(message, latestStartId, error)
                }
            )
            server = next
            serverConfig = config
            next.start()
            app.refreshQueue()
        } catch (error: RuntimeException) {
            failAndStop("Не удалось зарегистрировать приёмник: " + error.javaClass.simpleName, startId, error)
            return START_NOT_STICKY
        }
        // The system MAY recreate the service. This is not a no-loss guarantee.
        return START_STICKY
    }

    private fun registerScanner(config: ScannerConfig) {
        if (receiver != null && registeredConfig == config) return
        unregisterScanner()

        // Each receiver captures the immutable config used for this registration.
        val newReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent == null || intent.action != config.action) return
                val receivedAt = System.currentTimeMillis()
                val scanText = try {
                    extractText(intent, config.extra)
                } catch (error: Exception) {
                    app.reportError(error.message ?: "Не удалось прочитать результат сканера.")
                    return
                }
                val scan = ScanEvent(
                    UUID.randomUUID().toString(), scanText, receivedAt, config.action, config.extra
                )
                val pendingResult = goAsync()
                // A short database insert only: no network or long-running work in goAsync.
                app.io.execute {
                    try {
                        app.queue.insert(scan)
                        app.clearError()
                        app.updateCount()
                        server?.pump()
                    } catch (error: Exception) {
                        app.reportError("Не удалось сохранить скан в SQLite.", error)
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
        // iData is a DIFFERENT application/UID, therefore EXPORTED is required.
        ContextCompat.registerReceiver(
            this, newReceiver, IntentFilter(config.action), ContextCompat.RECEIVER_EXPORTED
        )
        receiver = newReceiver
        registeredConfig = config
    }

    @Suppress("DEPRECATION")
    private fun extractText(intent: Intent, extra: String): String {
        val extras = intent.extras
        require(extras != null && extras.containsKey(extra)) {
            val keys = extras?.keySet()?.take(12)?.joinToString(", ") ?: "нет"
            "Нет Extra «" + extra + "». Полученные ключи: " + keys.take(500)
        }
        val raw = extras.get(extra)
        val text = when (raw) {
            is String -> raw
            is ByteArray -> {
                require(raw.size <= MAX_SCAN_BYTES) { "Скан превышает 64 КиБ." }
                // UTF-8 is explicit. For another vendor encoding change this decoder.
                Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(raw)).toString()
            }
            else -> error("Extra должен содержать String или ByteArray.")
        }
        require(text.isNotEmpty()) { "Сканер прислал пустую строку." }
        require(text.length <= MAX_SCAN_BYTES &&
            text.toByteArray(Charsets.UTF_8).size <= MAX_SCAN_BYTES) { "Скан превышает 64 КиБ." }
        // Do NOT trim: GS/FNC1, CR/LF, spaces and zero bytes may be meaningful data.
        return text
    }

    private fun unregisterScanner() {
        receiver?.let { unregisterReceiver(it) }
        receiver = null
        registeredConfig = null
    }

    private fun stopServer() {
        generation++
        server?.shutdown()
        server = null
        serverConfig = null
        app.setRunning(false)
    }

    private fun stopScanner(startId: Int) {
        unregisterScanner()
        app.startMinimize.cancel()
        app.startRequested = false
        app.pendingLaunch = false
        stopServer()
        // StopSelf is delayed until the durable preference write completes.
        app.io.execute {
            try {
                app.prefs.setEnabled(false)
            } catch (error: Exception) {
                app.reportError("Приём остановлен, но состояние остановки не сохранено.", error)
            } finally {
                app.main.post {
                    if (latestStartId == startId) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelfResult(startId)
                    }
                }
            }
        }
    }

    private fun failAndStop(message: String, startId: Int, error: Throwable? = null) {
        app.reportError(message, error)
        stopScanner(startId)
    }

    private fun notification(message: String): Notification {
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 2, Intent(this, ScannerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_scan)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(message)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(R.drawable.ic_scan, "Остановить", stop)
            .build()
    }

    override fun onDestroy() {
        unregisterScanner()
        app.startMinimize.cancel()
        app.startRequested = false
        app.pendingLaunch = false
        stopServer()
        // The application executor stays alive to complete pending goAsync inserts.
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.example.idatawebview.START"
        const val ACTION_STOP = "com.example.idatawebview.STOP"
        private const val CHANNEL_ID = "scanner_receiver"
        private const val NOTIFICATION_ID = 1
        private const val MAX_SCAN_BYTES = 65_536
    }
}
