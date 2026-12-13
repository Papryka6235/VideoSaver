package pl.antoni.videosaver

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

data class HistoryEntry(
    val id: Long, val title: String, val url: String, val platform: String,
    val status: String, // OK / BLAD / ANULOWANO
    val message: String, val createdAt: Long
)

class Prefs(context: Context) {
    private val p: SharedPreferences = context.getSharedPreferences("videosaver", Context.MODE_PRIVATE)
    var defaultQuality: Int
        get() = p.getInt("defaultQuality", 0)
        set(v) = p.edit().putInt("defaultQuality", v).apply()
    var defaultFormat: String
        get() = p.getString("defaultFormat", "mp4") ?: "mp4"
        set(v) = p.edit().putString("defaultFormat", v).apply()
    var notifications: Boolean
        get() = p.getBoolean("notifications", true)
        set(v) = p.edit().putBoolean("notifications", v).apply()
    var dataSaverCap: Boolean
        get() = p.getBoolean("dataSaverCap", false)
        set(v) = p.edit().putBoolean("dataSaverCap", v).apply()
    var wifiOnly: Boolean
        get() = p.getBoolean("wifiOnly", false)
        set(v) = p.edit().putBoolean("wifiOnly", v).apply()
    var theme: Int
        get() = p.getInt("theme", 0)
        set(v) = p.edit().putInt("theme", v).apply()
    var engineUpdatedAt: Long
        get() = p.getLong("engineUpdatedAt", 0L)
        set(v) = p.edit().putLong("engineUpdatedAt", v).apply()
    var engineVersion: String
        get() = p.getString("engineVersion", "") ?: ""
        set(v) = p.edit().putString("engineVersion", v).apply()
    /** Wybrany wariant kolorystyczny ikony aplikacji (id z IconVariants). */
    var iconVariant: String
        get() = p.getString("iconVariant", "original") ?: "original"
        set(v) = p.edit().putString("iconVariant", v).apply()
}

class Store(context: Context) : SQLiteOpenHelper(context, "videosaver.db", null, 1) {
    private val appContext = context.applicationContext

