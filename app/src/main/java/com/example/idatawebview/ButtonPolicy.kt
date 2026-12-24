package com.example.idatawebview

/** The protocol contains only allowlisted physical key groups. No key history. */
internal object ButtonPolicy {
    val groups = listOf("function", "programmable", "navigation", "confirmation", "scan", "volume", "numeric", "editing", "alphabetic", "modifiers", "symbols")
    val off: Map<String, String> = groups.associateWith { "off" }
    val defaults: Map<String, String> = off + mapOf("function" to "pass", "programmable" to "pass")
    val modes = setOf("off", "pass", "block")
    // No universal Android scan trigger code; unknown vendor codes fail closed.
    val supported = groups.toSet() - "scan"
    fun effective(request: ButtonRequest, options: ButtonOptions, available: Boolean): Map<String, String> {
        if (!available || !options.enabled) return off
        val requested = when (request.kind) {
            "local", "default" -> options.profile
            "explicit" -> options.profile + request.profile
            else -> off
        }
        return groups.associateWith { group ->
            val mode = requested[group]
            when {
                group !in supported || mode !in modes -> "off"
                else -> mode ?: "off"
            }
        }
    }
}

internal data class ButtonRequest(val kind: String = "default", val profile: Map<String, String> = emptyMap())
internal data class ButtonOptions(
    val enabled: Boolean = false,
    val profile: Map<String, String> = ButtonPolicy.defaults
)
internal data class ButtonEvent(
    val group: String, val keyCode: Int, val keyName: String, val scanCode: Int,
    val action: String, val repeatCount: Int, val receivedAt: Long
)

internal data class ButtonProfileState(val source: String = "inactive", val modes: Map<String, String> = ButtonPolicy.off)
