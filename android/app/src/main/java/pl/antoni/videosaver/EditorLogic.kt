package pl.antoni.videosaver

import java.util.Locale

/** Czysta logika edytora (bez Androida) — testowana na JVM w tests/.
 *  Edytor jest w całości darmowy; jedyna reklama w aplikacji to banner. */

enum class CropRatio(val label: String, val w: Int, val h: Int) {
    ORIGINAL("Oryginał", 0, 0),
    R16_9("16:9", 16, 9),
    R9_16("9:16", 9, 16),
    R1_1("1:1", 1, 1)
}

data class EditorSettings(
    val durationMs: Long,
    val startMs: Long = 0L,
    val endMs: Long = durationMs,
    val speed: Double = 1.0,
    val rotateDeg: Int = 0,                 // 0 / 90 / 180 / 270 (zgodnie z ruchem wskazówek)
    val crop: CropRatio = CropRatio.ORIGINAL,
    val volumePercent: Int = 100,            // 0..200; 0 = wyciszenie
    val compressHeight: Int = 0,             // 0 = bez kompresji; inaczej maks. wysokość
    val extractMp3: Boolean = false,
    val outputFormatOverride: String? = null,
    val hasVideo: Boolean = true,
    val hasAudio: Boolean = true
) {
    val trimmedMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
    val outputMs: Long get() = if (speed > 0) (trimmedMs / speed).toLong() else trimmedMs
    val isTrimmed: Boolean get() = startMs > 0L || endMs < durationMs
    val hasChanges: Boolean
        get() = isTrimmed || speed != 1.0 || rotateDeg % 360 != 0 ||
            crop != CropRatio.ORIGINAL || volumePercent != 100 ||
            compressHeight > 0 || extractMp3 || outputFormatOverride != null
}

object EditorLogic {
    val SPEEDS = listOf(0.5, 0.75, 1.0, 1.25, 1.5, 2.0)
    val COMPRESS_HEIGHTS = listOf(0, 1080, 720, 480, 360)
    const val MIN_CLIP_MS = 500L

    /** Komunikat błędu po polsku albo null, gdy ustawienia są poprawne. */
    fun validate(s: EditorSettings): String? = when {
        s.durationMs <= 0L -> "Nie udało się odczytać czasu trwania pliku."
        s.startMs < 0L || s.endMs > s.durationMs || s.endMs <= s.startMs ->
            "Zakres przycinania jest nieprawidłowy."
        s.trimmedMs < MIN_CLIP_MS ->
            "Fragment musi mieć co najmniej 0,5 sekundy."
        s.speed !in SPEEDS -> "Nieprawidłowa prędkość odtwarzania."
        s.volumePercent !in 0..200 -> "Głośność musi być w zakresie 0–200%."
        s.compressHeight !in COMPRESS_HEIGHTS -> "Nieprawidłowa jakość kompresji."
        s.extractMp3 && !s.hasAudio -> "Ten plik nie ma ścieżki dźwiękowej."
        !s.hasVideo && !s.hasAudio -> "Ten plik nie ma obrazu ani dźwięku."
        else -> null
    }

    private fun sec(ms: Long): String = String.format(Locale.ROOT, "%.3f", ms / 1000.0)
    private fun num(v: Double): String =
        if (v == v.toLong().toDouble()) v.toLong().toString()
        else String.format(Locale.ROOT, "%.4f", v).trimEnd('0').trimEnd('.')

    /** Filtr kadrowania do proporcji, wymiary parzyste (wymóg H.264/yuv420p). */
    fun cropFilter(crop: CropRatio): String? {
        if (crop == CropRatio.ORIGINAL) return null
        val r = "${crop.w}/${crop.h}"
        // przecinki wewnątrz funkcji filtra muszą być escapowane dla parsera ffmpeg
        return "crop=w='trunc(min(iw\\,ih*$r)/2)*2':h='trunc(min(ih\\,iw/($r))/2)*2'"
    }

    fun transposeFilter(rotateDeg: Int): String? = when (((rotateDeg % 360) + 360) % 360) {
        90 -> "transpose=1"          // 90° zgodnie z ruchem wskazówek
        180 -> "hflip,vflip"
        270 -> "transpose=2"         // 90° przeciwnie do ruchu wskazówek
        else -> null
    }

    fun videoFilters(s: EditorSettings): List<String> {
        val out = mutableListOf<String>()
        transposeFilter(s.rotateDeg)?.let { out.add(it) }
        cropFilter(s.crop)?.let { out.add(it) }
        if (s.compressHeight > 0) out.add("scale=-2:'min(ih\\,${s.compressHeight})'")
        if (s.speed != 1.0) out.add("setpts=PTS/${num(s.speed)}")
        // parzyste wymiary zawsze (część źródeł ma nieparzyste)
        out.add("scale=trunc(iw/2)*2:trunc(ih/2)*2")
        return out
    }

    fun audioFilters(s: EditorSettings): List<String> {
        val out = mutableListOf<String>()
        if (s.speed != 1.0) out.add("atempo=${num(s.speed)}")
        if (s.volumePercent != 100 && s.volumePercent > 0)
            out.add("volume=${num(s.volumePercent / 100.0)}")
        return out
    }

