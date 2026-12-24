package com.example.idatawebview

import fi.iki.elonen.NanoHTTPD
import org.java_websocket.WebSocket
import org.java_websocket.drafts.Draft
import org.java_websocket.drafts.Draft_6455
import org.java_websocket.exceptions.InvalidDataException
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.handshake.ServerHandshakeBuilder
import org.java_websocket.server.WebSocketServer
import org.json.JSONObject
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import java.util.concurrent.ScheduledFuture

/** The test page is served from the same device; no WebView or remote dependency. */
private class TestPageServer(private val port: Int, private val wsPort: Int, private val pages: Map<String, String>) :
    NanoHTTPD("127.0.0.1", port) {
    override fun serve(session: IHTTPSession): Response {
        val response = when {
            session.headers["host"] != "127.0.0.1:$port" ->
                newFixedLengthResponse(Response.Status.FORBIDDEN, MIME_PLAINTEXT, "Invalid Host")
            session.method != Method.GET ->
                newFixedLengthResponse(Response.Status.METHOD_NOT_ALLOWED, MIME_PLAINTEXT, "GET only")
            pages.containsKey(session.uri) -> {
                val mime = when {
                    session.uri.endsWith(".js") -> "application/javascript; charset=utf-8"
                    session.uri.endsWith(".css") -> "text/css; charset=utf-8"
                    else -> "text/html; charset=utf-8"
                }
                newFixedLengthResponse(Response.Status.OK, mime, pages.getValue(session.uri))
            }
            else -> newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found")
        }
        response.addHeader("Cache-Control", "no-store")
        response.addHeader("X-Content-Type-Options", "nosniff")
        response.addHeader("X-Frame-Options", "DENY")
        response.addHeader("Referrer-Policy", "no-referrer")
        response.addHeader("Content-Security-Policy", "default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; connect-src ws://127.0.0.1:$wsPort; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")
        return response
    }
}

