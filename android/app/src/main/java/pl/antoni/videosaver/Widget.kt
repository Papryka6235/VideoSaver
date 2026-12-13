package pl.antoni.videosaver

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.util.Locale

/**
 * Widget ekranu głównego VideoSaver.
 *
 * Układ budowany programowo przez RemoteViews na systemowym layoucie
 * android.R.layout.simple_list_item_2 (dwa wiersze tekstu: android.R.id.text1
 * i android.R.id.text2) — projekt nie ma plików layout, więc widget celowo nie
 * zależy od res/layout. Wygląd jest systemowy (kolory/czcionka launchera).
 * Gdyby koordynator dodał własny layout widgetu, wystarczy podmienić stałe
 * LAYOUT_ID / TITLE_VIEW_ID / STATUS_VIEW_ID poniżej na własne id.
 *
 * Kliknięcie otwiera MainActivity z extra "paste_and_download"=true
 * (UI: wklej link ze schowka i rozpocznij pobieranie).
 *
 * Manifest (dodaje koordynator):
 * <receiver android:name=".VideoSaverWidget" android:exported="true"
 *     android:label="VideoSaver">
 *     <intent-filter>
 *         <action android:name="android.appwidget.action.APPWIDGET_UPDATE" />
 *     </intent-filter>
 *     <meta-data android:name="android.appwidget.provider"
 *         android:resource="@xml/widget_videosaver_info" />
 * </receiver>
 * res/xml/widget_videosaver_info.xml: patrz raport / komentarz przy updateAll.
 */
class VideoSaverWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        DownloadManager.attachContext(context)
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, buildViews(context))
        }
    }

    companion object {
        private const val LAYOUT_ID = android.R.layout.simple_list_item_2
        private const val TITLE_VIEW_ID = android.R.id.text1
        private const val STATUS_VIEW_ID = android.R.id.text2
        const val EXTRA_PASTE_AND_DOWNLOAD = "paste_and_download"

        // Odświeżanie widgetu przy postępie pobierania jest dławione:
        // launchery ograniczają częstotliwość aktualizacji, a postęp zmienia
        // się wiele razy na sekundę. Zmiana „trwa / nie trwa” idzie od razu.
        private const val MIN_UPDATE_INTERVAL_MS = 2_500L
        @Volatile private var lastUpdateAtMs = 0L
        @Volatile private var lastHadCurrent = false

        /**
         * Odświeża wszystkie widgety VideoSaver. Wołane z DownloadManager
         * przy każdej zmianie stanu pobierania (dławione, patrz wyżej);
         * [force] omija dławienie.
         */
        fun updateAll(context: Context, force: Boolean = false) {
            val hasCurrent = DownloadManager.currents().isNotEmpty()
            val now = System.currentTimeMillis()
            if (!force && hasCurrent == lastHadCurrent && now - lastUpdateAtMs < MIN_UPDATE_INTERVAL_MS) {
                return
            }
            lastUpdateAtMs = now
            lastHadCurrent = hasCurrent
            runCatching {
                val manager = AppWidgetManager.getInstance(context) ?: return
                val ids = manager.getAppWidgetIds(ComponentName(context, VideoSaverWidget::class.java))
                ids.forEach { id -> manager.updateAppWidget(id, buildViews(context)) }
            }
        }

        private fun buildViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, LAYOUT_ID)
            views.setTextViewText(TITLE_VIEW_ID, "VideoSaver — Wklej i pobierz")
            views.setTextViewText(STATUS_VIEW_ID, statusText())
            val intent = Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_PASTE_AND_DOWNLOAD, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val pending = PendingIntent.getActivity(
                context, 7001, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(TITLE_VIEW_ID, pending)
            views.setOnClickPendingIntent(STATUS_VIEW_ID, pending)
            return views
        }

        /** Status po polsku: bieżące pobieranie, kolejka, wstrzymane albo zachęta. */
        fun statusText(): String {
            val currents = DownloadManager.currents()
            val queued = DownloadManager.queuedJobs()
            if (currents.isNotEmpty()) {
                val first = currents.first()
                val title = first.job.title.ifBlank { first.job.url }
                val progress = if (first.progress >= 0) {
                    " • " + String.format(Locale.forLanguageTag("pl-PL"), "%.0f%%", first.progress)
                } else ""
                val more = if (currents.size > 1) " (+${currents.size - 1} równolegle)" else ""
                val waiting = if (queued.isNotEmpty()) " • w kolejce: ${queued.size}" else ""
                return "Pobieranie: $title$progress$more$waiting"
            }
            val paused = queued.count { it.paused }
            if (queued.isNotEmpty() && paused == queued.size) {
                return "Wstrzymane zadania: ${queued.size}. Dotknij, aby otworzyć VideoSaver."
            }
            if (queued.isNotEmpty()) {
                return "W kolejce: ${queued.size}. Dotknij, aby otworzyć VideoSaver."
            }
            return "Dotknij, aby wkleić link i pobrać do prywatnej biblioteki."
        }
    }
}
