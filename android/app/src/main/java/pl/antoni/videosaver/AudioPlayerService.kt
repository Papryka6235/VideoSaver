package pl.antoni.videosaver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import java.io.File
import kotlin.random.Random

/** Tryb powtarzania odtwarzacza audio. */
enum class AudioRepeatMode { OFF, ONE, ALL }

/**
 * Stan odtwarzania audio współdzielony między serwisem a interfejsem
 * (PlayerActivity). Serwis aktualizuje pola i woła listenerów; UI tylko czyta.
 * Sterowanie wyłącznie przez metody companion object AudioPlayerService.
 */
object AudioPlayerState {
    @Volatile var isActive: Boolean = false          // serwis działa (jest bieżący utwór)
    @Volatile var isPlaying: Boolean = false
    @Volatile var item: MediaItem? = null            // bieżący utwór
    @Volatile var queueIds: LongArray = LongArray(0)
    @Volatile var queueIndex: Int = -1               // indeks w queueIds
    @Volatile var positionMs: Long = 0
    @Volatile var durationMs: Long = 0
    @Volatile var speed: Float = 1f
    @Volatile var repeatMode: AudioRepeatMode = AudioRepeatMode.OFF
    @Volatile var shuffle: Boolean = false
    @Volatile var error: String? = null

    private val listeners = mutableSetOf<() -> Unit>()

    fun addListener(l: () -> Unit) { synchronized(listeners) { listeners.add(l) } }
    fun removeListener(l: () -> Unit) { synchronized(listeners) { listeners.remove(l) } }
    internal fun notifyListeners() {
        val copy = synchronized(listeners) { listeners.toList() }
        copy.forEach { runCatching { it() } }
    }
}

/**
 * Odtwarzanie audio w tle: foreground service (typ mediaPlayback) +
 * MediaSession (sterowanie z powiadomienia, ekranu blokady i słuchawek).
 * Kolejka, powtarzanie (wył/jeden/wszystkie), losowe, prędkość.
 * Odtwarzanie trwa po wyjściu z PlayerActivity; zatrzymanie przyciskiem
 * w powiadomieniu / Stop w odtwarzaczu / AudioPlayerService.stop(context).
 */
class AudioPlayerService : Service() {

