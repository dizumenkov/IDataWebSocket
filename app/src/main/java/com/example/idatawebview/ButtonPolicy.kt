package com.example.idatawebview

/** The protocol contains only allowlisted non-text key groups. No key history. */
internal object ButtonPolicy {
    val groups = listOf("function", "programmable", "navigation", "confirmation", "scan", "volume")
    val off: Map<String, String> = groups.associateWith { "off" }
    val defaults: Map<String, String> = off + mapOf("function" to "pass", "programmable" to "pass")
    val modes = setOf("off", "pass", "block")
    // No universal Android scan trigger code; unknown vendor codes fail closed.
    val supported = groups.toSet() - "scan"
    fun effective(request: ButtonRequest, options: ButtonOptions, available: Boolean): Map<String, String> {
        if (!available || !options.enabled) return off
        val requested = when (request.kind) {
            "local" -> options.profile
            "default" -> if (options.automatic) options.profile else off
            "explicit" -> request.profile
            else -> off
        }
        return groups.associateWith { group ->
            val mode = requested[group]
            when {
                group !in supported || mode !in modes -> "off"
                mode == "block" && !options.allowBlock -> "pass"
                else -> mode ?: "off"
            }
        }
    }
}

internal data class ButtonRequest(val kind: String = "default", val profile: Map<String, String> = emptyMap())
internal data class ButtonOptions(
    val enabled: Boolean = false,
    val automatic: Boolean = false,
    val allowBlock: Boolean = false,
    val profile: Map<String, String> = ButtonPolicy.defaults,
    val allowedPackages: Set<String> = setOf("com.android.chrome")
)
internal data class ButtonEvent(
    val group: String, val keyCode: Int, val keyName: String, val scanCode: Int,
    val action: String, val repeatCount: Int, val receivedAt: Long
)
