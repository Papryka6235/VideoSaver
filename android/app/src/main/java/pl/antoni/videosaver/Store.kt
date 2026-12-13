package pl.antoni.videosaver

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

data class HistoryEntry(
    val id: Long, val title: String, val url: String, val platform: String,
    val status: String, // OK / BLAD / ANULOWANO / POMINIETO
    val message: String, val createdAt: Long,
    val format: String = "mp4", val height: Int = 0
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
    /** Zgoda na reklamy Start.io: -1 nie wybrano, 0 niespersonalizowane, 1 spersonalizowane. */
    var adsConsent: Int
        get() = p.getInt("adsConsent", -1)
        set(v) = p.edit().putInt("adsConsent", v).apply()
    /** Wybrany wariant kolorystyczny ikony aplikacji (id z IconVariants). */
    var iconVariant: String
        get() = p.getString("iconVariant", "original") ?: "original"
        set(v) = p.edit().putString("iconVariant", v).apply()

    // --- opcje pobierania v1.2.0 (wszystko darmowe) ---
    var subtitles: Boolean
        get() = p.getBoolean("subtitles", false)
        set(v) = p.edit().putBoolean("subtitles", v).apply()
    var subtitleLangs: String
        get() = p.getString("subtitleLangs", "pl,en") ?: "pl,en"
        set(v) = p.edit().putString("subtitleLangs", v).apply()
    var autoSubtitles: Boolean
        get() = p.getBoolean("autoSubtitles", true)
        set(v) = p.edit().putBoolean("autoSubtitles", v).apply()
    var embedSubtitles: Boolean
        get() = p.getBoolean("embedSubtitles", true)
        set(v) = p.edit().putBoolean("embedSubtitles", v).apply()
    var separateSrt: Boolean
        get() = p.getBoolean("separateSrt", false)
        set(v) = p.edit().putBoolean("separateSrt", v).apply()
    var embedMetadata: Boolean
        get() = p.getBoolean("embedMetadata", true)
        set(v) = p.edit().putBoolean("embedMetadata", v).apply()
    var embedThumbnail: Boolean
        get() = p.getBoolean("embedThumbnail", true)
        set(v) = p.edit().putBoolean("embedThumbnail", v).apply()
    var embedChapters: Boolean
        get() = p.getBoolean("embedChapters", true)
        set(v) = p.edit().putBoolean("embedChapters", v).apply()
    var sponsorBlockMode: Int
        get() = p.getInt("sponsorBlockMode", 0)
        set(v) = p.edit().putInt("sponsorBlockMode", v).apply()
    var sponsorCategories: Set<String>
        get() = p.getStringSet("sponsorCategories", setOf("sponsor", "selfpromo", "interaction")) ?: emptySet()
        set(v) = p.edit().putStringSet("sponsorCategories", v).apply()
    var audioFormat: String
        get() = p.getString("audioFormat", "mp3") ?: "mp3"
        set(v) = p.edit().putString("audioFormat", v).apply()
    var audioQuality: String
        get() = p.getString("audioQuality", "0") ?: "0"
        set(v) = p.edit().putString("audioQuality", v).apply()
    var videoContainer: String
        get() = p.getString("videoContainer", "mp4") ?: "mp4"
        set(v) = p.edit().putString("videoContainer", v).apply()
    var nameTemplate: String
        get() = p.getString("nameTemplate", "title") ?: "title"
        set(v) = p.edit().putString("nameTemplate", v).apply()
    var concurrentFragments: Int
        get() = p.getInt("concurrentFragments", 4)
        set(v) = p.edit().putInt("concurrentFragments", v).apply()
    var rateLimitKbps: Int
        get() = p.getInt("rateLimitKbps", 0)
        set(v) = p.edit().putInt("rateLimitKbps", v).apply()
    var skipDuplicates: Boolean
        get() = p.getBoolean("skipDuplicates", true)
        set(v) = p.edit().putBoolean("skipDuplicates", v).apply()
    var incognito: Boolean
        get() = p.getBoolean("incognito", false)
        set(v) = p.edit().putBoolean("incognito", v).apply()
    /** Preferuj H.264+AAC przy pobieraniu (zgodność odtwarzania, v1.2.2).
     *  Domyślnie włączone — VP9/AV1 z YouTube daje czarny ekran na części telefonów. */
    var preferCompatCodecs: Boolean
        get() = p.getBoolean("preferCompatCodecs", true)
        set(v) = p.edit().putBoolean("preferCompatCodecs", v).apply()

    // --- biblioteka v1.2.0: statystyki, porządkowanie, blokada PIN ---
    /** Łączna liczba pobranych bajtów od instalacji (licznik, tylko rośnie).
     *  Inkrementację robi serwis pobierania po udanym pobraniu. */
    var totalDownloadedBytes: Long
        get() = p.getLong("totalDownloadedBytes", 0L)
        set(v) = p.edit().putLong("totalDownloadedBytes", v.coerceAtLeast(0L)).apply()
    /** Automatyczne porządkowanie nowych plików: 0 wył., 1 wg platformy, 2 wg formatu. */
    var autoOrganize: Int
        get() = p.getInt("autoOrganize", 0).coerceIn(0, 2)
        set(v) = p.edit().putInt("autoOrganize", v.coerceIn(0, 2)).apply()
    /** Hash PIN-u blokady lokalnej (LibraryLogic.hashPin); pusty = brak PIN-u.
     *  To blokada interfejsu, nie szyfrowanie plików — patrz LibraryLogic.PIN_SALT. */
    var pinHash: String
        get() = p.getString("pinHash", "") ?: ""
        set(v) = p.edit().putString("pinHash", v).apply()
    /** Czy odblokowanie biometrią (odcisk/twarz) jest włączone obok PIN-u. */
    var biometricUnlock: Boolean
        get() = p.getBoolean("biometricUnlock", false)
        set(v) = p.edit().putBoolean("biometricUnlock", v).apply()

    fun downloadOptions(): DownloadOptions = DownloadOptions(
        subtitles = subtitles, subtitleLangs = subtitleLangs,
        autoSubtitles = autoSubtitles, embedSubtitles = embedSubtitles,
        separateSrt = separateSrt, embedMetadata = embedMetadata,
        embedThumbnail = embedThumbnail, embedChapters = embedChapters,
        sponsorBlockMode = sponsorBlockMode, sponsorCategories = sponsorCategories,
        audioQuality = audioQuality, nameTemplate = nameTemplate,
        concurrentFragments = concurrentFragments, rateLimitKbps = rateLimitKbps,
        skipDuplicates = skipDuplicates, incognito = incognito,
        preferCompatCodecs = preferCompatCodecs
    )

    /** Migawka ustawień do kopii zapasowej (JSON).
     *  Hash PIN-u celowo nie trafia do kopii — blokada zostaje na urządzeniu. */
    fun snapshot(): Map<String, Any?> = p.all.toMap() - "pinHash"

    /** Przywraca ustawienia z kopii zapasowej (tylko znane typy). */
    fun restore(values: Map<String, Any?>) {
        val e = p.edit()
        values.forEach { (k, v) ->
            if (k == "pinHash") return@forEach // PIN-u nie przywracamy z kopii
            when (v) {
                is Boolean -> e.putBoolean(k, v)
                is Int -> e.putInt(k, v)
                is Long -> e.putLong(k, v)
                is Float -> e.putFloat(k, v)
                is String -> e.putString(k, v)
                is List<*> -> e.putStringSet(k, v.map { it.toString() }.toSet())
            }
        }
        e.apply()
    }
}