    /**
     * Argumenty ffmpeg zapisujące kopię. Wejście/wyjście jako ścieżki absolutne.
     * Przycinanie przez -ss przed -i + -t (szybkie i dokładne przy re-enkodowaniu).
     */
    fun buildArgs(input: String, output: String, s: EditorSettings): List<String> {
        val args = mutableListOf("-hide_banner", "-nostdin", "-y")
        // -ss i -t PRZED -i ograniczają fragment wejścia; po -i -t ograniczałby
        // czas wyjścia i psuł przycinanie połączone ze zmianą prędkości.
        if (s.startMs > 0L) { args += "-ss"; args += sec(s.startMs) }
        if (s.isTrimmed) { args += "-t"; args += sec(s.trimmedMs) }
        args += "-i"; args += input

        val override = s.outputFormatOverride?.lowercase(Locale.ROOT)
        val wantVideo = s.hasVideo && !s.extractMp3 &&
            !(override != null && DownloadLogic.isAudioFormat(override))
        val wantAudio = s.hasAudio && s.volumePercent > 0
        val vf = if (wantVideo) videoFilters(s) else emptyList()
        val af = if (wantAudio) audioFilters(s) else emptyList()

        val graph = mutableListOf<String>()
        if (wantVideo) graph.add("[0:v]${vf.joinToString(",")}[v]")
        if (wantAudio && af.isNotEmpty()) graph.add("[0:a]${af.joinToString(",")}[a]")
        if (graph.isNotEmpty()) { args += "-filter_complex"; args += graph.joinToString(";") }

        if (wantVideo) {
            args += "-map"; args += "[v]"
            args += listOf("-c:v", "libx264", "-preset", "veryfast",
                "-crf", if (s.compressHeight > 0) "28" else "20",
                "-pix_fmt", "yuv420p")
        } else {
            args += "-vn"
        }
        if (wantAudio) {
            args += "-map"; args += if (af.isNotEmpty()) "[a]" else "0:a:0"
            val audioCodec = when {
                override == "flac" -> listOf("-c:a", "flac")
                override == "wav" -> listOf("-c:a", "pcm_s16le")
                override == "opus" -> listOf("-c:a", "libopus", "-b:a", "160k")
                override == "m4a" -> listOf("-c:a", "aac", "-b:a", "192k")
                s.extractMp3 || !s.hasVideo -> listOf("-c:a", "libmp3lame", "-q:a", "2")
                else -> listOf("-c:a", "aac", "-b:a", "160k")
            }
            args += audioCodec
        } else {
            args += "-an"
        }
        if (wantVideo) args += listOf("-movflags", "+faststart")
        args += listOf("-progress", "pipe:2", "-nostats", output)
        return args
    }

    /** Szacowany rozmiar wyniku kompresji (bajty) — orientacyjny, do UI. */
    fun estimateBytes(s: EditorSettings): Long {
        val seconds = s.outputMs / 1000.0
        if (s.extractMp3 || !s.hasVideo) return (seconds * 24_000).toLong() // ~192 kb/s
        val videoBps = when {
            s.compressHeight in 1..360 -> 700_000
            s.compressHeight in 361..480 -> 1_200_000
            s.compressHeight in 481..720 -> 2_500_000
            s.compressHeight in 721..1080 -> 5_000_000
            else -> 8_000_000
        }
        val audioBps = if (s.hasAudio && s.volumePercent > 0) 160_000 else 0
        return (seconds * (videoBps + audioBps) / 8).toLong()
    }

    /** Dopisek do tytułu kopii, np. „ (przycięty)” albo „ (dźwięk)”. */
    fun outputSuffix(s: EditorSettings): String = when {
        s.extractMp3 -> " (dźwięk)"
        s.isTrimmed && !s.hasChangesExceptTrim() -> " (przycięty)"
        else -> " (edytowany)"
    }

    private fun EditorSettings.hasChangesExceptTrim(): Boolean =
        speed != 1.0 || rotateDeg % 360 != 0 || crop != CropRatio.ORIGINAL ||
            volumePercent != 100 || compressHeight > 0 || extractMp3

    fun outputFormat(s: EditorSettings): String =
        s.outputFormatOverride?.lowercase(Locale.ROOT)
            ?: if (s.extractMp3 || !s.hasVideo) "mp3" else "mp4"

    /** Postęp 0..100 z linii -progress ffmpeg (out_time_ms / out_time_us). */
    fun parseProgressPercent(line: String, totalMs: Long): Int? {
        if (totalMs <= 0) return null
        val m = Regex("""out_time_(?:ms|us)=(\d+)""").find(line) ?: return null
        val micros = m.groupValues[1].toLongOrNull() ?: return null
        val doneMs = micros / 1000
        return (doneMs * 100 / totalMs).toInt().coerceIn(0, 100)
    }

    fun friendlyFfmpegError(raw: String?): String {
        val r = (raw ?: "").lowercase(Locale.ROOT)
        return when {
            r.contains("no space") -> "Brak wolnego miejsca na telefonie."
            r.contains("invalid data") || r.contains("moov atom not found") ->
                "Plik jest uszkodzony albo ma nieobsługiwany format."
            r.contains("unknown encoder") || r.contains("encoder not found") ->
                "Silnik edycji nie obsługuje tego formatu wyjściowego."
            r.contains("does not contain any stream") || r.contains("matches no streams") ->
                "Plik nie zawiera ścieżki, którą można edytować."
            r.isBlank() -> "Edycja nie powiodła się z nieznanego powodu."
            else -> "Edycja nie powiodła się. Szczegóły: " +
                (raw ?: "").lineSequence().lastOrNull { it.isNotBlank() }?.take(220)
        }
    }
}
