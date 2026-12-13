package pl.antoni.videosaver

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Nowe ustawienia v1.2.0 (menedżer pobierania + harmonogram + statystyki).
 * Wszystko w tych samych SharedPreferences "videosaver" co Prefs (Store.kt).
 * UI powinno zapisywać przez te settery — zwłaszcza harmonogram, bo setter
 * odświeża znacznik "uzbrojenia" harmonogramu (patrz Schedule.startHoldBlock).
 */
object SchedulePrefs {
    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences("videosaver", Context.MODE_PRIVATE)

    /** Równoczesne pobrania: 1–3, domyślnie 1 (jak dotychczas). */
    fun maxParallel(context: Context): Int =
        prefs(context).getInt("maxParallel", 1).coerceIn(1, 3)

    fun setMaxParallel(context: Context, value: Int) {
        prefs(context).edit().putInt("maxParallel", value.coerceIn(1, 3)).apply()
    }

    /** Automatyczne ponawianie po błędzie sieciowym: 0–3 próby, domyślnie 1. */
    fun autoRetry(context: Context): Int =
        prefs(context).getInt("autoRetry", 1).coerceIn(0, 3)

    fun setAutoRetry(context: Context, value: Int) {
        prefs(context).edit().putInt("autoRetry", value.coerceIn(0, 3)).apply()
    }

    fun scheduleEnabled(context: Context): Boolean =
        prefs(context).getBoolean("scheduleEnabled", false)

    fun setScheduleEnabled(context: Context, enabled: Boolean) {
        val e = prefs(context).edit().putBoolean("scheduleEnabled", enabled)
        if (enabled) e.putLong("scheduleArmedAtMs", System.currentTimeMillis())
        e.apply()
    }

    /** Godzina rozpoczęcia harmonogramu (domyślnie 2:00). */
    fun scheduleHour(context: Context): Int =
        prefs(context).getInt("scheduleHour", 2).coerceIn(0, 23)

    fun scheduleMinute(context: Context): Int =
        prefs(context).getInt("scheduleMinute", 0).coerceIn(0, 59)

    fun setScheduleTime(context: Context, hour: Int, minute: Int) {
        val e = prefs(context).edit()
            .putInt("scheduleHour", hour.coerceIn(0, 23))
            .putInt("scheduleMinute", minute.coerceIn(0, 59))
        // zmiana godziny przy włączonym harmonogramie = ponowne uzbrojenie
        if (scheduleEnabled(context)) e.putLong("scheduleArmedAtMs", System.currentTimeMillis())
        e.apply()
    }

    /** Pobieraj tylko przy podłączonej ładowarce. */
    fun scheduleOnlyCharging(context: Context): Boolean =
        prefs(context).getBoolean("scheduleOnlyCharging", false)

    fun setScheduleOnlyCharging(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("scheduleOnlyCharging", value).apply()
    }

    /** Dozwolone godziny pobierania (od–do, godziny pełne). -1 = bez ograniczeń. */
    fun allowedFromHour(context: Context): Int =
        prefs(context).getInt("allowedFromHour", -1).let { if (it in 0..23) it else -1 }

    fun allowedToHour(context: Context): Int =
        prefs(context).getInt("allowedToHour", -1).let { if (it in 0..23) it else -1 }

    fun setAllowedHours(context: Context, fromHour: Int, toHour: Int) {
        prefs(context).edit()
            .putInt("allowedFromHour", if (fromHour in 0..23) fromHour else -1)
            .putInt("allowedToHour", if (toHour in 0..23) toHour else -1)
            .apply()
    }

    /** Kiedy harmonogram ostatnio włączono/zmieniono godzinę (0 = nigdy przez setter). */
    fun scheduleArmedAtMs(context: Context): Long =
        prefs(context).getLong("scheduleArmedAtMs", 0L)

    /** Łączna liczba pobranych bajtów (ten sam klucz co Prefs.totalDownloadedBytes). */
    fun totalDownloadedBytes(context: Context): Long =
        prefs(context).getLong("totalDownloadedBytes", 0L)

    fun totalDownloadedCount(context: Context): Long =
        prefs(context).getLong("totalDownloadedCount", 0L)

    /** Dopisuje udane pobranie do liczników. Bezpieczne przy równoległych zadaniach. */
    @Synchronized
    fun recordDownload(context: Context, bytes: Long) {
        if (bytes <= 0) return
        val p = prefs(context)
        p.edit()
            .putLong("totalDownloadedBytes", p.getLong("totalDownloadedBytes", 0L) + bytes)
            .putLong("totalDownloadedCount", p.getLong("totalDownloadedCount", 0L) + 1)
            .apply()
    }
}

