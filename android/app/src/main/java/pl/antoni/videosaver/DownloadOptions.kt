package pl.antoni.videosaver

import java.util.Locale

/** Czysta logika opcji pobierania (bez Androida) — testowana na JVM.
 *  Wszystko darmowe; jedyna reklama w aplikacji to banner. */

data class DownloadOptions(
    val subtitles: Boolean = false,
    val subtitleLangs: String = "pl,en",
    val autoSubtitles: Boolean = true,
    val embedSubtitles: Boolean = true,
    val separateSrt: Boolean = false,
    val embedMetadata: Boolean = true,
    val embedThumbnail: Boolean = true,
    val embedChapters: Boolean = true,
    val sponsorBlockMode: Int = 0, // 0 wyłączony, 1 oznaczaj, 2 usuwaj
    val sponsorCategories: Set<String> = setOf("sponsor", "selfpromo", "interaction"),
    val audioQuality: String = "0", // yt-dlp: 0 najlepsza albo np. 192K
    val nameTemplate: String = "title",
    val concurrentFragments: Int = 4,
    val rateLimitKbps: Int = 0, // 0 = bez limitu
    val skipDuplicates: Boolean = true,
    val incognito: Boolean = false,
    /**
     * Preferuj kodeki zgodne z odtwarzaczem telefonu (H.264 avc1 + AAC mp4a)
     * zamiast najlepszej jakości w VP9/AV1 (czarny ekran na części telefonów).
     * Domyślnie włączone (v1.2.2); wyłączenie = świadomy wybór jakości.
     */
    val preferCompatCodecs: Boolean = true
)

object DownloadLogic {
    val AUDIO_FORMATS = listOf("mp3", "m4a", "opus", "flac", "wav")
    val VIDEO_CONTAINERS = listOf("mp4", "mkv")
    val AUDIO_QUALITIES = listOf("0" to "Najlepsza", "256K" to "256 kb/s",
        "192K" to "192 kb/s", "128K" to "128 kb/s", "64K" to "64 kb/s")
    val NAME_TEMPLATES = listOf(
        "title" to "Tytuł",
        "author-title" to "Autor – Tytuł",
        "playlist-number" to "Numer z playlisty – Tytuł",
        "date-title" to "Data – Tytuł"
    )
    /** Kategorie SponsorBlock: id -> polska etykieta. */
    val SPONSOR_CATEGORIES = linkedMapOf(
        "sponsor" to "Sponsor",
        "selfpromo" to "Autopromocja",
        "interaction" to "Prośby o suba/lajka",
        "intro" to "Intro",
        "outro" to "Outro",
        "preview" to "Zapowiedź / podsumowanie",
        "music_offtopic" to "Muzyka spoza tematu",
        "filler" to "Wypełniacze"
    )
    val CONCURRENT_CHOICES = listOf(1, 2, 4, 8, 16)
    val RATE_LIMIT_CHOICES = listOf(0, 256, 512, 1024, 2048, 5120)

    fun isAudioFormat(format: String): Boolean = format.lowercase(Locale.ROOT) in AUDIO_FORMATS

    /** Wszystkie linki z tekstu (wklejanie wielu naraz), bez duplikatów, kolejność zachowana. */
    fun extractUrls(text: String?): List<String> {
        if (text.isNullOrBlank()) return emptyList()
        val regex = Regex("""https?://[^\s<>"']+""")
        val out = mutableListOf<String>()
        regex.findAll(text).forEach { m ->
            val url = m.value.trimEnd('.', ',', ')', ']', '}', '"', '\'')
            if (url.isNotEmpty() && url !in out) out.add(url)
        }
        if (out.isEmpty()) Logic.normalizeUrl(text)?.let { out.add(it) }
        return out
    }

    /** Czas „90”, „1:30”, „1:02:03” -> sekundy; null dla pustego/nieprawidłowego. */
    fun parseTimeInput(text: String?): Long? {
        val t = text?.trim().orEmpty()
        if (t.isEmpty()) return null
        val parts = t.split(":")
        if (parts.size > 3) return null
        var total = 0L
        for ((i, part) in parts.withIndex()) {
            val v = part.trim().toLongOrNull() ?: return null
            if (v < 0) return null
            if (i > 0 && v >= 60) return null
            total = total * 60 + v
        }
        return total
    }

