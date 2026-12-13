package pl.antoni.videosaver

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

data class Preview(
    val title: String,
    val thumbnailUrl: String?,
    val durationMs: Long,
    val uploader: String?,
    val platform: Platform,
    val heights: List<Int>,
    val sizeBytes: Long?,
    val ext: String?,
    val subtitleLangs: List<String> = emptyList()
)

/** Inicjalizacja i aktualizacja silnika yt-dlp (youtubedl-android, jak w Seal). */
object Engine {
    @Volatile var status: String = "Silnik pobierania: przygotowywanie…"
        private set
    @Volatile var ready: Boolean = false
        private set
    @Volatile var initError: String? = null
        private set

    private val io = Executors.newSingleThreadExecutor()
    private val listeners = mutableSetOf<() -> Unit>()
    @Volatile private var initStarted = false

    fun addListener(l: () -> Unit) { synchronized(listeners) { listeners.add(l) } }
    fun removeListener(l: () -> Unit) { synchronized(listeners) { listeners.remove(l) } }
    private fun notifyListeners() {
        val copy = synchronized(listeners) { listeners.toList() }
        copy.forEach { runCatching { it() } }
    }

    private fun setStatus(s: String) { status = s; notifyListeners() }

    fun initAsync(context: Context) {
        if (initStarted) return
        initStarted = true
        val app = context.applicationContext
        io.execute {
            try {
                setStatus("Silnik pobierania: inicjalizacja yt-dlp…")
                YoutubeDL.getInstance().init(app)
                runCatching { FFmpeg.getInstance().init(app) }
                ready = true
                val prefs = Prefs(app)
                val version = runCatching { YoutubeDL.getInstance().version(app) }.getOrNull()
                if (!version.isNullOrBlank()) prefs.engineVersion = version
                setStatus("Silnik pobierania gotowy" + if (version.isNullOrBlank()) "" else " (yt-dlp $version)")
                // automatyczna aktualizacja przy pierwszym uruchomieniu / co 7 dni, w tle
                val stale = System.currentTimeMillis() - prefs.engineUpdatedAt > 7L * 24 * 3600 * 1000
                if (stale) updateInternal(app)
            } catch (e: Exception) {
                ready = false
                initError = e.message
                setStatus("Silnik pobierania niedostępny: ${Logic.friendlyError(e.message)} Biblioteka, odtwarzacz i import nadal działają.")
            }
        }
    }

    fun updateAsync(context: Context, onDone: (String) -> Unit) {
        val app = context.applicationContext
        io.execute {
            val msg = try {
                if (!ready) {
                    YoutubeDL.getInstance().init(app)
                    runCatching { FFmpeg.getInstance().init(app) }
                    ready = true
                }
                updateInternal(app)
            } catch (e: Exception) {
                "Aktualizacja silnika nie powiodła się: ${Logic.friendlyError(e.message)}"
            }
            onDone(msg)
        }
    }

    private fun updateInternal(app: Context): String {
        return try {
            setStatus("Silnik pobierania: sprawdzanie aktualizacji yt-dlp…")
            val result = YoutubeDL.getInstance().updateYoutubeDL(app, YoutubeDL.UpdateChannel.NIGHTLY)
            val prefs = Prefs(app)
            prefs.engineUpdatedAt = System.currentTimeMillis()
            val version = runCatching { YoutubeDL.getInstance().version(app) }.getOrNull()
            if (!version.isNullOrBlank()) prefs.engineVersion = version
            val msg = when (result) {
                YoutubeDL.UpdateStatus.DONE -> "Silnik pobierania zaktualizowany" + if (version.isNullOrBlank()) "." else " do wersji $version."
                YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "Silnik pobierania jest aktualny" + if (version.isNullOrBlank()) "." else " (wersja $version)."
                else -> "Sprawdzono aktualizacje silnika."
            }
            setStatus(msg)
            msg
        } catch (e: Exception) {
            val msg = "Nie udało się zaktualizować silnika: ${Logic.friendlyError(e.message)}"
            setStatus(if (ready) "Silnik pobierania gotowy (aktualizacja nie powiodła się)." else msg)
            msg
        }
    }