/**
 * Harmonogram pobierania: warunki rozpoczęcia zadania, budzenie serwisu alarmem
 * i powiadomienie wyjaśniające, dlaczego zadania czekają.
 *
 * Semantyka godziny startu: zadanie dodane przy włączonym harmonogramie czeka do
 * najbliższej godziny HH:MM przypadającej PO dodaniu zadania (albo po włączeniu/
 * zmianie harmonogramu, jeśli to było później). Przykład: harmonogram 2:00,
 * zadanie dodane o 23:00 → start jutro o 2:00; dodane o 1:00 → dziś o 2:00;
 * dodane o 3:00 → jutro o 2:00. Ręczne „Pobierz teraz” (DownloadManager.resumeJob /
 * resumeAll) omija godzinę startu, ale nie omija Wi-Fi/ładowarki/dozwolonych godzin.
 * Zadanie już rozpoczęte (ponawiane po błędzie, wznawiane z pauzy) nie czeka
 * ponownie na godzinę startu.
 */
object Schedule {
    const val NOTIF_WAITING = 1002
    private const val CHANNEL_ID = "pobieranie"
    private const val ALARM_REQUEST_CODE = 7101
    private const val RECHECK_MS = 15L * 60 * 1000

    /** Powód wstrzymania startu zadania + kiedy warto sprawdzić warunki ponownie. */
    data class Block(val reasonPl: String, val nextCheckAtMs: Long)

    /**
     * Czy zadanie może teraz wystartować. null = może.
     * Kolejność: godzina startu harmonogramu, dozwolone godziny, Wi-Fi, ładowarka.
     */
    fun blockFor(context: Context, job: DownloadJob, nowMs: Long = System.currentTimeMillis()): Block? =
        startHoldBlock(context, job, nowMs) ?: globalBlock(context, nowMs)

    /** Warunki wspólne dla wszystkich zadań (bez godziny startu konkretnego zadania). */
    fun globalBlock(context: Context, nowMs: Long = System.currentTimeMillis()): Block? {
        allowedHoursBlock(context, nowMs)?.let { return it }
        if (Prefs(context).wifiOnly && !isOnWifi(context)) {
            return Block(
                "Tryb „Tylko Wi-Fi” jest włączony, a telefon nie jest połączony z siecią Wi-Fi. " +
                    "Pobieranie ruszy samo po połączeniu z Wi-Fi.",
                nowMs + RECHECK_MS
            )
        }
        if (SchedulePrefs.scheduleOnlyCharging(context) && !isCharging(context)) {
            return Block(
                "Harmonogram wymaga podłączonej ładowarki. " +
                    "Pobieranie ruszy samo po podłączeniu telefonu do ładowania.",
                nowMs + RECHECK_MS
            )
        }
        return null
    }

    /** Oczekiwanie na godzinę startu harmonogramu dla konkretnego zadania. */
    fun startHoldBlock(context: Context, job: DownloadJob, nowMs: Long = System.currentTimeMillis()): Block? {
        if (job.scheduleBypass) return null
        // zadanie już raz rozpoczęte nie czeka drugi raz na godzinę startu
        if (job.attempts > 0 || job.outputBase != null) return null
        if (!SchedulePrefs.scheduleEnabled(context)) return null
        val hour = SchedulePrefs.scheduleHour(context)
        val minute = SchedulePrefs.scheduleMinute(context)
        val base = maxOf(job.enqueuedAtMs, SchedulePrefs.scheduleArmedAtMs(context))
        val startAt = nextOccurrenceMs(hour, minute, base)
        if (nowMs >= startAt) return null
        val whenText = SimpleDateFormat("HH:mm (dd.MM)", Locale.forLanguageTag("pl-PL")).format(Date(startAt))
        return Block(
            "Harmonogram: pobieranie rozpocznie się o $whenText. " +
                "Możesz też wymusić start przyciskiem „Pobierz teraz”.",
            startAt
        )
    }

