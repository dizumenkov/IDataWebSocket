package com.example.idatawebview

/** Native camera settings. Automatic external launches require explicit operator opt-in. */
internal data class CameraOptions(
    val autoLaunch: Boolean = false,
    val beep: Boolean = true,
    val timeoutSeconds: Int = 60
) {
    val isValid get() = timeoutSeconds in 5..120
}
