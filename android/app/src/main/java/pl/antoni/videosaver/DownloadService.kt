package pl.antoni.videosaver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.yausername.youtubedl_android.YoutubeDL
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

data class DownloadJob(
    val id: String = UUID.randomUUID().toString(),
    val url: String,
    val title: String,
    val platform: Platform,
    val format: String, // mp4 / mp3
    val height: Int,    // 0 = najlepsza
    val thumbnailUrl: String? = null,
    val durationMs: Long = 0L,
    /** Paczka playlisty: wspólne id, tytuł i link playlisty (do podsumowania). */
    val batchId: String? = null,
    val batchTitle: String? = null,
    val batchUrl: String? = null,
    val uploader: String? = null,
    val playlistIndex: Int = 0,
    /** Fragment filmu w sekundach (-1 = bez granicy). */
    val sectionStart: Long = -1,
    val sectionEnd: Long = -1,
    /** Pobierz mimo wykrytego duplikatu (świadoma decyzja użytkownika). */
    val force: Boolean = false,
    /** Wstrzymane przez użytkownika — widoczne w kolejce, nie startuje samo. */
    val paused: Boolean = false,
    /** Priorytet — zadanie stoi na początku kolejki. */
    val priority: Boolean = false,
    /** Ile automatycznych ponowień po błędzie sieciowym już wykorzystano. */
    val attempts: Int = 0,
    /**
     * Baza nazwy pliku wyjściowego ustalona przy pierwszej próbie
     * (yt-dlp: bez rozszerzenia, plik bezpośredni: pełna nazwa pliku).
     * Dzięki niej pauza/ponowienie wznawia ten sam plik .part zamiast
     * zaczynać od zera pod nową nazwą.
     */
    val outputBase: String? = null,
    /** Moment dodania do kolejki (harmonogram liczy od niego godzinę startu). */
    val enqueuedAtMs: Long = System.currentTimeMillis(),
    /** Nie startuj przed tym momentem (backoff auto-ponawiania). */
    val retryAfterMs: Long = 0L,
    /** Ręczne „Pobierz teraz” — omija godzinę startu harmonogramu. */
    val scheduleBypass: Boolean = false
)

data class DownloadState(
    val job: DownloadJob,
    val progress: Float = -1f, // -1 = nieznany
    val etaSeconds: Long = -1L,
    val speedBytesPerSec: Long? = null,
    val statusText: String = "W kolejce…"
)

/**
 * Kolejka i stan pobierań — współdzielone między serwisem a interfejsem.
 *
 * Równoległość: limit SchedulePrefs.maxParallel (1–3, domyślnie 1).
 * [currents] zwraca wszystkie bieżące pobrania, [current] pierwsze z nich
 * (kompatybilność z dotychczasowym UI).
 *
 * Kolejka jest zapisywana w SharedPreferences ("queuedJobsJson") przy każdej
 * zmianie struktury i odtwarzana po restarcie procesu — dzięki temu
 * harmonogram działa też, gdy system zabije aplikację w czasie oczekiwania.
 * W trybie incognito kolejka nie jest zapisywana. Bieżące zadanie po śmierci
 * procesu wraca do kolejki (plik .part zostaje, yt-dlp wznawia przez
 * --continue), ale podsumowanie paczki playlisty może się wtedy nie pokazać.
 */
object DownloadManager {
    private val lock = Any()
    private val queue = mutableListOf<DownloadJob>()
    private val running = LinkedHashMap<String, DownloadState>()
    private val cancelRequested = mutableSetOf<String>()
    private val pauseRequested = mutableSetOf<String>()
    private val listeners = mutableSetOf<() -> Unit>()
    private val batches = BatchTracker()
    private val trackedBatches = mutableSetOf<String>()
    @Volatile private var appContext: Context? = null
    private var restored = false

    /**
     * Podpina kontekst aplikacji (potrzebny do odtwarzania/zapisywania kolejki,
     * widgetu i startu serwisu z resumeJob/resumeAll). Wołać w MainActivity.onCreate,
     * robią to też enqueue/startService/serwis/widget/odbiornik alarmu.
     */
    fun attachContext(context: Context) {
        val app = context.applicationContext
        var restoredJobs = false
        synchronized(lock) {
            if (appContext == null) appContext = app
            if (!restored) {
                restored = true
                restoredJobs = restoreLocked(app)
            }
        }
        if (restoredJobs) notifyListeners()
    }

    fun addListener(l: () -> Unit) { synchronized(listeners) { listeners.add(l) } }
    fun removeListener(l: () -> Unit) { synchronized(listeners) { listeners.remove(l) } }
    fun notifyListeners() {
        val copy = synchronized(listeners) { listeners.toList() }
        copy.forEach { runCatching { it() } }
        appContext?.let { ctx -> runCatching { VideoSaverWidget.updateAll(ctx) } }
    }

    fun queuedJobs(): List<DownloadJob> = synchronized(lock) { queue.toList() }

    /** Wszystkie bieżące pobrania (1–3 zależnie od limitu równoległości). */
    fun currents(): List<DownloadState> = synchronized(lock) { running.values.toList() }

    /** Pierwsze bieżące pobieranie (kompatybilność z dotychczasowym UI). */
    val current: DownloadState? get() = currents().firstOrNull()

    fun stateFor(jobId: String): DownloadState? = synchronized(lock) { running[jobId] }

    fun enqueue(context: Context, job: DownloadJob) {
        attachContext(context)
        synchronized(lock) {
            if (job.priority) insertPriorityLocked(job) else queue.add(job)
            persistLocked()
        }
        notifyListeners()
        startService(context)
    }

    /** Cała playlista / zaznaczone filmy: jedna paczka, podsumowanie na końcu. */
    fun enqueueBatch(context: Context, jobs: List<DownloadJob>, batchTitle: String, batchUrl: String) {
        if (jobs.isEmpty()) return
        attachContext(context)
        val batchId = jobs.first().batchId
        if (batchId != null) {
            batches.register(batchId, batchTitle, batchUrl, jobs.first().platform.label, jobs.size)
            synchronized(lock) { trackedBatches.add(batchId) }
        }
        synchronized(lock) {
            jobs.forEach { if (it.priority) insertPriorityLocked(it) else queue.add(it) }
            persistLocked()
        }
        notifyListeners()
        startService(context)
    }

    /** Zadanie priorytetowe ląduje przed zadaniami bez priorytetu (za innymi priorytetowymi). */
    private fun insertPriorityLocked(job: DownloadJob) {
        val index = queue.indexOfFirst { !it.priority }.let { if (it < 0) queue.size else it }
        queue.add(index, job)
    }