    companion object {
        const val ACTION_PLAY_QUEUE = "pl.antoni.videosaver.audio.PLAY_QUEUE"
        const val ACTION_PLAY = "pl.antoni.videosaver.audio.PLAY"
        const val ACTION_PAUSE = "pl.antoni.videosaver.audio.PAUSE"
        const val ACTION_TOGGLE = "pl.antoni.videosaver.audio.TOGGLE"
        const val ACTION_NEXT = "pl.antoni.videosaver.audio.NEXT"
        const val ACTION_PREVIOUS = "pl.antoni.videosaver.audio.PREVIOUS"
        const val ACTION_STOP = "pl.antoni.videosaver.audio.STOP"
        const val ACTION_SEEK = "pl.antoni.videosaver.audio.SEEK"
        const val ACTION_SET_SPEED = "pl.antoni.videosaver.audio.SET_SPEED"
        const val ACTION_SET_REPEAT = "pl.antoni.videosaver.audio.SET_REPEAT"
        const val ACTION_SET_SHUFFLE = "pl.antoni.videosaver.audio.SET_SHUFFLE"

        const val EXTRA_QUEUE_IDS = "queue_ids"
        const val EXTRA_QUEUE_INDEX = "queue_index"
        const val EXTRA_POSITION_MS = "position_ms"
        const val EXTRA_SPEED = "speed"
        const val EXTRA_REPEAT = "repeat"
        const val EXTRA_SHUFFLE = "shuffle"

        /** Dostępne prędkości odtwarzania (wspólne dla audio i wideo). */
        val SPEEDS = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

        private const val CHANNEL_ID = "odtwarzanie_audio"
        private const val NOTIF_ID = 3001

        /** Start odtwarzania kolejki od wskazanego utworu (wznawia pozycję utworu). */
        fun start(context: Context, queueIds: LongArray, index: Int) {
            val intent = Intent(context, AudioPlayerService::class.java)
                .setAction(ACTION_PLAY_QUEUE)
                .putExtra(EXTRA_QUEUE_IDS, queueIds)
                .putExtra(EXTRA_QUEUE_INDEX, index)
            startServiceCompat(context, intent)
        }

        fun play(context: Context) = command(context, ACTION_PLAY)
        fun pause(context: Context) = command(context, ACTION_PAUSE)
        fun togglePlayPause(context: Context) = command(context, ACTION_TOGGLE)
        fun next(context: Context) = command(context, ACTION_NEXT)
        fun previous(context: Context) = command(context, ACTION_PREVIOUS)
        fun stop(context: Context) = command(context, ACTION_STOP)

        fun seekTo(context: Context, positionMs: Long) {
            if (!AudioPlayerState.isActive) return
            command(context, ACTION_SEEK) { putExtra(EXTRA_POSITION_MS, positionMs) }
        }

        fun setSpeed(context: Context, speed: Float) {
            AudioPlayerState.speed = speed
            AudioPlayerState.notifyListeners()
            if (AudioPlayerState.isActive) {
                command(context, ACTION_SET_SPEED) { putExtra(EXTRA_SPEED, speed) }
            }
        }

        fun setRepeatMode(context: Context, mode: AudioRepeatMode) {
            AudioPlayerState.repeatMode = mode
            AudioPlayerState.notifyListeners()
            if (AudioPlayerState.isActive) {
                command(context, ACTION_SET_REPEAT) { putExtra(EXTRA_REPEAT, mode.name) }
            }
        }

        fun setShuffle(context: Context, enabled: Boolean) {
            AudioPlayerState.shuffle = enabled
            AudioPlayerState.notifyListeners()
            if (AudioPlayerState.isActive) {
                command(context, ACTION_SET_SHUFFLE) { putExtra(EXTRA_SHUFFLE, enabled) }
            }
        }

        private fun command(context: Context, action: String, fill: Intent.() -> Unit = {}) {
            if (!AudioPlayerState.isActive && action != ACTION_STOP) return
            val intent = Intent(context, AudioPlayerService::class.java).setAction(action).apply(fill)
            // Serwis już działa w foreground, więc zwykły startService wystarczy;
            // startForegroundService przy martwym serwisie wymusiłby powiadomienie.
            runCatching { context.startService(intent) }
        }

        private fun startServiceCompat(context: Context, intent: Intent) {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
            else context.startService(intent)
        }
    }

    private lateinit var store: Store
    private var player: MediaPlayer? = null
    private var session: MediaSession? = null
    private var queue: List<MediaItem> = emptyList()
    /** Kolejność odtwarzania: indeksy w queue (przy losowym wymieszana, bieżący pierwszy). */
    private var playOrder: MutableList<Int> = mutableListOf()
    private var orderPos: Int = 0
    private var prepared = false
    private var resumeOnFocusGain = false
    private var focusRequest: AudioFocusRequest? = null
    private val handler = Handler(Looper.getMainLooper())

