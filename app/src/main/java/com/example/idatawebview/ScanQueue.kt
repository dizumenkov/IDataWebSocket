package com.example.idatawebview

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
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

/**
 * All methods run on ScannerApplication.io.
 * Only ACKed events are deleted. There is no silent size-based eviction.
 */
class ScanQueue(context: Context) : SQLiteOpenHelper(context, "scans.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE scans (
                seq INTEGER PRIMARY KEY AUTOINCREMENT,
                id TEXT NOT NULL UNIQUE,
                text TEXT NOT NULL,
                received_at INTEGER NOT NULL,
                action TEXT NOT NULL,
                extra TEXT NOT NULL
            )"""
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("Для новой версии базы требуется явная миграция.")
    }

    fun insert(scan: ScanEvent) {
        val values = ContentValues().apply {
            put("id", scan.id)
            put("text", scan.text)
            put("received_at", scan.receivedAt)
            put("action", scan.action)
            put("extra", scan.extra)
        }
        writableDatabase.insertOrThrow("scans", null, values)
    }

    fun first(): ScanEvent? {
        readableDatabase.query(
            "scans",
            arrayOf("id", "text", "received_at", "action", "extra"),
            null, null, null, null, "seq ASC", "1"
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return ScanEvent(
                cursor.getString(0), cursor.getString(1), cursor.getLong(2),
                cursor.getString(3), cursor.getString(4)
            )
        }
    }

    fun count(): Long = readableDatabase.rawQuery("SELECT COUNT(*) FROM scans", null).use {
        it.moveToFirst()
        it.getLong(0)
    }

    fun acknowledge(id: String) {
        writableDatabase.delete("scans", "id = ?", arrayOf(id))
    }
}