    /**
     * Startuje serwis pobierania. Z tła (alarm harmonogramu) Android 12+ może
     * odmówić startu foreground service — wtedy pokazujemy powiadomienie
     * z przyciskiem „Pobierz teraz” i ustawiamy alarm na ponowną próbę.
     */
    fun startService(context: Context) {
        attachContext(context)
        val intent = Intent(context, DownloadService::class.java).setAction(DownloadService.ACTION_START)
        try {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
            else context.startService(intent)
        } catch (e: Exception) {
            Schedule.postWaitingNotification(
                context,
                "Pobieranie czeka na rozpoczęcie. Dotknij „Pobierz teraz”, aby je uruchomić."
            )
            Schedule.scheduleWakeup(context, System.currentTimeMillis() + 15L * 60 * 1000)
        }
    }

    /** Wynik zadania z paczki; zwraca podsumowanie, gdy paczka się skończyła. */
    fun recordBatchResult(job: DownloadJob, outcome: String): BatchSummary? {
        val summary = batches.record(job.batchId, outcome)
        if (summary != null) synchronized(lock) { trackedBatches.remove(summary.batchId) }
        return summary
    }

    /** Czy paczka jest znana w tym procesie (po restarcie procesu może nie być). */
    fun isBatchTracked(batchId: String?): Boolean =
        batchId != null && synchronized(lock) { batchId in trackedBatches }

    /**
     * Zdejmuje z kolejki pierwsze zadanie gotowe do startu (nie wstrzymane, po backoffie).
     * Zapis trwałej kolejki celowo dopiero w registerCurrent — inaczej śmierć procesu
     * między zdjęciem z kolejki a rejestracją bieżącego zadania gubiłaby zadanie.
     */
    fun nextJob(): DownloadJob? = synchronized(lock) {
        val now = System.currentTimeMillis()
        val index = queue.indexOfFirst { !it.paused && it.retryAfterMs <= now }
        if (index < 0) null else queue.removeAt(index)
    }

    /** Zdejmuje z kolejki konkretne zadanie (wybór robi dyspozytor serwisu). */
    fun claimJob(jobId: String): DownloadJob? = synchronized(lock) {
        val index = queue.indexOfFirst { it.id == jobId }
        if (index < 0) null else queue.removeAt(index)
    }

    /**
     * Odtwarza kolejkę po restarcie procesu i — jeśli są zadania gotowe do startu —
     * uruchamia serwis (sam przeliczy harmonogram). Wołać z MainActivity.onCreate.
     */
    fun resumeRestored(context: Context) {
        attachContext(context)
        if (hasRunnableQueued()) startService(context)
    }

    fun hasQueued(): Boolean = synchronized(lock) { queue.isNotEmpty() }
    fun hasRunnableQueued(): Boolean = synchronized(lock) { queue.any { !it.paused } }

    /** Rejestruje bieżące pobieranie (woła dyspozytor serwisu przed startem wątku). */
    fun registerCurrent(job: DownloadJob) {
        synchronized(lock) {
            running[job.id] = DownloadState(job, statusText = "Przygotowywanie…")
            persistLocked()
        }
        notifyListeners()
    }

    /** Usuwa bieżące pobieranie i jego flagi anulowania/pauzy. */
    fun removeCurrent(jobId: String) {
        synchronized(lock) {
            running.remove(jobId)
            cancelRequested.remove(jobId)
            pauseRequested.remove(jobId)
            persistLocked()
        }
        notifyListeners()
    }

    /**
     * Kompatybilność ze starym kodem: ustawia bieżące pobieranie,
     * null czyści wszystkie bieżące. Nowy kod: registerCurrent/removeCurrent.
     */
    fun setCurrent(state: DownloadState?) {
        synchronized(lock) {
            if (state == null) running.clear() else running[state.job.id] = state
            persistLocked()
        }
        notifyListeners()
    }

    /** Aktualizuje pierwsze bieżące pobieranie (kompatybilność). */
    fun updateCurrent(transform: (DownloadState) -> DownloadState) {
        current?.job?.id?.let { updateCurrentFor(it, transform) }
    }

    fun updateCurrentFor(jobId: String, transform: (DownloadState) -> DownloadState) {
        synchronized(lock) {
            val old = running[jobId] ?: return
            val new = transform(old)
            running[jobId] = new
            // zmiana strukturalna zadania (nazwa pliku, tytuł) ma przetrwać restart procesu
            if (new.job.outputBase != old.job.outputBase || new.job.title != old.job.title ||
                new.job.thumbnailUrl != old.job.thumbnailUrl
            ) {
                persistLocked()
            }
        }
        notifyListeners()
    }

    /**
     * Anulowanie zadania. Zwraca podsumowanie paczki, jeśli to anulowanie ją zakończyło
     * (wołający pokazuje raport) — w przeciwnym razie null.
     */
    fun requestCancel(jobId: String): BatchSummary? {
        var removedJob: DownloadJob? = null
        var wasRunning = false
        synchronized(lock) {
            val index = queue.indexOfFirst { it.id == jobId }
            if (index >= 0) {
                removedJob = queue.removeAt(index)
            } else if (running.containsKey(jobId)) {
                wasRunning = true
                cancelRequested.add(jobId)
                pauseRequested.remove(jobId) // anulowanie wygrywa z pauzą
            }
            if (removedJob != null) persistLocked()
        }
        if (removedJob != null) {
            notifyListeners()
            return recordBatchResult(removedJob, "ANULOWANO")
        }
        if (wasRunning) {
            runCatching { YoutubeDL.getInstance().destroyProcessById(jobId) }
            notifyListeners()
        }
        return null
    }

    /** Anuluje wszystkie zadania czekające w kolejce (bieżące pobrania trwają dalej). */
    fun cancelQueued(): List<BatchSummary> {
        val removed = synchronized(lock) {
            val copy = queue.toList()
            queue.clear()
            persistLocked()
            copy
        }
        notifyListeners()
        return removed.mapNotNull { recordBatchResult(it, "ANULOWANO") }
    }

    /** Anuluje kolejkę i bieżące pobrania. Zwraca podsumowania zakończonych paczek. */
    fun cancelAll(): List<BatchSummary> {
        val summaries = cancelQueued().toMutableList()
        currents().forEach { state ->
            requestCancel(state.job.id)?.let { summaries.add(it) }
        }
        return summaries
    }

