package pl.antoni.videosaver

import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Rational
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import java.io.File
import kotlin.math.abs

/**
 * Odtwarzacz w aplikacji (v1.2.0).
 *
 * Extras: "item_id" (Long) — bieżący element; opcjonalnie "queue_ids" (LongArray)
 * i "queue_index" (Int) — kolejka z następny/poprzedni. Starszy extra "mediaId"
 * nadal działa. Bez kolejki budowana jest kolejka z biblioteki (ten sam typ:
 * audio albo wideo), więc następny/poprzedni działa zawsze.
 *
 * Wideo gra lokalnie: pełny ekran, auto-obracanie (sensor), PiP (przycisk
 * i wyjście do ekranu głównego), napisy z pliku .srt/.vtt obok filmu,
 * prędkość, gesty (lewa połowa = jasność, prawa = głośność, podwójne
 * stuknięcie = ±10 s), wznawianie pozycji.
 * Audio gra przez AudioPlayerService (tło, powiadomienie, ekran blokady):
 * okładka, kolejka, powtarzanie, losowe, prędkość. Wyjście z ekranu nie
 * zatrzymuje muzyki.
 */
class PlayerActivity : Activity() {
    companion object {
        const val EXTRA_ITEM_ID = "item_id"
        const val EXTRA_QUEUE_IDS = "queue_ids"
        const val EXTRA_QUEUE_INDEX = "queue_index"
        /** Starsza nazwa extra (MainActivity sprzed v1.2.0) — nadal obsługiwana. */
        const val EXTRA_MEDIA_ID = "mediaId"
        private const val ACTION_PIP_TOGGLE = "pl.antoni.videosaver.PIP_TOGGLE"
    }

    private data class Cue(val startMs: Long, val endMs: Long, val text: String)

    private lateinit var store: Store
    private var pal: Palette = PALETTES[0]
    private val handler = Handler(Looper.getMainLooper())

    private var queue: List<MediaItem> = emptyList()
    private var queueIndex: Int = 0
    private val item: MediaItem? get() = queue.getOrNull(queueIndex)
    private val isAudioMode: Boolean get() = item?.isAudio == true

    // widoki (przebudowywane przy zmianie utworu/filmu)
    private var videoView: VideoView? = null
    private lateinit var controls: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var playButton: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var timeLabel: TextView
    private var subtitleView: TextView? = null
    private var gestureLabel: TextView? = null
    private var speedButton: TextView? = null
    private var subtitleButton: TextView? = null
    private var repeatButton: TextView? = null
    private var shuffleButton: TextView? = null

    // stan wideo
    private var mediaPlayer: MediaPlayer? = null
    private var prepared = false
    private var videoWidth = 0
    private var videoHeight = 0
    private var landscapeLock = false
    private var videoSpeed: Float = 1f
    private var cues: List<Cue> = emptyList()
    private var subtitlesEnabled = true
    private var subtitleFile: File? = null
    private var loadToken = 0
    /** Dialog niezgodnego kodeka pokazujemy raz na wczytanie pliku (v1.2.2). */
    private var compatDialogShown = false
    private var lastProbe: MediaProbeInfo? = null

    private var controlsVisible = true
    private var seeking = false
    private var rebuilding = false

    private val hideRunnable = Runnable { setControlsVisible(false) }
    private val tickRunnable = object : Runnable {
        override fun run() {
            updateProgress()
            handler.postDelayed(this, 250)
        }
    }

    private val audioListener: () -> Unit = {
        runOnUiThread { if (!isFinishing && !isDestroyed) syncAudioUi() }
    }

