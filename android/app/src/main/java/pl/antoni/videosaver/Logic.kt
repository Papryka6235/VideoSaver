package pl.antoni.videosaver

import java.util.Locale

/** Czysta logika (bez Androida) — testowana na JVM w tests/. */

enum class Platform(val label: String, val badge: String) {
    YOUTUBE("YouTube", "YT"),
    TIKTOK("TikTok", "TT"),
    INSTAGRAM("Instagram", "IG"),
    X("X (Twitter)", "X"),
    FACEBOOK("Facebook", "f"),
    VIMEO("Vimeo", "V"),
    DIRECT("Bezpośredni plik", "MP4"),
    OTHER("Inna platforma", "WWW"),
    UNKNOWN("Nie rozpoznano", "?")
}

data class MediaItem(
    val id: Long,
    val title: String,
    val fileName: String,
    val path: String,
    val thumbPath: String?,
    val platform: String,
    val sourceUrl: String?,
    val format: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val createdAt: Long,
    val lastPositionMs: Long,
    val isAudio: Boolean,
    /** Folder/kolekcja w bibliotece; null = bez folderu (v1.2.0). */
    val folderId: Long? = null,
    /** Tagi pliku, znormalizowane (LibraryLogic.normalizeTags), v1.2.0. */
    val tags: List<String> = emptyList()
)

enum class LibraryFilter { ALL, VIDEO, AUDIO, RECENT }
enum class LibrarySort { NEWEST, OLDEST, LARGEST, ALPHABETICAL, LONGEST, SMALLEST }

object Logic {
    private val urlRegex = Regex("""https?://[^\s<>"']+""")
    private val directExts = setOf("mp4", "webm", "mkv", "mov", "m4v", "mp3", "m4a", "aac", "ogg", "opus", "wav", "flac")
    val audioExts = setOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac")

    fun extractUrl(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val m = urlRegex.find(text.trim()) ?: return null
        return m.value.trimEnd('.', ',', ')', ']', '}', '"', '\'')
    }

    fun normalizeUrl(text: String?): String? {
        val t = text?.trim().orEmpty()
        if (t.isEmpty()) return null
        extractUrl(t)?.let { return it }
        // link bez schematu, np. youtube.com/watch?v=... albo youtu.be/...
        val lower = t.lowercase(Locale.ROOT)
        val known = listOf("youtube.com", "youtu.be", "tiktok.com", "instagram.com", "x.com", "twitter.com", "facebook.com", "fb.watch", "vimeo.com")
        if (known.any { lower.startsWith(it) || lower.startsWith("www.$it") || lower.startsWith("m.$it") }) {
            return "https://" + t.substringBefore(' ')
        }
        return null
    }

    fun hostOf(url: String): String {
        val afterScheme = url.substringAfter("://", url)
        return afterScheme.substringBefore('/').substringBefore('?').substringBefore(':')
            .lowercase(Locale.ROOT).removePrefix("www.").removePrefix("m.")
    }

    fun directExtension(url: String): String? {
        val path = url.substringBefore('?').substringBefore('#')
        val ext = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return if (ext in directExts) ext else null
    }

    fun isDirectFile(url: String): Boolean = directExtension(url) != null

    fun detectPlatform(url: String?): Platform {
        if (url.isNullOrBlank()) return Platform.UNKNOWN
        val u = normalizeUrl(url) ?: return Platform.UNKNOWN
        if (isDirectFile(u)) return Platform.DIRECT
        val host = hostOf(u)
        return when {
            host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be" || host == "youtube-nocookie.com" -> Platform.YOUTUBE
            host == "tiktok.com" || host.endsWith(".tiktok.com") || host == "vm.tiktok.com" || host == "vt.tiktok.com" -> Platform.TIKTOK
            host == "instagram.com" || host.endsWith(".instagram.com") -> Platform.INSTAGRAM
            host == "x.com" || host == "twitter.com" || host.endsWith(".twitter.com") -> Platform.X
            host == "facebook.com" || host.endsWith(".facebook.com") || host == "fb.watch" || host == "fb.com" -> Platform.FACEBOOK
            host == "vimeo.com" || host.endsWith(".vimeo.com") -> Platform.VIMEO
            host.contains('.') -> Platform.OTHER
            else -> Platform.UNKNOWN
        }
    }