/** Multiple local connections; only the currently active page consumes the FIFO. */
class LocalScannerServer(
    private val app: ScannerApplication,
    private val config: ScannerConfig,
    private val onReady: () -> Unit,
    private val onClients: (Int, Boolean) -> Unit,
    private val onFailure: (String, Throwable) -> Unit
) {
    @Volatile private var closed = false
    // All mutable protocol state is confined to app.io.
    private data class Presence(var order: Long = 0, var renewedAt: Long = 0,
        var buttonRequest: ButtonRequest = ButtonRequest(), var advertisedButtons: Map<String, String>? = null)
    // The main-thread AccessibilityService uses only this immutable lease, never peers or the scan FIFO.
    private data class ButtonLease(val conn: WebSocket, val renewedAt: Long, val request: ButtonRequest,
        val modes: Map<String, String>)
    private val buttonLock = Any()
    private var buttonLease: ButtonLease? = null
    internal fun buttonProfileState(): ButtonProfileState = synchronized(buttonLock) {
        val lease = buttonLease ?: return@synchronized ButtonProfileState()
        if (closed || !lease.conn.isOpen || recipient !== lease.conn || System.nanoTime() - lease.renewedAt >= leaseNanos) return@synchronized ButtonProfileState()
        ButtonProfileState(when (lease.request.kind) { "explicit" -> "external"; "off" -> "off"; else -> "local" }, effectiveButtons(lease.request))
    }

    private fun clearButtonLease() = synchronized(buttonLock) { buttonLease = null }
    private fun effectiveButtons(request: ButtonRequest): Map<String, String> =
        ButtonPolicy.effective(request, app.buttonOptions(), app.buttonsPermissionGranted() && app.hardwareKeyboard())
    private fun buttonJson(modes: Map<String, String>) = JSONObject().apply {
        modes.forEach { (group, mode) -> put(group, mode) }
    }
    private fun parseButtonRequest(raw: Any?): ButtonRequest? {
        return when (raw) {
            null -> ButtonRequest()
            false -> ButtonRequest("off")
            true -> ButtonRequest("local")
            is JSONObject -> {
                val profile = mutableMapOf<String, String>()
                for (group in ButtonPolicy.groups) {
                    val value = raw.opt(group) ?: continue
                    if (value !is String || value !in ButtonPolicy.modes) return null
                    profile[group] = value
                }
                ButtonRequest("explicit", profile)
            }
            else -> null
        }
    }
    private fun refreshButtonLease() {
        val conn = recipient
        val state = conn?.let { peers[it] }
        if (closed || conn == null || state == null || !conn.isOpen) {
            clearButtonLease(); return
        }
        val modes = effectiveButtons(state.buttonRequest)
        synchronized(buttonLock) {
            if (closed) { buttonLease = null; return }
            if (state.advertisedButtons != modes) {
                buttonLease = null
                if (!subscription(conn, true, modes)) return
            }
            buttonLease = ButtonLease(conn, state.renewedAt, state.buttonRequest, modes)
        }
    }

    internal fun dispatchButton(event: ButtonEvent): Boolean = synchronized(buttonLock) {
        val lease = buttonLease ?: return@synchronized false
        val conn = lease.conn
        if (closed || recipient !== conn || !conn.isOpen ||
            System.nanoTime() - lease.renewedAt >= leaseNanos) return@synchronized false
        val mode = lease.modes[event.group] ?: return@synchronized false
        if (mode == "off" || effectiveButtons(lease.request)[event.group] != mode) return@synchronized false
        // Best effort only; never queue/retry or block a key on transport backpressure.
        if (conn.hasBufferedData()) return@synchronized false
        val blocked = mode == "block"
        val json = JSONObject().put("type", "buttons").put("group", event.group)
            .put("keyCode", event.keyCode).put("keyName", event.keyName).put("scanCode", event.scanCode)
            .put("action", event.action).put("repeatCount", event.repeatCount).put("blocked", blocked)
            .put("source", "accessibility").put("receivedAt", event.receivedAt)
        send(conn, json.toString()) && blocked
    }
    private val peers = linkedMapOf<WebSocket, Presence>()
    private var order = 0L
    @Volatile private var recipient: WebSocket? = null
    fun captureRecipient(): WebSocket? = if (!closed) recipient?.takeIf { it.isOpen } else null
    fun acceptScan(scan: ScanEvent, owner: WebSocket) {
        if (closed) return
        reconcile()
        if (recipient !== owner || cameraId?.let { app.cameraRequests.get(it).pending } == true) return
        if (!app.queue.insert(scan)) return
        app.updateCount()
        pump()
    }
    private var cameraOwner: WebSocket? = null
    private var cameraId: String? = null
    private fun clearCameraOwner() {
        app.cameraRequests.clear().forEach { id -> app.main.post { app.cancelCameraPrompt(id) } }
        cameraOwner = null
        cameraId = null
    }
    private fun reconcileCamera() {
        val owner = cameraOwner ?: return
        val id = cameraId ?: return
        if (!owner.isOpen || !peers.containsKey(owner) || (recipient != null && recipient !== owner)) {
            clearCameraOwner()
            return
        }
        if (app.cameraRequests.get(id).status == "not_found") clearCameraOwner()
    }
    private var leaseCheck: ScheduledFuture<*>? = null
    private var publishedCount = 0
    private var publishedActive = false
    private val leaseNanos = TimeUnit.SECONDS.toNanos(8)
    private var inFlight: ScanEvent? = null
    private var retry: ScheduledFuture<*>? = null
    private var http: TestPageServer? = null
    private var started = false
    private var ready = false
    private val socket = object : WebSocketServer(
        InetSocketAddress("127.0.0.1", config.port), 1,
        listOf(Draft_6455(emptyList(), 16384))
    ) {
        override fun onWebsocketHandshakeReceivedAsServer(
            conn: WebSocket, draft: Draft, request: ClientHandshake
        ): ServerHandshakeBuilder {
            if (closed || request.resourceDescriptor != "/scan" ||
                request.getFieldValue("Host") != "127.0.0.1:${config.port}") {
                throw InvalidDataException(1008, "Invalid host or path")
            }
            return super.onWebsocketHandshakeReceivedAsServer(conn, draft, request)
        }
        override fun onStart() {
            app.io.execute {
                if (!closed) {
                    ready = true
                    app.main.post { if (!closed) onReady() }
                    leaseCheck = app.io.scheduleWithFixedDelay({
                        if (!closed) pump()
                    }, 1, 1, TimeUnit.SECONDS)
                }
            }
        }
        override fun onOpen(conn: WebSocket, handshake: ClientHandshake) {
            app.io.execute {
                if (closed || !conn.isOpen) { conn.close(1001, "Unavailable"); return@execute }
                // Accept every local connection. No scans until the page reports presence.
                if (send(conn, JSONObject().put("type", "ready").put("protocol", 2)
                        .put("heartbeatMs", 2000).put("leaseMs", 8000).put("cameraScan", app.cameraAvailable())
                        .put("cameraAutoLaunch", app.cameraAutoLaunchReady())
                        .put("servicesQuery", true).put("buttonsSubscription", true).toString())) {
                    peers[conn] = Presence()
                    publishClients()
                }
            }
        }
        override fun onMessage(conn: WebSocket, message: String) {
            if (message.length > 4096) { conn.close(1009, "Message too large"); return }
            app.io.execute { if (!closed) handle(conn, message) }
        }
        override fun onMessage(conn: WebSocket, message: ByteBuffer) {
            conn.close(1003, "Text JSON only")
        }
        override fun onClose(conn: WebSocket, code: Int, reason: String, remote: Boolean) {
            app.io.execute {
                if (peers.remove(conn) != null && !closed) {
                    reconcile()
                    pump()
                }
            }
        }
        override fun onError(conn: WebSocket?, ex: Exception) {
            if (conn == null && !closed) {
                // Listener/bind errors are fatal. Socket-specific errors close that peer only.
                app.main.post { if (!closed) onFailure("Ошибка WebSocket (порт ${config.port}).", ex) }
            } else if (conn != null) conn.close()
        }
    }

    fun start() {
        app.attachButtonServer(this)
        app.io.execute {
            if (closed) return@execute
            try {
                val pages = listOf("scanner-test.html", "hardware-test.html", "camera-test.html", "bluetooth-test.html",
                    "buttons-test.html", "scanner-common.js", "scanner-common.css").associate { name ->
                    "/$name" to app.assets.open(name).bufferedReader(Charsets.UTF_8).use { it.readText() }
                }
                http = TestPageServer(config.pagePort, config.port, pages + ("/" to pages.getValue("/scanner-test.html")))
                http!!.start(5000, true)
                socket.setConnectionLostTimeout(20)
                socket.setReuseAddr(true)
                socket.start()
                started = true
            } catch (e: Exception) {
                app.main.post { if (!closed) onFailure("Не удалось запустить локальный сервер (порты ${config.port}/${config.pagePort}).", e) }
            }
        }
    }

    private fun handle(conn: WebSocket, message: String) {
        if (!conn.isOpen) return
        val state = peers[conn] ?: return
        val json = try { JSONObject(message) } catch (_: Exception) {
            conn.close(1008, "Invalid JSON"); return
        }
        when (json.optString("type")) {
            "services_get" -> {
                // Read-only capability query; it does not acquire or renew a subscription.
                val id = json.opt("requestId") as? String ?: ""
                if (!CameraRequests.validId(id)) {
                    conn.close(1008, "Invalid services requestId"); return
                }
                // ScannerService registers its broadcast receiver before starting this server.
                // This is receiver readiness, NOT detection of a physical iData scanner.
                val camera = app.cameraAvailable()
                send(conn, JSONObject().put("type", "services").put("requestId", id)
                    .put("hardwareScan", ready && !closed && config.isValid)
                    .put("cameraScan", camera)
                    .put("cameraPermissionGranted", app.cameraPermissionGranted())
                    .put("cameraAutoLaunch", camera && app.cameraAutoLaunchReady())
                    .put("buttons", app.buttonOptions().enabled && app.buttonsPermissionGranted() && app.hardwareKeyboard())
                    .put("buttonsPermissionGranted", app.buttonsPermissionGranted())
                     .put("buttonsAccessibilityEnabled", app.buttonsAccessibilityEnabled())
                    .put("buttonsSource", if (app.buttonsPermissionGranted()) "accessibility" else "none")
                    .put("hardwareKeyboard", app.hardwareKeyboard()).toString())
            }
            "presence" -> {
                val active = json.opt("active") as? Boolean
                if (active == null) { conn.close(1008, "Boolean active required"); return }
                // Omission retains this socket's profile, including across lease expiry and tab handoff.
                val requested = if (json.opt("buttons") == null) state.buttonRequest else parseButtonRequest(json.opt("buttons"))
                if (requested == null) { conn.close(1008, "Invalid buttons profile"); return }
                if (conn === recipient) clearButtonLease()
                val nextRequest = requested
                if (state.buttonRequest != nextRequest) state.advertisedButtons = null
                state.buttonRequest = nextRequest
                val now = System.nanoTime()
                if (active) {
                    // A heartbeat renews the lease, but does not steal focus from a newer page.
                    if (state.order == 0L || now - state.renewedAt >= leaseNanos) state.order = ++order
                    state.renewedAt = now
                } else state.order = 0L
                reconcile()
                pump()
            }
            "ack" -> {
                // A stale ACK from an inactive/previous tab must not delete the current delivery.
                if (reconcile()) { pump(); return }
                if (conn !== recipient) return
                val current = inFlight ?: return
                if (json.optString("id") != current.id) return
                try {
                    app.queue.acknowledge(current.id)
                    resetDelivery()
                    app.updateCount()
                    pump()
                } catch (e: Exception) {
                    app.reportError("Не удалось сохранить ACK; скан будет повторён.", e)
                }
            }
            "camera_scan", "camera_get", "camera_ack", "camera_cancel" -> {
                // A hidden tab cannot start, fetch, cancel or ACK a camera request.
                if (reconcile()) pump()
                if (conn !== recipient) return
                val id = json.opt("requestId") as? String ?: ""
                if (!CameraRequests.validId(id)) {
                    conn.close(1008, "Invalid camera requestId"); return
                }
                reconcileCamera()
                if (cameraOwner != null && (cameraOwner !== conn || cameraId != id)) {
                    sendCamera(conn, CameraState(id, "busy", code = "camera_busy")); return
                }
                if (json.optString("type") != "camera_scan" && cameraOwner !== conn) {
                    sendCamera(conn, CameraState(id, "not_found", code = "request_not_found")); return
                }
                when (json.optString("type")) {
                    "camera_scan" -> {
                        if (!app.cameraAvailable()) {
                            sendCamera(conn, CameraState(id, "error", code = "no_camera"))
                        } else {
                            val request = app.cameraRequests.request(id, app.cameraAutoLaunchReady())
                            if (request.created) { cameraOwner = conn; cameraId = id }
                            sendCamera(conn, request.state)
                            if (request.created) app.main.post {
                                if (!closed) app.startCameraRequest(id)
                            }
                        }
                    }
                    "camera_get" -> sendCamera(conn, app.cameraRequests.get(id))
                    "camera_cancel" -> {
                        val result = app.cameraRequests.cancel(id)
                        if (!result.pending) app.main.post { app.cancelCameraPrompt(id) }
                        sendCamera(conn, result)
                    }
                    "camera_ack" -> {
                        if (app.cameraRequests.acknowledge(id)) {
                            cameraOwner = null; cameraId = null
                            app.main.post { app.cancelCameraPrompt(id) }
                        }
                    }
                }
            }
            else -> conn.close(1008, "Unknown message")
        }
    }

    private fun sendCamera(conn: WebSocket, state: CameraState) {
        val json = JSONObject().put("type", if (state.pending) "camera_status" else "camera_result")
            .put("requestId", state.requestId).put("status", state.status)
        state.code?.let { json.put("code", it) }
        if (state.status == "awaiting_launch") {
            json.put("autoLaunching", state.autoLaunching)
            // Older clients ignore autoLaunching; the same manual URL remains compatible.
            json.put("launchUrl", "intent://camera/${state.requestId}#Intent;scheme=myaskoscan;package=com.example.idatawebview;end")
        }
        if (state.status == "ok") {
            json.put("id", "camera-${state.requestId}").put("source", "camera")
                .put("text", state.text ?: "").put("format", state.format ?: "UNKNOWN")
                .put("receivedAt", state.receivedAt ?: System.currentTimeMillis())
        }
        send(conn, json.toString())
    }

    // All methods below are confined to app.io. Newest activation wins; a hidden,
    // disconnected or frozen page loses its subscription. A handoff discards the previous recipient's RAM queue.
    private fun reconcile(): Boolean {
        val now = System.nanoTime()
        peers.entries.removeAll { !it.key.isOpen }
        peers.values.forEach { if (it.order != 0L && now - it.renewedAt >= leaseNanos) it.order = 0L }
        var changed = false
        while (true) {
            val next = peers.entries.filter { it.value.order != 0L }.maxByOrNull { it.value.order }?.key
            if (recipient === next) break
            changed = true
            val previous = recipient
            clearButtonLease()
            recipient = null
            resetDelivery()
            app.queue.clear()
            app.updateCount()
            if (previous != null && previous.isOpen && peers.containsKey(previous)) {
                if (!subscription(previous, false)) peers.remove(previous)
            }
            if (next == null) break
            if (subscription(next, true)) { recipient = next; break }
            peers.remove(next)
        }
        reconcileCamera()
        refreshButtonLease()
        publishClients()
        return changed
    }

    private fun subscription(conn: WebSocket, active: Boolean,
        modes: Map<String, String> = if (active) effectiveButtons(peers[conn]?.buttonRequest ?: ButtonRequest())
            else ButtonPolicy.off): Boolean {
        val sent = send(conn, JSONObject().put("type", "subscription").put("active", active)
            .put("buttons", buttonJson(modes)).toString())
        if (sent) peers[conn]?.advertisedButtons = modes
        return sent
    }

    private fun publishClients() {
        val count = peers.size
        val active = recipient != null
        if (count == publishedCount && active == publishedActive) return
        publishedCount = count; publishedActive = active
        app.main.post { if (!closed) onClients(count, active) }
    }

    // Called on the protocol executor.
    fun pump() {
        if (closed || !ready) return
        reconcile()
        if (cameraOwner != null && cameraId?.let { app.cameraRequests.get(it).pending } == true) {
            resetDelivery(); app.queue.clear(); app.updateCount(); return
        }
        while (app.queue.expired()) {
            val expired = app.queue.first() ?: break
            resetDelivery()
            app.queue.acknowledge(expired.id)
            app.updateCount()
        }
        if (inFlight != null || retry != null) return
        val conn = recipient ?: return
        try {
            val scan = app.queue.first() ?: return
            inFlight = scan
            deliver(conn, scan)
        } catch (e: Exception) {
            app.reportError("Не удалось прочитать очередь для WebSocket.", e)
            retry = app.io.schedule({ retry = null; pump() }, 3, TimeUnit.SECONDS)
        }
    }

    private fun deliver(conn: WebSocket, scan: ScanEvent) {
        if (closed || recipient !== conn || inFlight?.id != scan.id) return
        if (!conn.isOpen || !send(conn, scan.toJson().toString())) {
            peers.remove(conn)
            reconcile()
            pump()
            return
        }
        retry?.cancel(false)
        // Retry with the SAME event id; page must deduplicate. Check the lease first.
        retry = app.io.schedule({
            retry = null
            if (reconcile() || app.queue.expired()) pump() else deliver(conn, scan)
        }, 5, TimeUnit.SECONDS)
    }
    private fun send(conn: WebSocket, message: String): Boolean = try {
        conn.send(message); true
    } catch (_: Exception) { conn.close(); false }
    private fun resetDelivery() {
        retry?.cancel(false); retry = null; inFlight = null
    }
    fun shutdown() {
        closed = true
        clearButtonLease()
        app.detachButtonServer(this)
        app.io.execute {
            ready = false; leaseCheck?.cancel(false); leaseCheck = null
            resetDelivery(); recipient = null; peers.clear()
            app.queue.clear(); app.updateCount()
            clearCameraOwner()
            try { if (started) socket.stop(1000) } catch (_: Exception) { }
            try { http?.stop() } catch (_: Exception) { }
            http = null
        }
    }
}