    /**
     * Pauza zadania. W kolejce: oznacza jako wstrzymane. Bieżące: zabija proces
     * yt-dlp (albo przerywa pobieranie bezpośrednie), zadanie wraca na początek
     * kolejki jako wstrzymane, a plik .part zostaje do wznowienia (--continue /
     * nagłówek Range). Zwraca false, gdy zadania nie ma.
     */
    fun pauseJob(jobId: String): Boolean {
        var wasRunning = false
        synchronized(lock) {
            val index = queue.indexOfFirst { it.id == jobId }
            when {
                index >= 0 -> {
                    queue[index] = queue[index].copy(paused = true)
                    persistLocked()
                }
                running.containsKey(jobId) -> {
                    wasRunning = true
                    pauseRequested.add(jobId)
                }
                else -> return false
            }
        }
        if (wasRunning) runCatching { YoutubeDL.getInstance().destroyProcessById(jobId) }
        notifyListeners()
        return true
    }

    /** Pauza wszystkiego: bieżące pobrania zatrzymane, kolejka wstrzymana. */
    fun pauseAll() {
        val runningIds = synchronized(lock) {
            for (i in queue.indices) queue[i] = queue[i].copy(paused = true)
            pauseRequested.addAll(running.keys)
            persistLocked()
            running.keys.toList()
        }
        runningIds.forEach { id -> runCatching { YoutubeDL.getInstance().destroyProcessById(id) } }
        notifyListeners()
    }

    /**
     * Wznowienie / „Pobierz teraz”: odznacza pauzę i omija godzinę startu
     * harmonogramu (Wi-Fi, ładowarka i dozwolone godziny nadal obowiązują).
     */
    fun resumeJob(jobId: String): Boolean {
        val found = synchronized(lock) {
            val index = queue.indexOfFirst { it.id == jobId }
            if (index < 0) {
                false
            } else {
                queue[index] = queue[index].copy(
                    paused = false, scheduleBypass = true, retryAfterMs = 0L
                )
                persistLocked()
                true
            }
        }
        if (found) {
            notifyListeners()
            appContext?.let { startService(it) }
        }
        return found
    }

    fun resumeJob(context: Context, jobId: String): Boolean {
        attachContext(context)
        return resumeJob(jobId)
    }

    /** Wznawia wszystkie wstrzymane/zaplanowane zadania („Pobierz teraz” dla całości). */
    fun resumeAll(startService: Boolean = true) {
        synchronized(lock) {
            for (i in queue.indices) {
                queue[i] = queue[i].copy(paused = false, scheduleBypass = true, retryAfterMs = 0L)
            }
            persistLocked()
        }
        notifyListeners()
        if (startService) appContext?.let { startService(it) }
    }

    fun resumeAll(context: Context) {
        attachContext(context)
        resumeAll(startService = true)
    }

    /** Przesuwa zadanie w kolejce o [delta] pozycji (ujemna = wyżej). */
    fun moveInQueue(jobId: String, delta: Int): Boolean {
        val moved = synchronized(lock) {
            val index = queue.indexOfFirst { it.id == jobId }
            if (index < 0) {
                false
            } else {
                val target = (index + delta).coerceIn(0, queue.lastIndex)
                if (target != index) {
                    val job = queue.removeAt(index)
                    queue.add(target, job)
                    persistLocked()
                }
                true
            }
        }
        if (moved) notifyListeners()
        return moved
    }

    /** Priorytet: zadanie ląduje na początku kolejki. priority=false tylko zdejmuje flagę. */
    fun setPriority(jobId: String, priority: Boolean = true): Boolean {
        val found = synchronized(lock) {
            val index = queue.indexOfFirst { it.id == jobId }
            when {
                index >= 0 -> {
                    val job = queue.removeAt(index).copy(priority = priority)
                    if (priority) queue.add(0, job) else queue.add(index, job)
                    persistLocked()
                    true
                }
                running.containsKey(jobId) -> {
                    val state = running.getValue(jobId)
                    running[jobId] = state.copy(job = state.job.copy(priority = priority))
                    true
                }
                else -> false
            }
        }
        if (found) notifyListeners()
        return found
    }

    /**
     * Zwraca bieżące zadanie do kolejki (pauza / auto-ponowienie / oczekiwanie
     * na warunki) jako jedną operację, bez migotania stanu w UI.
     */
    fun requeueFromRunning(job: DownloadJob, front: Boolean) {
        synchronized(lock) {
            running.remove(job.id)
            cancelRequested.remove(job.id)
            pauseRequested.remove(job.id)
            queue.removeAll { it.id == job.id }
            if (front) queue.add(0, job) else queue.add(job)
            persistLocked()
        }
        notifyListeners()
    }

    fun isCancelRequested(jobId: String): Boolean = synchronized(lock) { jobId in cancelRequested }
    fun isPauseRequested(jobId: String): Boolean = synchronized(lock) { jobId in pauseRequested }
    fun clearCancel(jobId: String) { synchronized(lock) { cancelRequested.remove(jobId) } }
    fun clearPause(jobId: String) { synchronized(lock) { pauseRequested.remove(jobId) } }

    // --- trwała kolejka (SharedPreferences, JSON) ---

    private fun persistLocked() {
        val ctx = appContext ?: return
        val prefs = ctx.getSharedPreferences("videosaver", Context.MODE_PRIVATE)
        if (prefs.getBoolean("incognito", false)) {
            prefs.edit().remove("queuedJobsJson").apply()
            return
        }
        val snapshot = running.values.map { it.job } + queue
        if (snapshot.isEmpty()) {
            prefs.edit().remove("queuedJobsJson").apply()
            return
        }
        val array = JSONArray()
        snapshot.forEach { array.put(jobToJson(it)) }
        prefs.edit().putString("queuedJobsJson", array.toString()).apply()
    }

    private fun restoreLocked(context: Context): Boolean {
        val prefs = context.getSharedPreferences("videosaver", Context.MODE_PRIVATE)
        if (prefs.getBoolean("incognito", false)) {
            prefs.edit().remove("queuedJobsJson").apply()
            return false
        }
        val raw = prefs.getString("queuedJobsJson", null) ?: return false
        return runCatching {
            val array = JSONArray(raw)
            var added = false
            for (i in 0 until array.length()) {
                val job = jobFromJson(array.getJSONObject(i)) ?: continue
                if (queue.none { it.id == job.id } && !running.containsKey(job.id)) {
                    queue.add(job)
                    added = true
                }
            }
            added
        }.getOrDefault(false)
    }

