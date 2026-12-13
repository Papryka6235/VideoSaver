package pl.antoni.videosaver

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Szybkie pobieranie z menu udostępniania: karta na dole ekranu, bez
 * otwierania aplikacji. Pobiera wg domyślnych ustawień (format, jakość,
 * napisy itd. z zakładki Więcej).
 */
class QuickDownloadActivity : Activity() {

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = Prefs(this)
        val pal = UiPrefs.effectivePalette(this, prefs, UiPrefs(this))
        val shared = intent?.getStringExtra(Intent.EXTRA_TEXT)
        val urls = DownloadLogic.extractUrls(shared)

        fun rounded(color: Int, radiusDp: Int, stroke: Int? = null) = GradientDrawable().apply {
            setColor(color); cornerRadius = dp(radiusDp).toFloat()
            if (stroke != null) setStroke(dp(1), stroke)
        }
        fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
            text = s; textSize = size; setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }
        fun button(label: String, primary: Boolean, onClick: () -> Unit) =
            text(label, 15f, if (primary) Color.WHITE else pal.text, bold = true).apply {
                gravity = Gravity.CENTER
                background = RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x33FFFFFF),
                    if (primary) GradientDrawable(
                        GradientDrawable.Orientation.LEFT_RIGHT,
                        intArrayOf(pal.accent, pal.accent2)).apply { cornerRadius = dp(14).toFloat() }
                    else rounded(pal.card, 14, pal.stroke), null)
                setPadding(dp(16), dp(13), dp(16), dp(13))
                isClickable = true; isFocusable = true
                setOnClickListener { onClick() }
            }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM
            setBackgroundColor(0x66000000)
            setOnClickListener { finish() }
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(pal.surface, 22, pal.stroke)
            setPadding(dp(18), dp(16), dp(18), dp(16))
            isClickable = true
        }
        card.addView(text("VideoSaver — szybkie pobieranie", 17f, pal.text, bold = true))
        val audio = prefs.defaultFormat == "mp3"
        val formatLabel = if (audio) prefs.audioFormat.uppercase() + " — dźwięk"
            else prefs.videoContainer.uppercase() + " — film" +
                if (prefs.defaultQuality > 0) " ${prefs.defaultQuality}p" else " (najlepsza jakość)"
        card.addView(text(
            if (urls.isEmpty()) "Nie znaleziono linku w udostępnionym tekście."
            else if (urls.size == 1) "${Logic.detectPlatform(urls[0]).label} • $formatLabel\n${urls[0]}"
            else "${urls.size} linków • $formatLabel",
            13f, pal.muted
        ).apply {
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        })
        if (urls.isNotEmpty()) {
            card.addView(button("⬇  Pobierz do biblioteki", true) {
                val format = if (audio) prefs.audioFormat else prefs.videoContainer
                urls.forEach { url ->
                    DownloadManager.enqueue(this, DownloadJob(
                        url = url, title = "", platform = Logic.detectPlatform(url),
                        format = format, height = if (audio) 0 else prefs.defaultQuality
                    ))
                }
                Toast.makeText(this,
                    if (urls.size == 1) "Pobieranie rozpoczęte — plik trafi do prywatnej biblioteki VideoSaver."
                    else "Dodano ${urls.size} linków do kolejki pobierania.",
                    Toast.LENGTH_LONG).show()
                finish()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(14) }
            })
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(button("Otwórz w aplikacji", false) {
            startActivity(Intent(this, MainActivity::class.java).apply {
                action = Intent.ACTION_SEND; type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, shared)
            })
            finish()
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = dp(8)
        })
        row.addView(button("Anuluj", false) { finish() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(row, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })

        root.addView(card, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            leftMargin = dp(12); rightMargin = dp(12); bottomMargin = dp(16)
        })
        setContentView(root)
    }
}
