package pl.antoni.videosaver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.yausername.youtubedl_android.YoutubeDL
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors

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
    val batchUrl: String? = null
)

data class DownloadState(
    val job: DownloadJob,
    val progress: Float = -1f, // -1 = nieznany
    val etaSeconds: Long = -1L,
    val speedBytesPerSec: Long? = null,
    val statusText: String = "W kolejce…"
)

/** Kolejka i stan pobierań — współdzielone między serwisem a interfejsem. */
object DownloadManager {
    private val queue = ArrayDeque<DownloadJob>()
    @Volatile var current: DownloadState? = null
        private set
    @Volatile var cancelRequestedFor: String? = null
        private set
    private val listeners = mutableSetOf<() -> Unit>()
    private val batches = BatchTracker()

    fun addListener(l: () -> Unit) { synchronized(listeners) { listeners.add(l) } }
    fun removeListener(l: () -> Unit) { synchronized(listeners) { listeners.remove(l) } }
    fun notifyListeners() {
        val copy = synchronized(listeners) { listeners.toList() }
        copy.forEach { runCatching { it() } }
    }

    fun queuedJobs(): List<DownloadJob> = synchronized(queue) { queue.toList() }

    fun enqueue(context: Context, job: DownloadJob) {
        synchronized(queue) { queue.addLast(job) }
        notifyListeners()
        startService(context)
    }

    /** Cała playlista / zaznaczone filmy: jedna paczka, pobieranie po kolei, podsumowanie na końcu. */
    fun enqueueBatch(context: Context, jobs: List<DownloadJob>, batchTitle: String, batchUrl: String) {
        if (jobs.isEmpty()) return
        val batchId = jobs.first().batchId
        if (batchId != null) {
            batches.register(batchId, batchTitle, batchUrl, jobs.first().platform.label, jobs.size)
        }
        synchronized(queue) { jobs.forEach { queue.addLast(it) } }
        notifyListeners()
        startService(context)
    }

    private fun startService(context: Context) {
        val intent = Intent(context, DownloadService::class.java).setAction(DownloadService.ACTION_START)
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
    }

    /** Wynik zadania z paczki; zwraca podsumowanie, gdy paczka się skończyła. */
    fun recordBatchResult(job: DownloadJob, outcome: String): BatchSummary? =
        batches.record(job.batchId, outcome)

    fun nextJob(): DownloadJob? = synchronized(queue) { if (queue.isEmpty()) null else queue.removeFirst() }
    fun hasQueued(): Boolean = synchronized(queue) { queue.isNotEmpty() }

    fun setCurrent(state: DownloadState?) { current = state; notifyListeners() }
    fun updateCurrent(transform: (DownloadState) -> DownloadState) {
        current = current?.let(transform)
        notifyListeners()
    }

    /**
     * Anulowanie zadania. Zwraca podsumowanie paczki, jeśli to anulowanie ją zakończyło
     * (wołający pokazuje raport) — w przeciwnym razie null.
     */
    fun requestCancel(jobId: String): BatchSummary? {
        // anulowanie zadania z kolejki
        var removedJob: DownloadJob? = null
        synchronized(queue) {
            val it = queue.iterator()
            while (it.hasNext()) {
                val job = it.next()
                if (job.id == jobId) { it.remove(); removedJob = job }
            }
        }
        if (removedJob != null) {
            notifyListeners()
            return batches.record(removedJob.batchId, "ANULOWANO")
        }
        cancelRequestedFor = jobId
        runCatching { YoutubeDL.getInstance().destroyProcessById(jobId) }
        notifyListeners()
        return null
    }

    /** Anuluje wszystkie zadania czekające w kolejce (bieżące pobieranie trwa dalej). */
    fun cancelQueued(): List<BatchSummary> {
        val removed = synchronized(queue) {
            val copy = queue.toList()
            queue.clear()
            copy
        }
        notifyListeners()
        return removed.mapNotNull { batches.record(it.batchId, "ANULOWANO") }
    }

    fun isCancelRequested(jobId: String): Boolean = cancelRequestedFor == jobId
    fun clearCancel(jobId: String) { if (cancelRequestedFor == jobId) cancelRequestedFor = null }
}