    private fun jobToJson(job: DownloadJob): JSONObject = JSONObject().apply {
        put("id", job.id); put("url", job.url); put("title", job.title)
        put("platform", job.platform.name); put("format", job.format); put("height", job.height)
        put("thumbnailUrl", job.thumbnailUrl ?: JSONObject.NULL)
        put("durationMs", job.durationMs)
        put("batchId", job.batchId ?: JSONObject.NULL)
        put("batchTitle", job.batchTitle ?: JSONObject.NULL)
        put("batchUrl", job.batchUrl ?: JSONObject.NULL)
        put("uploader", job.uploader ?: JSONObject.NULL)
        put("playlistIndex", job.playlistIndex)
        put("sectionStart", job.sectionStart); put("sectionEnd", job.sectionEnd)
        put("force", job.force); put("paused", job.paused); put("priority", job.priority)
        put("attempts", job.attempts)
        put("outputBase", job.outputBase ?: JSONObject.NULL)
        put("enqueuedAtMs", job.enqueuedAtMs); put("retryAfterMs", job.retryAfterMs)
        put("scheduleBypass", job.scheduleBypass)
    }

    private fun jobFromJson(json: JSONObject): DownloadJob? {
        fun optString(key: String): String? =
            if (json.isNull(key)) null else json.optString(key).takeIf { it.isNotEmpty() }
        val url = optString("url") ?: return null
        return DownloadJob(
            id = optString("id") ?: UUID.randomUUID().toString(),
            url = url,
            title = json.optString("title", ""),
            platform = runCatching { Platform.valueOf(json.optString("platform")) }
                .getOrDefault(Platform.UNKNOWN),
            format = json.optString("format", "mp4"),
            height = json.optInt("height", 0),
            thumbnailUrl = optString("thumbnailUrl"),
            durationMs = json.optLong("durationMs", 0L),
            batchId = optString("batchId"),
            batchTitle = optString("batchTitle"),
            batchUrl = optString("batchUrl"),
            uploader = optString("uploader"),
            playlistIndex = json.optInt("playlistIndex", 0),
            sectionStart = json.optLong("sectionStart", -1L),
            sectionEnd = json.optLong("sectionEnd", -1L),
            force = json.optBoolean("force", false),
            paused = json.optBoolean("paused", false),
            priority = json.optBoolean("priority", false),
            attempts = json.optInt("attempts", 0),
            outputBase = optString("outputBase"),
            enqueuedAtMs = json.optLong("enqueuedAtMs", System.currentTimeMillis()),
            retryAfterMs = json.optLong("retryAfterMs", 0L),
            scheduleBypass = json.optBoolean("scheduleBypass", false)
        )
    }
}

class DownloadService : Service() {
    companion object {
        const val ACTION_START = "pl.antoni.videosaver.START"
        const val ACTION_CANCEL = "pl.antoni.videosaver.CANCEL"
        const val ACTION_PAUSE = "pl.antoni.videosaver.PAUSE"
        const val ACTION_RESUME = "pl.antoni.videosaver.RESUME"
        const val ACTION_PAUSE_ALL = "pl.antoni.videosaver.PAUSE_ALL"
        const val ACTION_RESUME_ALL = "pl.antoni.videosaver.RESUME_ALL"
        const val ACTION_CANCEL_SCHEDULED = "pl.antoni.videosaver.CANCEL_SCHEDULED"
        const val EXTRA_JOB_ID = "jobId"
        private const val CHANNEL_ID = "pobieranie"
        private const val NOTIF_PROGRESS = 1001
        private const val NOTIF_PAUSED = 1003
        private const val NOTIF_DONE_BASE = 2000
    }

    /** Pauza bieżącego zadania (plik .part zostaje). */
    private class PauseException : Exception("paused")

    /** Warunki (np. Wi-Fi) zniknęły w trakcie startu — zadanie wraca do oczekiwania. */
    private class WaitException(val reasonPl: String) : Exception(reasonPl)

    private sealed interface Pick {
        data class Job(val job: DownloadJob) : Pick
        data class Waiting(val block: Schedule.Block) : Pick
        data class RetryWait(val untilMs: Long) : Pick
        object Idle : Pick
    }

    private val dispatcher = Executors.newSingleThreadExecutor()
    private val workers = Executors.newFixedThreadPool(3)
    private val activeWorkers = AtomicInteger(0)
    private val dispatcherLock = Any()
    @Volatile private var working = false
    @Volatile private var dispatcherGeneration = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        DownloadManager.attachContext(this)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val jobId = intent?.getStringExtra(EXTRA_JOB_ID)
        when (intent?.action) {
            ACTION_CANCEL -> {
                val summary = if (jobId != null) DownloadManager.requestCancel(jobId)
                    else DownloadManager.current?.job?.id?.let { DownloadManager.requestCancel(it) }
                if (summary != null) reportBatchSummary(summary)
                stopIfIdle(startId)
            }
            ACTION_PAUSE -> {
                if (jobId != null) DownloadManager.pauseJob(jobId)
                else DownloadManager.current?.job?.id?.let { DownloadManager.pauseJob(it) }
                stopIfIdle(startId)
            }
            ACTION_PAUSE_ALL -> {
                DownloadManager.pauseAll()
                stopIfIdle(startId)
            }
            ACTION_RESUME -> {
                // resumeJob sam startuje serwis (ACTION_START) — tu tylko odznaczamy pauzę
                if (jobId != null) DownloadManager.resumeJob(this, jobId)
                else startDispatcher()
            }
            ACTION_RESUME_ALL -> {
                DownloadManager.resumeAll(startService = false)
                Schedule.dismissWaitingNotification(this)
                startDispatcher()
            }
            ACTION_CANCEL_SCHEDULED -> {
                Schedule.cancelScheduled(this).forEach { reportBatchSummary(it) }
                stopIfIdle(startId)
            }
            else -> startDispatcher()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { VideoSaverWidget.updateAll(this, force = true) }
        super.onDestroy()
    }