class Store(context: Context) : SQLiteOpenHelper(context, "videosaver.db", null, 3) {
    private val appContext = context.applicationContext

    val mediaDir: File get() = File(appContext.filesDir, "videos").apply { mkdirs() }
    val thumbsDir: File get() = File(appContext.filesDir, "thumbs").apply { mkdirs() }

    override fun onCreate(db: SQLiteDatabase) {
        // świeża instalacja od razu w schemacie v3 (foldery/kolekcje i tagi)
        db.execSQL(CREATE_FOLDERS)
        db.execSQL(
            """CREATE TABLE media(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL, file_name TEXT NOT NULL, path TEXT NOT NULL,
                thumb_path TEXT, platform TEXT NOT NULL, source_url TEXT,
                format TEXT NOT NULL, duration_ms INTEGER NOT NULL DEFAULT 0,
                size_bytes INTEGER NOT NULL DEFAULT 0, created_at INTEGER NOT NULL,
                last_position_ms INTEGER NOT NULL DEFAULT 0, is_audio INTEGER NOT NULL DEFAULT 0,
                folder_id INTEGER, tags TEXT NOT NULL DEFAULT '')"""
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_media_folder ON media(folder_id)")
        db.execSQL(
            """CREATE TABLE history(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL, url TEXT NOT NULL, platform TEXT NOT NULL,
                status TEXT NOT NULL, message TEXT NOT NULL, created_at INTEGER NOT NULL,
                format TEXT NOT NULL DEFAULT 'mp4', height INTEGER NOT NULL DEFAULT 0)"""
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Migracje wyłącznie przez ALTER TABLE / CREATE IF NOT EXISTS —
        // biblioteka i historia z v1.1.0 (i starszych) muszą przetrwać.
        if (oldVersion < 2) {
            if (!columnExists(db, "history", "format")) {
                db.execSQL("ALTER TABLE history ADD COLUMN format TEXT NOT NULL DEFAULT 'mp4'")
            }
            if (!columnExists(db, "history", "height")) {
                db.execSQL("ALTER TABLE history ADD COLUMN height INTEGER NOT NULL DEFAULT 0")
            }
        }
        if (oldVersion < 3) {
            // v3: foldery/kolekcje, przypisanie pliku do folderu i tagi.
            // Istniejące pliki dostają folder_id = NULL (bez folderu) i puste tagi.
            db.execSQL(CREATE_FOLDERS)
            if (!columnExists(db, "media", "folder_id")) {
                db.execSQL("ALTER TABLE media ADD COLUMN folder_id INTEGER")
            }
            if (!columnExists(db, "media", "tags")) {
                db.execSQL("ALTER TABLE media ADD COLUMN tags TEXT NOT NULL DEFAULT ''")
            }
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_media_folder ON media(folder_id)")
        }
    }

    /** Czy kolumna istnieje (migracja idempotentna, bezpieczna po przerwaniu). */
    private fun columnExists(db: SQLiteDatabase, table: String, column: String): Boolean {
        db.rawQuery("PRAGMA table_info($table)", null).use { c ->
            val nameIdx = c.getColumnIndex("name")
            while (c.moveToNext()) {
                if (nameIdx >= 0 && c.getString(nameIdx) == column) return true
            }
        }
        return false
    }

    private companion object {
        const val CREATE_FOLDERS =
            """CREATE TABLE IF NOT EXISTS folders(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL COLLATE NOCASE UNIQUE,
                hidden INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL)"""
    }

    /**
     * Dodaje plik do biblioteki. [folderId] podany jawnie (i istniejący) ma
     * pierwszeństwo; w przeciwnym razie przy włączonym automatycznym
     * porządkowaniu (Prefs.autoOrganize) plik trafia do folderu o nazwie
     * platformy albo formatu (folder tworzony, jeśli nie istnieje).
     */
    fun insertMedia(
        title: String, file: File, thumb: File?, platform: String, sourceUrl: String?,
        format: String, durationMs: Long,
        folderId: Long? = null, tags: List<String> = emptyList()
    ): Long {
        val targetFolderId = when {
            folderId != null && folderExists(folderId) -> folderId
            else -> LibraryLogic.autoOrganizeFolderName(
                Prefs(appContext).autoOrganize, platform, format
            )?.let { name -> createFolder(name).takeIf { it > 0 } }
        }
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
            if (targetFolderId != null) put("folder_id", targetFolderId) else putNull("folder_id")
            put("tags", LibraryLogic.tagsToString(tags))
        }
        return writableDatabase.insert("media", null, values)
    }

    fun allMedia(): List<MediaItem> {
        val out = mutableListOf<MediaItem>()
        readableDatabase.query("media", null, null, null, null, null, "created_at DESC").use { c ->
            // kolumny v3 czytamy defensywnie (gdyby baza była jeszcze sprzed migracji)
            val folderIdx = c.getColumnIndex("folder_id")
            val tagsIdx = c.getColumnIndex("tags")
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
                        isAudio = c.getInt(c.getColumnIndexOrThrow("is_audio")) == 1,
                        folderId = if (folderIdx >= 0 && !c.isNull(folderIdx)) c.getLong(folderIdx) else null,
                        tags = if (tagsIdx >= 0) LibraryLogic.normalizeTags(c.getString(tagsIdx) ?: "") else emptyList()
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

    // ------------------------------------------ foldery/kolekcje i tagi (v3)

    /** Nazwa folderu po czyszczeniu; pusta = nazwa nieprawidłowa. */
    private fun cleanFolderName(name: String): String =
        name.trim().replace(Regex("""\s+"""), " ").take(60).trim()

    private fun folderExists(id: Long): Boolean =
        readableDatabase.query("folders", arrayOf("id"), "id=?", arrayOf(id.toString()),
            null, null, null).use { it.moveToFirst() }

    /**
     * Tworzy folder i zwraca jego id. Nazwa istniejącego folderu (bez względu
     * na wielkość liter) zwraca id tego folderu zamiast tworzyć duplikat —
     * dzięki temu automatyczne porządkowanie może wołać tę metodę wprost.
     * Pusta nazwa zwraca -1.
     */
    fun createFolder(name: String): Long {
        val clean = cleanFolderName(name)
        if (clean.isEmpty()) return -1L
        allFolders().firstOrNull { it.name.equals(clean, ignoreCase = true) }
            ?.let { return it.id }
        val values = ContentValues().apply {
            put("name", clean)
            put("hidden", 0)
            put("created_at", System.currentTimeMillis())
        }
        val id = writableDatabase.insert("folders", null, values)
        if (id > 0) return id
        // wyścig z UNIQUE COLLATE NOCASE — zwróć istniejący folder
        return allFolders().firstOrNull { it.name.equals(clean, ignoreCase = true) }?.id ?: -1L
    }

    /** Zmienia nazwę folderu; false przy pustej nazwie lub kolizji z innym folderem. */
    fun renameFolder(id: Long, newName: String): Boolean {
        val clean = cleanFolderName(newName)
        if (clean.isEmpty()) return false
        if (allFolders().any { it.id != id && it.name.equals(clean, ignoreCase = true) }) return false
        val values = ContentValues().apply { put("name", clean) }
        return runCatching {
            writableDatabase.update("folders", values, "id=?", arrayOf(id.toString())) > 0
        }.getOrDefault(false)
    }

    /**
     * Usuwa folder. Domyślnie pliki wracają „bez folderu" (nie są kasowane).
     * Przy [moveItemsToRoot] = false pliki z folderu są usuwane z biblioteki
     * i z dysku (jak deleteMedia) — UI ma o to wyraźnie pytać użytkownika.
     */
    fun deleteFolder(id: Long, moveItemsToRoot: Boolean = true): Boolean {
        if (moveItemsToRoot) {
            val values = ContentValues().apply { putNull("folder_id") }
            writableDatabase.update("media", values, "folder_id=?", arrayOf(id.toString()))
        } else {
            allMedia().filter { it.folderId == id }.forEach { deleteMedia(it) }
        }
        return writableDatabase.delete("folders", "id=?", arrayOf(id.toString())) > 0
    }

    /** Wszystkie foldery (też ukryte, z flagą hidden), alfabetycznie, z liczbą plików. */
    fun allFolders(): List<LibraryFolder> {
        val out = mutableListOf<LibraryFolder>()
        readableDatabase.rawQuery(
            """SELECT f.id, f.name, f.hidden, f.created_at, COUNT(m.id) AS item_count
               FROM folders f LEFT JOIN media m ON m.folder_id = f.id
               GROUP BY f.id ORDER BY f.name COLLATE NOCASE ASC""", null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    LibraryFolder(
                        id = c.getLong(0),
                        name = c.getString(1),
                        hidden = c.getInt(2) == 1,
                        createdAt = c.getLong(3),
                        itemCount = c.getInt(4)
                    )
                )
            }
        }
        return out
    }

    /** Przypisuje plik do folderu; folderId = null zdejmuje przypisanie.
     *  false, gdy plik nie istnieje albo folder nie istnieje. */
    fun setItemFolder(itemId: Long, folderId: Long?): Boolean {
        if (folderId != null && !folderExists(folderId)) return false
        val values = ContentValues().apply {
            if (folderId != null) put("folder_id", folderId) else putNull("folder_id")
        }
        return writableDatabase.update("media", values, "id=?", arrayOf(itemId.toString())) > 0
    }

    /** Ustawia tagi pliku (normalizowane przez LibraryLogic); pusta lista czyści tagi. */
    fun setItemTags(itemId: Long, tags: List<String>): Boolean {
        val values = ContentValues().apply { put("tags", LibraryLogic.tagsToString(tags)) }
        return writableDatabase.update("media", values, "id=?", arrayOf(itemId.toString())) > 0
    }

    /** Ukrywa/pokazuje folder (ukryte UI pokazuje dopiero po odblokowaniu PIN-em/biometrią). */
    fun setFolderHidden(id: Long, hidden: Boolean): Boolean {
        val values = ContentValues().apply { put("hidden", if (hidden) 1 else 0) }
        return writableDatabase.update("folders", values, "id=?", arrayOf(id.toString())) > 0
    }

    /** Pliki z folderu; folderId = null oznacza pliki bez folderu. */
    fun mediaInFolder(folderId: Long?): List<MediaItem> =
        allMedia().filter { it.folderId == folderId }

    /** Pliki widoczne bez odblokowania: bez folderu albo w folderach nieukrytych.
     *  allMedia() celowo zwraca wszystko (statystyki, duplikaty, kopia zapasowa). */
    fun visibleMedia(): List<MediaItem> {
        val hiddenIds = allFolders().filter { it.hidden }.map { it.id }.toSet()
        return allMedia().filter { it.folderId == null || it.folderId !in hiddenIds }
    }

    /** Pliki z danym tagiem (pusty tag = wszystkie). */
    fun mediaByTag(tag: String): List<MediaItem> = LibraryLogic.filterByTag(allMedia(), tag)

    /** Wszystkie tagi użyte w bibliotece, alfabetycznie. */
    fun allTags(): List<String> = LibraryLogic.allTags(allMedia())

    // ------------------------------------------------ duplikaty i statystyki

    /**
     * Grupy prawdopodobnie identycznych plików (tylko grupy > 1):
     * ten sam rozmiar i nazwa bazowa albo ten sam source_url i format.
     * Szczegóły i kolejność: LibraryLogic.groupDuplicates.
     */
    fun duplicateGroups(): List<List<MediaItem>> = LibraryLogic.groupDuplicates(allMedia())

    /** Statystyki biblioteki; rozmiary odświeżone z dysku, wolne miejsce z partycji biblioteki. */
    fun stats(): LibraryStats {
        val items = allMedia()
        return LibraryStats(
            totalFiles = items.size,
            totalBytes = items.sumOf { it.sizeBytes },
            videoCount = items.count { !it.isAudio },
            audioCount = items.count { it.isAudio },
            freeBytes = runCatching { mediaDir.usableSpace }.getOrDefault(0L).coerceAtLeast(0L)
        )
    }

    fun addHistory(title: String, url: String, platform: String, status: String, message: String,
                   format: String = "mp4", height: Int = 0) {
        // tryb incognito: historia nie jest zapisywana (biblioteka działa normalnie)
        if (Prefs(appContext).incognito) return
        val values = ContentValues().apply {
            put("title", title); put("url", url); put("platform", platform)
            put("status", status); put("message", message)
            put("created_at", System.currentTimeMillis())
            put("format", format); put("height", height)
        }
        writableDatabase.insert("history", null, values)
    }

    /** Czy ten materiał w tym formacie jest już w bibliotece (archiwum pobrań). */
    fun findDuplicate(url: String, format: String): MediaItem? =
        allMedia().firstOrNull {
            it.format.equals(format, ignoreCase = true) &&
                DownloadLogic.sameMaterial(it.sourceUrl, url)
        }

    /** Zamienia historię wpisami z kopii zapasowej. */
    fun replaceHistory(entries: List<HistoryEntry>) {
        val db = writableDatabase
        db.delete("history", null, null)
        entries.forEach { entry ->
            val values = ContentValues().apply {
                put("title", entry.title); put("url", entry.url); put("platform", entry.platform)
                put("status", entry.status); put("message", entry.message)
                put("created_at", entry.createdAt)
                put("format", entry.format); put("height", entry.height)
            }
            db.insert("history", null, values)
        }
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
                        c.getLong(c.getColumnIndexOrThrow("created_at")),
                        runCatching { c.getString(c.getColumnIndexOrThrow("format")) }.getOrNull() ?: "mp4",
                        runCatching { c.getInt(c.getColumnIndexOrThrow("height")) }.getOrNull() ?: 0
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
