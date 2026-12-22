package com.example.idatawebview

import org.json.JSONObject

data class ScanEvent(
    val id: String,
    val text: String,
    val receivedAt: Long,
    val action: String,
    val extra: String
) {
    fun toJson(): JSONObject = JSONObject()
        .put("type", "barcode")
        .put("id", id)
        .put("text", text)
        .put("receivedAt", receivedAt)
        .put("action", action)
        .put("extra", extra)
        .put("source", "broadcast")
}

/** Executor-confined, bounded volatile FIFO. */
class ScanQueue {
    private data class Entry(val scan: ScanEvent, val at: Long)
    private val scans = java.util.ArrayDeque<Entry>()
    fun insert(scan: ScanEvent): Boolean {
        if (scans.size >= 100) return false
        scans.addLast(Entry(scan, System.nanoTime()))
        return true
    }
    fun first(): ScanEvent? = scans.peekFirst()?.scan
    fun expired(): Boolean = scans.peekFirst()?.let {
        System.nanoTime() - it.at >= java.util.concurrent.TimeUnit.SECONDS.toNanos(10)
    } ?: false
    fun count(): Long = scans.size.toLong()
    fun acknowledge(id: String) { if (first()?.id == id) scans.removeFirst() }
    fun clear() { scans.clear() }
}
