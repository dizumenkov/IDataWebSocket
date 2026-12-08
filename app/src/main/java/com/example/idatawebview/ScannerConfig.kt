package com.example.idatawebview

data class ScannerConfig(val action: String, val extra: String, val port: Int = 8765) {
    val pagePort get() = port + 1
    val pageOrigin get() = "http://127.0.0.1:$pagePort"
    val isValid get() = action.isNotBlank() && extra.isNotBlank() && port in 1024..65534
}
