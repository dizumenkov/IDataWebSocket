package com.example.idatawebview

fun main() {
    val local = ButtonOptions(true, ButtonPolicy.defaults + mapOf("navigation" to "pass"))
    val ext = ButtonRequest("explicit", mapOf("function" to "block", "scan" to "block"))
    check(ButtonPolicy.effective(ButtonRequest(), local, true) == local.profile)
    check(ButtonPolicy.effective(ext, local, true)["function"] == "block")
    check(ButtonPolicy.effective(ext, local, true)["navigation"] == "pass")
    check(ButtonPolicy.effective(ext, local, true)["scan"] == "off")
    check(ButtonPolicy.effective(ButtonRequest("off"), local, true) == ButtonPolicy.off)
    check(ButtonPolicy.effective(ext, local.copy(enabled = false), true) == ButtonPolicy.off)
    check(ButtonPolicy.effective(ext, local, false) == ButtonPolicy.off)
    check(ButtonPolicy.effective(ext, local.copy(enabled = false).copy(enabled = true), true)["function"] == "block")
    for (group in listOf("numeric", "editing", "alphabetic", "modifiers", "symbols")) {
        check(ButtonPolicy.effective(ButtonRequest(), local, true)[group] == "off")
        for (mode in ButtonPolicy.modes) {
            check(ButtonPolicy.effective(ButtonRequest("explicit", mapOf(group to mode)), local, true)[group] == mode)
        }
    }
    println("PASS: button profile inheritance and precedence")
}