    /** Blokujące — wołać poza wątkiem UI. Czeka na inicjalizację silnika. */
    fun ensureReady(context: Context): Boolean {
        initAsync(context)
        var waited = 0
        while (!ready && initError == null && waited < 120_000) {
            Thread.sleep(250); waited += 250
        }
        return ready
    }

    fun fetchPreview(context: Context, url: String): Preview {
        val platform = Logic.detectPlatform(url)
        if (platform == Platform.DIRECT) return directPreview(url)
        if (!ensureReady(context)) throw IllegalStateException(initError ?: "Silnik pobierania nie jest gotowy.")
        val info = YoutubeDL.getInstance().getInfo(url)
        val heights = Logic.availableHeights((info.formats ?: arrayListOf()).map { it.height })
        return Preview(
            title = info.title?.takeIf { it.isNotBlank() } ?: info.fulltitle?.takeIf { it.isNotBlank() } ?: "Bez tytułu",
            thumbnailUrl = info.thumbnail,
            durationMs = if (info.duration > 0) info.duration * 1000L else 0L,
            uploader = info.uploader,
            platform = platform,
            heights = heights,
            sizeBytes = when {
                info.fileSize > 0 -> info.fileSize
                info.fileSizeApproximate > 0 -> info.fileSizeApproximate
                else -> null
            },
            ext = info.ext,
            subtitleLangs = runCatching { fetchSubtitleLangs(url) }.getOrDefault(emptyList())
        )
    }

