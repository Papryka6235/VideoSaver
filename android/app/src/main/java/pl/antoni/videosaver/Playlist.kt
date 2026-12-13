package pl.antoni.videosaver

import java.util.Locale

/** Czysta logika playlist (bez Androida) — testowana na JVM w tests/. */

data class PlaylistEntry(
    val title: String,
    val url: String,
    val durationMs: Long = 0L,
    val thumbnailUrl: String? = null
)

data class PlaylistInfo(
    val title: String,
    val entries: List<PlaylistEntry>,
    /** Liczba pozycji zgłoszona przez platformę (może być większa niż entries przy limicie). */
    val totalCount: Int,
    /** true, gdy playlista ma więcej pozycji niż limit i pobierzemy tylko pierwsze. */
    val truncated: Boolean
)

data class BatchSummary(
    val batchId: String,
    val title: String,
    val url: String,
    val platformLabel: String,
    val total: Int,
    val downloaded: Int,
    val failed: Int,
    val cancelled: Int
) {
    fun message(): String = buildString {
        append("Playlista: pobrano $downloaded z $total")
        if (failed > 0) append(", nie udało się: $failed")
        if (cancelled > 0) append(", anulowano: $cancelled")
        append(".")
    }
}

/** Licznik wyników paczki pobrań (playlisty). Bezpieczny wątkowo. */
class BatchTracker {
    private class State(
        val title: String, val url: String, val platformLabel: String, val total: Int
    ) {
        var downloaded = 0
        var failed = 0
        var cancelled = 0
        val finished: Int get() = downloaded + failed + cancelled
    }

    private val batches = mutableMapOf<String, State>()

    @Synchronized
    fun register(batchId: String, title: String, url: String, platformLabel: String, total: Int) {
        if (total > 0) batches[batchId] = State(title, url, platformLabel, total)
    }

    /** outcome: "OK" / "BLAD" / "ANULOWANO". Zwraca podsumowanie, gdy paczka się skończyła. */
    @Synchronized
    fun record(batchId: String?, outcome: String): BatchSummary? {
        if (batchId == null) return null
        val state = batches[batchId] ?: return null
        when (outcome) {
            "OK" -> state.downloaded++
            "ANULOWANO" -> state.cancelled++
            else -> state.failed++
        }
        if (state.finished < state.total) return null
        batches.remove(batchId)
        return BatchSummary(
            batchId, state.title, state.url, state.platformLabel,
            state.total, state.downloaded, state.failed, state.cancelled
        )
    }
}

object PlaylistLogic {
    const val MAX_ENTRIES = 200

    private fun queryParams(url: String): Map<String, String> {
        val query = url.substringAfter('?', "").substringBefore('#')
        if (query.isEmpty()) return emptyMap()
        return query.split('&').mapNotNull { part ->
            val eq = part.indexOf('=')
            if (eq <= 0) null else part.substring(0, eq).lowercase(Locale.ROOT) to part.substring(eq + 1)
        }.toMap()
    }

    private fun pathSegments(url: String): List<String> {
        val afterScheme = url.substringAfter("://", url)
        val path = afterScheme.substringAfter('/', "").substringBefore('?').substringBefore('#')
        return path.split('/').filter { it.isNotEmpty() }.map { it.lowercase(Locale.ROOT) }
    }

    /**
     * Czy link wygląda na playlistę (warto sprawdzić silnikiem).
     * Zwykłe linki do filmów zwracają false i pobierają się od razu, bez pytań.
     */
    fun looksLikePlaylist(url: String?): Boolean {
        val u = Logic.normalizeUrl(url) ?: return false
        if (Logic.isDirectFile(u)) return false
        val params = queryParams(u)
        if (!params["list"].isNullOrBlank()) return true
        val segments = pathSegments(u)
        return segments.any { it == "playlist" || it == "playlists" || it == "sets" || it == "album" || it == "showcase" }
    }

    /** Czy link zawiera też konkretny film (np. watch?v=...&list=...), a nie samą playlistę. */
    fun hasSingleVideo(url: String?): Boolean {
        val u = Logic.normalizeUrl(url) ?: return false
        val params = queryParams(u)
        if (!params["v"].isNullOrBlank()) return true
        val host = Logic.hostOf(u)
        val segments = pathSegments(u)
        if (host == "youtu.be" && segments.isNotEmpty()) return true
        if (segments.any { it == "shorts" || it == "video" || it == "reel" || it == "watch" } &&
            !params["list"].isNullOrBlank()
        ) {
            // watch bez v= to sama playlista; shorts/video/reel wskazują konkretny materiał
            return segments.any { it == "shorts" || it == "video" || it == "reel" }
        }
        return false
    }

