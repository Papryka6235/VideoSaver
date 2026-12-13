package pl.antoni.videosaver

import android.app.Activity
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Zgodność kodeków z odtwarzaczem telefonu (v1.2.2).
 *
 * Powód: YouTube serwuje część filmów w AV1/VP9 także w kontenerze MP4.
 * Telefon bez sprzętowego dekodera takiego kodeka (np. Galaxy A25 i AV1)
 * odtwarza sam dźwięk przy czarnym ekranie. Nowe pobrania preferują
 * H.264 + AAC (selektory w Logic/DownloadLogic), a dla już pobranych
 * plików jest wykrywanie kodeka i konwersja do MP4 (H.264) przez ffmpeg.
 */

/** Czysta logika kodeków (bez Androida) — testowana na JVM. */
object CodecLogic {
    /** Czytelna nazwa kodeka na podstawie MIME ze ścieżki pliku. */
    fun friendlyName(mime: String?): String = when (mime?.lowercase(Locale.ROOT)) {
        "video/avc" -> "H.264"
        "video/hevc" -> "H.265 (HEVC)"
        "video/x-vnd.on2.vp9" -> "VP9"
        "video/x-vnd.on2.vp8" -> "VP8"
        "video/av01" -> "AV1"
        "video/mp4v-es" -> "MPEG-4"
        "video/3gpp" -> "H.263"
        "audio/mp4a-latm", "audio/aac" -> "AAC"
        "audio/mpeg" -> "MP3"
        "audio/opus" -> "Opus"
        "audio/vorbis" -> "Vorbis"
        "audio/flac" -> "FLAC"
        "audio/raw" -> "WAV (PCM)"
        "audio/ac3" -> "AC-3"
        "audio/eac3" -> "E-AC-3"
        null, "" -> "nieznany"
        else -> mime.substringAfter('/').uppercase(Locale.ROOT)
    }

    /**
     * Czy plik najpewniej pokaże czarny ekran: jest ścieżka wideo, ale
     * telefon nie ma dla niej sprzętowego dekodera. Sam dekoder programowy
     * (np. c2.android.av1.decoder) w praktyce nie wystarcza odtwarzaczowi
     * przy rozdzielczościach z YouTube — obraz stoi/czarny, dźwięk gra.
     * H.264 ma sprzętowy dekoder praktycznie wszędzie, więc nie alarmujemy.
     */
    fun likelyBlackScreen(
        videoMime: String?,
        hasVideoTrack: Boolean,
        hasHardwareDecoder: Boolean?,
        hasAnyDecoder: Boolean?
    ): Boolean {
        if (!hasVideoTrack) return false
        if (videoMime == null) return hasAnyDecoder == false
        if (videoMime.equals("video/avc", ignoreCase = true)) return hasAnyDecoder == false
        return when {
            hasHardwareDecoder == true -> false
            hasAnyDecoder == false -> true
            // tylko programowy dekoder albo nie udało się ustalić:
            // dla AV1/VP9/HEVC to realne ryzyko czarnego ekranu
            else -> videoMime.lowercase(Locale.ROOT) in
                setOf("video/av01", "video/x-vnd.on2.vp9", "video/hevc")
        }
    }

    /** Dopisek do tytułu kopii po konwersji zgodności. */
    fun convertedTitle(title: String): String =
        if (title.endsWith(" (H.264)")) title else "$title (H.264)"

    /**
     * Argumenty ffmpeg: konwersja do MP4 H.264 + AAC (kopia, oryginał zostaje).
     * Parzyste wymiary (wymóg yuv420p), faststart, postęp przez -progress.
     */
    fun convertArgs(input: String, output: String, hasAudio: Boolean): List<String> {
        val args = mutableListOf(
            "-hide_banner", "-nostdin", "-y",
            "-i", input,
            "-map", "0:v:0"
        )
        if (hasAudio) {
            args += listOf("-map", "0:a:0")
        }
        args += listOf(
            "-vf", "scale=trunc(iw/2)*2:trunc(ih/2)*2",
            "-c:v", "libx264", "-preset", "veryfast", "-crf", "20",
            "-pix_fmt", "yuv420p"
        )
        if (hasAudio) {
            args += listOf("-c:a", "aac", "-b:a", "160k")
        } else {
            args += "-an"
        }
        args += listOf("-movflags", "+faststart", "-progress", "pipe:2", "-nostats", output)
        return args
    }
}