    /** Bezpieczna nazwa pliku: bez znaków specjalnych, ograniczona długość, zachowuje polskie znaki. */
    fun sanitizeFileName(title: String, maxLen: Int = 80): String {
        var s = title.trim()
            .replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '.', '-', '_')
        if (s.length > maxLen) s = s.take(maxLen).trim(' ', '.', '-', '_')
        if (s.isEmpty()) s = "VideoSaver"
        // nazwy zarezerwowane / kropki na początku
        if (s.startsWith(".")) s = "VideoSaver $s"
        return s
    }

    fun uniqueFileName(base: String, ext: String, existing: Set<String>): String {
        val cleanExt = ext.lowercase(Locale.ROOT).trimStart('.')
        var candidate = "$base.$cleanExt"
        var i = 2
        while (candidate.lowercase(Locale.ROOT) in existing.map { it.lowercase(Locale.ROOT) }.toSet()) {
            candidate = "$base ($i).$cleanExt"
            i++
        }
        return candidate
    }

    fun formatSize(bytes: Long): String {
        if (bytes < 0) return "—"
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble() / 1024.0
        var idx = 0
        while (value >= 1024.0 && idx < units.lastIndex) { value /= 1024.0; idx++ }
        return if (value >= 100) String.format(Locale("pl", "PL"), "%.0f %s", value, units[idx])
        else String.format(Locale("pl", "PL"), "%.1f %s", value, units[idx])
    }

    fun formatDuration(ms: Long): String {
        if (ms <= 0) return "—"
        val totalSec = ms / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.ROOT, "%d:%02d", m, s)
    }

    fun formatEta(seconds: Long): String {
        if (seconds < 0) return ""
        if (seconds < 60) return "pozostało ok. $seconds s"
        val m = seconds / 60
        val s = seconds % 60
        return if (m < 60) "pozostało ok. $m min $s s" else "pozostało ok. ${m / 60} h ${m % 60} min"
    }

    /**
     * Selektor formatu yt-dlp dla MP4 o maksymalnej wysokości [height] (0 = najlepsza).
     *
     * [preferCompat] (domyślnie włączone, v1.2.2): najpierw H.264 (avc1) + AAC
     * (mp4a), które odtwarza praktycznie każdy telefon. Sam filtr [ext=mp4] nie
     * wystarcza — YouTube serwuje też AV1/VP9 w kontenerze MP4, a np. Galaxy A25
     * nie ma sprzętowego dekodera AV1: dźwięk gra, obraz jest czarny. H.264 na
     * YouTube zwykle kończy się na 1080p, więc przy 1440p/4K zgodny selektor
     * świadomie schodzi do najlepszego avc1 zamiast brać VP9/AV1; dopiero gdy
     * źródło w ogóle nie ma avc1, fallback bierze dowolny format (odtwarzacz
     * pokaże wtedy dialog z konwersją). Wyłączona zgodność = stara kolejność
     * (najlepsza jakość bez względu na kodek).
     */
    fun mp4FormatSelector(height: Int, preferCompat: Boolean = true): String {
        if (!preferCompat) {
            return if (height <= 0) {
                "bestvideo[ext=mp4]+bestaudio[ext=m4a]/best[ext=mp4]/bestvideo+bestaudio/best"
            } else {
                "bestvideo[height<=$height][ext=mp4]+bestaudio[ext=m4a]/best[height<=$height][ext=mp4]/bestvideo[height<=$height]+bestaudio/best[height<=$height]/best"
            }
        }
        val h = if (height > 0) "[height<=$height]" else ""
        return "bv*$h[vcodec^=avc1]+ba[acodec^=mp4a]" +
            "/bv*$h[vcodec^=avc1]+ba" +
            "/b$h[vcodec^=avc1]" +
            "/bv*[vcodec^=avc1]+ba[acodec^=mp4a]" +
            "/bv*[vcodec^=avc1]+ba" +
            "/bv*$h[ext=mp4]+ba[ext=m4a]" +
            "/b$h[ext=mp4]" +
            "/bv*$h+ba/b$h/b"
    }

    fun mp3FormatSelector(): String = "bestaudio/best"

    /** Efektywna jakość po uwzględnieniu trybu oszczędzania danych. */
    fun effectiveHeight(requested: Int, dataSaverCap480: Boolean): Int {
        if (!dataSaverCap480) return requested
        return if (requested <= 0 || requested > 480) 480 else requested
    }

    /** Wysokości do wyboru na podstawie realnych formatów (malejąco, bez duplikatów). */
    fun availableHeights(formatHeights: List<Int>): List<Int> =
        formatHeights.filter { it in 144..4320 }.distinct().sortedDescending()

    private val speedRegex = Regex("""at\s+([\d.,]+)\s*(KiB|MiB|GiB|KB|MB|GB)/s""")

    /** Prędkość z linii logu yt-dlp, np. "[download]  45.2% of 10.00MiB at 2.50MiB/s ETA 00:03" -> bajty/s. */
    fun parseSpeedBytesPerSec(line: String?): Long? {
        if (line.isNullOrEmpty()) return null
        val m = speedRegex.find(line) ?: return null
        val value = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val mult = when (m.groupValues[2]) {
            "KiB" -> 1024.0; "MiB" -> 1024.0 * 1024; "GiB" -> 1024.0 * 1024 * 1024
            "KB" -> 1000.0; "MB" -> 1000.0 * 1000; "GB" -> 1000.0 * 1000 * 1000
            else -> 1.0
        }
        return (value * mult).toLong()
    }

    fun formatSpeed(bytesPerSec: Long?): String {
        if (bytesPerSec == null || bytesPerSec <= 0) return ""
        return formatSize(bytesPerSec) + "/s"
    }

    fun filterItems(items: List<MediaItem>, filter: LibraryFilter, query: String, nowMs: Long): List<MediaItem> {
        val q = query.trim().lowercase(Locale.ROOT)
        return items.filter { item ->
            val byFilter = when (filter) {
                LibraryFilter.ALL -> true
                LibraryFilter.VIDEO -> !item.isAudio
                LibraryFilter.AUDIO -> item.isAudio
                LibraryFilter.RECENT -> nowMs - item.createdAt <= 7L * 24 * 3600 * 1000
            }
            val byQuery = q.isEmpty() || item.title.lowercase(Locale.ROOT).contains(q) ||
                item.fileName.lowercase(Locale.ROOT).contains(q) ||
                item.platform.lowercase(Locale.ROOT).contains(q)
            byFilter && byQuery
        }
    }

    fun sortItems(items: List<MediaItem>, sort: LibrarySort): List<MediaItem> = when (sort) {
        LibrarySort.NEWEST -> items.sortedByDescending { it.createdAt }
        LibrarySort.OLDEST -> items.sortedBy { it.createdAt }
        LibrarySort.LARGEST -> items.sortedByDescending { it.sizeBytes }
        LibrarySort.ALPHABETICAL -> items.sortedBy { it.title.lowercase(Locale.ROOT) }
        LibrarySort.LONGEST -> items.sortedByDescending { it.durationMs }
        LibrarySort.SMALLEST -> items.sortedBy { it.sizeBytes }
    }

    /** Czytelny komunikat błędu po polsku na podstawie surowego błędu yt-dlp/sieci. */
    fun friendlyError(raw: String?): String {
        val r = (raw ?: "").lowercase(Locale.ROOT)
        return when {
            r.contains("private video") || r.contains("this video is private") ->
                "Ten film jest prywatny — platforma nie udostępnia go publicznie."
            r.contains("sign in to confirm your age") || r.contains("age-restricted") || r.contains("inappropriate for some users") ->
                "Film ma ograniczenie wiekowe i wymaga zalogowania na platformie."
            r.contains("sign in") || r.contains("login required") || r.contains("requires authentication") || r.contains("cookies") ->
                "Platforma wymaga zalogowania, aby pobrać ten materiał."
            r.contains("video unavailable") || r.contains("not available") || r.contains("removed") || r.contains("does not exist") ->
                "Materiał jest niedostępny (mógł zostać usunięty albo jest zablokowany w tym regionie)."
            r.contains("unsupported url") || r.contains("no suitable extractor") ->
                "Ta platforma lub ten typ linku nie jest obsługiwany przez silnik pobierania."
            r.contains("unable to extract") || r.contains("failed to extract") || r.contains("player response") ->
                "Nie udało się odczytać materiału z platformy. Spróbuj zaktualizować silnik pobierania w zakładce Więcej."
            r.contains("http error 403") || r.contains("403 forbidden") ->
                "Platforma odrzuciła pobieranie (błąd 403). Spróbuj ponownie za chwilę albo zaktualizuj silnik."
            r.contains("http error 404") || r.contains("404") ->
                "Nie znaleziono materiału pod tym linkiem (błąd 404)."
            r.contains("http error 429") || r.contains("too many requests") || r.contains("rate") && r.contains("limit") ->
                "Platforma chwilowo ogranicza zapytania. Odczekaj kilka minut i spróbuj ponownie."
            r.contains("unknownhost") || r.contains("unable to resolve") || r.contains("name or service not known") || r.contains("no address associated") ->
                "Brak połączenia z internetem albo nie udało się znaleźć serwera."
            r.contains("timed out") || r.contains("timeout") || r.contains("connection reset") || r.contains("network is unreachable") ->
                "Połączenie zostało przerwane. Sprawdź internet i spróbuj ponownie."
            r.contains("canceled") || r.contains("cancelled") ->
                "Pobieranie zostało anulowane."
            r.contains("no space") || r.contains("disk full") ->
                "Brak wolnego miejsca na telefonie."
            r.isBlank() -> "Pobieranie nie powiodło się z nieznanego powodu."
            else -> "Pobieranie nie powiodło się. Szczegóły: " + (raw ?: "").lineSequence().firstOrNull { it.isNotBlank() }?.take(220)
        }
    }

    fun isAudioFormat(format: String): Boolean = format.lowercase(Locale.ROOT) in audioExts

    fun mimeFor(format: String): String = when (format.lowercase(Locale.ROOT)) {
        "mp4", "m4v" -> "video/mp4"
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "mov" -> "video/quicktime"
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        "aac" -> "audio/aac"
        "ogg", "opus" -> "audio/ogg"
        "wav" -> "audio/wav"
        "flac" -> "audio/flac"
        else -> "application/octet-stream"
    }
}
