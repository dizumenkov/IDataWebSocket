package com.example.idatawebview

fun main() {
    var now = 0L
    val queue = CameraRequests { now }
    val a = "camera_request_12345678"
    val b = "camera_request_87654321"
    check(CameraRequests.validId(a) && !CameraRequests.validId("bad / id"))
    check(queue.request(a).created)
    check(!queue.request(a).created)
    check(queue.request(b).state.status == "busy")
    check(!queue.acknowledge(a))
    check(queue.claim(a) && !queue.claim(a))
    check(queue.cancel(a).status == "scanning")
    check(queue.complete(a, "ok", "01\u001d22", "DATA_MATRIX"))
    check(!queue.complete(a, "error"))
    check(queue.get(a).text == "01\u001d22")
    check(queue.acknowledge(a) && queue.get(a).status == "not_found")
    check(queue.request(b).created)
    now += CameraRequests.LAUNCH_MS
    check(queue.get(b).status == "timeout" && !queue.claim(b))
    check(queue.get(b).code == "launch_timeout")
    now += CameraRequests.RETAIN_MS
    check(queue.get(b).status == "not_found")
    check(queue.request(a).created && queue.claim(a))
    now += CameraRequests.SESSION_MS
    check(queue.get(a).code == "scan_timeout" && !queue.complete(a, "ok", "123", "QR_CODE"))
    check(queue.request(b).created && queue.cancel(b).status == "cancelled")
    check(queue.clear().toSet() == setOf(a, b))
    check(queue.get(a).status == "not_found")
    // An automatic launch is attempted only for a new request. A late Android
    // start after fallback or cancellation must never claim the request.
    check(queue.request(a, autoLaunch = true).state.autoLaunching)
    check(!queue.request(a, autoLaunch = false).created && queue.get(a).autoLaunching)
    check(queue.manualFallback(a, "auto_launch_timeout"))
    check(!queue.get(a).autoLaunching && queue.get(a).code == "auto_launch_timeout")
    check(!queue.claim(a, automatic = true) && queue.claim(a))
    check(!queue.manualFallback(a, "auto_launch_timeout"))
    check(queue.complete(a, "ok", "4601234567890", "EAN_13") && queue.acknowledge(a))
    check(queue.request(b, autoLaunch = true).created && queue.claim(b, automatic = true))
    check(queue.get(b).status == "scanning" && !queue.get(b).autoLaunching)
    check(!queue.manualFallback(b, "auto_launch_timeout"))
    check(queue.complete(b, "cancelled") && queue.acknowledge(b))
    check(queue.request(a, autoLaunch = true).created && queue.cancel(a).status == "cancelled")
    check(!queue.claim(a, automatic = true) && !queue.manualFallback(a, "auto_launch_timeout"))
    check(CameraOptions().isValid && !CameraOptions().autoLaunch && CameraOptions().beep)
    check(CameraOptions(timeoutSeconds = 5).isValid && CameraOptions(timeoutSeconds = 120).isValid)
    check(!CameraOptions(timeoutSeconds = 4).isValid && !CameraOptions(timeoutSeconds = 121).isValid)
    println("PASS: automatic claim, blocked launch fallback, late launch rejection, cancel, options validation")
    println("PASS: camera lifecycle, single capture, idempotent request, ACK, expiry, cancellation, GS, service reset")
}
