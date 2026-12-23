package org.json
// Test double, only for simple flat string/boolean/number messages in this smoke test.
class JSONObject() {
    private val fields = linkedMapOf<String, Any>()
    constructor(raw: String) : this() {
        require(raw.trim().startsWith("{") && raw.trim().endsWith("}"))
        Regex("\"([^\"]+)\"\\s*:\\s*(\"[^\"]*\"|true|false|-?\\d+)").findAll(raw).forEach {
            val value = it.groupValues[2]
            fields[it.groupValues[1]] = when (value) {
                "true" -> true
                "false" -> false
                else -> if (value.startsWith('"')) value.substring(1,value.length-1) else value.toLong()
            }
        }
    }
    fun put(key: String, value: Any): JSONObject { fields[key] = value; return this }
    fun opt(key: String): Any? = fields[key]
    fun optString(key: String): String = fields[key] as? String ?: ""
    override fun toString() = fields.entries.joinToString(",", "{", "}") { (k,v) -> "\"$k\":" + if (v is Number || v is Boolean || v is JSONObject) "$v" else "\"$v\"" }
}