    val mediaDir: File get() = File(appContext.filesDir, "videos").apply { mkdirs() }
    val thumbsDir: File get() = File(appContext.filesDir, "thumbs").apply { mkdirs() }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE media(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL, file_name TEXT NOT NULL, path TEXT NOT NULL,
                thumb_path TEXT, platform TEXT NOT NULL, source_url TEXT,
                format TEXT NOT NULL, duration_ms INTEGER NOT NULL DEFAULT 0,
                size_bytes INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL,
                last_position_ms INTEGER NOT NULL DEFAULT 0, is_audio INTEGER NOT NULL DEFAULT 0)"""
        )
        db.execSQL(
            """CREATE TABLE history(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL, url TEXT NOT NULL, platform TEXT NOT NULL,
                status TEXT NOT NULL, message TEXT NOT NULL, created_at INTEGER NOT NULL)"""
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    fun insertMedia(
        title: String, file: File, thumb: File?, platform: String, sourceUrl: String?,
        format: String, durationMs: Long
    ): Long {
        val values = ContentValues().apply {
            put("title", title)
            put("file_name", file.name)
            put("path", file.absolutePath)
            put("thumb_path", thumb?.absolutePath)
            put("platform", platform)
            put("source_url", sourceUrl)
            put("format", format.lowercase())
            put("duration_ms", durationMs)
            put("size_bytes", if (file.exists()) file.length() else 0L)
            put("created_at", System.currentTimeMillis())
            put("last_position_ms", 0L)
            put("is_audio", if (Logic.isAudioFormat(format)) 1 else 0)
        }
        return writableDatabase.insert("media", null, values)
    }

    fun allMedia(): List<MediaItem> {
        val out = mutableListOf<MediaItem>()
        readableDatabase.query("media", null, null, null, null, null, "created_at DESC").use { c ->
            while (c.moveToNext()) {
                out.add(
                    MediaItem(
                        id = c.getLong(c.getColumnIndexOrThrow("id")),
                        title = c.getString(c.getColumnIndexOrThrow("title")),
                        fileName = c.getString(c.getColumnIndexOrThrow("file_name")),
                        path = c.getString(c.getColumnIndexOrThrow("path")),
                        thumbPath = c.getString(c.getColumnIndexOrThrow("thumb_path")),
                        platform = c.getString(c.getColumnIndexOrThrow("platform")),
                        sourceUrl = c.getString(c.getColumnIndexOrThrow("source_url")),
                        format = c.getString(c.getColumnIndexOrThrow("format")),
                        durationMs = c.getLong(c.getColumnIndexOrThrow("duration_ms")),
                        sizeBytes = c.getLong(c.getColumnIndexOrThrow("size_bytes")),
                        createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
                        lastPositionMs = c.getLong(c.getColumnIndexOrThrow("last_position_ms")),
                        isAudio = c.getInt(c.getColumnIndexOrThrow("is_audio")) == 1
                    )
                )
            }
        }
        // odśwież rozmiary z dysku i pomiń wpisy, których plik zniknął spoza aplikacji
        return out.mapNotNull { item ->
            val f = File(item.path)
            if (!f.exists()) null else item.copy(sizeBytes = f.length())
        }
    }

    fun mediaById(id: Long): MediaItem? = allMedia().firstOrNull { it.id == id }

    fun renameMedia(item: MediaItem, newTitle: String): Boolean {
        val clean = Logic.sanitizeFileName(newTitle)
        if (clean.isEmpty()) return false
        val dir = File(item.path).parentFile ?: mediaDir
        val existing = dir.list()?.toSet() ?: emptySet()
        val newName = Logic.uniqueFileName(clean, item.format, existing - item.fileName)
        val newFile = File(dir, newName)
        val oldFile = File(item.path)
        if (oldFile.absolutePath != newFile.absolutePath && !oldFile.renameTo(newFile)) return false
        val values = ContentValues().apply {
            put("title", newTitle.trim())
            put("file_name", newName)
            put("path", newFile.absolutePath)
        }
        writableDatabase.update("media", values, "id=?", arrayOf(item.id.toString()))
        return true
    }

    fun deleteMedia(item: MediaItem) {
        runCatching { File(item.path).delete() }
        item.thumbPath?.let { runCatching { File(it).delete() } }
        writableDatabase.delete("media", "id=?", arrayOf(item.id.toString()))
    }

    fun deleteAllMedia() {
        allMedia().forEach { deleteMedia(it) }
        mediaDir.listFiles()?.forEach { runCatching { it.delete() } }
        thumbsDir.listFiles()?.forEach { runCatching { it.delete() } }
    }

    fun setLastPosition(id: Long, positionMs: Long) {
        val values = ContentValues().apply { put("last_position_ms", positionMs) }
        writableDatabase.update("media", values, "id=?", arrayOf(id.toString()))
    }

    fun totalSizeBytes(): Long = allMedia().sumOf { it.sizeBytes }

    fun addHistory(title: String, url: String, platform: String, status: String, message: String) {
        val values = ContentValues().apply {
            put("title", title); put("url", url); put("platform", platform)
            put("status", status); put("message", message)
            put("created_at", System.currentTimeMillis())
        }
        writableDatabase.insert("history", null, values)
    }

    fun history(limit: Int = 100): List<HistoryEntry> {
        val out = mutableListOf<HistoryEntry>()
        readableDatabase.query("history", null, null, null, null, null, "created_at DESC", limit.toString()).use { c ->
            while (c.moveToNext()) {
                out.add(
                    HistoryEntry(
                        c.getLong(c.getColumnIndexOrThrow("id")),
                        c.getString(c.getColumnIndexOrThrow("title")),
                        c.getString(c.getColumnIndexOrThrow("url")),
                        c.getString(c.getColumnIndexOrThrow("platform")),
                        c.getString(c.getColumnIndexOrThrow("status")),
                        c.getString(c.getColumnIndexOrThrow("message")),
                        c.getLong(c.getColumnIndexOrThrow("created_at"))
                    )
                )
            }
        }
        return out
    }

    fun clearFailedHistory() {
        writableDatabase.delete("history", "status != ?", arrayOf("OK"))
    }

    fun clearHistory() {
        writableDatabase.delete("history", null, null)
    }
}