    private val pipReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_PIP_TOGGLE) togglePlay()
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun fmt(ms: Long): String = if (ms <= 0) "0:00" else Logic.formatDuration(ms)
    private fun speedLabel(speed: Float): String =
        (if (speed == speed.toInt().toFloat()) speed.toInt().toString()
        else speed.toString().replace('.', ',')) + "×"

    // ---------- cykl życia ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        pal = PALETTES[Prefs(this).theme.coerceIn(0, PALETTES.lastIndex)]
        videoSpeed = getSharedPreferences("player", Context.MODE_PRIVATE)
            .getFloat("video_speed", 1f)
            .takeIf { s -> AudioPlayerService.SPEEDS.any { it == s } } ?: 1f
        // Auto-obracanie wg czujnika (przycisk pełnego ekranu blokuje poziom).
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR

        if (!resolveQueue(intent)) {
            Toast.makeText(this, "Plik nie istnieje w bibliotece.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        registerPipReceiver()
        AudioPlayerState.addListener(audioListener)
        loadItem(queueIndex, autoplay = true, resume = true, fromService = false)
        handler.post(tickRunnable)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val oldId = item?.id
        if (!resolveQueue(intent)) return
        // Tapnięcie powiadomienia o tym samym utworze nie restartuje odtwarzania.
        if (item?.id != oldId || !isAudioMode) {
            loadItem(queueIndex, autoplay = true, resume = true, fromService = false)
        } else {
            syncAudioUi()
        }
    }

    /** Ustala kolejkę i bieżący indeks z extras. Zwraca false, gdy nie ma czego grać. */
    private fun resolveQueue(intent: Intent): Boolean {
        val all = store.allMedia().associateBy { it.id }
        val queueIds = intent.getLongArrayExtra(EXTRA_QUEUE_IDS)
        val queueIdxExtra = intent.getIntExtra(EXTRA_QUEUE_INDEX, -1)
        var itemId = intent.getLongExtra(EXTRA_ITEM_ID, -1L)
        if (itemId < 0) itemId = intent.getLongExtra(EXTRA_MEDIA_ID, -1L)

        val items: List<MediaItem>
        var index: Int
        if (queueIds != null && queueIds.isNotEmpty()) {
            items = queueIds.toList().mapNotNull { all[it] }.filter { File(it.path).exists() }
            index = when {
                itemId >= 0 && items.any { it.id == itemId } -> items.indexOfFirst { it.id == itemId }
                queueIdxExtra in queueIds.indices ->
                    items.indexOfFirst { it.id == queueIds[queueIdxExtra] }.takeIf { it >= 0 } ?: 0
                else -> 0
            }
        } else {
            val single = all[itemId]?.takeIf { File(it.path).exists() } ?: return false
            // Kolejka z biblioteki: ten sam typ, kolejność jak w bibliotece.
            items = store.allMedia().filter { it.isAudio == single.isAudio && File(it.path).exists() }
            index = items.indexOfFirst { it.id == single.id }.coerceAtLeast(0)
        }
        if (items.isEmpty()) return false
        queue = items
        queueIndex = index.coerceIn(0, items.lastIndex)
        return true
    }

    override fun onPause() {
        super.onPause()
        if (!isAudioMode) {
            saveVideoPosition()
            // W PiP wideo gra dalej; poza PiP pauza jak dotychczas.
            if (!isInPictureInPictureMode && videoView?.isPlaying == true) {
                videoView?.pause()
                playButton.text = "▶"
            }
        }
        // Audio celowo gra dalej w tle (AudioPlayerService).
    }

    override fun onResume() {
        super.onResume()
        applyImmersive()
        if (isAudioMode) syncAudioUi()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        AudioPlayerState.removeListener(audioListener)
        runCatching { unregisterReceiver(pipReceiver) }
        if (!isAudioMode) saveVideoPosition()
        super.onDestroy()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Wyjście na ekran główny podczas filmu -> PiP (audio gra w tle samo).
        if (!isAudioMode && prepared && videoView?.isPlaying == true && !isFinishing) {
            enterPip()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            handler.removeCallbacks(hideRunnable)
            controls.visibility = View.GONE
            topBar.visibility = View.GONE
            subtitleView?.visibility = View.GONE
        } else {
            setControlsVisible(true)
            applyImmersive()
        }
        updatePipParams()
    }

    // ---------- ładowanie elementu kolejki ----------

    private fun loadItem(index: Int, autoplay: Boolean, resume: Boolean, fromService: Boolean) {
        if (queue.isEmpty()) return
        if (!isAudioMode) saveVideoPosition()
        queueIndex = index.coerceIn(0, queue.lastIndex)
        val media = item ?: return
        loadToken++
        prepared = false
        compatDialogShown = false
        lastProbe = null
        mediaPlayer = null
        cues = emptyList()
        subtitleFile = null
        buildUi(media)

        if (media.isAudio) {
            videoView = null
            val alreadyPlayingThis = AudioPlayerState.isActive &&
                AudioPlayerState.item?.id == media.id &&
                AudioPlayerState.queueIds.contentEquals(queue.map { it.id }.toLongArray())
            if (!fromService && !alreadyPlayingThis) {
                AudioPlayerService.start(this, queue.map { it.id }.toLongArray(), queueIndex)
            }
            syncAudioUi()
        } else {
            // Film przejmuje dźwięk — muzyka w tle nie gra pod filmem.
            if (AudioPlayerState.isActive) AudioPlayerService.stop(this)
            checkCompatThenStart(media, autoplay, resume)
            loadSubtitles(media)
        }
    }

    private fun goTo(index: Int, forward: Boolean) {
        if (queue.isEmpty()) return
        val target = when {
            index < 0 -> queue.lastIndex
            index > queue.lastIndex -> 0
            else -> index
        }
        if (isAudioMode && queue[target].isAudio && AudioPlayerState.isActive) {
            // W obrębie audio kolejką steruje serwis (UI podąży za stanem).
            if (forward) AudioPlayerService.next(this) else AudioPlayerService.previous(this)
        } else {
            loadItem(target, autoplay = true, resume = false, fromService = false)
        }
    }

    // ---------- wideo ----------

    /**
     * Przed startem sprawdzamy kodek pliku (v1.2.2): AV1/VP9 bez sprzętowego
     * dekodera daje czarny ekran przy grającym dźwięku — zamiast tego dialog
     * z konwersją do H.264 albo ponownym pobraniem w zgodnym formacie.
     */
    private fun checkCompatThenStart(media: MediaItem, autoplay: Boolean, resume: Boolean) {
        val token = loadToken
        Thread {
            val probe = MediaProbe.probe(media.path)
            runOnUiThread {
                if (token != loadToken || isFinishing || isDestroyed) return@runOnUiThread
                lastProbe = probe
                if (probe != null && probe.likelyBlackScreen) {
                    setControlsVisible(true)
                    showIncompatibleCodecDialog(media, probe)
                } else {
                    startVideo(media, autoplay, resume)
                }
            }
        }.start()
    }

    private fun showIncompatibleCodecDialog(media: MediaItem, probe: MediaProbeInfo?) {
        if (compatDialogShown || isFinishing || isDestroyed) return
        compatDialogShown = true
        runCatching { videoView?.pause() }
        playButton.text = "▶"
        val codec = probe?.videoCodecLabel ?: "nieobsługiwany"
        val resolution = if (probe != null && probe.width > 0 && probe.height > 0)
            " (${probe.width}×${probe.height})" else ""
        val builder = VsDialog.Builder(this)
            .setTitle("Ten plik ma kodek, którego telefon nie odtwarza")
            .setMessage(
                "Obraz jest zakodowany jako $codec$resolution, a ten telefon nie ma " +
                    "dla niego sprzętowego dekodera — dlatego widać czarny ekran, " +
                    "choć dźwięk działa.\n\n" +
                    "Możesz przekonwertować plik do MP4 (H.264) — kopia trafi do " +
                    "biblioteki, oryginał zostaje" +
                    if (!media.sourceUrl.isNullOrBlank())
                        ", albo pobrać go ponownie w zgodnym formacie." else "."
            )
            .setPositiveButton("Konwertuj do MP4 (H.264)") { _, _ ->
                CompatConvert.convertWithDialog(this, store, media) { converted ->
                    if (converted != null && !isFinishing) {
                        // odtwarzamy od razu zgodną kopię
                        queue = queue.toMutableList().apply {
                            add(queueIndex + 1, converted)
                        }
                        loadItem(queueIndex + 1, autoplay = true, resume = false,
                            fromService = false)
                    }
                }
            }
        if (!media.sourceUrl.isNullOrBlank()) {
            builder.setNeutralButton("Pobierz ponownie w zgodnym formacie") { _, _ ->
                DownloadManager.enqueue(
                    this,
                    DownloadJob(
                        url = media.sourceUrl,
                        title = media.title,
                        platform = Logic.detectPlatform(media.sourceUrl),
                        format = "mp4",
                        height = 1080,
                        durationMs = media.durationMs,
                        force = true
                    )
                )
                Toast.makeText(
                    this,
                    "Pobieranie zgodnej wersji (H.264, do 1080p) dodane do kolejki — " +
                        "zobaczysz je w zakładce Pobieranie.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        builder.setNegativeButton("Zamknij", null).show()
    }

    private fun startVideo(media: MediaItem, autoplay: Boolean, resume: Boolean) {
        val vv = videoView ?: return
        vv.setVideoURI(Uri.fromFile(File(media.path)))
        vv.setOnPreparedListener { mp ->
            mediaPlayer = mp
            prepared = true
            mp.isLooping = false
            videoWidth = mp.videoWidth
            videoHeight = mp.videoHeight
            // dźwięk jest, obrazu nie ma (kodek bez dekodera) — dialog zamiast
            // czarnego ekranu; probe z checkCompatThenStart zwykle łapie to wcześniej
            if (videoWidth <= 0 || videoHeight <= 0) {
                setControlsVisible(true)
                showIncompatibleCodecDialog(media, lastProbe)
                return@setOnPreparedListener
            }
            applyVideoSpeed(videoSpeed, keepPaused = !autoplay)
            val resumeMs = media.lastPositionMs
            if (resume && resumeMs > 3000 && resumeMs < vv.duration - 5000) {
                vv.seekTo(resumeMs.toInt())
                Toast.makeText(this, "Wznowiono od ${fmt(resumeMs)}", Toast.LENGTH_SHORT).show()
            }
            if (autoplay) {
                vv.start()
                playButton.text = "❚❚"
            }
            updatePipParams()
            scheduleHide()
        }
        vv.setOnCompletionListener {
            store.setLastPosition(media.id, 0)
            if (queueIndex < queue.lastIndex) {
                loadItem(queueIndex + 1, autoplay = true, resume = false, fromService = false)
            } else {
                playButton.text = "▶"
                setControlsVisible(true)
            }
        }
        vv.setOnErrorListener { _, _, _ ->
            setControlsVisible(true)
            // błąd odtwarzania wideo = najczęściej nieobsługiwany kodek:
            // ten sam dialog z konwersją co przy czarnym ekranie
            if (lastProbe?.hasVideoTrack != false) {
                showIncompatibleCodecDialog(media, lastProbe)
            } else {
                Toast.makeText(
                    this,
                    "Nie udało się odtworzyć tego pliku.",
                    Toast.LENGTH_LONG
                ).show()
            }
            true
        }
    }

    private fun applyVideoSpeed(speed: Float, keepPaused: Boolean = videoView?.isPlaying != true) {
        videoSpeed = speed
        getSharedPreferences("player", Context.MODE_PRIVATE)
            .edit().putFloat("video_speed", speed).apply()
        speedButton?.text = "Prędkość ${speedLabel(speed)}"
        val mp = mediaPlayer ?: return
        if (!prepared) return
        runCatching {
            mp.playbackParams = PlaybackParams().setSpeed(speed)
            if (keepPaused && mp.isPlaying) mp.pause()
        }
    }

    private fun saveVideoPosition() {
        val media = item ?: return
        if (media.isAudio || !prepared) return
        val vv = videoView ?: return
        val pos = runCatching { vv.currentPosition.toLong() }.getOrDefault(0L)
        val duration = runCatching { vv.duration.toLong() }.getOrDefault(0L)
        if (duration > 0) {
            store.setLastPosition(media.id, if (pos > duration - 3000) 0 else pos)
        }
    }

    // ---------- PiP ----------

    private fun pipSupported(): Boolean =
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun enterPip() {
        if (isAudioMode || !pipSupported()) {
            if (!pipSupported()) {
                Toast.makeText(this, "To urządzenie nie obsługuje PiP.", Toast.LENGTH_SHORT).show()
            }
            return
        }
        runCatching { enterPictureInPictureMode(pipParams()) }
    }

    private fun pipParams(): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
        if (videoWidth > 0 && videoHeight > 0) {
            // Android wymaga proporcji między 0,418 a 2,39.
            val ratio = (videoWidth.toFloat() / videoHeight).coerceIn(0.42f, 2.38f)
            builder.setAspectRatio(Rational((ratio * 1000).toInt(), 1000))
        }
        val playing = videoView?.isPlaying == true
        val toggleIntent = PendingIntent.getBroadcast(
            this, 7,
            Intent(ACTION_PIP_TOGGLE).setPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        builder.setActions(
            listOf(
                RemoteAction(
                    Icon.createWithResource(
                        this,
                        if (playing) android.R.drawable.ic_media_pause
                        else android.R.drawable.ic_media_play
                    ),
                    if (playing) "Pauza" else "Odtwarzaj",
                    if (playing) "Wstrzymaj film" else "Odtwarzaj film",
                    toggleIntent
                )
            )
        )
        return builder.build()
    }

    private fun updatePipParams() {
        if (!isAudioMode && pipSupported() && !isFinishing) {
            runCatching { setPictureInPictureParams(pipParams()) }
        }
    }

    private fun registerPipReceiver() {
        val filter = IntentFilter(ACTION_PIP_TOGGLE)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(pipReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(pipReceiver, filter)
        }
    }

    // ---------- napisy ----------

    /** Szuka pliku napisów obok filmu: <nazwa>.pl.srt/.vtt, <nazwa>.srt/.vtt itd. */
    private fun findSubtitleFile(media: MediaItem): File? {
        val videoFile = File(media.path)
        val dir = videoFile.parentFile ?: return null
        val base = videoFile.name.substringBeforeLast('.', videoFile.name)
        val candidates = listOf(
            "$base.pl.srt", "$base.pl.vtt", "$base.srt", "$base.vtt",
            "$base.pol.srt", "$base.pol.vtt", "$base.en.srt", "$base.en.vtt"
        )
        for (name in candidates) {
            val f = File(dir, name)
            if (f.isFile) return f
        }
        // Dowolny inny wariant językowy: <nazwa>.<język>.srt/.vtt (polski najpierw).
        val others = dir.listFiles { f ->
            f.isFile && f.name.startsWith("$base.") &&
                (f.name.endsWith(".srt", true) || f.name.endsWith(".vtt", true))
        }?.toList().orEmpty()
        return others.sortedBy { if (it.name.contains(".pl.")) 0 else 1 }.firstOrNull()
    }

    private fun loadSubtitles(media: MediaItem) {
        val file = findSubtitleFile(media)
        subtitleFile = file
        updateSubtitleButton()
        if (file == null) return
        val token = loadToken
        Thread {
            val parsed = runCatching { parseSubtitles(file) }.getOrDefault(emptyList())
            runOnUiThread {
                if (token == loadToken && !isFinishing) {
                    cues = parsed
                    updateSubtitleButton()
                    if (parsed.isNotEmpty()) {
                        Toast.makeText(
                            this,
                            "Napisy: ${file.name} (${parsed.size} kwestii)",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }.start()
    }

    private fun parseSubtitles(file: File): List<Cue> {
        val text = file.readText(Charsets.UTF_8).removePrefix("﻿")
        val timeRegex = Regex(
            """(?:(\d+):)?(\d{1,2}):(\d{2})[,.](\d{1,3})\s*-->\s*(?:(\d+):)?(\d{1,2}):(\d{2})[,.](\d{1,3})"""
        )
        fun toMs(h: String?, m: String, s: String, ms: String): Long =
            ((h?.toLongOrNull() ?: 0) * 3600 + m.toLong() * 60 + s.toLong()) * 1000 +
                ms.padEnd(3, '0').take(3).toLong()
        val result = mutableListOf<Cue>()
        for (block in text.split(Regex("""\r?\n\s*\r?\n"""))) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            val timeLineIdx = lines.indexOfFirst { timeRegex.containsMatchIn(it) }
            if (timeLineIdx < 0) continue // nagłówek WEBVTT, NOTE, numer kwestii itd.
            val match = timeRegex.find(lines[timeLineIdx]) ?: continue
            val g = match.groupValues
            val start = toMs(g[1].ifEmpty { null }, g[2], g[3], g[4])
            val end = toMs(g[5].ifEmpty { null }, g[6], g[7], g[8])
            val cueText = lines.drop(timeLineIdx + 1)
                .joinToString("\n")
                .replace(Regex("<[^>]+>"), "")
                .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&nbsp;", " ").replace("&quot;", "\"").replace("&#39;", "'")
                .trim()
            if (cueText.isNotEmpty() && end > start) result.add(Cue(start, end, cueText))
        }
        return result.sortedBy { it.startMs }
    }

    private fun updateSubtitleButton() {
        val btn = subtitleButton ?: return
        when {
            subtitleFile == null -> {
                btn.text = "Napisy: brak"
                btn.alpha = 0.55f
            }
            cues.isEmpty() -> {
                btn.text = "Napisy: wczytywanie…"
                btn.alpha = 0.8f
            }
            else -> {
                btn.text = if (subtitlesEnabled) "Napisy: wł" else "Napisy: wył"
                btn.alpha = 1f
            }
        }
    }

    private fun updateSubtitleText(positionMs: Long) {
        val view = subtitleView ?: return
        if (!subtitlesEnabled || cues.isEmpty() || isInPictureInPictureMode) {
            view.visibility = View.GONE
            return
        }
        val cue = cues.firstOrNull { positionMs in it.startMs until it.endMs }
        if (cue == null) {
            view.visibility = View.GONE
        } else {
            if (view.text != cue.text) view.text = cue.text
            view.visibility = View.VISIBLE
        }
    }

    // ---------- audio: synchronizacja UI ze stanem serwisu ----------

    private fun syncAudioUi() {
        if (!isAudioMode || rebuilding) return
        val stateItem = AudioPlayerState.item
        // Serwis przeszedł do innego utworu (powiadomienie / koniec utworu) —
        // przebuduj ekran pod nowy utwór, bez restartowania serwisu.
        if (AudioPlayerState.isActive && stateItem != null && stateItem.id != item?.id) {
            var idx = queue.indexOfFirst { it.id == stateItem.id }
            if (idx < 0) {
                // Serwis gra inną kolejkę niż ta na ekranie — przejmij jego kolejkę.
                val all = store.allMedia().associateBy { it.id }
                val serviceQueue = AudioPlayerState.queueIds.toList()
                    .mapNotNull { all[it] }.filter { File(it.path).exists() }
                if (serviceQueue.isNotEmpty()) {
                    queue = serviceQueue
                    idx = queue.indexOfFirst { it.id == stateItem.id }
                }
            }
            if (idx >= 0) {
                rebuilding = true
                loadItem(idx, autoplay = true, resume = false, fromService = true)
                rebuilding = false
                return
            }
        }
        playButton.text = if (AudioPlayerState.isPlaying) "❚❚" else "▶"
        speedButton?.text = "Prędkość ${speedLabel(AudioPlayerState.speed)}"
        repeatButton?.text = "Powtarzanie: " + when (AudioPlayerState.repeatMode) {
            AudioRepeatMode.OFF -> "wył"
            AudioRepeatMode.ONE -> "jeden"
            AudioRepeatMode.ALL -> "wszystkie"
        }
        shuffleButton?.text = if (AudioPlayerState.shuffle) "Losowe: wł" else "Losowe: wył"
        AudioPlayerState.error?.let { error ->
            AudioPlayerState.error = null
            Toast.makeText(this, error, Toast.LENGTH_LONG).show()
        }
    }

    // ---------- sterowanie (wspólne) ----------

    private fun togglePlay() {
        if (isAudioMode) {
            if (AudioPlayerState.isActive) {
                AudioPlayerService.togglePlayPause(this)
            } else {
                // Serwis zatrzymany przyciskiem Stop — start od bieżącego utworu.
                AudioPlayerService.start(this, queue.map { it.id }.toLongArray(), queueIndex)
            }
            return
        }
        val vv = videoView ?: return
        if (!prepared) return
        if (vv.isPlaying) {
            vv.pause(); playButton.text = "▶"; saveVideoPosition()
        } else {
            // Po zakończeniu filmu play zaczyna od nowa.
            if (vv.duration > 0 && vv.currentPosition >= vv.duration - 500) vv.seekTo(0)
            vv.start(); playButton.text = "❚❚"
        }
        updatePipParams()
    }

    private fun seekBy(deltaMs: Int) {
        if (isAudioMode) {
            AudioPlayerService.seekTo(this, AudioPlayerState.positionMs + deltaMs)
            return
        }
        val vv = videoView ?: return
        if (!prepared) return
        vv.seekTo((vv.currentPosition + deltaMs).coerceIn(0, vv.duration.coerceAtLeast(0)))
    }

    private fun seekToFraction(fraction: Float) {
        if (isAudioMode) {
            val duration = AudioPlayerState.durationMs.takeIf { it > 0 }
                ?: item?.durationMs ?: 0
            if (duration > 0) AudioPlayerService.seekTo(this, (duration * fraction).toLong())
            return
        }
        val vv = videoView ?: return
        if (prepared && vv.duration > 0) vv.seekTo((vv.duration * fraction).toInt())
    }

    private fun currentPositionMs(): Long =
        if (isAudioMode) AudioPlayerState.positionMs
        else if (prepared) runCatching { videoView?.currentPosition?.toLong() ?: 0L }.getOrDefault(0L)
        else 0L

    private fun currentDurationMs(): Long =
        if (isAudioMode) AudioPlayerState.durationMs.takeIf { it > 0 } ?: item?.durationMs ?: 0
        else if (prepared) runCatching { videoView?.duration?.toLong() ?: 0L }.getOrDefault(0L)
        else item?.durationMs ?: 0

    private fun chooseSpeed() {
        val current = if (isAudioMode) AudioPlayerState.speed else videoSpeed
        val labels = AudioPlayerService.SPEEDS.map { speedLabel(it) }.toTypedArray()
        val checked = AudioPlayerService.SPEEDS.indexOfFirst { it == current }.coerceAtLeast(0)
        VsDialog.Builder(this)
            .setTitle("Prędkość odtwarzania")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                val speed = AudioPlayerService.SPEEDS[which]
                if (isAudioMode) AudioPlayerService.setSpeed(this, speed)
                else applyVideoSpeed(speed)
                dialog.dismiss()
                scheduleHide()
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun showQueue() {
        val labels = queue.mapIndexed { i, media ->
            (if (i == queueIndex) "▶ " else "") + media.title
        }.toTypedArray()
        VsDialog.Builder(this)
            .setTitle("Kolejka (${queueIndex + 1} z ${queue.size})")
            .setItems(labels) { _, which ->
                if (which != queueIndex) {
                    if (isAudioMode && queue[which].isAudio) {
                        AudioPlayerService.start(this, queue.map { it.id }.toLongArray(), which)
                    } else {
                        loadItem(which, autoplay = true, resume = false, fromService = false)
                    }
                }
                scheduleHide()
            }
            .setNegativeButton("Zamknij", null)
            .show()
    }

    private fun toggleFullscreen() {
        landscapeLock = !landscapeLock
        requestedOrientation = if (landscapeLock) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR
        }
        applyImmersive()
    }

    // ---------- budowa UI ----------

    private fun buildUi(media: MediaItem) {
        val root = FrameLayout(this).apply {
            setBackgroundColor(if (media.isAudio) pal.bg else Color.BLACK)
        }
        val gestureDetector = GestureDetector(this, gestureListener(root))

        if (media.isAudio) {
            videoView = null
            val center = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(24), dp(72), dp(24), dp(210))
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setOnTouchListener { _, event -> gestureDetector.onTouchEvent(event) }
            }
            val coverBox = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(220), dp(220))
                background = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(pal.accent, pal.accent2)
                ).apply { cornerRadius = dp(24).toFloat() }
            }
            val cover = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            val thumb = decodeThumb(media.thumbPath, 720)
            if (thumb != null) {
                cover.setImageBitmap(thumb)
                coverBox.addView(cover)
            } else {
                coverBox.addView(TextView(this).apply {
                    text = "♪"; textSize = 84f; setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                    )
                })
            }
            center.addView(coverBox)
            center.addView(TextView(this).apply {
                text = media.title; textSize = 19f; setTextColor(pal.text)
                setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER
                maxLines = 3
                setPadding(0, dp(18), 0, dp(4))
            })
            center.addView(TextView(this).apply {
                text = media.platform; textSize = 13f; setTextColor(pal.muted)
                gravity = Gravity.CENTER
            })
            root.addView(center)
        } else {
            val vv = VideoView(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Gravity.CENTER
                )
                setOnTouchListener { _, event -> gestureDetector.onTouchEvent(event) }
            }
            videoView = vv
            root.addView(vv)
            subtitleView = TextView(this).apply {
                textSize = 18f; setTextColor(Color.WHITE)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                setShadowLayer(6f, 0f, 2f, Color.BLACK)
                setBackgroundColor(0x66000000)
                setPadding(dp(14), dp(6), dp(14), dp(6))
                visibility = View.GONE
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                ).apply { bottomMargin = dp(196); leftMargin = dp(16); rightMargin = dp(16) }
            }
            root.addView(subtitleView)
        }

        gestureLabel = TextView(this).apply {
            textSize = 20f; setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER
            setBackgroundColor(0x88000000.toInt())
            setPadding(dp(20), dp(12), dp(20), dp(12))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }
        root.addView(gestureLabel)

        // górny pasek: wstecz + tytuł + pozycja w kolejce
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(36), dp(16), dp(12))
            setBackgroundColor(0x66000000)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        }
        topBar.addView(TextView(this).apply {
            text = "←"; textSize = 26f; setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(10), dp(6), dp(14), dp(6))
            isClickable = true; isFocusable = true
            setOnClickListener { finish() }
        })
        topBar.addView(TextView(this).apply {
            text = media.title; textSize = 16f; setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD); maxLines = 2
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (queue.size > 1) {
            topBar.addView(TextView(this).apply {
                text = "${queueIndex + 1} / ${queue.size}"
                textSize = 13f; setTextColor(Color.WHITE)
                setPadding(dp(10), dp(6), 0, dp(6))
            })
        }
        root.addView(topBar)

        // dolne kontrolki
        controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(26))
            setBackgroundColor(0x66000000)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }
        val seekRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        timeLabel = TextView(this).apply {
            text = "0:00 / ${fmt(media.durationMs)}"; textSize = 13f; setTextColor(Color.WHITE)
        }
        seekBar = SeekBar(this).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(pal.accent)
            thumbTintList = android.content.res.ColorStateList.valueOf(pal.accent)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val duration = currentDurationMs()
                        if (duration > 0) {
                            timeLabel.text = "${fmt(duration * progress / 1000)} / ${fmt(duration)}"
                        }
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {
                    seeking = true; handler.removeCallbacks(hideRunnable)
                }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    seeking = false
                    seekToFraction((sb?.progress ?: 0) / 1000f)
                    scheduleHide()
                }
            })
        }
        seekRow.addView(seekBar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        seekRow.addView(
            timeLabel,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(10) }
        )
        controls.addView(seekRow)

        // rząd główny: poprzedni / -10 / play / +10 / następny
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        }
        buttons.addView(controlButton("⏮") { goTo(queueIndex - 1, forward = false) })
        buttons.addView(controlButton("−10 s") { seekBy(-10_000) })
        playButton = controlButton("▶") { togglePlay() }
        buttons.addView(playButton)
        buttons.addView(controlButton("+10 s") { seekBy(10_000) })
        buttons.addView(controlButton("⏭") { goTo(queueIndex + 1, forward = true) })
        controls.addView(buttons)

        // rząd opcji (przewijany poziomo, gdy się nie mieści)
        val options = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        speedButton = controlButton(
            "Prędkość ${speedLabel(if (media.isAudio) AudioPlayerState.speed else videoSpeed)}"
        ) { chooseSpeed() }
        options.addView(speedButton)
        if (media.isAudio) {
            repeatButton = controlButton("Powtarzanie: wył") {
                val next = when (AudioPlayerState.repeatMode) {
                    AudioRepeatMode.OFF -> AudioRepeatMode.ONE
                    AudioRepeatMode.ONE -> AudioRepeatMode.ALL
                    AudioRepeatMode.ALL -> AudioRepeatMode.OFF
                }
                AudioPlayerService.setRepeatMode(this, next)
                syncAudioUi()
            }
            options.addView(repeatButton)
            shuffleButton = controlButton("Losowe: wył") {
                AudioPlayerService.setShuffle(this, !AudioPlayerState.shuffle)
                syncAudioUi()
            }
            options.addView(shuffleButton)
            options.addView(controlButton("Kolejka") { showQueue() })
            options.addView(controlButton("■ Stop") {
                AudioPlayerService.stop(this)
                playButton.text = "▶"
                Toast.makeText(this, "Odtwarzanie zatrzymane.", Toast.LENGTH_SHORT).show()
            })
        } else {
            subtitleButton = controlButton("Napisy: brak") {
                when {
                    subtitleFile == null -> Toast.makeText(
                        this,
                        "Brak pliku napisów (.srt/.vtt) obok filmu.",
                        Toast.LENGTH_SHORT
                    ).show()
                    cues.isEmpty() -> Toast.makeText(
                        this, "Napisy jeszcze się wczytują…", Toast.LENGTH_SHORT
                    ).show()
                    else -> {
                        subtitlesEnabled = !subtitlesEnabled
                        updateSubtitleButton()
                        updateSubtitleText(currentPositionMs())
                    }
                }
            }
            options.addView(subtitleButton)
            options.addView(controlButton("PiP") { enterPip() })
            options.addView(controlButton("⛶ Pełny ekran") { toggleFullscreen() })
            options.addView(controlButton("Kolejka") { showQueue() })
        }
        controls.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(options)
        })

        controls.addView(sliderRow("Głośność", volumePercent()) { percent ->
            setVolumePercent(percent)
        })
        controls.addView(sliderRow("Jasność", brightnessPercent()) { percent ->
            setBrightnessPercent(percent)
        })
        if (media.isAudio) {
            controls.addView(TextView(this).apply {
                text = "Gra w tle po wyjściu z ekranu — sterowanie w powiadomieniu."
                textSize = 12f; setTextColor(0xFFCCCCCC.toInt()); gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, 0)
            })
        }
        root.addView(controls)
        setContentView(root)
        controlsVisible = true
        applyImmersive()
        updateSubtitleButton()
        if (!media.isAudio) scheduleHide()
    }

    private fun controlButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label; textSize = 15f; setTextColor(Color.WHITE)
        setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            setColor(pal.accent); cornerRadius = dp(999).toFloat()
        }
        setPadding(dp(16), dp(9), dp(16), dp(9))
        isClickable = true; isFocusable = true
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { rightMargin = dp(8) }
        setOnClickListener { onClick(); scheduleHide() }
    }

    private fun sliderRow(label: String, initial: Int, onChange: (Int) -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        row.addView(TextView(this).apply {
            text = label; textSize = 13f; setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(dp(84), ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        row.addView(SeekBar(this).apply {
            max = 100; progress = initial
            progressTintList = android.content.res.ColorStateList.valueOf(pal.accent)
            thumbTintList = android.content.res.ColorStateList.valueOf(pal.accent)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) onChange(progress)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {
                    handler.removeCallbacks(hideRunnable)
                }
                override fun onStopTrackingTouch(sb: SeekBar?) { scheduleHide() }
            })
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    // ---------- gesty: jasność / głośność / stuknięcia ----------

    private fun gestureListener(root: View): GestureDetector.SimpleOnGestureListener =
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (!isAudioMode) setControlsVisible(!controlsVisible)
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                val forward = e.x > root.width / 2
                seekBy(if (forward) 10_000 else -10_000)
                showGestureLabel(if (forward) "+10 s" else "−10 s")
                return true
            }

            override fun onScroll(
                e1: MotionEvent?, e2: MotionEvent,
                distanceX: Float, distanceY: Float
            ): Boolean {
                if (abs(distanceY) < abs(distanceX)) return false
                val height = root.height.coerceAtLeast(1)
                // Pełny przesuw ekranu = ok. 150% zakresu, żeby gest był wygodny.
                val deltaPercent = (distanceY / height * 150).toInt()
                if (deltaPercent == 0) return true
                if (e2.x < root.width / 2) {
                    val percent = (brightnessPercent() + deltaPercent).coerceIn(2, 100)
                    setBrightnessPercent(percent)
                    showGestureLabel("Jasność $percent%")
                } else {
                    val percent = (volumePercent() + deltaPercent).coerceIn(0, 100)
                    setVolumePercent(percent)
                    showGestureLabel("Głośność $percent%")
                }
                return true
            }
        }

    private fun showGestureLabel(text: String) {
        val label = gestureLabel ?: return
        label.text = text
        label.visibility = View.VISIBLE
        handler.removeCallbacks(hideGestureRunnable)
        handler.postDelayed(hideGestureRunnable, 700)
    }

    private val hideGestureRunnable = Runnable { gestureLabel?.visibility = View.GONE }

    // ---------- głośność / jasność ----------

    private fun volumePercent(): Int {
        val am = getSystemService(AudioManager::class.java) ?: return 50
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max
    }

    private fun setVolumePercent(percent: Int) {
        val am = getSystemService(AudioManager::class.java) ?: return
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        am.setStreamVolume(
            AudioManager.STREAM_MUSIC, (max * percent.coerceIn(0, 100) / 100).coerceIn(0, max), 0
        )
    }

    private fun brightnessPercent(): Int {
        val b = window.attributes.screenBrightness
        return if (b < 0) 60 else (b * 100).toInt().coerceIn(2, 100)
    }

    private fun setBrightnessPercent(percent: Int) {
        val attrs = window.attributes
        attrs.screenBrightness = (percent.coerceIn(2, 100) / 100f).coerceIn(0.02f, 1f)
        window.attributes = attrs
    }

    // ---------- pasek postępu / widoczność kontrolek ----------

    private fun applyImmersive() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)
        }
    }

    private fun setControlsVisible(visible: Boolean) {
        if (isInPictureInPictureMode) return
        controlsVisible = visible
        val v = if (visible) View.VISIBLE else View.GONE
        controls.visibility = v
        topBar.visibility = v
        (subtitleView?.layoutParams as? FrameLayout.LayoutParams)?.let { params ->
            params.bottomMargin = if (visible) dp(196) else dp(36)
            subtitleView?.layoutParams = params
        }
        if (visible) scheduleHide() else handler.removeCallbacks(hideRunnable)
    }

    private fun scheduleHide() {
        handler.removeCallbacks(hideRunnable)
        // Kontrolki audio zostają na ekranie; ukrywamy tylko przy wideo.
        if (controlsVisible && !isAudioMode && !isInPictureInPictureMode) {
            handler.postDelayed(hideRunnable, 3500)
        }
    }

    private fun updateProgress() {
        if (isFinishing || isDestroyed || !::seekBar.isInitialized) return
        val duration = currentDurationMs()
        val position = currentPositionMs()
        if (!seeking && duration > 0) {
            seekBar.progress = (position * 1000 / duration).toInt().coerceIn(0, 1000)
            timeLabel.text = "${fmt(position)} / ${fmt(duration)}"
        }
        if (isAudioMode) {
            val playing = AudioPlayerState.isPlaying
            if (playButton.text != if (playing) "❚❚" else "▶") {
                playButton.text = if (playing) "❚❚" else "▶"
            }
        } else {
            val playing = videoView?.isPlaying == true
            if (playButton.text != if (playing) "❚❚" else "▶") {
                playButton.text = if (playing) "❚❚" else "▶"
            }
            updateSubtitleText(position)
        }
    }

    private fun decodeThumb(path: String?, targetPx: Int) = runCatching {
        if (path.isNullOrEmpty()) return@runCatching null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetPx &&
            bounds.outHeight / (sample * 2) >= targetPx
        ) sample *= 2
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()
}
