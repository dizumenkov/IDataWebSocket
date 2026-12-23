package com.example.idatawebview
import java.io.ByteArrayInputStream
import java.util.concurrent.Executors
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONObject
class ScanEvent(val id:String, val text:String) {
    fun toJson() = JSONObject().put("type","barcode").put("id",id).put("text",text).put("receivedAt",123)
}
class Queue {
    private val scans=mutableListOf(ScanEvent("one","4601234567890"),ScanEvent("two","4601234567890"),ScanEvent("three","123"))
    fun insert(scan: ScanEvent): Boolean = scans.add(scan)
    fun expired() = false
    fun clear() { scans.clear() }
    fun first() = scans.firstOrNull()
    fun acknowledge(id:String) { check(scans.first().id==id); scans.removeAt(0) }
}
class Main { fun post(block:()->Unit) { block() } }
class Assets { fun open(name:String) = ByteArrayInputStream("<html></html>".toByteArray()) }
class ScannerApplication {
    val io=Executors.newSingleThreadScheduledExecutor()
    val main=Main(); val assets=Assets(); val queue=Queue()
    internal val cameraRequests=CameraRequests()
    internal fun buttonOptions() = ButtonOptions()
    internal fun buttonsPermissionGranted() = false
    internal fun hardwareKeyboard() = false
    internal fun attachButtonServer(server: LocalScannerServer) {}
    internal fun detachButtonServer(server: LocalScannerServer) {}
    @Volatile var cameraPresent = true
    @Volatile var cameraPermission = true
    @Volatile var cameraAuto = true
    fun cameraAvailable() = cameraPresent
    fun cameraPermissionGranted() = cameraPermission
    fun cameraAutoLaunchReady() = cameraPresent && cameraPermission && cameraAuto
    // Simulate the Android launcher: native Activity creation is driven by test commands.
    fun startCameraRequest(id: String) {
        check(cameraRequests.get(id).status == "awaiting_launch")
        println("CAMERA_LAUNCH $id"); System.out.flush()
    }
    fun cancelCameraPrompt(id: String) {}
    fun updateCount() {}
    fun reportError(message:String,e:Throwable) { System.err.println(message); e.printStackTrace() }
}
fun main() {
    val app=ScannerApplication(); val ready=CountDownLatch(1)
    val server=LocalScannerServer(app,ScannerConfig("scan","data",19765), {ready.countDown()}, {_,_->}, {s,e-> error("$s $e")})
    server.start(); check(ready.await(10,TimeUnit.SECONDS)); println("READY"); System.out.flush()
    while (true) {
        val cmd = readLine() ?: break
        if (cmd == "stop" || cmd.isBlank()) break
        val parts=cmd.split(' ')
        if (parts[0] == "capabilities") {
            app.cameraPresent = parts[1].toBooleanStrict()
            app.cameraPermission = parts[2].toBooleanStrict()
            app.cameraAuto = parts[3].toBooleanStrict()
            println("CAPABILITIES"); System.out.flush()
        }
        if (parts[0] == "claim") check(app.cameraRequests.claim(parts[1], automatic = true))
        if (parts[0] == "fallback") check(app.cameraRequests.manualFallback(parts[1], "auto_launch_timeout"))
        if (parts[0] == "complete") check(app.cameraRequests.complete(parts[1], "ok", "4601234567890", "EAN_13"))
    }
    server.shutdown(); app.io.shutdown(); check(app.io.awaitTermination(10,TimeUnit.SECONDS))
}
