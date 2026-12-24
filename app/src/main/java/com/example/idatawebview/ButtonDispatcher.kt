package com.example.idatawebview

/** Single process bridge. No buffering or executor hand-off from onKeyEvent. */
internal object ButtonDispatcher {
    @Volatile var connected = false
        private set
    @Volatile private var server: LocalScannerServer? = null
    fun setConnected(value: Boolean) { connected = value }
    @Synchronized fun attach(value: LocalScannerServer) { server = value }
    @Synchronized fun detach(value: LocalScannerServer) { if (server === value) server = null }
    fun profileState(): ButtonProfileState = server?.buttonProfileState() ?: ButtonProfileState()
    fun dispatch(event: ButtonEvent): Boolean = connected && server?.dispatchButton(event) == true
}