    private val tickRunnable = object : Runnable {
        override fun run() {
            val mp = player
            if (mp != null && prepared) {
                runCatching {
                    AudioPlayerState.positionMs = mp.currentPosition.toLong()
                    AudioPlayerState.durationMs = mp.duration.toLong().coerceAtLeast(0)
                }
                AudioPlayerState.notifyListeners()
            }
            handler.postDelayed(this, 500)
        }
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            // Odłączono słuchawki — pauza, jak w innych odtwarzaczach.
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) pauseInternal()
        }
    }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> { resumeOnFocusGain = false; pauseInternal() }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                resumeOnFocusGain = AudioPlayerState.isPlaying
                pauseInternal()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ->
                runCatching { player?.setVolume(0.2f, 0.2f) }
            AudioManager.AUDIOFOCUS_GAIN -> {
                runCatching { player?.setVolume(1f, 1f) }
                if (resumeOnFocusGain) { resumeOnFocusGain = false; playInternal() }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
        loadPrefs()
        createChannel()
        setupSession()
        registerReceiver(noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        handler.post(tickRunnable)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Start przez startForegroundService wymaga szybkiego startForeground,
        // także gdy komenda okaże się błędna — najpierw powiadomienie, potem obsługa.
        startForegroundCompat(buildNotification())
        when (intent?.action) {
            ACTION_PLAY_QUEUE -> {
                val ids = intent.getLongArrayExtra(EXTRA_QUEUE_IDS) ?: LongArray(0)
                val index = intent.getIntExtra(EXTRA_QUEUE_INDEX, 0)
                playQueue(ids, index)
            }
            ACTION_PLAY -> playInternal()
            ACTION_PAUSE -> pauseInternal()
            ACTION_TOGGLE -> if (AudioPlayerState.isPlaying) pauseInternal() else playInternal()
            ACTION_NEXT -> skip(forward = true, manual = true)
            ACTION_PREVIOUS -> skip(forward = false, manual = true)
            ACTION_SEEK -> seekInternal(intent.getLongExtra(EXTRA_POSITION_MS, 0L))
            ACTION_SET_SPEED -> applySpeed(intent.getFloatExtra(EXTRA_SPEED, 1f))
            ACTION_SET_REPEAT -> {
                AudioPlayerState.repeatMode = runCatching {
                    AudioRepeatMode.valueOf(intent.getStringExtra(EXTRA_REPEAT) ?: "OFF")
                }.getOrDefault(AudioRepeatMode.OFF)
                savePrefs(); publishState()
            }
            ACTION_SET_SHUFFLE -> {
                AudioPlayerState.shuffle = intent.getBooleanExtra(EXTRA_SHUFFLE, false)
                rebuildPlayOrder()
                savePrefs(); publishState()
            }
            ACTION_STOP -> stopPlayback()
            else -> if (queue.isEmpty()) stopPlayback()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        savePosition()
        handler.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(noisyReceiver) }
        abandonFocus()
        releasePlayer()
        session?.apply { isActive = false; release() }
        session = null
        AudioPlayerState.isActive = false
        AudioPlayerState.isPlaying = false
        AudioPlayerState.notifyListeners()
        super.onDestroy()
    }

    // ---------- kolejka / odtwarzanie ----------

    private fun playQueue(ids: LongArray, index: Int) {
        val all = store.allMedia().associateBy { it.id }
        val items = ids.toList().mapNotNull { all[it] }.filter { File(it.path).exists() }
        if (items.isEmpty()) {
            AudioPlayerState.error = "Brak plików do odtworzenia."
            AudioPlayerState.notifyListeners()
            stopPlayback()
            return
        }
        savePosition()
        queue = items
        val startId = ids.getOrNull(index)
        val startIndex = items.indexOfFirst { it.id == startId }.takeIf { it >= 0 }
            ?: index.coerceIn(0, items.lastIndex)
        AudioPlayerState.queueIds = items.map { it.id }.toLongArray()
        AudioPlayerState.error = null
        rebuildPlayOrder(currentIndex = startIndex)
        loadCurrent(resume = true, autoplay = true)
    }

    /** Buduje kolejność odtwarzania; przy losowym bieżący utwór zostaje pierwszy. */
    private fun rebuildPlayOrder(currentIndex: Int = AudioPlayerState.queueIndex) {
        val current = currentIndex.coerceIn(0, (queue.size - 1).coerceAtLeast(0))
        playOrder = if (AudioPlayerState.shuffle && queue.size > 1) {
            val rest = queue.indices.filter { it != current }.shuffled(Random(System.nanoTime()))
            (listOf(current) + rest).toMutableList()
        } else {
            queue.indices.toMutableList()
        }
        orderPos = playOrder.indexOf(current).coerceAtLeast(0)
    }

    private fun currentItem(): MediaItem? = queue.getOrNull(playOrder.getOrNull(orderPos) ?: -1)

    private fun loadCurrent(resume: Boolean, autoplay: Boolean) {
        val item = currentItem()
        if (item == null) { stopPlayback(); return }
        releasePlayer()
        prepared = false
        AudioPlayerState.item = item
        AudioPlayerState.queueIndex = playOrder[orderPos]
        AudioPlayerState.positionMs = 0
        AudioPlayerState.durationMs = item.durationMs
        AudioPlayerState.isActive = true
        AudioPlayerState.isPlaying = false
        publishState()

        val mp = MediaPlayer()
        player = mp
        try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            mp.setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
            mp.setDataSource(item.path)
            mp.setOnPreparedListener { ready ->
                prepared = true
                AudioPlayerState.durationMs = ready.duration.toLong().coerceAtLeast(0)
                val resumeMs = item.lastPositionMs
                if (resume && resumeMs > 3000 && resumeMs < ready.duration - 5000) {
                    ready.seekTo(resumeMs.toInt())
                    AudioPlayerState.positionMs = resumeMs
                }
                applySpeed(AudioPlayerState.speed, keepPaused = !autoplay)
                if (autoplay) playInternal() else publishState()
            }
            mp.setOnCompletionListener { onTrackCompleted() }
            mp.setOnErrorListener { _, _, _ ->
                AudioPlayerState.error = "Nie udało się odtworzyć: ${item.title}"
                // Uszkodzony plik nie blokuje kolejki — idziemy dalej, o ile jest dokąd.
                if (queue.size > 1) skip(forward = true, manual = false) else {
                    AudioPlayerState.isPlaying = false
                    publishState()
                }
                true
            }
            mp.prepareAsync()
        } catch (e: Exception) {
            AudioPlayerState.error = "Nie udało się odtworzyć: ${item.title}"
            AudioPlayerState.isPlaying = false
            publishState()
        }
    }

    private fun onTrackCompleted() {
        val item = currentItem()
        if (item != null) store.setLastPosition(item.id, 0)
        when (AudioPlayerState.repeatMode) {
            AudioRepeatMode.ONE -> {
                runCatching { player?.seekTo(0) }
                AudioPlayerState.positionMs = 0
                playInternal()
            }
            AudioRepeatMode.ALL -> skip(forward = true, manual = false)
            AudioRepeatMode.OFF -> {
                if (orderPos < playOrder.lastIndex) skip(forward = true, manual = false)
                else {
                    // Koniec kolejki: pauza na końcu, powiadomienie zostaje do wznowienia.
                    AudioPlayerState.isPlaying = false
                    AudioPlayerState.positionMs = AudioPlayerState.durationMs
                    publishState()
                }
            }
        }
    }

    private fun skip(forward: Boolean, manual: Boolean) {
        if (queue.isEmpty()) return
        // Poprzedni przy >3 s odtwarzania wraca na początek utworu (jak w Spotify).
        if (!forward && manual && AudioPlayerState.positionMs > 3000) {
            seekInternal(0)
            return
        }
        savePosition()
        val nextPos = if (forward) orderPos + 1 else orderPos - 1
        when {
            nextPos in playOrder.indices -> orderPos = nextPos
            AudioPlayerState.repeatMode == AudioRepeatMode.ALL || manual -> {
                // Ręczne następny/poprzedni zawija kolejkę; automatyczne tylko przy powtarzaniu.
                orderPos = if (forward) 0 else playOrder.lastIndex
                if (AudioPlayerState.shuffle && forward && queue.size > 1) {
                    rebuildPlayOrder(currentIndex = playOrder[orderPos])
                }
            }
            else -> {
                AudioPlayerState.isPlaying = false
                publishState()
                return
            }
        }
        loadCurrent(resume = false, autoplay = true)
    }

    private fun playInternal() {
        val mp = player ?: run {
            if (queue.isNotEmpty()) loadCurrent(resume = true, autoplay = true)
            return
        }
        if (!prepared) return // OnPrepared wystartuje sam (autoplay)
        // Po zakończeniu kolejki play zaczyna utwór od nowa.
        if (!mp.isPlaying && AudioPlayerState.durationMs > 0 &&
            AudioPlayerState.positionMs >= AudioPlayerState.durationMs - 500
        ) {
            runCatching { mp.seekTo(0) }
            AudioPlayerState.positionMs = 0
        }
        if (!requestFocus()) return
        runCatching { mp.start() }
        AudioPlayerState.isPlaying = true
        publishState()
    }

    private fun pauseInternal() {
        val mp = player ?: return
        if (prepared && runCatching { mp.isPlaying }.getOrDefault(false)) {
            runCatching { mp.pause() }
        }
        AudioPlayerState.isPlaying = false
        savePosition()
        publishState()
    }

    private fun seekInternal(positionMs: Long) {
        val mp = player ?: return
        if (!prepared) return
        val target = positionMs.coerceIn(0, AudioPlayerState.durationMs.coerceAtLeast(0))
        runCatching { mp.seekTo(target.toInt()) }
        AudioPlayerState.positionMs = target
        publishState()
    }

    private fun applySpeed(speed: Float, keepPaused: Boolean = !AudioPlayerState.isPlaying) {
        AudioPlayerState.speed = speed
        val mp = player
        if (mp != null && prepared) {
            runCatching {
                mp.playbackParams = PlaybackParams().setSpeed(speed)
                // Na części urządzeń ustawienie prędkości wznawia pauzę — cofamy.
                if (keepPaused && mp.isPlaying) mp.pause()
            }
        }
        savePrefs()
        publishState()
    }

    private fun stopPlayback() {
        savePosition()
        AudioPlayerState.isPlaying = false
        AudioPlayerState.isActive = false
        AudioPlayerState.notifyListeners()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun releasePlayer() {
        player?.let { mp ->
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
        }
        player = null
        prepared = false
    }

    private fun savePosition() {
        val item = AudioPlayerState.item ?: return
        val mp = player ?: return
        if (!prepared) return
        val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(0L)
        val dur = AudioPlayerState.durationMs
        store.setLastPosition(item.id, if (dur > 0 && pos > dur - 3000) 0 else pos)
    }

    // ---------- MediaSession / fokus ----------

    private fun setupSession() {
        session = MediaSession(this, "VideoSaverAudio").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = playInternal()
                override fun onPause() = pauseInternal()
                override fun onSkipToNext() = skip(forward = true, manual = true)
                override fun onSkipToPrevious() = skip(forward = false, manual = true)
                override fun onSeekTo(pos: Long) = seekInternal(pos)
                override fun onStop() = stopPlayback()
            })
            setFlags(
                MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS
            )
            isActive = true
        }
    }

    private fun requestFocus(): Boolean {
        val am = getSystemService(AudioManager::class.java) ?: return true
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setOnAudioFocusChangeListener(focusListener, handler)
            .build()
        focusRequest = request
        return am.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonFocus() {
        val am = getSystemService(AudioManager::class.java) ?: return
        focusRequest?.let { runCatching { am.abandonAudioFocusRequest(it) } }
        focusRequest = null
    }

    // ---------- powiadomienie / stan ----------

    private fun publishState() {
        updateSession()
        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(NOTIF_ID, buildNotification())
        AudioPlayerState.notifyListeners()
    }

    private fun updateSession() {
        val s = session ?: return
        val item = AudioPlayerState.item
        val metadata = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, item?.title ?: "VideoSaver")
            .putString(MediaMetadata.METADATA_KEY_ARTIST, item?.platform ?: "")
            .putLong(MediaMetadata.METADATA_KEY_DURATION, AudioPlayerState.durationMs)
        decodeThumb(item?.thumbPath)?.let {
            metadata.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it)
        }
        s.setMetadata(metadata.build())
        val state = if (AudioPlayerState.isPlaying) PlaybackState.STATE_PLAYING
            else PlaybackState.STATE_PAUSED
        s.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
                        PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO or
                        PlaybackState.ACTION_STOP
                )
                .setState(state, AudioPlayerState.positionMs, AudioPlayerState.speed, SystemClock.elapsedRealtime())
                .build()
        )
    }

    private fun buildNotification(): Notification {
        val item = AudioPlayerState.item
        val openIntent = Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_ITEM_ID, item?.id ?: -1L)
            putExtra(PlayerActivity.EXTRA_QUEUE_IDS, AudioPlayerState.queueIds)
            putExtra(PlayerActivity.EXTRA_QUEUE_INDEX, AudioPlayerState.queueIndex)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPi = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        fun actionPi(action: String, requestCode: Int): PendingIntent = PendingIntent.getService(
            this, requestCode,
            Intent(this, AudioPlayerService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val playing = AudioPlayerState.isPlaying
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(item?.title ?: "VideoSaver — odtwarzanie")
            .setContentText(
                when {
                    AudioPlayerState.error != null -> AudioPlayerState.error
                    queue.size > 1 -> "Utwór ${AudioPlayerState.queueIndex + 1} z ${queue.size}" +
                        if (playing) "" else " • wstrzymane"
                    playing -> "Odtwarzanie"
                    else -> "Wstrzymane"
                }
            )
            .setContentIntent(contentPi)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(playing)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_media_previous, "Poprzedni", actionPi(ACTION_PREVIOUS, 1))
            .addAction(
                if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (playing) "Pauza" else "Odtwarzaj",
                actionPi(ACTION_TOGGLE, 2)
            )
            .addAction(android.R.drawable.ic_media_next, "Następny", actionPi(ACTION_NEXT, 3))
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", actionPi(ACTION_STOP, 4))
        decodeThumb(item?.thumbPath)?.let { builder.setLargeIcon(it) }
        session?.sessionToken?.let { token ->
            builder.setStyle(
                Notification.MediaStyle()
                    .setMediaSession(token)
                    .setShowActionsInCompactView(0, 1, 2)
            )
        }
        return builder.build()
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Odtwarzanie audio", NotificationManager.IMPORTANCE_LOW)
                .apply { description = "Sterowanie odtwarzaniem muzyki w tle" }
        )
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun decodeThumb(path: String?): Bitmap? {
        if (path.isNullOrEmpty()) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 512 && bounds.outHeight / (sample * 2) >= 512) sample *= 2
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull()
    }

    // ---------- preferencje odtwarzacza ----------

    private fun loadPrefs() {
        val p = getSharedPreferences("audio_player", Context.MODE_PRIVATE)
        AudioPlayerState.speed = p.getFloat("speed", 1f)
            .takeIf { s -> SPEEDS.any { it == s } } ?: 1f
        AudioPlayerState.repeatMode = runCatching {
            AudioRepeatMode.valueOf(p.getString("repeat", "OFF") ?: "OFF")
        }.getOrDefault(AudioRepeatMode.OFF)
        AudioPlayerState.shuffle = p.getBoolean("shuffle", false)
    }

    private fun savePrefs() {
        getSharedPreferences("audio_player", Context.MODE_PRIVATE).edit()
            .putFloat("speed", AudioPlayerState.speed)
            .putString("repeat", AudioPlayerState.repeatMode.name)
            .putBoolean("shuffle", AudioPlayerState.shuffle)
            .apply()
    }
}