    fun formatTimeInput(seconds: Long): String {
        if (seconds <= 0) return ""
        val h = seconds / 3600; val m = (seconds % 3600) / 60; val s = seconds % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.ROOT, "%d:%02d", m, s)
    }

    /** Walidacja fragmentu od–do (sekundy, -1 = brak granicy). */
    fun validateSection(startSec: Long, endSec: Long): String? = when {
        startSec < -1 || endSec < -1 -> "Nieprawidłowy czas fragmentu."
        startSec >= 0 && endSec >= 0 && endSec <= startSec ->
            "Koniec fragmentu musi być po jego początku."
        else -> null
    }

    fun sectionArg(startSec: Long, endSec: Long): String? {
        if (startSec < 0 && endSec < 0) return null
        val from = if (startSec >= 0) startSec.toString() else "0"
        val to = if (endSec >= 0) endSec.toString() else "inf"
        return "*$from-$to"
    }

    /** Baza nazwy pliku wg szablonu (przed sanityzacją i doklejeniem rozszerzenia). */
    fun nameBase(template: String, title: String, uploader: String?,
                 playlistIndex: Int, dateLabel: String): String {
        val cleanTitle = title.ifBlank { "VideoSaver" }
        return when (template) {
            "author-title" ->
                if (!uploader.isNullOrBlank()) "$uploader – $cleanTitle" else cleanTitle
            "playlist-number" ->
                if (playlistIndex > 0) String.format(Locale.ROOT, "%02d – %s", playlistIndex, cleanTitle)
                else cleanTitle
            "date-title" -> if (dateLabel.isNotBlank()) "$dateLabel – $cleanTitle" else cleanTitle
            else -> cleanTitle
        }
    }

    /**
     * Klucz duplikatu: ten sam materiał + ten sam format/jakość/fragment.
     * Dla YouTube liczy się id filmu (parametry playlisty/udostępniania ignorowane).
     */
    fun duplicateKey(url: String, format: String, height: Int,
                     sectionStart: Long = -1, sectionEnd: Long = -1): String {
        val id = youtubeId(url)
        val base = if (id != null) "yt:$id" else url.substringBefore('#').trim().lowercase(Locale.ROOT)
        val quality = if (isAudioFormat(format)) "" else height.toString()
        return "$base|${format.lowercase(Locale.ROOT)}|$quality|$sectionStart|$sectionEnd"
    }

    fun youtubeId(url: String): String? {
        val u = url.trim()
        val patterns = listOf(
            Regex("""[?&]v=([A-Za-z0-9_-]{6,})"""),
            Regex("""youtu\.be/([A-Za-z0-9_-]{6,})"""),
            Regex("""youtube\.com/(?:shorts|live|embed)/([A-Za-z0-9_-]{6,})""")
        )
        for (p in patterns) p.find(u)?.let { return it.groupValues[1] }
        return null
    }

    /** Czy dwa linki wskazują ten sam materiał (do wykrywania duplikatów w bibliotece). */
    fun sameMaterial(urlA: String?, urlB: String?): Boolean {
        if (urlA.isNullOrBlank() || urlB.isNullOrBlank()) return false
        val a = youtubeId(urlA); val b = youtubeId(urlB)
        if (a != null && b != null) return a == b
        return urlA.substringBefore('#').trim().equals(
            urlB.substringBefore('#').trim(), ignoreCase = true)
    }

    fun subtitleLangsArg(langs: String): String =
        langs.split(",").map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }.distinct().joinToString(",")
            .ifEmpty { "pl,en" }

    /**
     * Argumenty yt-dlp dla opcji pobierania (bez -f/-o/--no-playlist — te dokłada silnik).
     * [format] to format docelowy: mp4/mkv albo format audio (mp3/m4a/opus/flac/wav).
     */
    fun ytDlpOptionArgs(
        options: DownloadOptions,
        format: String,
        sectionStart: Long = -1,
        sectionEnd: Long = -1
    ): List<String> {
        val fmt = format.lowercase(Locale.ROOT)
        val audio = isAudioFormat(fmt)
        val args = mutableListOf<String>()

        if (audio) {
            args += listOf("--extract-audio", "--audio-format", fmt)
            if (fmt != "wav" && fmt != "flac") {
                args += listOf("--audio-quality", options.audioQuality)
            }
        } else if (fmt == "mkv") {
            args += listOf("--merge-output-format", "mkv")
        } else {
            args += listOf("--merge-output-format", "mp4")
        }

        if (!audio && options.subtitles) {
            args += "--write-subs"
            if (options.autoSubtitles) args += "--write-auto-subs"
            args += listOf("--sub-langs", subtitleLangsArg(options.subtitleLangs))
            args += listOf("--sub-format", "srt/best")
            if (options.embedSubtitles && !options.separateSrt) args += "--embed-subs"
            args += listOf("--convert-subs", "srt")
        }
        if (options.embedMetadata) args += "--embed-metadata"
        if (options.embedThumbnail && fmt != "wav") args += "--embed-thumbnail"
        if (!audio && options.embedChapters) args += "--embed-chapters"

        if (options.sponsorBlockMode in 1..2) {
            val cats = options.sponsorCategories
                .filter { it in SPONSOR_CATEGORIES }.sorted()
            if (cats.isNotEmpty()) {
                val flag = if (options.sponsorBlockMode == 2)
                    "--sponsorblock-remove" else "--sponsorblock-mark"
                args += listOf(flag, cats.joinToString(","))
            }
        }

        sectionArg(sectionStart, sectionEnd)?.let {
            args += listOf("--download-sections", it, "--force-keyframes-at-cuts")
        }
        if (options.concurrentFragments > 1) {
            args += listOf("--concurrent-fragments",
                options.concurrentFragments.coerceIn(1, 16).toString())
        }
        if (options.rateLimitKbps > 0) {
            args += listOf("--limit-rate", "${options.rateLimitKbps}K")
        }
        return args
    }

    /**
     * Selektor formatu wideo zależny od kontenera. Przy [preferCompat]
     * (domyślnie) także MKV preferuje H.264 + AAC, żeby plik odtwarzał się
     * na telefonie; bez zgodności MKV bierze najlepszą jakość w dowolnym
     * kodeku (VP9/AV1/Opus).
     */
    fun videoSelector(container: String, height: Int, preferCompat: Boolean = true): String =
        if (container.lowercase(Locale.ROOT) == "mkv") {
            if (!preferCompat) {
                if (height <= 0) "bestvideo+bestaudio/best"
                else "bestvideo[height<=$height]+bestaudio/best[height<=$height]/best"
            } else {
                val h = if (height > 0) "[height<=$height]" else ""
                "bv*$h[vcodec^=avc1]+ba[acodec^=mp4a]" +
                    "/bv*$h[vcodec^=avc1]+ba" +
                    "/b$h[vcodec^=avc1]" +
                    "/bv*[vcodec^=avc1]+ba[acodec^=mp4a]" +
                    "/bv*[vcodec^=avc1]+ba" +
                    "/bv*$h+ba/b$h/b"
            }
        } else Logic.mp4FormatSelector(height, preferCompat)

    /**
     * Uczciwa informacja przy wyborze jakości powyżej 1080p (null = nie
     * pokazywać). YouTube zwykle nie ma H.264 powyżej 1080p — tam jest
     * VP9/AV1, którego część telefonów nie odtwarza.
     */
    fun highQualityCodecNote(height: Int, preferCompat: Boolean): String? = when {
        height in 1..1080 -> null
        preferCompat ->
            "Powyżej 1080p YouTube zwykle daje VP9/AV1, których telefon może nie " +
                "odtworzyć (czarny ekran). Przy włączonej zgodności odtwarzania " +
                "pobierze się najlepszy zgodny format, zwykle 1080p H.264."
        else ->
            "Uwaga: powyżej 1080p YouTube zwykle daje VP9/AV1 — na części " +
                "telefonów taki plik ma czarny ekran (sam dźwięk). Zgodność " +
                "odtwarzania włączysz w Ustawieniach → Pobieranie."
    }
}
