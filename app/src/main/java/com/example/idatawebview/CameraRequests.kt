package com.example.idatawebview

/** A request belongs to its correlation ID, not the socket that happened to create it.
 *  In-memory state, synchronized because the visible camera Activity uses the main thread.
 *  Camera results never enter the hardware scanner's shared FIFO.
 */
internal data class CameraState(
    val requestId: String,
    val status: String,
    val expiresAt: Long = 0,
    val text: String? = null,
    val format: String? = null,
    val receivedAt: Long? = null,
    val code: String? = null,
    val autoLaunching: Boolean = false
) {
    val pending get() = status == "awaiting_launch" || status == "scanning"
}
internal data class CameraRequest(val state: CameraState, val created: Boolean = false)

internal class CameraRequests(private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val states = linkedMapOf<String, CameraState>()

    @Synchronized fun request(id: String, autoLaunch: Boolean = false): CameraRequest {
        expire()
        states[id]?.let { return CameraRequest(it) }
        if (states.values.any { it.pending } || states.size >= MAX_REQUESTS) {
            return CameraRequest(CameraState(id, "busy", code = "camera_busy"))
        }
        val state = CameraState(id, "awaiting_launch", clock() + LAUNCH_MS, autoLaunching = autoLaunch)
        states[id] = state
        return CameraRequest(state, true)
    }

    @Synchronized fun get(id: String): CameraState {
        expire()
        return states[id] ?: CameraState(id, "not_found", code = "request_not_found")
    }

    /** Downgrade a blocked/late automatic start to the existing manual path. */
    @Synchronized fun manualFallback(id: String, code: String): Boolean {
        expire()
        val state = states[id] ?: return false
        if (state.status != "awaiting_launch" || !state.autoLaunching) return false
        states[id] = state.copy(autoLaunching = false, code = code)
        return true
    }

    @Synchronized fun claim(id: String, automatic: Boolean = false): Boolean {
        expire()
        val state = states[id] ?: return false
        if (state.status != "awaiting_launch" || (automatic && !state.autoLaunching)) return false
        states[id] = state.copy(status = "scanning", expiresAt = clock() + SESSION_MS,
            autoLaunching = false, code = null)
        return true
    }

    @Synchronized fun complete(id: String, status: String, text: String? = null,
                               format: String? = null, code: String? = null): Boolean {
        expire()
        val state = states[id] ?: return false
        if (state.status != "scanning") return false
        require(status in setOf("ok", "cancelled", "error", "timeout"))
        states[id] = CameraState(id, status, clock() + RETAIN_MS,
            text, format, System.currentTimeMillis(), code)
        return true
    }

    @Synchronized fun cancel(id: String): CameraState {
        expire()
        val state = states[id]
        if (state?.status == "awaiting_launch") {
            states[id] = CameraState(id, "cancelled", clock() + RETAIN_MS, code = "cancelled")
        }
        return get(id)
    }

    @Synchronized fun acknowledge(id: String): Boolean {
        expire()
        return states[id]?.pending == false && states.remove(id) != null
    }

    @Synchronized fun clear(): List<String> = states.keys.toList().also { states.clear() }

    // Expire unfinished requests, retain terminal outcomes long enough to reconnect.
    private fun expire() {
        val now = clock()
        val iterator = states.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val state = entry.value
            if (now < state.expiresAt) continue
            if (state.pending && now < state.expiresAt + RETAIN_MS) {
                entry.setValue(CameraState(state.requestId, "timeout", state.expiresAt + RETAIN_MS,
                    code = if (state.status == "awaiting_launch") "launch_timeout" else "scan_timeout"))
            } else iterator.remove()
        }
    }

    companion object {
        const val AUTO_LAUNCH_GRACE_MS = 4_000L
        const val LAUNCH_MS = 120_000L
        const val SESSION_MS = 180_000L
        const val RETAIN_MS = 600_000L
        const val MAX_REQUESTS = 64
        private val ID = Regex("[A-Za-z0-9_-]{16,80}")
        fun validId(id: String) = ID.matches(id)
    }
}