    private fun allowedHoursBlock(context: Context, nowMs: Long): Block? {
        val from = SchedulePrefs.allowedFromHour(context)
        val to = SchedulePrefs.allowedToHour(context)
        if (from < 0 || to < 0 || from == to) return null
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val hourNow = cal.get(Calendar.HOUR_OF_DAY)
        val allowed = if (from < to) hourNow in from until to else hourNow >= from || hourNow < to
        if (allowed) return null
        // najbliższe otwarcie okna: dziś o from:00, a jeśli minęło — jutro
        val open = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, from); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= nowMs) add(Calendar.DAY_OF_YEAR, 1)
        }
        return Block(
            "Poza dozwolonymi godzinami pobierania (${"%d:00".format(from)}–${"%d:00".format(to)}). " +
                "Pobieranie wznowi się o ${"%d:00".format(from)}.",
            open.timeInMillis
        )
    }

    /** Najbliższy moment HH:MM przypadający w dniu [afterMs] lub później (nie wcześniej niż afterMs). */
    fun nextOccurrenceMs(hour: Int, minute: Int, afterMs: Long): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = afterMs
            set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
            set(Calendar.MINUTE, minute.coerceIn(0, 59))
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis < afterMs) cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis
    }

    fun isOnWifi(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    /** Ładowarka podłączona (ładuje albo bateria pełna przy podłączonym zasilaniu). */
    fun isCharging(context: Context): Boolean {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return false
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        return status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL || plugged != 0
    }

    /**
     * Budzi serwis o [atMs], żeby ponownie sprawdził warunki.
     * setAndAllowWhileIdle nie wymaga uprawnienia do dokładnych alarmów, ale system
     * może opóźnić alarm (Doze: zwykle do kilkunastu minut; producenci telefonów
     * dokładają własne ograniczenia) — godzina startu jest więc orientacyjna.
     */
    fun scheduleWakeup(context: Context, atMs: Long) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val whenMs = maxOf(atMs, System.currentTimeMillis() + 30_000)
        runCatching {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenMs, alarmPendingIntent(context))
        }
    }

    fun cancelWakeup(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        runCatching { am.cancel(alarmPendingIntent(context)) }
    }

    private fun alarmPendingIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context, ALARM_REQUEST_CODE,
            Intent(context, ScheduleReceiver::class.java)
                .setAction("pl.antoni.videosaver.SCHEDULE_WAKEUP"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    /**
     * Anuluje zaplanowane pobrania: czyści kolejkę oczekujących zadań, wyłącza
     * harmonogram i kasuje alarm. Bieżące pobrania trwają dalej.
     * Zwraca podsumowania paczek playlist, które to anulowanie zakończyło.
     */
    fun cancelScheduled(context: Context): List<BatchSummary> {
        DownloadManager.attachContext(context)
        val summaries = DownloadManager.cancelQueued()
        SchedulePrefs.setScheduleEnabled(context, false)
        cancelWakeup(context)
        dismissWaitingNotification(context)
        return summaries
    }

    /**
     * Wywołać z UI po zmianie ustawień harmonogramu / Wi-Fi / ładowarki / godzin:
     * serwis od razu przelicza warunki (rusza, albo ustawia alarm i czeka).
     */
    fun onSettingsChanged(context: Context) {
        DownloadManager.attachContext(context)
        if (!SchedulePrefs.scheduleEnabled(context)) cancelWakeup(context)
        if (DownloadManager.hasQueued() || DownloadManager.currents().isNotEmpty()) {
            DownloadManager.startService(context)
        }
    }

    /**
     * Powiadomienie „zadania czekają” z powodem po polsku i akcjami
     * „Pobierz teraz” / „Anuluj zaplanowane”. Szanuje ustawienie powiadomień.
     */
    fun postWaitingNotification(context: Context, reasonPl: String) {
        if (!Prefs(context).notifications) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Pobieranie", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Postęp i zakończenie pobierania w VideoSaver"
            }
        )
        val openIntent = PendingIntent.getActivity(
            context, 3, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val nowIntent = PendingIntent.getForegroundService(
            context, 4,
            Intent(context, DownloadService::class.java).setAction(DownloadService.ACTION_RESUME_ALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelIntent = PendingIntent.getService(
            context, 5,
            Intent(context, DownloadService::class.java).setAction(DownloadService.ACTION_CANCEL_SCHEDULED),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("VideoSaver — pobieranie czeka")
            .setContentText(reasonPl)
            .setStyle(Notification.BigTextStyle().bigText(reasonPl))
            .setContentIntent(openIntent)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Pobierz teraz", nowIntent).build())
            .addAction(Notification.Action.Builder(null, "Anuluj zaplanowane", cancelIntent).build())
            .build()
        nm.notify(NOTIF_WAITING, notification)
    }

    fun dismissWaitingNotification(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.cancel(NOTIF_WAITING)
    }
}

/**
 * Odbiornik alarmu harmonogramu. Manifest (dodaje koordynator):
 * <receiver android:name=".ScheduleReceiver" android:exported="false" />
 * Kolejka zadań jest odtwarzana z SharedPreferences (DownloadManager.attachContext),
 * więc alarm działa też po zabiciu procesu aplikacji przez system.
 */
class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        DownloadManager.attachContext(context)
        if (!DownloadManager.hasQueued() && DownloadManager.currents().isEmpty()) {
            Schedule.dismissWaitingNotification(context)
            return
        }
        // startService łapie ForegroundServiceStartNotAllowedException (Android 12+)
        // i pokazuje powiadomienie z przyciskiem „Pobierz teraz”.
        DownloadManager.startService(context)
    }
}
