import com.example.idatawebview.StartMinimize

fun main() {
    val ui = StartMinimize()
    check(!ui.takeIfReady(true))
    ui.started() // sticky service restart without a UI request
    check(!ui.takeIfReady(true))
    ui.request()
    check(!ui.takeIfReady(true)) // waiting for both servers
    ui.started()
    check(!ui.takeIfReady(false)) // permission dialog / no focus
    check(ui.takeIfReady(true))
    check(!ui.takeIfReady(true)) // reopening Settings
    ui.request()
    ui.cancel() // failed start / user stops
    ui.started() // stale success cannot hide the Activity
    check(!ui.takeIfReady(true))
    ui.request()
    ui.started()
    ui.cancel() // user leaves before the Activity can move to back
    check(!ui.takeIfReady(true))
    ui.request()
    ui.started()
    check(ui.takeIfReady(true)) // next explicit successful start
    println("PASS: one-shot minimize, success/failure, focus/permission wait, reopen and cancel")
}
