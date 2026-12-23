package com.example.idatawebview

fun main() {
    val enabled = ButtonOptions(enabled = true)
    val explicit = ButtonRequest("explicit", mapOf("function" to "block", "scan" to "pass", "volume" to "off"))
    check(ButtonPolicy.effective(explicit, ButtonOptions(), true) == ButtonPolicy.off)
    check(ButtonPolicy.effective(explicit, enabled, false) == ButtonPolicy.off)
    check(ButtonPolicy.effective(ButtonRequest(), enabled, true) == ButtonPolicy.off)
    check(ButtonPolicy.effective(ButtonRequest("off"), enabled.copy(automatic = true), true) == ButtonPolicy.off)
    check(ButtonPolicy.effective(ButtonRequest(), enabled.copy(automatic = true), true) == ButtonPolicy.defaults)
    check(ButtonPolicy.effective(ButtonRequest("local"), enabled, true) == ButtonPolicy.defaults)
    val modes = ButtonPolicy.effective(explicit, enabled, true)
    check(modes["function"] == "pass" && modes["scan"] == "off" && modes["navigation"] == "off")
    check(ButtonPolicy.effective(explicit, enabled.copy(allowBlock = true), true)["function"] == "block")
    println("PASS: button policy")
}