/** Wynik odczytu ścieżek pliku (MediaExtractor + lista dekoderów telefonu). */
data class MediaProbeInfo(
    val videoMime: String?,
    val audioMime: String?,
    val width: Int,
    val height: Int,
    val hasVideoTrack: Boolean,
    val hasAudioTrack: Boolean,
    val hasHardwareDecoder: Boolean?,
    val hasAnyDecoder: Boolean?
) {
    val likelyBlackScreen: Boolean
        get() = CodecLogic.likelyBlackScreen(
            videoMime, hasVideoTrack, hasHardwareDecoder, hasAnyDecoder
        )

    val videoCodecLabel: String get() = CodecLogic.friendlyName(videoMime)
    val audioCodecLabel: String get() = CodecLogic.friendlyName(audioMime)
}

object MediaProbe {
    /** Blokujące (odczyt nagłówka pliku) — wołać poza wątkiem UI. */
    fun probe(path: String): MediaProbeInfo? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(path)
            var videoMime: String? = null
            var audioMime: String? = null
            var width = 0
            var height = 0
            var videoFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                when {
                    mime.startsWith("video/") && videoMime == null -> {
                        videoMime = mime
                        videoFormat = format
                        width = runCatching { format.getInteger(MediaFormat.KEY_WIDTH) }
                            .getOrDefault(0)
                        height = runCatching { format.getInteger(MediaFormat.KEY_HEIGHT) }
                            .getOrDefault(0)
                    }
                    mime.startsWith("audio/") && audioMime == null -> audioMime = mime
                }
            }
            var hardware: Boolean? = null
            var any: Boolean? = null
            if (videoFormat != null && videoMime != null) {
                val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS)
                val decoderName = runCatching {
                    codecs.findDecoderForFormat(videoFormat)
                }.getOrNull()
                any = decoderName != null
                hardware = decoderName?.let { name ->
                    val info = codecs.codecInfos.firstOrNull { it.name == name }
                    when {
                        info == null -> null
                        Build.VERSION.SDK_INT >= 29 -> info.isHardwareAccelerated
                        // starsze Androidy: dekodery Google/AOSP są programowe
                        else -> !name.startsWith("OMX.google.") &&
                            !name.startsWith("c2.android.")
                    }
                }
            }
            MediaProbeInfo(
                videoMime = videoMime,
                audioMime = audioMime,
                width = width,
                height = height,
                hasVideoTrack = videoMime != null,
                hasAudioTrack = audioMime != null,
                hasHardwareDecoder = hardware,
                hasAnyDecoder = any
            )
        } catch (e: Exception) {
            null
        } finally {
            runCatching { extractor.release() }
        }
    }
}

/**
 * Konwersja istniejącego pliku do MP4 (H.264) przez wbudowany ffmpeg.
 * Kopia trafia do prywatnej biblioteki, oryginał zostaje bez zmian.
 * Wspólne dla odtwarzacza (dialog czarnego ekranu) i menu pliku.
 */
object CompatConvert {
    private val io = Executors.newSingleThreadExecutor()