    /** Serwis bez pracy (np. samo anulowanie z powiadomienia) kończy się od razu. */
    private fun stopIfIdle(startId: Int) {
        if (!working && activeWorkers.get() == 0) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
        }
    }

    private fun startDispatcher() {
        // foreground od razu (wymóg startForegroundService), treść odświeży dyspozytor
        startForegroundCompat(progressNotification("Przygotowywanie pobierania…", -1, null))
        synchronized(dispatcherLock) {
            if (working) return
            working = true
            val generation = ++dispatcherGeneration
            dispatcher.execute { processQueue(generation) }
        }
    }

    /**
     * Dyspozytor: trzyma do maxParallel równoległych pobrań, przed startem
     * każdego zadania sprawdza warunki harmonogramu. Gdy warunki blokują start
     * i nic się nie pobiera, ustawia alarm, pokazuje powiadomienie z powodem
     * i kończy serwis (kolejka jest zapisana, alarm ją obudzi).
     */
    private fun processQueue(generation: Int) {
        val wakeLock = runCatching {
            getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VideoSaver:pobieranie")
                .apply { acquire(6 * 60 * 60 * 1000L) }
        }.getOrNull()
        try {
            while (true) {
                val maxParallel = SchedulePrefs.maxParallel(this)
                if (activeWorkers.get() < maxParallel) {
                    when (val pick = pickNext()) {
                        is Pick.Job -> {
                            val claimed = DownloadManager.claimJob(pick.job.id)
                            if (claimed != null) {
                                Schedule.dismissWaitingNotification(this)
                                Schedule.cancelWakeup(this)
                                DownloadManager.registerCurrent(claimed)
                                activeWorkers.incrementAndGet()
                                workers.execute {
                                    try {
                                        runJob(claimed)
                                    } finally {
                                        activeWorkers.decrementAndGet()
                                    }
                                }
                                continue
                            }
                        }
                        is Pick.Waiting -> {
                            if (activeWorkers.get() == 0) {
                                Schedule.postWaitingNotification(this, pick.block.reasonPl)
                                Schedule.scheduleWakeup(this, pick.block.nextCheckAtMs)
                                break
                            }
                        }
                        is Pick.RetryWait -> {
                            if (activeWorkers.get() == 0) {
                                refreshNotification(force = true)
                                sleepQuietly(minOf(1_000L, (pick.untilMs - System.currentTimeMillis()).coerceAtLeast(50L)))
                                continue
                            }
                        }
                        Pick.Idle -> {
                            if (activeWorkers.get() == 0) break
                        }
                    }
                }
                sleepQuietly(300)
            }
        } finally {
            runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }
            val shouldStop = synchronized(dispatcherLock) {
                if (generation == dispatcherGeneration) {
                    working = false
                    true
                } else {
                    false // nowszy dyspozytor przejął serwis
                }
            }
            if (shouldStop) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                runCatching { VideoSaverWidget.updateAll(this, force = true) }
            }
        }
    }

    /** Wybiera następne zadanie albo powód, dla którego nic nie może ruszyć. */
    private fun pickNext(): Pick {
        val now = System.currentTimeMillis()
        val queued = DownloadManager.queuedJobs().filter { !it.paused }
        if (queued.isEmpty()) return Pick.Idle
        val due = queued.filter { it.retryAfterMs <= now }
        val global = Schedule.globalBlock(this, now)
        val scheduleOn = SchedulePrefs.scheduleEnabled(this)
        fun hold(job: DownloadJob): Schedule.Block? =
            if (scheduleOn) Schedule.startHoldBlock(this, job, now) else null
        if (global == null) {
            val candidate = due.firstOrNull { hold(it) == null }
            if (candidate != null) return Pick.Job(candidate)
        }
        // nic nie może ruszyć: powód z pierwszego zadania (harmonogram/Wi-Fi/ładowarka/godziny)
        val block = (due.ifEmpty { queued }).firstNotNullOfOrNull { hold(it) } ?: global
        if (block != null) return Pick.Waiting(block)
        // zostały tylko zadania w backoffie auto-ponawiania
        val until = queued.minOf { it.retryAfterMs }
        return Pick.RetryWait(until)
    }

    private fun sleepQuietly(ms: Long) {
        runCatching { Thread.sleep(ms) }
    }

    private fun runJob(job: DownloadJob) {
        val store = Store(this)
        val prefs = Prefs(this)
        DownloadManager.updateCurrentFor(job.id) { it.copy(statusText = "Przygotowywanie…") }
        refreshNotification(force = true)
        try {
            if (prefs.skipDuplicates && !job.force && job.platform != Platform.DIRECT) {
                val duplicate = store.findDuplicate(job.url, job.format)
                if (duplicate != null) {
                    store.addHistory(job.title.ifBlank { duplicate.title }, job.url, job.platform.label,
                        "POMINIETO", "Już jest w bibliotece: ${duplicate.title}. Nie pobrano drugi raz.",
                        job.format, job.height)
                    finishWithOutcome(job, "OK", prefs) {
                        notifyDone("Już pobrane: ${duplicate.title}",
                            "Ten materiał jest już w prywatnej bibliotece, więc nie pobrano go drugi raz.", true)
                    }
                    return
                }
            }
            if (prefs.wifiOnly && !Schedule.isOnWifi(this)) {
                // Wi-Fi zniknęło między sprawdzeniem dyspozytora a startem:
                // zadanie czeka na warunki, bez zużywania próby ponowienia
                throw WaitException(
                    "Tryb „Tylko Wi-Fi” jest włączony, a telefon nie jest połączony z siecią Wi-Fi. " +
                        "Pobieranie ruszy samo po połączeniu z Wi-Fi."
                )
            }
            val file = if (job.platform == Platform.DIRECT) {
                downloadDirect(job, store, prefs)
            } else {
                downloadWithYtDlp(job, store, prefs)
            }
            if (!file.exists() || file.length() == 0L) {
                throw IllegalStateException("Pobrany plik jest pusty lub nie istnieje.")
            }
            // miniatura i metadane
            val thumbFile = File(store.thumbsDir, file.nameWithoutExtension + ".jpg")
            var thumbOk = Engine.downloadThumbnail(
                DownloadManager.stateFor(job.id)?.job?.thumbnailUrl ?: job.thumbnailUrl, thumbFile
            )
            val duration = Engine.extractLocalMetadata(file, if (thumbOk) null else thumbFile)
            if (!thumbOk) thumbOk = thumbFile.exists() && thumbFile.length() > 0
            val title = DownloadManager.stateFor(job.id)?.job?.title?.takeIf { it.isNotBlank() }
                ?: job.title.ifBlank { file.nameWithoutExtension }
            store.insertMedia(
                title = title, file = file, thumb = if (thumbOk) thumbFile else null,
                platform = job.platform.label, sourceUrl = job.url,
                format = file.extension.lowercase().ifEmpty { job.format },
                durationMs = if (duration > 0) duration else job.durationMs
            )
            SchedulePrefs.recordDownload(this, file.length())
            store.addHistory(title, job.url, job.platform.label, "OK", "Pobrano do prywatnej biblioteki (${Logic.formatSize(file.length())}).", job.format, job.height)
            finishWithOutcome(job, "OK", prefs) {
                notifyDone("Pobrano: $title", "Plik jest w zakładce Pobrane (prywatna biblioteka).", true)
            }
        } catch (e: PauseException) {
            handlePause(job)
        } catch (e: WaitException) {
            val stateJob = DownloadManager.stateFor(job.id)?.job ?: job
            DownloadManager.requeueFromRunning(
                stateJob.copy(paused = false, retryAfterMs = System.currentTimeMillis() + 15_000),
                front = true
            )
        } catch (e: Exception) {
            val stateJob = DownloadManager.stateFor(job.id)?.job ?: job
            when {
                // zabicie procesu yt-dlp przy pauzie wygląda jak anulowanie — pauza ma pierwszeństwo
                DownloadManager.isPauseRequested(job.id) -> handlePause(job)
                DownloadManager.isCancelRequested(job.id) ||
                    (e.message ?: "").contains("cancel", ignoreCase = true) -> {
                    cleanupPartials(store, stateJob)
                    store.addHistory(stateJob.title, job.url, job.platform.label, "ANULOWANO", "Pobieranie anulowane przez użytkownika.", job.format, job.height)
                    finishWithOutcome(job, "ANULOWANO", prefs) {
                        notifyDone("Anulowano pobieranie", stateJob.title, false)
                    }
                }
                isRetryable(e) && stateJob.attempts < SchedulePrefs.autoRetry(this) -> {
                    // auto-ponowienie: zadanie wraca do kolejki (na koniec, żeby inne
                    // mogły ruszyć), plik .part zostaje, historia dopiero po finale
                    val nextAttempt = stateJob.attempts + 1
                    val backoffMs = minOf(30_000L, 5_000L shl stateJob.attempts)
                    DownloadManager.requeueFromRunning(
                        stateJob.copy(
                            attempts = nextAttempt, paused = false,
                            retryAfterMs = System.currentTimeMillis() + backoffMs
                        ),
                        front = false
                    )
                }
                else -> {
                    cleanupPartials(store, stateJob)
                    val baseMsg = Logic.friendlyError(e.message)
                    val msg = if (stateJob.attempts > 0) {
                        "$baseMsg (po ${stateJob.attempts + 1} próbach)"
                    } else baseMsg
                    store.addHistory(stateJob.title, job.url, job.platform.label, "BLAD", msg, job.format, job.height)
                    finishWithOutcome(job, "BLAD", prefs) {
                        notifyDone("Błąd pobierania: ${stateJob.title}", msg, false)
                    }
                }
            }
        } finally {
            // requeueFromRunning już usunęło bieżący stan; w pozostałych ścieżkach robimy to tu
            if (DownloadManager.stateFor(job.id) != null) {
                DownloadManager.removeCurrent(job.id)
            }
            refreshNotification(force = true)
        }
    }

    /**
     * Zapisuje wynik paczki; pojedyncze powiadomienie pokazuje tylko, gdy zadanie
     * nie należy do śledzonej paczki (po restarcie procesu paczka może być nieznana).
     */
    private fun finishWithOutcome(job: DownloadJob, outcome: String, prefs: Prefs, singleNotify: () -> Unit) {
        val summary = DownloadManager.recordBatchResult(job, outcome)
        if (summary != null) {
            reportBatchSummary(summary)
        } else if ((job.batchId == null || !DownloadManager.isBatchTracked(job.batchId)) && prefs.notifications) {
            singleNotify()
        }
    }

    /** Pauza: zadanie na początek kolejki jako wstrzymane, .part zostaje, bez wpisu w historii. */
    private fun handlePause(job: DownloadJob) {
        val stateJob = DownloadManager.stateFor(job.id)?.job ?: job
        DownloadManager.requeueFromRunning(
            stateJob.copy(paused = true, retryAfterMs = 0L),
            front = true
        )
        postPausedNotification(stateJob)
    }

    /**
     * Błędy, przy których auto-ponowienie ma sens (sieć, limity platformy, 5xx).
     * Błędy trwałe (prywatny film, 404, brak miejsca) nie są ponawiane.
     * Anulowanie użytkownika nigdy nie trafia tutaj (osobna ścieżka).
     */
    private fun isRetryable(e: Exception): Boolean {
        val msg = (e.message ?: "").lowercase()
        val permanent = listOf(
            "private video", "video unavailable", "not available", "unsupported url",
            "no suitable extractor", "http error 400", "http error 401", "http error 403",
            "http error 404", "http error 410", "sign in", "login required",
            "age-restricted", "no space", "disk full", "nie znaleziono pobranego pliku",
            "pobrany plik jest pusty"
        )
        if (permanent.any { msg.contains(it) }) return false
        if (e is IOException) return true
        val transient = listOf(
            "timed out", "timeout", "unknownhost", "unable to resolve",
            "temporary failure", "connection reset", "connection aborted",
            "connection refused", "network is unreachable", "socket", "eof occurred",
            "http error 408", "http error 429", "http error 500", "http error 502",
            "http error 503", "http error 504", "too many requests",
            "unable to download", "ssl", "broken pipe"
        )
        return transient.any { msg.contains(it) }
    }

    /** Podsumowanie playlisty: wpis w historii + jedno powiadomienie na końcu paczki. */
    private fun reportBatchSummary(summary: BatchSummary) {
        val store = Store(this)
        val prefs = Prefs(this)
        store.addHistory(
            summary.title, summary.url, summary.platformLabel,
            if (summary.failed == 0 && summary.cancelled == 0) "OK" else "BLAD",
            summary.message()
        )
        if (prefs.notifications) {
            notifyDone(
                if (summary.failed == 0) "Playlista pobrana: ${summary.title}"
                else "Playlista zakończona: ${summary.title}",
                summary.message() + " Pliki są w zakładce Pobrane (prywatna biblioteka).",
                summary.failed == 0
            )
        }
    }

    /**
     * Sprząta pliki częściowe tylko tego zadania (po bazie nazwy pliku).
     * Przy równoległych pobraniach nie wolno kasować cudzych .part.
     * Pauza i auto-ponowienie celowo nie wołają tej funkcji.
     */
    private fun cleanupPartials(store: Store, job: DownloadJob) {
        val base = job.outputBase ?: return
        store.mediaDir.listFiles()?.forEach { f ->
            val isPartial = f.name.endsWith(".part") || f.name.endsWith(".ytdl") ||
                f.name.contains(".part-")
            if (isPartial && (f.name == base || f.name.startsWith("$base."))) {
                runCatching { f.delete() }
            }
        }
    }

    private fun downloadWithYtDlp(job: DownloadJob, store: Store, prefs: Prefs): File {
        if (!Engine.ensureReady(this)) {
            throw IllegalStateException(Engine.initError ?: "Silnik pobierania nie jest gotowy.")
        }
        throwIfPauseOrCancel(job.id)
        var effectiveJob = DownloadManager.stateFor(job.id)?.job ?: job
        if (effectiveJob.title.isBlank() || effectiveJob.thumbnailUrl.isNullOrBlank()) {
            DownloadManager.updateCurrentFor(job.id) { it.copy(statusText = "Pobieranie informacji o materiale…") }
            runCatching {
                val preview = Engine.fetchPreview(this, job.url)
                effectiveJob = effectiveJob.copy(
                    title = effectiveJob.title.ifBlank { preview.title },
                    thumbnailUrl = effectiveJob.thumbnailUrl ?: preview.thumbnailUrl,
                    durationMs = if (effectiveJob.durationMs > 0) effectiveJob.durationMs else preview.durationMs,
                    uploader = effectiveJob.uploader ?: preview.uploader
                )
                val updated = effectiveJob
                DownloadManager.updateCurrentFor(job.id) { it.copy(job = updated) }
            }
        }
        throwIfPauseOrCancel(job.id)
        val height = Logic.effectiveHeight(job.height, prefs.dataSaverCap)
        // baza nazwy: z poprzedniej próby (wznowienie .part) albo nowa unikalna
        var uniqueBase = effectiveJob.outputBase
        if (uniqueBase != null && baseCollidesWithLibrary(store, uniqueBase)) {
            uniqueBase = null // w międzyczasie ktoś pobrał plik o tej nazwie — nie nadpisuj biblioteki
        }
        if (uniqueBase == null) {
            val dateLabel = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT)
                .format(java.util.Date())
            val base = Logic.sanitizeFileName(DownloadLogic.nameBase(
                prefs.nameTemplate, effectiveJob.title.ifBlank { "VideoSaver" },
                effectiveJob.uploader, job.playlistIndex, dateLabel))
            val existing = store.mediaDir.list()?.toSet() ?: emptySet()
            uniqueBase = base
            var i = 2
            while (existing.any { it.startsWith("$uniqueBase.") || it == uniqueBase }) {
                uniqueBase = "$base ($i)"; i++
            }
            val chosenBase = uniqueBase
            effectiveJob = effectiveJob.copy(outputBase = chosenBase)
            val updated = effectiveJob
            DownloadManager.updateCurrentFor(job.id) { it.copy(job = updated) }
        }
        val template = File(store.mediaDir, "$uniqueBase.%(ext)s").absolutePath
        val request = Engine.buildRequest(job.url, job.format, height, template,
            prefs.downloadOptions(), job.sectionStart, job.sectionEnd)
        // wznawianie pliku .part po pauzie/błędzie + wewnętrzne ponowienia yt-dlp;
        // opcje dokładane na żądaniu w serwisie, Engine.kt bez zmian
        request.addOption("--continue")
        request.addOption("--retries", "3")
        request.addOption("--fragment-retries", "3")
        DownloadManager.updateCurrentFor(job.id) { it.copy(statusText = "Pobieranie…", progress = 0f) }
        YoutubeDL.getInstance().execute(request, job.id) { progress, eta, line ->
            val speed = Logic.parseSpeedBytesPerSec(line)
            DownloadManager.updateCurrentFor(job.id) {
                it.copy(
                    progress = progress.coerceIn(0f, 100f),
                    etaSeconds = eta,
                    speedBytesPerSec = speed ?: it.speedBytesPerSec,
                    statusText = "Pobieranie…"
                )
            }
            refreshNotification()
        }
        throwIfPauseOrCancel(job.id)
        val sideExts = setOf("srt", "vtt", "ass", "jpg", "jpeg", "png", "webp", "part", "ytdl")
        val candidates = store.mediaDir.listFiles()
            ?.filter { it.name.startsWith("$uniqueBase.") &&
                it.extension.lowercase() !in sideExts && !it.name.contains(".part-") }
            ?.sortedByDescending { it.length() }
            .orEmpty()
        val expectedExt = job.format.lowercase()
        return candidates.firstOrNull { it.extension.lowercase() == expectedExt }
            ?: candidates.firstOrNull()
            ?: throw IllegalStateException("Silnik zakończył pracę, ale nie znaleziono pobranego pliku.")
    }

    /**
     * Czy baza nazwy z poprzedniej próby koliduje z gotowym plikiem biblioteki
     * (jest finalny plik o tej bazie, nie ma .part i plik należy do biblioteki).
     * Wtedy wznowienie nadpisałoby cudzy plik — wybieramy nową bazę.
     */
    private fun baseCollidesWithLibrary(store: Store, base: String): Boolean {
        val files = store.mediaDir.listFiles() ?: return false
        val hasPartial = files.any {
            it.name.startsWith("$base.") &&
                (it.name.endsWith(".part") || it.name.contains(".part-") || it.name.endsWith(".ytdl"))
        }
        if (hasPartial) return false
        val libraryPaths = store.allMedia().map { File(it.path).absolutePath }.toSet()
        return files.any {
            it.name.startsWith("$base.") && it.absolutePath in libraryPaths
        }
    }

    private fun downloadDirect(job: DownloadJob, store: Store, prefs: Prefs): File {
        val ext = Logic.directExtension(job.url) ?: if (job.format == "mp3") "mp3" else "mp4"
        val stateJob = DownloadManager.stateFor(job.id)?.job ?: job
        val fileName = stateJob.outputBase ?: run {
            val base = Logic.sanitizeFileName(job.title.ifBlank { "Plik z linku" })
            val existing = store.mediaDir.list()?.toSet() ?: emptySet()
            Logic.uniqueFileName(base, ext, existing)
        }
        if (stateJob.outputBase == null) {
            DownloadManager.updateCurrentFor(job.id) { it.copy(job = it.job.copy(outputBase = fileName)) }
        }
        val part = File(store.mediaDir, "$fileName.part")
        val resumeFrom = if (part.exists()) part.length() else 0L
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(job.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000; readTimeout = 60_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "VideoSaver/1.0 (Android)")
                if (resumeFrom > 0) setRequestProperty("Range", "bytes=$resumeFrom-")
            }
            val code = conn.responseCode
            if (code == 416 && resumeFrom > 0) {
                // serwer mówi, że zakres jest poza plikiem — .part jest kompletny
                return finishDirectFile(store, part, fileName, ext)
            }
            if (code !in 200..299) throw IllegalStateException("HTTP Error $code")
            val append = code == 206 && resumeFrom > 0
            val alreadyHave = if (append) resumeFrom else 0L
            val total = if (conn.contentLengthLong > 0) alreadyHave + conn.contentLengthLong else -1L
            var downloaded = alreadyHave
            var sessionBytes = 0L
            val startTime = System.currentTimeMillis()
            conn.inputStream.use { input ->
                FileOutputStream(part, append).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var lastNotify = 0L
                    while (true) {
                        throwIfPauseOrCancel(job.id)
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        sessionBytes += read
                        if (prefs.rateLimitKbps > 0) {
                            val elapsedMs = System.currentTimeMillis() - startTime
                            val allowedMs = sessionBytes * 1000 / (prefs.rateLimitKbps * 1024L)
                            if (allowedMs > elapsedMs) Thread.sleep(allowedMs - elapsedMs)
                        }
                        val now = System.currentTimeMillis()
                        if (now - lastNotify > 400) {
                            lastNotify = now
                            val elapsed = (now - startTime).coerceAtLeast(1)
                            val speed = sessionBytes * 1000 / elapsed
                            val progress = if (total > 0) downloaded * 100f / total else -1f
                            val eta = if (total > downloaded && speed > 0) (total - downloaded) / speed else -1L
                            DownloadManager.updateCurrentFor(job.id) {
                                it.copy(progress = progress, etaSeconds = eta, speedBytesPerSec = speed, statusText = "Pobieranie…")
                            }
                            refreshNotification()
                        }
                    }
                }
            }
            throwIfPauseOrCancel(job.id)
            return finishDirectFile(store, part, fileName, ext)
        } finally {
            // plik .part celowo zostaje: pauza/ponowienie wznawia przez Range,
            // sprzątanie po anulowaniu/finalnym błędzie robi runJob
            conn?.disconnect()
        }
    }

    private fun finishDirectFile(store: Store, part: File, fileName: String, ext: String): File {
        var dest = File(store.mediaDir, fileName)
        if (dest.exists()) {
            // nazwa zajęta w międzyczasie przez inny plik — nie nadpisuj
            val existing = store.mediaDir.list()?.toSet() ?: emptySet()
            dest = File(store.mediaDir, Logic.uniqueFileName(
                fileName.substringBeforeLast('.'), ext, existing))
        }
        if (!part.renameTo(dest)) {
            part.copyTo(dest, overwrite = false); part.delete()
        }
        return dest
    }

    private fun throwIfPauseOrCancel(jobId: String) {
        if (DownloadManager.isPauseRequested(jobId)) throw PauseException()
        if (DownloadManager.isCancelRequested(jobId)) throw IllegalStateException("canceled")
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Pobieranie", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Postęp i zakończenie pobierania w VideoSaver"
            }
        )
    }

    private fun progressNotification(text: String, progress: Int, jobId: String?, subText: String = ""): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("VideoSaver")
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (subText.isNotEmpty()) builder.setSubText(subText)
        if (progress in 0..100) builder.setProgress(100, progress, false)
        else builder.setProgress(0, 0, true)
        if (jobId != null) {
            val pauseIntent = PendingIntent.getService(
                this, 6,
                Intent(this, DownloadService::class.java).setAction(ACTION_PAUSE).putExtra(EXTRA_JOB_ID, jobId),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val cancelIntent = PendingIntent.getService(
                this, 1,
                Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_JOB_ID, jobId),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(Notification.Action.Builder(null, "Pauza", pauseIntent).build())
            builder.addAction(Notification.Action.Builder(null, "Anuluj", cancelIntent).build())
        }
        return builder.build()
    }

    private val notifLock = Any()
    private var lastNotifAt = 0L

    /**
     * Jedno powiadomienie postępu dla całości: pierwsze bieżące pobieranie
     * + informacja o równoległych i kolejce. Akcje Pauza/Anuluj dotyczą
     * pierwszego zadania (reszta jest zarządzana w aplikacji).
     */
    private fun refreshNotification(force: Boolean = false) {
        synchronized(notifLock) {
            val now = System.currentTimeMillis()
            if (!force && now - lastNotifAt < 700) return
            lastNotifAt = now
            val currents = DownloadManager.currents()
            val queued = DownloadManager.queuedJobs()
            val nm = getSystemService(NotificationManager::class.java) ?: return
            if (currents.isEmpty()) {
                if (working && queued.any { !it.paused }) {
                    nm.notify(NOTIF_PROGRESS, progressNotification(
                        "Oczekiwanie na rozpoczęcie pobierania…", -1, null,
                        "W kolejce: ${queued.size}"
                    ))
                }
                return
            }
            val first = currents.first()
            val parts = mutableListOf<String>()
            Logic.formatSpeed(first.speedBytesPerSec).takeIf { it.isNotEmpty() }?.let { parts.add(it) }
            Logic.formatEta(first.etaSeconds).takeIf { it.isNotEmpty() }?.let { parts.add(it) }
            if (currents.size > 1) parts.add("równolegle: ${currents.size}")
            if (queued.isNotEmpty()) parts.add("w kolejce: ${queued.size}")
            val label = if (first.progress >= 0 && first.statusText.startsWith("Pobieranie")) {
                "Pobieranie: ${first.job.title}"
            } else {
                "${first.statusText} ${first.job.title}".trim()
            }
            nm.notify(NOTIF_PROGRESS, progressNotification(
                label, first.progress.toInt(), first.job.id, parts.joinToString(" • ")
            ))
        }
    }

    /** Powiadomienie o pauzie z akcją wznowienia (pojedynczego zadania albo wszystkich). */
    private fun postPausedNotification(job: DownloadJob) {
        if (!Prefs(this).notifications) return
        val pausedCount = DownloadManager.queuedJobs().count { it.paused }
        val openIntent = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val resumeIntent = if (pausedCount > 1) {
            PendingIntent.getForegroundService(
                this, 7,
                Intent(this, DownloadService::class.java).setAction(ACTION_RESUME_ALL),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getForegroundService(
                this, 8,
                Intent(this, DownloadService::class.java).setAction(ACTION_RESUME)
                    .putExtra(EXTRA_JOB_ID, job.id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        val text = if (pausedCount > 1) {
            "Wstrzymano pobierania: $pausedCount zadań czeka w kolejce."
        } else {
            "Wstrzymano: ${job.title}. Pobieranie wznowi się od miejsca przerwania."
        }
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("VideoSaver — wstrzymano")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .addAction(Notification.Action.Builder(
                null, if (pausedCount > 1) "Wznów wszystkie" else "Wznów", resumeIntent).build())
            .build()
        getSystemService(NotificationManager::class.java)?.notify(NOTIF_PAUSED, notification)
    }

    private fun notifyDone(title: String, text: String, success: Boolean) {
        val openIntent = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(if (success) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .build()
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_DONE_BASE + (System.currentTimeMillis() % 1000).toInt(), notification)
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_PROGRESS, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_PROGRESS, notification)
        }
    }
}