class DownloadService : Service() {
    companion object {
        const val ACTION_START = "pl.antoni.videosaver.START"
        const val ACTION_CANCEL = "pl.antoni.videosaver.CANCEL"
        const val EXTRA_JOB_ID = "jobId"
        private const val CHANNEL_ID = "pobieranie"
        private const val NOTIF_PROGRESS = 1001
        private const val NOTIF_DONE_BASE = 2000
    }

    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var working = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                val jobId = intent.getStringExtra(EXTRA_JOB_ID)
                val summary = if (jobId != null) DownloadManager.requestCancel(jobId)
                    else DownloadManager.current?.job?.id?.let { DownloadManager.requestCancel(it) }
                if (summary != null) reportBatchSummary(summary)
            }
            else -> {
                startForegroundCompat(progressNotification("Przygotowywanie pobierania…", -1, null))
                if (!working) {
                    working = true
                    executor.execute { processQueue() }
                }
            }
        }
        return START_STICKY
    }

    private fun processQueue() {
        val wakeLock = runCatching {
            getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VideoSaver:pobieranie")
                .apply { acquire(6 * 60 * 60 * 1000L) }
        }.getOrNull()
        try {
            while (true) {
                val job = DownloadManager.nextJob() ?: break
                runJob(job)
            }
        } finally {
            runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }
            working = false
            DownloadManager.setCurrent(null)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun runJob(job: DownloadJob) {
        val store = Store(this)
        val prefs = Prefs(this)
        DownloadManager.setCurrent(DownloadState(job, statusText = "Przygotowywanie…"))
        updateNotification("Przygotowywanie: ${job.title}", -1, job.id)
        var partialFile: File? = null
        try {
            if (prefs.wifiOnly && !isOnWifi()) {
                throw IllegalStateException("Włączony jest tryb „Tylko Wi-Fi”, a telefon nie jest połączony z siecią Wi-Fi.")
            }
            if (job.platform == Platform.DIRECT) {
                partialFile = downloadDirect(job, store)
            } else {
                partialFile = downloadWithYtDlp(job, store, prefs)
            }
            val file = partialFile
            if (file == null || !file.exists() || file.length() == 0L) {
                throw IllegalStateException("Pobrany plik jest pusty lub nie istnieje.")
            }
            // miniatura i metadane
            val thumbFile = File(store.thumbsDir, file.nameWithoutExtension + ".jpg")
            var thumbOk = Engine.downloadThumbnail(job.thumbnailUrl, thumbFile)
            val duration = Engine.extractLocalMetadata(file, if (thumbOk) null else thumbFile)
            if (!thumbOk) thumbOk = thumbFile.exists() && thumbFile.length() > 0
            val title = DownloadManager.current?.job?.title?.takeIf { it.isNotBlank() }
                ?: job.title.ifBlank { file.nameWithoutExtension }
            store.insertMedia(
                title = title, file = file, thumb = if (thumbOk) thumbFile else null,
                platform = job.platform.label, sourceUrl = job.url,
                format = file.extension.lowercase().ifEmpty { job.format },
                durationMs = if (duration > 0) duration else job.durationMs
            )
            store.addHistory(title, job.url, job.platform.label, "OK", "Pobrano do prywatnej biblioteki (${Logic.formatSize(file.length())}).")
            val summary = DownloadManager.recordBatchResult(job, "OK")
            if (summary != null) reportBatchSummary(summary)
            else if (job.batchId == null && prefs.notifications) {
                notifyDone("Pobrano: $title", "Plik jest w zakładce Pobrane (prywatna biblioteka).", true)
            }
        } catch (e: Exception) {
            val cancelled = DownloadManager.isCancelRequested(job.id) ||
                (e.message ?: "").contains("cancel", ignoreCase = true)
            // sprzątnij częściowe pliki tego zadania
            partialFile?.let { runCatching { it.delete() } }
            cleanupPartials(store, job)
            // błąd/anulowanie jednego filmu z playlisty nie zatrzymuje reszty kolejki
            if (cancelled) {
                store.addHistory(job.title, job.url, job.platform.label, "ANULOWANO", "Pobieranie anulowane przez użytkownika.")
                val summary = DownloadManager.recordBatchResult(job, "ANULOWANO")
                if (summary != null) reportBatchSummary(summary)
                else if (job.batchId == null && prefs.notifications) notifyDone("Anulowano pobieranie", job.title, false)
            } else {
                val msg = if (e is IllegalStateException && (e.message ?: "").contains("Wi-Fi")) e.message!!
                    else Logic.friendlyError(e.message)
                store.addHistory(job.title, job.url, job.platform.label, "BLAD", msg)
                val summary = DownloadManager.recordBatchResult(job, "BLAD")
                if (summary != null) reportBatchSummary(summary)
                else if (job.batchId == null && prefs.notifications) notifyDone("Błąd pobierania: ${job.title}", msg, false)
            }
        } finally {
            DownloadManager.clearCancel(job.id)
            DownloadManager.setCurrent(null)
        }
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

    private fun cleanupPartials(store: Store, job: DownloadJob) {
        // kolejka jest sekwencyjna, więc każdy plik .part/.ytdl należy do bieżącego zadania
        store.mediaDir.listFiles()?.forEach { f ->
            if (f.name.endsWith(".part") || f.name.endsWith(".ytdl") || f.name.contains(".part-")) {
                runCatching { f.delete() }
            }
        }
    }

    private fun downloadWithYtDlp(job: DownloadJob, store: Store, prefs: Prefs): File {
        if (!Engine.ensureReady(this)) {
            throw IllegalStateException(Engine.initError ?: "Silnik pobierania nie jest gotowy.")
        }
        var effectiveJob = job
        if (job.title.isBlank() || job.thumbnailUrl.isNullOrBlank()) {
            DownloadManager.updateCurrent { it.copy(statusText = "Pobieranie informacji o materiale…") }
            runCatching {
                val preview = Engine.fetchPreview(this, job.url)
                effectiveJob = job.copy(
                    title = job.title.ifBlank { preview.title },
                    thumbnailUrl = job.thumbnailUrl ?: preview.thumbnailUrl,
                    durationMs = if (job.durationMs > 0) job.durationMs else preview.durationMs
                )
                DownloadManager.updateCurrent { it.copy(job = effectiveJob) }
            }
        }
        val height = Logic.effectiveHeight(job.height, prefs.dataSaverCap)
        val base = Logic.sanitizeFileName(effectiveJob.title.ifBlank { "VideoSaver" })
        val existing = store.mediaDir.list()?.toSet() ?: emptySet()
        // unikalna baza nazwy (rozszerzenie doklei yt-dlp)
        var uniqueBase = base
        var i = 2
        while (existing.any { it.startsWith("$uniqueBase.") || it == uniqueBase }) {
            uniqueBase = "$base ($i)"; i++
        }
        val template = File(store.mediaDir, "$uniqueBase.%(ext)s").absolutePath
        val request = Engine.buildRequest(job.url, job.format, height, template)
        DownloadManager.updateCurrent { it.copy(statusText = "Pobieranie…", progress = 0f) }
        YoutubeDL.getInstance().execute(request, job.id) { progress, eta, line ->
            val speed = Logic.parseSpeedBytesPerSec(line)
            DownloadManager.updateCurrent {
                it.copy(
                    progress = progress.coerceIn(0f, 100f),
                    etaSeconds = eta,
                    speedBytesPerSec = speed ?: it.speedBytesPerSec,
                    statusText = "Pobieranie…"
                )
            }
            updateNotification(
                "Pobieranie: ${effectiveJob.title}", progress.toInt(), job.id,
                listOf(Logic.formatSpeed(speed), Logic.formatEta(eta)).filter { it.isNotEmpty() }.joinToString(" • ")
            )
        }
        if (DownloadManager.isCancelRequested(job.id)) throw IllegalStateException("canceled")
        val candidates = store.mediaDir.listFiles()
            ?.filter { it.name.startsWith("$uniqueBase.") && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
            ?.sortedByDescending { it.length() }
            .orEmpty()
        val expectedExt = if (job.format == "mp3") "mp3" else "mp4"
        return candidates.firstOrNull { it.extension.lowercase() == expectedExt }
            ?: candidates.firstOrNull()
            ?: throw IllegalStateException("Silnik zakończył pracę, ale nie znaleziono pobranego pliku.")
    }

    private fun downloadDirect(job: DownloadJob, store: Store): File {
        val ext = Logic.directExtension(job.url) ?: if (job.format == "mp3") "mp3" else "mp4"
        val base = Logic.sanitizeFileName(job.title.ifBlank { "Plik z linku" })
        val existing = store.mediaDir.list()?.toSet() ?: emptySet()
        val fileName = Logic.uniqueFileName(base, ext, existing)
        val dest = File(store.mediaDir, fileName)
        val part = File(store.mediaDir, "$fileName.part")
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(job.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000; readTimeout = 60_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "VideoSaver/1.0 (Android)")
            }
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP Error $code")
            val total = conn.contentLengthLong
            var downloaded = 0L
            val startTime = System.currentTimeMillis()
            conn.inputStream.use { input ->
                FileOutputStream(part).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var lastNotify = 0L
                    while (true) {
                        if (DownloadManager.isCancelRequested(job.id)) throw IllegalStateException("canceled")
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastNotify > 400) {
                            lastNotify = now
                            val elapsed = (now - startTime).coerceAtLeast(1)
                            val speed = downloaded * 1000 / elapsed
                            val progress = if (total > 0) downloaded * 100f / total else -1f
                            val eta = if (total > downloaded && speed > 0) (total - downloaded) / speed else -1L
                            DownloadManager.updateCurrent {
                                it.copy(progress = progress, etaSeconds = eta, speedBytesPerSec = speed, statusText = "Pobieranie…")
                            }
                            updateNotification(
                                "Pobieranie: ${job.title}", progress.toInt(), job.id,
                                listOf(Logic.formatSpeed(speed), Logic.formatEta(eta)).filter { it.isNotEmpty() }.joinToString(" • ")
                            )
                        }
                    }
                }
            }
            if (!part.renameTo(dest)) {
                part.copyTo(dest, overwrite = true); part.delete()
            }
            return dest
        } catch (e: Exception) {
            runCatching { part.delete() }
            throw e
        } finally {
            conn?.disconnect()
        }
    }

    private fun isOnWifi(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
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
            val cancelIntent = PendingIntent.getService(
                this, 1,
                Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_JOB_ID, jobId),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(Notification.Action.Builder(null, "Anuluj", cancelIntent).build())
        }
        return builder.build()
    }

    private var lastNotifAt = 0L
    private fun updateNotification(text: String, progress: Int, jobId: String?, subText: String = "") {
        val now = System.currentTimeMillis()
        if (now - lastNotifAt < 700 && progress in 1..99) return
        lastNotifAt = now
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_PROGRESS, progressNotification(text, progress, jobId, subText))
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