    private fun directPreview(url: String): Preview {
        val ext = Logic.directExtension(url)
        var size: Long? = null
        var fileName: String? = null
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = 15_000; readTimeout = 15_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "VideoSaver/1.0 (Android)")
            }
            val code = conn.responseCode
            if (code in 200..399) {
                val len = conn.contentLengthLong
                if (len > 0) size = len
                val disp = conn.getHeaderField("Content-Disposition")
                fileName = disp?.substringAfter("filename=", "")?.trim('"', ' ', ';')?.takeIf { it.isNotEmpty() }
            }
        } catch (e: Exception) {
            throw IllegalStateException(Logic.friendlyError(e.message))
        } finally {
            conn?.disconnect()
        }
        val fromUrl = url.substringBefore('?').substringAfterLast('/').substringBeforeLast('.')
        val title = (fileName?.substringBeforeLast('.') ?: fromUrl)
            .replace('_', ' ').replace('-', ' ').trim()
            .ifEmpty { "Plik z linku" }
        return Preview(title, null, 0L, Logic.hostOf(url), Platform.DIRECT, emptyList(), size, ext)
    }

    fun downloadThumbnail(thumbUrl: String?, dest: File): Boolean {
        if (thumbUrl.isNullOrBlank()) return false
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(thumbUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000; readTimeout = 20_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "VideoSaver/1.0 (Android)")
            }
            if (conn.responseCode !in 200..299) return false
            val bmp = BitmapFactory.decodeStream(conn.inputStream) ?: return false
            dest.parentFile?.mkdirs()
            FileOutputStream(dest).use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            dest.exists() && dest.length() > 0
        } catch (e: Exception) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    /** Miniatura + czas trwania z lokalnego pliku. Zwraca czas trwania w ms (0, gdy nieznany). */
    fun extractLocalMetadata(file: File, thumbDest: File?): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            if (thumbDest != null && (thumbDest.exists().not() || thumbDest.length() == 0L)) {
                val frame: Bitmap? = runCatching {
                    retriever.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }.getOrNull() ?: runCatching { retriever.frameAtTime }.getOrNull()
                if (frame != null) {
                    thumbDest.parentFile?.mkdirs()
                    FileOutputStream(thumbDest).use { frame.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                } else {
                    val embedded = retriever.embeddedPicture
                    if (embedded != null) {
                        val bmp = BitmapFactory.decodeByteArray(embedded, 0, embedded.size)
                        if (bmp != null) {
                            thumbDest.parentFile?.mkdirs()
                            FileOutputStream(thumbDest).use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                        }
                    }
                }
            }
            duration
        } catch (e: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Sprawdza, czy link jest playlistą (yt-dlp --flat-playlist, bez pobierania mediów).
     * Blokujące — wołać poza wątkiem UI. Zwraca null, gdy to nie playlista.
     * [processId] pozwala anulować sprawdzanie przez cancelPlaylistCheck().
     */
    fun fetchPlaylist(context: Context, url: String, processId: String): PlaylistInfo? {
        val platform = Logic.detectPlatform(url)
        if (platform == Platform.DIRECT) return null
        if (!ensureReady(context)) throw IllegalStateException(initError ?: "Silnik pobierania nie jest gotowy.")
        val request = YoutubeDLRequest(url)
        request.addOption("--flat-playlist")
        request.addOption("--dump-single-json")
        request.addOption("--no-warnings")
        request.addOption("--ignore-errors")
        request.addOption("--socket-timeout", "30")
        // jedna pozycja ponad limit, żeby wykryć playlistę dłuższą niż limit
        request.addOption("--playlist-end", (PlaylistLogic.MAX_ENTRIES + 1).toString())
        val response = YoutubeDL.getInstance().execute(request, processId)
        return PlaylistLogic.parsePlaylistJson(response.out, platform)
    }

    fun cancelPlaylistCheck(processId: String) {
        runCatching { YoutubeDL.getInstance().destroyProcessById(processId) }
    }

    /**
     * Języki napisów (zwykłych i automatycznych) z metadanych yt-dlp.
     * Blokujące — wołać poza wątkiem UI. Pusta lista, gdy brak napisów/błąd.
     */
    fun fetchSubtitleLangs(url: String): List<String> {
        val request = YoutubeDLRequest(url)
        request.addOption("--dump-single-json")
        request.addOption("--skip-download")
        request.addOption("--no-playlist")
        request.addOption("--no-warnings")
        val response = YoutubeDL.getInstance().execute(request, "subs-" + System.nanoTime())
        return parseSubtitleLangs(response.out)
    }

    /** Parsuje klucze subtitles/automatic_captions z JSON yt-dlp (czysta logika). */
    fun parseSubtitleLangs(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val root = com.fasterxml.jackson.databind.ObjectMapper().readTree(json)
            val langs = linkedSetOf<String>()
            listOf("subtitles", "automatic_captions").forEach { field ->
                root.get(field)?.fieldNames()?.forEachRemaining { langs.add(it) }
            }
            // polski i angielski na górze, reszta alfabetycznie; bez wariantów typu en-orig
            langs.filter { !it.endsWith("-orig") }
                .sortedWith(compareBy({ when (it) { "pl" -> 0; "en" -> 1; else -> 2 } }, { it }))
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun buildRequest(
        url: String, format: String, height: Int, outputTemplate: String,
        options: DownloadOptions = DownloadOptions(),
        sectionStart: Long = -1, sectionEnd: Long = -1
    ): YoutubeDLRequest {
        val request = YoutubeDLRequest(url)
        request.addOption("--no-playlist")
        request.addOption("--no-warnings")
        request.addOption("--newline")
        if (DownloadLogic.isAudioFormat(format)) {
            request.addOption("-f", Logic.mp3FormatSelector())
        } else {
            request.addOption("-f", DownloadLogic.videoSelector(format, height, options.preferCompatCodecs))
        }
        // napisy, metadane, okładka, rozdziały, SponsorBlock, fragment,
        // równoległe fragmenty i limit prędkości (DownloadLogic)
        val optArgs = DownloadLogic.ytDlpOptionArgs(options, format, sectionStart, sectionEnd)
        var i = 0
        while (i < optArgs.size) {
            val arg = optArgs[i]
            if (arg.startsWith("--") && i + 1 < optArgs.size && !optArgs[i + 1].startsWith("--")) {
                request.addOption(arg, optArgs[i + 1]); i += 2
            } else {
                request.addOption(arg); i += 1
            }
        }
        request.addOption("-o", outputTemplate)
        return request
    }
}
