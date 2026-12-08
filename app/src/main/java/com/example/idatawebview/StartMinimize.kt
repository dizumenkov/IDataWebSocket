package com.example.idatawebview

/** One-shot UI request; called only on the Android main thread. */
internal class StartMinimize {
    private enum class State { IDLE, WAITING, READY }
    private var state = State.IDLE

    fun request() { state = State.WAITING }
    fun started() { if (state == State.WAITING) state = State.READY }
    fun cancel() { state = State.IDLE }

    // Wait for the Activity to regain focus, e.g. after the permission dialog.
    fun takeIfReady(canMoveToBack: Boolean): Boolean {
        if (state != State.READY || !canMoveToBack) return false
        state = State.IDLE
        return true
    }
}