    /**
     * Pokazuje dialog postępu i konwertuje [item]. [onDone] wołane na wątku
     * UI z nowym elementem biblioteki albo null (błąd/anulowanie — komunikat
     * pokazuje już ten helper).
     */
    fun convertWithDialog(
        activity: Activity,
        store: Store,
        item: MediaItem,
        onDone: (MediaItem?) -> Unit
    ) {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()
        val progressBar = ProgressBar(
            activity, null, android.R.attr.progressBarStyleHorizontal
        ).apply { max = 100; progress = 0 }
        val progressLabel = TextView(activity).apply {
            text = "Przygotowywanie konwersji…"
            textSize = 14f
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(8))
            addView(progressLabel)
            addView(progressBar, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) })
        }
        var cancelled = false
        var process: Process? = null
        val dialog = VsDialog.Builder(activity)
            .setTitle("Konwertowanie do MP4 (H.264)…")
            .setMessage(
                "Tworzę kopię zgodną z odtwarzaczem telefonu. " +
                    "Oryginał zostaje bez zmian."
            )
            .setView(box)
            .setCancelable(false)
            .setNegativeButton("Anuluj") { _, _ ->
                cancelled = true
                process?.destroy()
            }
            .create()
        dialog.show()

        io.execute {
            var outFile: File? = null
            try {
                if (!Engine.ensureReady(activity)) throw IllegalStateException(
                    Engine.initError ?: "Silnik konwersji nie jest gotowy."
                )
                val probe = MediaProbe.probe(item.path)
                val hasAudio = probe?.hasAudioTrack ?: true
                val title = CodecLogic.convertedTitle(item.title)
                val existing = store.mediaDir.list()?.toSet() ?: emptySet()
                val fileName = Logic.uniqueFileName(
                    Logic.sanitizeFileName(title), "mp4", existing
                )
                outFile = File(store.mediaDir, fileName)
                val args = CodecLogic.convertArgs(item.path, outFile.absolutePath, hasAudio)
                runFfmpeg(activity, args, item.durationMs, { process = it }) { percent ->
                    activity.runOnUiThread {
                        progressBar.progress = percent
                        progressLabel.text = "Konwertowanie… $percent%"
                    }
                }
                if (cancelled) throw InterruptedException("anulowano")
                if (!outFile.exists() || outFile.length() == 0L) {
                    throw IllegalStateException("Plik wynikowy jest pusty.")
                }
                val thumb = File(store.thumbsDir, outFile.nameWithoutExtension + ".jpg")
                val duration = Engine.extractLocalMetadata(outFile, thumb)
                val newId = store.insertMedia(
                    title = title,
                    file = outFile,
                    thumb = if (thumb.exists() && thumb.length() > 0) thumb else item.thumbPath?.let { File(it) },
                    platform = item.platform,
                    sourceUrl = item.sourceUrl,
                    format = "mp4",
                    durationMs = if (duration > 0) duration else item.durationMs,
                    folderId = item.folderId,
                    tags = item.tags
                )
                val converted = store.mediaById(newId)
                activity.runOnUiThread {
                    dialog.dismiss()
                    Toast.makeText(
                        activity,
                        "Gotowe — kopia H.264 jest w bibliotece: $title",
                        Toast.LENGTH_LONG
                    ).show()
                    onDone(converted)
                }
            } catch (e: Exception) {
                outFile?.let { f -> runCatching { f.delete() } }
                activity.runOnUiThread {
                    dialog.dismiss()
                    Toast.makeText(
                        activity,
                        if (cancelled) "Konwersja anulowana. Oryginał bez zmian."
                        else EditorLogic.friendlyFfmpegError(e.message),
                        Toast.LENGTH_LONG
                    ).show()
                    onDone(null)
                }
            }
        }
    }

    /** Binarka ffmpeg z silnika yt-dlp (jak w edytorze); postęp z -progress. */
    private fun runFfmpeg(
        activity: Activity,
        args: List<String>,
        totalMs: Long,
        onProcess: (Process?) -> Unit,
        onProgress: (Int) -> Unit
    ) {
        val nativeDir = activity.applicationInfo.nativeLibraryDir
        val ffmpeg = File(nativeDir, "libffmpeg.so")
        if (!ffmpeg.exists()) throw IllegalStateException("Brak silnika ffmpeg w aplikacji.")
        val libDir = File(
            activity.noBackupFilesDir, "youtubedl-android/packages/ffmpeg/usr/lib"
        )
        val pb = ProcessBuilder(listOf(ffmpeg.absolutePath) + args)
        pb.redirectErrorStream(true)
        pb.environment()["LD_LIBRARY_PATH"] =
            listOf(libDir.absolutePath, nativeDir).joinToString(":")
        val proc = pb.start()
        onProcess(proc)
        val tail = StringBuilder()
        try {
            proc.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    EditorLogic.parseProgressPercent(line, totalMs)?.let(onProgress)
                    if (line.isNotBlank() && !line.startsWith("frame=") &&
                        !line.startsWith("out_time") && !line.startsWith("progress=")
                    ) {
                        tail.append(line).append('\n')
                        if (tail.length > 4000) tail.delete(0, tail.length - 4000)
                    }
                }
            }
            val code = proc.waitFor()
            if (code != 0) throw IllegalStateException(
                tail.toString().ifBlank { "ffmpeg zakończył się błędem $code" }
            )
        } finally {
            onProcess(null)
        }
    }
}
