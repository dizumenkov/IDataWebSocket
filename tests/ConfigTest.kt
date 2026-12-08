import com.example.idatawebview.ScannerConfig

fun main() {
    val config = ScannerConfig("scan", "data")
    check(config.isValid && config.port == 8765 && config.pagePort == 8766)
    check(config.pageOrigin == "http://127.0.0.1:8766")
    check(config.copy(port = 1024).isValid)
    check(config.copy(port = 65534).isValid)
    check(!config.copy(port = 65535).isValid)
    check(!config.copy(port = 1023).isValid)
    check(!config.copy(action = " ").isValid)
    check(!config.copy(extra = "").isValid)
    println("PASS: configuration and port validation")
}