    /**
     * Parsuje JSON z `yt-dlp --flat-playlist --dump-single-json`.
     * Zwraca null, gdy odpowiedź nie jest playlistą (brak listy entries).
     */
    fun parsePlaylistJson(json: String?, platform: Platform, limit: Int = MAX_ENTRIES): PlaylistInfo? {
        if (json.isNullOrBlank()) return null
        val start = json.indexOf('{')
        val end = json.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val root = runCatching { MiniJson.parse(json.substring(start, end + 1)) }.getOrNull() as? Map<*, *>
            ?: return null
        val rawEntries = root["entries"] as? List<*> ?: return null
        val entries = rawEntries.mapNotNull { raw -> parseEntry(raw as? Map<*, *> ?: return@mapNotNull null, platform) }
        if (entries.isEmpty()) return null
        val reportedTotal = (root["playlist_count"] as? Number)?.toInt()
        val total = maxOf(reportedTotal ?: 0, entries.size)
        val title = (root["title"] as? String)?.takeIf { it.isNotBlank() }
            ?: (root["playlist_title"] as? String)?.takeIf { it.isNotBlank() }
            ?: "Playlista"
        return PlaylistInfo(
            title = title,
            entries = entries.take(limit),
            totalCount = total,
            truncated = total > limit || entries.size > limit
        )
    }

    private fun parseEntry(map: Map<*, *>, platform: Platform): PlaylistEntry? {
        val id = (map["id"] as? String)?.takeIf { it.isNotBlank() }
        var url = (map["url"] as? String)?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            ?: (map["webpage_url"] as? String)?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        if (url == null && id != null && platform == Platform.YOUTUBE) {
            url = "https://www.youtube.com/watch?v=$id"
        }
        if (url == null) return null
        val title = (map["title"] as? String)?.takeIf { it.isNotBlank() } ?: "Bez tytułu"
        val durationSec = (map["duration"] as? Number)?.toDouble() ?: 0.0
        val thumb = (map["thumbnail"] as? String)?.takeIf { it.startsWith("http") }
            ?: (map["thumbnails"] as? List<*>)?.firstNotNullOfOrNull { t ->
                ((t as? Map<*, *>)?.get("url") as? String)?.takeIf { it.startsWith("http") }
            }
        return PlaylistEntry(
            title = title,
            url = url,
            durationMs = if (durationSec > 0) (durationSec * 1000).toLong() else 0L,
            thumbnailUrl = thumb
        )
    }
}

/** Minimalny parser JSON (obiekty, tablice, stringi, liczby, bool, null) do odpowiedzi yt-dlp. */
internal object MiniJson {
    fun parse(text: String): Any? {
        val parser = Parser(text)
        val value = parser.parseValue()
        parser.skipWhitespace()
        return value
    }

    private class Parser(private val text: String) {
        private var pos = 0

        fun skipWhitespace() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }

        fun parseValue(): Any? {
            skipWhitespace()
            if (pos >= text.length) return null
            return when (text[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> { expect("true"); true }
                'f' -> { expect("false"); false }
                'n' -> { expect("null"); null }
                else -> parseNumber()
            }
        }

        private fun expect(word: String) {
            require(text.regionMatches(pos, word, 0, word.length)) { "Nieprawidłowy JSON" }
            pos += word.length
        }

        private fun parseObject(): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            pos++ // {
            skipWhitespace()
            if (pos < text.length && text[pos] == '}') { pos++; return map }
            while (pos < text.length) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                require(pos < text.length && text[pos] == ':') { "Brak ':' w JSON" }
                pos++
                map[key] = parseValue()
                skipWhitespace()
                if (pos < text.length && text[pos] == ',') { pos++; continue }
                if (pos < text.length && text[pos] == '}') { pos++; break }
                break
            }
            return map
        }

        private fun parseArray(): List<Any?> {
            val list = mutableListOf<Any?>()
            pos++ // [
            skipWhitespace()
            if (pos < text.length && text[pos] == ']') { pos++; return list }
            while (pos < text.length) {
                list.add(parseValue())
                skipWhitespace()
                if (pos < text.length && text[pos] == ',') { pos++; continue }
                if (pos < text.length && text[pos] == ']') { pos++; break }
                break
            }
            return list
        }

        private fun parseString(): String {
            require(pos < text.length && text[pos] == '"') { "Brak stringa w JSON" }
            pos++
            val sb = StringBuilder()
            while (pos < text.length) {
                val c = text[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= text.length) break
                        when (val esc = text[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                val hex = text.substring(pos, minOf(pos + 4, text.length))
                                pos += hex.length
                                val code = hex.toIntOrNull(16)
                                if (code != null) {
                                    // para zastępcza (emoji itp.)
                                    if (code in 0xD800..0xDBFF && pos + 6 <= text.length &&
                                        text[pos] == '\\' && text[pos + 1] == 'u'
                                    ) {
                                        val low = text.substring(pos + 2, pos + 6).toIntOrNull(16)
                                        if (low != null && low in 0xDC00..0xDFFF) {
                                            pos += 6
                                            sb.appendCodePoint(
                                                0x10000 + ((code - 0xD800) shl 10) + (low - 0xDC00)
                                            )
                                        } else sb.append(code.toChar())
                                    } else sb.append(code.toChar())
                                }
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(c)
                }
            }
            return sb.toString()
        }

        private fun parseNumber(): Number? {
            val start = pos
            while (pos < text.length && text[pos] in "-+0123456789.eE") pos++
            if (start == pos) { pos++; return null }
            val raw = text.substring(start, pos)
            return raw.toLongOrNull() ?: raw.toDoubleOrNull()
        }
    }
}
