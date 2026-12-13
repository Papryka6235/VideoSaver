package pl.antoni.videosaver

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ComponentName
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.AlphaAnimation
import android.view.animation.TranslateAnimation
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

data class Palette(
    val bg: Int, val surface: Int, val card: Int, val stroke: Int,
    val accent: Int, val accent2: Int, val text: Int, val muted: Int, val name: String
)

val PALETTES = listOf(
    Palette(0xFF0B0B10.toInt(), 0xFF14141C.toInt(), 0xFF1C1C27.toInt(), 0xFF2B2B3A.toInt(),
        0xFFFF2E63.toInt(), 0xFFFF6B35.toInt(), 0xFFF5F5F8.toInt(), 0xFFA7A7B8.toInt(), "Różowo-czerwony (domyślny)"),
    Palette(0xFF0D0B16.toInt(), 0xFF17122A.toInt(), 0xFF211A3D.toInt(), 0xFF352A5E.toInt(),
        0xFF8B5CF6.toInt(), 0xFFEC4899.toInt(), 0xFFF5F2FF.toInt(), 0xFFB3A8D8.toInt(), "Fioletowy"),
    Palette(0xFF071214.toInt(), 0xFF0E1E22.toInt(), 0xFF152A30.toInt(), 0xFF23434B.toInt(),
        0xFF00C2A8.toInt(), 0xFF38BDF8.toInt(), 0xFFF0FAFA.toInt(), 0xFF9DBEC4.toInt(), "Turkusowy")
)

class MainActivity : Activity() {
    private lateinit var store: Store
    private lateinit var prefs: Prefs
    private lateinit var uiPrefs: UiPrefs
    private val io = Executors.newCachedThreadPool()
    private var pal: Palette = PALETTES[0]

    private var tab = 0 // 0 główna, 1 pobieranie, 2 biblioteka, 3 narzędzia, 4 ustawienia
    private lateinit var contentBox: FrameLayout
    private lateinit var bannerBox: LinearLayout
    private lateinit var navBox: LinearLayout
    private val navItems = mutableListOf<LinearLayout>()

    // ekran główny
    private var linkText = ""
    private var selectedFormat = "mp4" // mp4/mkv albo format audio mp3/m4a/opus/flac/wav
    private var selectedHeight = 0
    private var optionsExpanded = false
    private var sectionStartText = ""
    private var sectionEndText = ""
    private var optionsPanel: LinearLayout? = null
    private var pendingSubtitleItemId: Long = -1L
    private var selectedFolderId: Long? = -2L // -2 wszystkie, null bez folderu
    private var selectedTag: String? = null
    private var hiddenUnlocked = false
    private var appUnlocked = false
    private var preview: Preview? = null
    private var previewForUrl: String? = null
    private var previewLoading = false
    private var engineStatusView: TextView? = null
    private var downloadsBox: LinearLayout? = null
    private var platformLabel: TextView? = null
    private var previewBox: LinearLayout? = null
    private var qualityBox: LinearLayout? = null
    private var linkInput: EditText? = null
    // sekcje wstępu ekranu głównego — zwijane, gdy pojawia się podgląd/pobieranie,
    // żeby całość nadal mieściła się bez przewijania
    private val homeIntroViews = mutableListOf<View>()
    private val formatButtons = mutableMapOf<String, TextView>()

    // biblioteka
    private var searchQuery = ""
    private var filter = LibraryFilter.ALL
    private var sort = LibrarySort.NEWEST
    private val selectedIds = mutableSetOf<Long>()
    private var libraryListBox: LinearLayout? = null
    private var managerBox: LinearLayout? = null
    private var selectionBar: LinearLayout? = null
    private val thumbCache = mutableMapOf<String, Bitmap>()

    private val engineListener: () -> Unit = {
        runOnUiThread { engineStatusView?.text = Engine.status }
    }
    private val downloadListener: () -> Unit = {
        runOnUiThread {
            refreshDownloadsBox()
            if (tab == 2 && DownloadManager.current == null) refreshLibraryList()
            if (tab == 1) refreshManagerBox()
        }
    }

    companion object {
        private const val REQ_IMPORT = 41
        private const val REQ_NOTIFICATIONS = 42
        private const val REQ_BACKUP_EXPORT = 43
        private const val REQ_BACKUP_IMPORT = 44
        private const val REQ_LINKS_IMPORT = 45
        private const val REQ_LINKS_EXPORT = 46
        private const val REQ_SUBTITLE_IMPORT = 47
        private const val REQ_EXPORT_TREE = 48
    }

    // ---------- pomocnicze UI ----------
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radiusDp: Int = 16, strokeColor: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(color); cornerRadius = dp(radiusDp).toFloat()
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }

    private fun accentGradient(radiusDp: Int = 16): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(pal.accent, pal.accent2)).apply {
            cornerRadius = dp(radiusDp).toFloat()
        }

    private fun ripple(bg: GradientDrawable): RippleDrawable =
        RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), bg, null)

    private fun text(s: String, size: Float = 15f, color: Int = pal.text, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = s; textSize = size; setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setLineSpacing(0f, 1.15f)
        }

    private fun primaryButton(label: String, onClick: () -> Unit): TextView =
        text(label, 16f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            background = ripple(accentGradient(16))
            setPadding(dp(20), dp(14), dp(20), dp(14))
            isClickable = true; isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun ghostButton(label: String, onClick: () -> Unit): TextView =
        text(label, 14f, pal.text, bold = true).apply {
            gravity = Gravity.CENTER
            background = ripple(rounded(pal.surface, 14, pal.stroke))
            setPadding(dp(16), dp(11), dp(16), dp(11))
            isClickable = true; isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun chip(label: String, active: Boolean, onClick: () -> Unit): TextView =
        text(label, 13f, if (active) Color.WHITE else pal.muted, bold = active).apply {
            gravity = Gravity.CENTER
            background = ripple(if (active) accentGradient(999) else rounded(pal.card, 999, pal.stroke))
            setPadding(dp(13), dp(7), dp(13), dp(7))
            isClickable = true; isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun card(paddingDp: Int = 14): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR, intArrayOf(pal.surface, pal.card)
        ).apply {
            cornerRadius = dp(20).toFloat()
            setStroke(dp(1), pal.stroke)
        }
        elevation = dp(3).toFloat()
        setPadding(dp(paddingDp), dp(paddingDp), dp(paddingDp), dp(paddingDp))
    }

    /** Mieszanie kolorów: wynik = a*(1-f) + b*f (przyciemnianie akcentów kart). */
    private fun blend(a: Int, b: Int, f: Float): Int {
        fun ch(shift: Int): Int {
            val ca = (a shr shift) and 0xFF
            val cb = (b shr shift) and 0xFF
            return (ca + (cb - ca) * f).toInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** Gradient dwóch kolorów (kafelki ikon, kolorowe karty narzędzi). */
    private fun colorGradient(c1: Int, c2: Int, radiusDp: Int = 16): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(c1, c2)).apply {
            cornerRadius = dp(radiusDp).toFloat()
        }

    /** Kolorowy kafelek z ikoną (nagłówki zakładek i karty narzędzi). */
    private fun iconTile(icon: String, c1: Int, c2: Int, sizeDp: Int = 46): TextView =
        text(icon, if (sizeDp >= 46) 21f else 18f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            background = colorGradient(c1, c2, 15)
            elevation = dp(4).toFloat()
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        }

    /** Nagłówek zakładki: gradientowy kafelek + duży tytuł + podtytuł. */
    private fun tabHeader(
        column: LinearLayout, icon: String, c1: Int, c2: Int,
        title: String, subtitle: String
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(iconTile(icon, c1, c2))
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(text(title, 25f, pal.text, bold = true))
        titles.addView(text(subtitle, 13f, pal.muted), lp(top = 2))
        row.addView(titles, lpWeight(1f, left = 13))
        column.addView(row)
    }

    // UWAGA: lp() daje MATCH_PARENT szerokości — tylko dla dzieci układów pionowych.
    // W wierszach poziomych używaj lpWrap()/wagi, inaczej dziecko wypycha rodzeństwo
    // poza ekran i rozciąga kartę w pionie (przyczyna pustych kart w v1.0).
    private fun lp(w: Int = ViewGroup.LayoutParams.MATCH_PARENT, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT, top: Int = 0, bottom: Int = 0, left: Int = 0, right: Int = 0) =
        LinearLayout.LayoutParams(w, h).apply {
            topMargin = dp(top); bottomMargin = dp(bottom); leftMargin = dp(left); rightMargin = dp(right)
        }

    private fun lpWrap(top: Int = 0, bottom: Int = 0, left: Int = 0, right: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(top); bottomMargin = dp(bottom); leftMargin = dp(left); rightMargin = dp(right)
        }

    private fun lpWeight(weight: Float = 1f, heightDp: Int? = null, left: Int = 0, right: Int = 0, top: Int = 0) =
        LinearLayout.LayoutParams(0, heightDp?.let { dp(it) } ?: ViewGroup.LayoutParams.WRAP_CONTENT, weight).apply {
            leftMargin = dp(left); rightMargin = dp(right); topMargin = dp(top)
        }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    // ---------- cykl życia ----------
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        prefs = Prefs(this)
        uiPrefs = UiPrefs(this)
        pal = UiPrefs.effectivePalette(this, prefs, uiPrefs)
        selectedFormat = if (prefs.defaultFormat == "mp3") prefs.audioFormat else prefs.videoContainer
        selectedHeight = prefs.defaultQuality
        buildRoot()
        Engine.addListener(engineListener)
        DownloadManager.addListener(downloadListener)
        Engine.initAsync(this)
        DownloadManager.resumeRestored(this)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATIONS)
        }
        handleIncomingIntent(intent)
        if (prefs.pinHash.isNotBlank() && !appUnlocked) {
            showLockScreen()
        } else renderTab(0)
        // reklamy: zgoda przy pierwszym uruchomieniu, potem banner (Biblioteka/Ustawienia)
        if (prefs.adsConsent < 0) {
            window?.decorView?.postDelayed({ if (!isFinishing) showAdsConsentDialog { startAds() } }, 700)
        } else startAds()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
        renderTab(0)
    }

    override fun onDestroy() {
        Engine.removeListener(engineListener)
        DownloadManager.removeListener(downloadListener)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (tab == 2) refreshLibraryList()
        refreshDownloadsBox()
        checkClipboardForLink()
    }

    private var lastClipboardUrl: String? = null
    /** Wykrywanie linku ze schowka — tylko po włączeniu i tylko przy otwartej aplikacji. */
    private fun checkClipboardForLink() {
        if (!::uiPrefs.isInitialized || !uiPrefs.clipboardDetect || tab != 0) return
        val cm = getSystemService(ClipboardManager::class.java) ?: return
        val clip = cm.primaryClip ?: return
        if (clip.itemCount == 0) return
        val text = clip.getItemAt(0).coerceToText(this)?.toString() ?: return
        val url = Logic.extractUrl(text) ?: return
        if (url == lastClipboardUrl || url == Logic.normalizeUrl(linkText)) return
        lastClipboardUrl = url
        VsDialog.Builder(this)
            .setTitle("Link w schowku")
            .setMessage("Wykryto link (${Logic.detectPlatform(url).label}):\n$url\n\nPobrać go?")
            .setPositiveButton("Pobierz") { _, _ ->
                linkText = url
                linkInput?.setText(url)
                startDownload()
            }
            .setNeutralButton("Wklej tylko") { _, _ ->
                linkText = url
                linkInput?.setText(url)
            }
            .setNegativeButton("Ignoruj", null)
            .show()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.getBooleanExtra("paste_and_download", false) == true) {
            tab = 0
            window?.decorView?.postDelayed({
                if (tab == 0) {
                    val url = clipboardUrl()
                    if (url != null) {
                        linkText = url
                        linkInput?.setText(url)
                        startDownload()
                    } else toast("W schowku nie ma linku do pobrania.")
                }
            }, 500)
            return
        }
        if (intent?.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT)
            val url = Logic.extractUrl(shared)
            if (url != null) {
                linkText = url
                preview = null; previewForUrl = null
                tab = 0
                // podgląd od razu po udostępnieniu linku
                window?.decorView?.postDelayed({ if (tab == 0) fetchPreview() }, 600)
            }
        }
    }

    private fun buildRoot() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.bg)
        }
        contentBox = FrameLayout(this)
        root.addView(contentBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        // banner reklamowy: tylko Biblioteka/Ustawienia, widoczny dopiero po załadowaniu
        // reklamy, z odstępem od dolnej nawigacji (bez przypadkowych kliknięć)
        bannerBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(pal.surface)
            setPadding(dp(8), dp(6), dp(8), dp(8))
            visibility = View.GONE
        }
        root.addView(bannerBox, lp(h = ViewGroup.LayoutParams.WRAP_CONTENT))
        navBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(pal.surface)
            setPadding(dp(12), dp(8), dp(12), dp(10))
            elevation = dp(8).toFloat()
        }
        root.addView(navBox, lp(h = ViewGroup.LayoutParams.WRAP_CONTENT))
        // insets: treść pod paskiem statusu, nawigacja nad paskiem systemowym
        root.setOnApplyWindowInsetsListener { _, insets ->
            val top = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(android.view.WindowInsets.Type.statusBars()).top
                else @Suppress("DEPRECATION") insets.systemWindowInsetTop
            val bottom = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom
                else @Suppress("DEPRECATION") insets.systemWindowInsetBottom
            contentBox.setPadding(0, top, 0, 0)
            navBox.setPadding(dp(12), dp(8), dp(12), dp(10) + bottom)
            insets
        }
        buildNav()
        setContentView(root)
    }

    private fun buildNav() {
        navBox.removeAllViews()
        navItems.clear()
        val items = listOf("⌂" to "Główna", "⬇" to "Pobieranie", "▦" to "Biblioteka", "⚒" to "Narzędzia", "⚙" to "Ustawienia")
        items.forEachIndexed { index, (icon, label) ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(7), dp(6), dp(7))
                isClickable = true; isFocusable = true
                setOnClickListener { if (tab != index) renderTab(index) }
            }
            val iconView = text(icon, 22f, pal.muted, bold = true).apply { gravity = Gravity.CENTER }
            val labelView = text(label, 11f, pal.muted, bold = true).apply { gravity = Gravity.CENTER }
            item.addView(iconView)
            item.addView(labelView)
            navBox.addView(item, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(4); rightMargin = dp(4)
            })
            navItems.add(item)
        }
        refreshNav()
    }

    private fun refreshNav() {
        navItems.forEachIndexed { index, item ->
            val active = index == tab
            item.background = if (active) accentGradient(18) else null
            item.elevation = if (active) dp(5).toFloat() else 0f
            (item.getChildAt(0) as TextView).setTextColor(if (active) Color.WHITE else pal.muted)
            (item.getChildAt(1) as TextView).setTextColor(if (active) Color.WHITE else pal.muted)
        }
    }

    private fun renderTab(index: Int) {
        tab = index
        refreshNav()
        refreshBanner()
        engineStatusView = null; downloadsBox = null; platformLabel = null
        previewBox = null; qualityBox = null; linkInput = null
        libraryListBox = null; selectionBar = null
        homeIntroViews.clear(); formatButtons.clear()
        contentBox.removeAllViews()
        // ScrollView zostaje jako zabezpieczenie na mniejsze ekrany/klawiaturę,
        // ale ekran główny w stanie domyślnym ma się mieścić bez przewijania.
        val scroll = ScrollView(this).apply { isFillViewport = false }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(14))
        }
        scroll.addView(column)
        contentBox.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        when (index) {
            0 -> buildHome(column)
            1 -> buildDownloading(column)
            2 -> buildLibrary(column)
            3 -> buildTools(column)
            else -> buildMore(column)
        }
        val fade = AlphaAnimation(0f, 1f).apply { duration = 220 }
        val slide = TranslateAnimation(0f, 0f, dp(14).toFloat(), 0f).apply { duration = 220 }
        column.startAnimation(android.view.animation.AnimationSet(true).apply { addAnimation(fade); addAnimation(slide) })
    }


    // ---------- reklamy (tylko banner Start.io; cała apka darmowa) ----------
    private fun startAds() {
        StartIoAds.initIfNeeded(this, prefs.adsConsent == 1) { refreshBanner() }
        refreshBanner()
    }

    private fun refreshBanner() {
        if (!::bannerBox.isInitialized) return
        val show = (tab == 2 || tab == 4) && prefs.adsConsent >= 0 && StartIoAds.bannerLoaded
        if (!show) {
            bannerBox.visibility = View.GONE
            if ((tab == 2 || tab == 4) && prefs.adsConsent >= 0) {
                // banner jeszcze się ładuje — podepnij go, pokaże się po onReceiveAd
                attachBanner()
            }
            return
        }
        attachBanner()
        bannerBox.visibility = View.VISIBLE
    }

    private fun attachBanner() {
        val banner = StartIoAds.bannerView(this) { refreshBanner() } ?: return
        if (banner.parent !== bannerBox) {
            (banner.parent as? ViewGroup)?.removeView(banner)
            bannerBox.removeAllViews()
            bannerBox.addView(text("Reklama", 10f, pal.muted).apply { gravity = Gravity.CENTER })
            bannerBox.addView(banner, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(2)
            })
        }
    }

    private fun showAdsConsentDialog(onChosen: () -> Unit) {
        VsDialog.Builder(this)
            .setTitle("Reklamy w VideoSaver")
            .setMessage(
                "VideoSaver jest w całości darmowy — także edytor filmów. Jedyna reklama " +
                "to mały banner Start.io w zakładkach Biblioteka i Ustawienia. Reklama może być " +
                "spersonalizowana (dopasowana do Twoich zainteresowań, z użyciem " +
                "identyfikatora reklamowego) albo niespersonalizowana. Wybór możesz " +
                "zmienić w zakładce Ustawienia. Twoje pliki i biblioteka zawsze zostają na telefonie."
            )
            .setPositiveButton("Zgadzam się na spersonalizowane") { _, _ ->
                prefs.adsConsent = 1; onChosen()
            }
            .setNegativeButton("Tylko niespersonalizowane") { _, _ ->
                prefs.adsConsent = 0; onChosen()
            }
            .setCancelable(false)
            .show()
    }

    // ---------- ekran główny ----------
    // Układ kompaktowy (v1.0.1): całość mieści się bez przewijania na Galaxy A25.
    // Budżet wysokości (dp): padding 24 + nagłówek 42 + tytuł 58 + opis 37 +
    // źródła 43 + karta linku 115 + format/jakość 127 + akcje 60 + import 52 +
    // status 26 + zastrzeżenie 19 ≈ 607 dp przy ok. 640–700 dp dostępnych
    // (ekran 1080×2340 minus pasek statusu, dolny pasek apki i pasek systemowy).
    private fun buildHome(column: LinearLayout) {
        // logo + nazwa w jednym wierszu
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val logo = text("▶", 20f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            background = accentGradient(13)
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
        }
        header.addView(logo)
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(text("VideoSaver", 22f, pal.text, bold = true))
        titles.addView(text("Prywatna biblioteka filmów", 12f, pal.muted))
        header.addView(titles, lpWeight(1f, left = 10))
        column.addView(header)

        val headline = text("Pobieraj filmy z ulubionych platform", 20f, pal.text, bold = true).apply { maxLines = 2 }
        column.addView(headline, lp(top = 10))
        homeIntroViews.add(headline)
        val desc = text(
            "Wklej link, wybierz format i jakość. Plik zapisze się tylko w aplikacji — do galerii trafi wyłącznie po Twoim eksporcie.",
            13f, pal.muted
        ).apply { maxLines = 2 }
        column.addView(desc, lp(top = 3))
        homeIntroViews.add(desc)

        // źródła — jeden niski, przewijalny poziomo wiersz
        val sourcesScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val sources = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(
            Platform.YOUTUBE, Platform.TIKTOK, Platform.INSTAGRAM, Platform.X,
            Platform.FACEBOOK, Platform.VIMEO, Platform.DIRECT, Platform.OTHER
        ).forEach { p ->
            val badge = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = rounded(pal.card, 999, pal.stroke)
                setPadding(dp(5), dp(4), dp(11), dp(4))
            }
            val (pc1, pc2) = when (p) {
                Platform.YOUTUBE -> 0xFFFF0033.toInt() to 0xFFFF6B35.toInt()
                Platform.TIKTOK -> 0xFF25F4EE.toInt() to 0xFFFE2C55.toInt()
                Platform.INSTAGRAM -> 0xFFF9CE34.toInt() to 0xFFEE2A7B.toInt()
                Platform.X -> 0xFF3A3A44.toInt() to 0xFF000000.toInt()
                Platform.FACEBOOK -> 0xFF1877F2.toInt() to 0xFF42A5F5.toInt()
                Platform.VIMEO -> 0xFF1AB7EA.toInt() to 0xFF2563EB.toInt()
                Platform.DIRECT -> 0xFF16A34A.toInt() to 0xFF84CC16.toInt()
                else -> pal.accent to pal.accent2
            }
            val dot = text(p.badge, 10f, Color.WHITE, bold = true).apply {
                gravity = Gravity.CENTER
                background = colorGradient(pc1, pc2, 999)
                layoutParams = LinearLayout.LayoutParams(dp(25), dp(25))
            }
            badge.addView(dot)
            badge.addView(text(p.label, 12.5f, pal.text, bold = true), lpWrap(left = 7))
            sources.addView(badge, lpWrap(right = 7))
        }
        sourcesScroll.addView(sources)
        column.addView(sourcesScroll, lp(top = 10))
        homeIntroViews.add(sourcesScroll)

        // karta linku — niska, pole wyraźne, zero pustej przestrzeni
        val linkCard = card(paddingDp = 12)
        val linkTitleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        linkTitleRow.addView(text("Link do filmu lub pliku", 14f, pal.text, bold = true), lpWeight(1f))
        platformLabel = text(platformLabelText(), 12f, pal.accent, bold = true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.END
        }
        linkTitleRow.addView(platformLabel, lpWeight(1f, left = 8))
        linkCard.addView(linkTitleRow)
        val inputRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val input = EditText(this).apply {
            hint = "Wklej link, np. https://youtu.be/…"
            setHintTextColor(pal.muted)
            setTextColor(pal.text)
            textSize = 14f
            setSingleLine(false)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(pal.surface, 13, pal.stroke)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setText(linkText)
            setSelection(text.length)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    linkText = s?.toString() ?: ""
                    platformLabel?.text = platformLabelText()
                    val url = Logic.normalizeUrl(linkText)
                    if (previewForUrl != null && previewForUrl != url) {
                        preview = null; previewForUrl = null
                        refreshPreviewBox(); refreshQualityBox()
                    }
                }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        linkInput = input
        inputRow.addView(input, lpWeight(1f, heightDp = 54))
        val pasteBtn = ghostButton("Wklej") { pasteFromClipboard() }
        inputRow.addView(pasteBtn, LinearLayout.LayoutParams(dp(84), dp(54)).apply { leftMargin = dp(8) })
        linkCard.addView(inputRow, lp(top = 8))
        column.addView(linkCard, lp(top = 10))

        // podgląd (kompaktowy; po jego pojawieniu wstęp się zwija)
        previewBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(previewBox)
        refreshPreviewBox()

        // format i jakość w jednej niskiej karcie
        val optionsCard = card(paddingDp = 12)
        val formatRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(pal.surface, 14, pal.stroke)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        listOf("video" to "Film", "audio" to "Dźwięk").forEach { (fmt, label) ->
            val btn = text(label, 14f, pal.muted, bold = true).apply {
                gravity = Gravity.CENTER
                isClickable = true; isFocusable = true
                setOnClickListener {
                    selectedFormat = if (fmt == "audio") prefs.audioFormat else prefs.videoContainer
                    refreshFormatButtons()
                    refreshOptionsPanel()
                }
            }
            formatButtons[fmt] = btn
            formatRow.addView(btn, lpWeight(1f, heightDp = 42))
        }
        optionsCard.addView(formatRow)
        refreshFormatButtons()
        val qualityRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        qualityRow.addView(text("Jakość", 13f, pal.text, bold = true), lpWrap(right = 10))
        qualityBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        qualityRow.addView(qualityBox, lpWeight(1f))
        optionsCard.addView(qualityRow, lp(top = 10))
        if (prefs.dataSaverCap) {
            optionsCard.addView(text("Oszczędzanie danych: maks. 480p.", 12f, pal.accent), lp(top = 6))
        }
        if (prefs.wifiOnly) {
            optionsCard.addView(text("Pobieranie tylko przez Wi-Fi jest włączone.", 12f, pal.accent), lp(top = 3))
        }
        val optionsToggle = text("", 13.5f, pal.accent, bold = true).apply {
            isClickable = true; isFocusable = true
            setPadding(dp(2), dp(10), dp(2), dp(2))
            setOnClickListener {
                optionsExpanded = !optionsExpanded
                text = optionsToggleText()
                refreshOptionsPanel()
            }
        }
        optionsToggle.text = optionsToggleText()
        optionsToggle.tag = "optionsToggle"
        optionsCard.addView(optionsToggle)
        optionsPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        optionsCard.addView(optionsPanel)
        column.addView(optionsCard, lp(top = 10))
        refreshQualityBox()
        refreshOptionsPanel()

        // przyciski akcji
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(ghostButton("Sprawdź link") { fetchPreview() }, lpWeight(1f, heightDp = 50))
        actions.addView(primaryButton("⬇  Pobierz") { startDownload() },
            lpWeight(1.35f, heightDp = 50, left = 10))
        column.addView(actions, lp(top = 10))

        column.addView(ghostButton("Importuj plik z telefonu do biblioteki") { importFromDevice() },
            lp(h = dp(44), top = 8))

        // aktywne pobierania (kompaktowe wiersze)
        downloadsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(downloadsBox)
        refreshDownloadsBox()

        // status silnika + zastrzeżenie — po jednej małej linii
        engineStatusView = text(Engine.status, 12f, pal.muted).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        column.addView(engineStatusView, lp(top = 10))
        column.addView(
            text("Pobieraj tylko materiały, do których masz prawa.", 12f, pal.muted).apply { maxLines = 1 },
            lp(top = 3)
        )
        updateIntroVisibility()
    }

    private fun platformLabelText(): String {
        val url = Logic.normalizeUrl(linkText)
        return when {
            linkText.isBlank() -> ""
            url == null -> "To nie wygląda na link"
            else -> "Rozpoznano: ${Logic.detectPlatform(url).label}" +
                if (PlaylistLogic.looksLikePlaylist(url)) " • playlista" else ""
        }
    }

    private fun refreshFormatButtons() {
        val audio = DownloadLogic.isAudioFormat(selectedFormat)
        formatButtons.forEach { (fmt, btn) ->
            val active = (fmt == "audio") == audio
            btn.text = if (fmt == "audio") "Dźwięk (${selectedFormat.uppercase().takeIf { audio } ?: prefs.audioFormat.uppercase()})"
                else "Film (${selectedFormat.uppercase().takeIf { !audio } ?: prefs.videoContainer.uppercase()})"
            btn.background = if (active) ripple(accentGradient(11)) else null
            btn.setTextColor(if (active) Color.WHITE else pal.muted)
        }
    }

    // Gdy widać podgląd albo aktywne pobieranie, wstęp (tytuł/opis/źródła) znika,
    // żeby ekran nadal mieścił się bez przewijania.
    private fun updateIntroVisibility() {
        val busy = preview != null || previewLoading ||
            DownloadManager.current != null || DownloadManager.queuedJobs().isNotEmpty()
        homeIntroViews.forEach { it.visibility = if (busy) View.GONE else View.VISIBLE }
    }

    private fun refreshQualityBox() {
        val box = qualityBox ?: return
        box.removeAllViews()
        val heights = preview?.heights?.takeIf { it.isNotEmpty() }
            ?: listOf(2160, 1440, 1080, 720, 480, 360, 240)
        if (selectedHeight != 0 && selectedHeight !in heights && preview != null) selectedHeight = 0
        val scroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(chip("Najlepsza", selectedHeight == 0) { selectedHeight = 0; refreshQualityBox() }, lpWrap(right = 7))
        heights.forEach { h ->
            row.addView(chip("${h}p", selectedHeight == h) { selectedHeight = h; refreshQualityBox() }, lpWrap(right = 7))
        }
        scroll.addView(row)
        box.addView(scroll)
        // uczciwa informacja o kodekach powyżej 1080p (v1.2.2)
        if (!DownloadLogic.isAudioFormat(selectedFormat)) {
            DownloadLogic.highQualityCodecNote(selectedHeight, prefs.preferCompatCodecs)?.let { note ->
                box.addView(text(note, 12f, pal.accent), lp(top = 6))
            }
        }
    }


    private fun optionsToggleText(): String =
        if (optionsExpanded) "Więcej opcji  ▴" else "Więcej opcji (format, napisy, fragment)  ▾"

    /** Zwijana sekcja opcji pobierania — ekran główny bez niej mieści się bez przewijania. */
    private fun refreshOptionsPanel() {
        val panel = optionsPanel ?: return
        panel.removeAllViews()
        if (!optionsExpanded) return
        val audio = DownloadLogic.isAudioFormat(selectedFormat)

        panel.addView(text(if (audio) "Format dźwięku" else "Kontener wideo", 13f, pal.text, bold = true), lp(top = 8))
        val formatRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val formats = if (audio) DownloadLogic.AUDIO_FORMATS else DownloadLogic.VIDEO_CONTAINERS
        formats.forEach { fmt ->
            formatRow.addView(chip(fmt.uppercase(), selectedFormat == fmt) {
                selectedFormat = fmt
                if (audio) prefs.audioFormat = fmt else prefs.videoContainer = fmt
                refreshFormatButtons(); refreshOptionsPanel()
            }, lpWrap(right = 7, top = 8))
        }
        panel.addView(formatRow)
        if (audio && selectedFormat !in listOf("wav", "flac")) {
            panel.addView(text("Jakość dźwięku", 13f, pal.text, bold = true), lp(top = 12))
            val qRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            DownloadLogic.AUDIO_QUALITIES.forEach { (value, label) ->
                qRow.addView(chip(label, prefs.audioQuality == value) {
                    prefs.audioQuality = value; refreshOptionsPanel()
                }, lpWrap(right = 7, top = 8))
            }
            val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            hs.addView(qRow); panel.addView(hs)
        }

        if (!audio) {
            panel.addView(switchRow("Napisy", prefs.subtitles) {
                prefs.subtitles = it; refreshOptionsPanel()
            })
            if (prefs.subtitles) {
                val langs = preview?.subtitleLangs?.takeIf { it.isNotEmpty() }
                    ?: listOf("pl", "en", "de", "es", "fr", "uk")
                panel.addView(text(
                    if (preview?.subtitleLangs?.isNotEmpty() == true)
                        "Język napisów (dostępne dla tego filmu):"
                    else "Język napisów (sprawdź link, aby zobaczyć dostępne):",
                    13f, pal.muted), lp(top = 4))
                val langRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                langs.take(12).forEach { lang ->
                    val selected = DownloadLogic.subtitleLangsArg(prefs.subtitleLangs)
                        .split(",").contains(lang)
                    langRow.addView(chip(lang.uppercase(), selected) {
                        val current = DownloadLogic.subtitleLangsArg(prefs.subtitleLangs)
                            .split(",").toMutableSet()
                        if (selected) current.remove(lang) else current.add(lang)
                        prefs.subtitleLangs = current.joinToString(",").ifEmpty { "pl" }
                        refreshOptionsPanel()
                    }, lpWrap(right = 7, top = 8))
                }
                val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
                hs.addView(langRow); panel.addView(hs)
                panel.addView(switchRow("Napisy automatyczne", prefs.autoSubtitles) { prefs.autoSubtitles = it })
                panel.addView(switchRow("Osadź napisy w filmie", prefs.embedSubtitles && !prefs.separateSrt) {
                    prefs.embedSubtitles = it; if (it) prefs.separateSrt = false; refreshOptionsPanel()
                })
                panel.addView(switchRow("Osobny plik .srt", prefs.separateSrt) {
                    prefs.separateSrt = it; if (it) prefs.embedSubtitles = false; refreshOptionsPanel()
                })
            }
        }

        panel.addView(text("Fragment filmu (opcjonalnie)", 13f, pal.text, bold = true), lp(top = 12))
        val sectionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        fun timeInput(hint: String, initial: String, onChange: (String) -> Unit) = EditText(this).apply {
            this.hint = hint
            setHintTextColor(pal.muted); setTextColor(pal.text); textSize = 14f
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            background = rounded(pal.surface, 12, pal.stroke)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setText(initial)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { onChange(s?.toString() ?: "") }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        sectionRow.addView(text("Od", 13f, pal.muted), lpWrap(right = 8))
        sectionRow.addView(timeInput("0:30", sectionStartText) { sectionStartText = it }, lpWeight(1f))
        sectionRow.addView(text("do", 13f, pal.muted), lpWrap(left = 10, right = 8))
        sectionRow.addView(timeInput("2:00", sectionEndText) { sectionEndText = it }, lpWeight(1f))
        panel.addView(sectionRow, lp(top = 8))
        panel.addView(text("Puste pola = cały film. Format czasu: minuty:sekundy, np. 1:30.",
            12f, pal.muted), lp(top = 6))
    }

    private fun sectionRange(): Pair<Long, Long>? {
        val start = if (sectionStartText.isBlank()) -1L
            else DownloadLogic.parseTimeInput(sectionStartText) ?: return null
        val end = if (sectionEndText.isBlank()) -1L
            else DownloadLogic.parseTimeInput(sectionEndText) ?: return null
        if (DownloadLogic.validateSection(start, end) != null) return null
        return start to end
    }

    private fun refreshPreviewBox() {
        val box = previewBox ?: return
        box.removeAllViews()
        updateIntroVisibility()
        val p = preview
        if (previewLoading) {
            val c = card(paddingDp = 12)
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(ProgressBar(this).apply {
                indeterminateTintList = android.content.res.ColorStateList.valueOf(pal.accent)
                layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
            })
            row.addView(text("Pobieranie podglądu…", 14f, pal.muted), lpWrap(left = 10))
            c.addView(row)
            box.addView(c, lp(top = 10))
            return
        }
        if (p == null) return
        val c = card(paddingDp = 10)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val thumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(pal.surface, 10)
            layoutParams = LinearLayout.LayoutParams(dp(96), dp(60))
        }
        row.addView(thumb)
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        info.addView(text(p.title, 14f, pal.text, bold = true).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        val meta = mutableListOf(p.platform.label)
        p.uploader?.takeIf { it.isNotBlank() }?.let { meta.add(it) }
        if (p.durationMs > 0) meta.add(Logic.formatDuration(p.durationMs))
        p.sizeBytes?.let { meta.add("ok. " + Logic.formatSize(it)) }
        info.addView(text(meta.joinToString(" • "), 12f, pal.muted).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }, lp(top = 3))
        row.addView(info, lpWeight(1f, left = 10))
        c.addView(row)
        box.addView(c, lp(top = 10))
        val thumbUrl = p.thumbnailUrl
        if (!thumbUrl.isNullOrBlank()) {
            io.execute {
                val tmp = File(cacheDir, "preview-thumb.jpg")
                if (Engine.downloadThumbnail(thumbUrl, tmp)) {
                    val bmp = BitmapFactory.decodeFile(tmp.absolutePath)
                    runOnUiThread { if (bmp != null) thumb.setImageBitmap(bmp) }
                }
            }
        } else {
            thumb.setImageDrawable(accentGradient(12))
        }
    }

    private fun clipboardUrl(): String? {
        val cm = getSystemService(ClipboardManager::class.java)
        val clip: ClipData? = cm?.primaryClip
        val pasted = if (clip != null && clip.itemCount > 0)
            clip.getItemAt(0).coerceToText(this)?.toString() else null
        return Logic.extractUrl(pasted)
    }

    private fun pasteFromClipboard() {
        val cm = getSystemService(ClipboardManager::class.java)
        val clip: ClipData? = cm?.primaryClip
        val pasted = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(this)?.toString() else null
        val url = Logic.extractUrl(pasted) ?: pasted?.trim()
        if (url.isNullOrBlank()) {
            toast("Schowek jest pusty — skopiuj najpierw link do filmu.")
            return
        }
        linkText = url
        linkInput?.setText(url)
        linkInput?.setSelection(url.length)
        toast("Wklejono link ze schowka.")
    }

    private fun fetchPreview() {
        val url = Logic.normalizeUrl(linkText)
        if (url == null) {
            toast("Wklej prawidłowy link, np. z YouTube, TikToka albo bezpośredni link do pliku MP4.")
            return
        }
        previewLoading = true
        refreshPreviewBox()
        io.execute {
            try {
                val result = Engine.fetchPreview(this, url)
                runOnUiThread {
                    preview = result; previewForUrl = url; previewLoading = false
                    refreshPreviewBox(); refreshQualityBox()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    previewLoading = false
                    refreshPreviewBox()
                    VsDialog.Builder(this)
                        .setTitle("Nie udało się pobrać podglądu")
                        .setMessage(Logic.friendlyError(e.message))
                        .setPositiveButton("OK", null)
                        .show()
                }
            }
        }
    }

    private fun startDownload() {
        val urls = DownloadLogic.extractUrls(linkText)
        if (urls.isEmpty()) {
            toast("Wklej prawidłowy link, np. z YouTube, TikToka albo bezpośredni link do pliku MP4.")
            return
        }
        if (sectionRange() == null) {
            toast("Sprawdź czasy fragmentu — format minuty:sekundy, koniec po początku.")
            return
        }
        if (urls.size > 1) {
            // wiele linków naraz: wszystkie do kolejki wg bieżących ustawień
            urls.forEach { enqueueSingle(it, quiet = true) }
            toast("Dodano ${urls.size} linków do kolejki pobierania.")
            refreshDownloadsBox()
            return
        }
        val url = urls[0]
        // Link z playlistą: najpierw sprawdź silnikiem i zapytaj, co pobrać.
        // Zwykły film pobiera się od razu, bez pytań (bez stałego przełącznika).
        if (PlaylistLogic.looksLikePlaylist(url)) {
            checkPlaylist(url)
            return
        }
        enqueueSingle(url)
    }

    private fun checkPlaylist(url: String) {
        val processId = "playlist-" + UUID.randomUUID().toString()
        val progress = VsDialog.Builder(this)
            .setTitle("Sprawdzam playlistę…")
            .setMessage("Pobieram listę filmów z playlisty. To może potrwać kilka sekund.")
            .setNegativeButton("Anuluj") { _, _ -> Engine.cancelPlaylistCheck(processId) }
            .setCancelable(false)
            .show()
        io.execute {
            try {
                val info = Engine.fetchPlaylist(this, url, processId)
                runOnUiThread {
                    progress.dismiss()
                    if (info == null || info.entries.size < 2) {
                        // link tylko wyglądał na playlistę — normalne pobranie pojedynczego filmu
                        enqueueSingle(url)
                    } else {
                        showPlaylistDialog(url, info)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    progress.dismiss()
                    val msg = Logic.friendlyError(e.message)
                    if (PlaylistLogic.hasSingleVideo(url)) {
                        VsDialog.Builder(this)
                            .setTitle("Nie udało się sprawdzić playlisty")
                            .setMessage(msg + "\n\nMożesz pobrać tylko ten jeden film z linka.")
                            .setPositiveButton("Pobierz tylko ten film") { _, _ -> enqueueSingle(url) }
                            .setNegativeButton("Anuluj", null)
                            .show()
                    } else {
                        VsDialog.Builder(this)
                            .setTitle("Nie udało się sprawdzić playlisty")
                            .setMessage(msg)
                            .setPositiveButton("OK", null)
                            .show()
                    }
                }
            }
        }
    }

    private fun showPlaylistDialog(url: String, info: PlaylistInfo) {
        val countText = if (info.truncated) "ponad ${PlaylistLogic.MAX_ENTRIES}" else "${info.totalCount}"
        val message = buildString {
            append(info.title)
            append("\n\nFormat: ").append(selectedFormat.uppercase() + if (DownloadLogic.isAudioFormat(selectedFormat)) " — tylko dźwięk" else " — film")
            if (!DownloadLogic.isAudioFormat(selectedFormat)) {
                append(", jakość: ").append(if (selectedHeight <= 0) "najlepsza" else "${selectedHeight}p")
            }
            append(". Filmy pobiorą się po kolei do prywatnej biblioteki.")
            if (info.truncated) {
                append("\n\nPlaylista ma więcej niż ${PlaylistLogic.MAX_ENTRIES} filmów — ")
                append("pobierzę pierwsze ${PlaylistLogic.MAX_ENTRIES}. Możesz też wybrać filmy z pierwszych ${PlaylistLogic.MAX_ENTRIES}.")
            }
        }
        VsDialog.Builder(this)
            .setTitle("To jest playlista ($countText filmów)")
            .setMessage(message)
            .setPositiveButton("Cała playlista") { _, _ -> enqueuePlaylist(url, info, info.entries) }
            .setNeutralButton("Wybierz filmy") { _, _ -> showPlaylistPicker(url, info) }
            .setNegativeButton(if (PlaylistLogic.hasSingleVideo(url)) "Tylko ten film" else "Anuluj") { _, _ ->
                if (PlaylistLogic.hasSingleVideo(url)) enqueueSingle(url)
            }
            .show()
    }

    private fun showPlaylistPicker(url: String, info: PlaylistInfo) {
        val checked = BooleanArray(info.entries.size) { true }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        val counter = text("", 13f, pal.muted, bold = true)
        headerRow.addView(counter, lpWeight(1f))
        val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val checkBoxes = mutableListOf<CheckBox>()
        lateinit var dialog: VsDialog
        fun refreshCounter() {
            val n = checked.count { it }
            counter.text = "Zaznaczono: $n z ${info.entries.size}"
            val btn = dialog.getButton(VsDialog.BUTTON_POSITIVE)
            btn?.text = "Pobierz zaznaczone ($n)"
            btn?.isEnabled = n > 0
            btn?.alpha = if (n > 0) 1f else 0.45f
        }
        headerRow.addView(chip("Zaznacz wszystkie", false) {
            checked.fill(true)
            checkBoxes.forEach { it.isChecked = true }
            refreshCounter()
        }, lpWrap(left = 6))
        headerRow.addView(chip("Odznacz", false) {
            checked.fill(false)
            checkBoxes.forEach { it.isChecked = false }
            refreshCounter()
        }, lpWrap(left = 6))
        column.addView(headerRow)
        if (info.truncated) {
            column.addView(
                text("Playlista ma ponad ${PlaylistLogic.MAX_ENTRIES} filmów — lista pokazuje pierwsze ${PlaylistLogic.MAX_ENTRIES}.", 12f, pal.accent),
                lp(top = 6)
            )
        }
        info.entries.forEachIndexed { index, entry ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(5), dp(2), dp(5))
                isClickable = true; isFocusable = true
            }
            val checkBox = CheckBox(this).apply {
                isChecked = true
                buttonTintList = android.content.res.ColorStateList.valueOf(pal.accent)
                setOnCheckedChangeListener { _, isChecked ->
                    checked[index] = isChecked
                    refreshCounter()
                }
            }
            checkBoxes.add(checkBox)
            row.addView(checkBox)
            val thumb = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = rounded(pal.surface, 8)
                layoutParams = LinearLayout.LayoutParams(dp(64), dp(40)).apply { leftMargin = dp(4) }
                tag = entry.thumbnailUrl
            }
            row.addView(thumb)
            val infoBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            infoBox.addView(text("${index + 1}. ${entry.title}", 13.5f, pal.text, bold = true).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            if (entry.durationMs > 0) {
                infoBox.addView(text(Logic.formatDuration(entry.durationMs), 12f, pal.muted))
            }
            row.addView(infoBox, lpWeight(1f, left = 8))
            row.setOnClickListener { checkBox.isChecked = !checkBox.isChecked }
            listBox.addView(row)
            val thumbUrl = entry.thumbnailUrl
            if (!thumbUrl.isNullOrBlank()) {
                io.execute {
                    val tmp = File(cacheDir, "playlist-thumb-$index.jpg")
                    if (Engine.downloadThumbnail(thumbUrl, tmp)) {
                        val bmp = BitmapFactory.decodeFile(tmp.absolutePath)
                        runOnUiThread { if (bmp != null && thumb.tag == thumbUrl) thumb.setImageBitmap(bmp) }
                    }
                }
            }
        }
        val scroll = ScrollView(this).apply {
            addView(listBox)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(400)
            )
        }
        column.addView(scroll, lp(top = 8))
        dialog = VsDialog.Builder(this)
            .setTitle(info.title)
            .setView(column)
            .setPositiveButton("Pobierz zaznaczone") { _, _ ->
                val chosen = info.entries.filterIndexed { index, _ -> checked[index] }
                if (chosen.isNotEmpty()) enqueuePlaylist(url, info, chosen)
            }
            .setNegativeButton("Anuluj", null)
            .create()
        dialog.show()
        refreshCounter()
    }

    private fun enqueuePlaylist(url: String, info: PlaylistInfo, entries: List<PlaylistEntry>) {
        val batchId = UUID.randomUUID().toString()
        val (sectionStart, sectionEnd) = sectionRange() ?: (-1L to -1L)
        val jobs = entries.mapIndexed { index, entry ->
            val entryPlatform = Logic.detectPlatform(entry.url)
            DownloadJob(
                url = entry.url,
                title = entry.title,
                platform = if (entryPlatform == Platform.UNKNOWN) Logic.detectPlatform(url) else entryPlatform,
                format = selectedFormat,
                height = if (DownloadLogic.isAudioFormat(selectedFormat)) 0 else selectedHeight,
                thumbnailUrl = entry.thumbnailUrl,
                durationMs = entry.durationMs,
                playlistIndex = index + 1,
                sectionStart = sectionStart,
                sectionEnd = sectionEnd,
                batchId = batchId,
                batchTitle = info.title,
                batchUrl = url
            )
        }
        DownloadManager.enqueueBatch(this, jobs, info.title, url)
        toast("Dodano ${jobs.size} filmów z playlisty do kolejki. Pobierają się po kolei do prywatnej biblioteki.")
        refreshDownloadsBox()
    }

    private fun enqueueSingle(url: String, quiet: Boolean = false, force: Boolean = false) {
        val platform = Logic.detectPlatform(url)
        if (prefs.skipDuplicates && !force && platform != Platform.DIRECT) {
            val duplicate = store.findDuplicate(url, selectedFormat)
            if (duplicate != null) {
                if (quiet) {
                    toast("Pominięto duplikat: ${duplicate.title}")
                    return
                }
                VsDialog.Builder(this)
                    .setTitle("Już pobrane")
                    .setMessage("„${duplicate.title}” jest już w Twojej bibliotece w formacie ${selectedFormat.uppercase()}. Pobrać mimo to jeszcze raz?")
                    .setPositiveButton("Pobierz mimo to") { _, _ -> enqueueSingle(url, force = true) }
                    .setNegativeButton("Anuluj", null)
                    .show()
                return
            }
        }
        val p = if (previewForUrl == url) preview else null
        val directTitle = if (platform == Platform.DIRECT)
            url.substringBefore('?').substringAfterLast('/').substringBeforeLast('.')
                .replace('_', ' ').replace('-', ' ').trim().ifEmpty { "Plik z linku" }
            else ""
        val (sectionStart, sectionEnd) = sectionRange() ?: (-1L to -1L)
        val job = DownloadJob(
            url = url,
            title = p?.title ?: directTitle,
            platform = platform,
            format = selectedFormat,
            height = if (DownloadLogic.isAudioFormat(selectedFormat)) 0 else selectedHeight,
            thumbnailUrl = p?.thumbnailUrl,
            durationMs = p?.durationMs ?: 0L,
            uploader = p?.uploader,
            sectionStart = sectionStart,
            sectionEnd = sectionEnd,
            force = force
        )
        DownloadManager.enqueue(this, job)
        if (!quiet) toast("Dodano do kolejki pobierania. Plik zapisze się w prywatnej bibliotece.")
        refreshDownloadsBox()
    }

    private fun refreshDownloadsBox() {
        val box = downloadsBox ?: return
        box.removeAllViews()
        val current = DownloadManager.current
        val queued = DownloadManager.queuedJobs()
        updateIntroVisibility()
        if (current == null && queued.isEmpty()) return
        box.addView(text("Pobieranie", 15f, pal.text, bold = true), lp(top = 12))
        if (current != null) {
            val c = card(paddingDp = 12)
            c.addView(text(current.job.title.ifBlank { current.job.url }, 14f, pal.text, bold = true).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progressTintList = android.content.res.ColorStateList.valueOf(pal.accent)
                progressBackgroundTintList = android.content.res.ColorStateList.valueOf(pal.stroke)
                if (current.progress < 0) isIndeterminate = true else progress = current.progress.toInt()
            }
            c.addView(progress, lp(top = 8))
            val parts = mutableListOf(current.statusText)
            if (current.progress >= 0) parts.add(String.format(Locale("pl", "PL"), "%.1f%%", current.progress))
            Logic.formatSpeed(current.speedBytesPerSec).takeIf { it.isNotEmpty() }?.let { parts.add(it) }
            Logic.formatEta(current.etaSeconds).takeIf { it.isNotEmpty() }?.let { parts.add(it) }
            val metaRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            }
            metaRow.addView(text(parts.joinToString(" • "), 12.5f, pal.muted).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, lpWeight(1f))
            metaRow.addView(chip("Anuluj", false) { DownloadManager.requestCancel(current.job.id) }, lpWrap(left = 8))
            c.addView(metaRow, lp(top = 6))
            box.addView(c, lp(top = 8))
        }
        if (queued.size > 5) {
            val c = card(paddingDp = 12)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            }
            val batchTitle = queued.firstOrNull { it.batchTitle != null }?.batchTitle
            row.addView(
                text("W kolejce: ${queued.size} filmów" + if (batchTitle != null) " z playlisty „$batchTitle”" else "", 13f, pal.muted).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }, lpWeight(1f)
            )
            row.addView(chip("Anuluj kolejkę", false) {
                val summaries = DownloadManager.cancelQueued()
                summaries.forEach { reportBatchSummaryFromUi(it) }
                toast("Anulowano filmy czekające w kolejce.")
                refreshDownloadsBox()
            }, lpWrap(left = 8))
            c.addView(row)
            box.addView(c, lp(top = 8))
        } else queued.forEach { job ->
            val c = card(paddingDp = 12)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(text("W kolejce: " + job.title.ifBlank { job.url }, 13f, pal.muted).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, lpWeight(1f))
            row.addView(chip("Usuń", false) {
                    DownloadManager.requestCancel(job.id)?.let { reportBatchSummaryFromUi(it) }
                }, lpWrap(left = 8))
            c.addView(row)
            box.addView(c, lp(top = 8))
        }
    }

    /** Podsumowanie playlisty zakończonej anulowaniem z interfejsu (historia + komunikat). */
    private fun reportBatchSummaryFromUi(summary: BatchSummary) {
        io.execute {
            store.addHistory(
                summary.title, summary.url, summary.platformLabel,
                if (summary.failed == 0 && summary.cancelled == 0) "OK" else "BLAD",
                summary.message()
            )
        }
        toast(summary.message())
    }

    private fun importFromDevice() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("video/*", "audio/*"))
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        runCatching { startActivityForResult(intent, REQ_IMPORT) }
            .onFailure { toast("Nie udało się otworzyć wyboru plików.") }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        if (requestCode == REQ_BACKUP_EXPORT) {
            val uri = data.data ?: return
            io.execute {
                val ok = runCatching {
                    val json = Backup.export(prefs, store.history(1000))
                    contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                        ?: throw IllegalStateException("brak strumienia")
                }.isSuccess
                runOnUiThread {
                    toast(if (ok) "Zapisano kopię zapasową ustawień i historii."
                          else "Nie udało się zapisać kopii zapasowej.")
                }
            }
            return
        }
        if (requestCode == REQ_BACKUP_IMPORT) {
            val uri = data.data ?: return
            io.execute {
                try {
                    val json = contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
                        ?: throw IllegalArgumentException("Nie udało się odczytać pliku.")
                    val (values, history) = Backup.parse(json)
                    runOnUiThread {
                        VsDialog.Builder(this)
                            .setTitle("Przywrócić kopię zapasową?")
                            .setMessage("Ustawienia zostaną nadpisane, a historia zastąpiona wpisami z kopii (${history.size}). Pliki w bibliotece zostają bez zmian.")
                            .setPositiveButton("Przywróć") { _, _ ->
                                prefs.restore(values)
                                io.execute {
                                    store.replaceHistory(history)
                                    runOnUiThread {
                                        pal = UiPrefs.effectivePalette(this, prefs, uiPrefs)
                                        selectedFormat = if (prefs.defaultFormat == "mp3") prefs.audioFormat else prefs.videoContainer
                                        buildRoot()
                                        renderTab(2)
                                        toast("Przywrócono kopię zapasową.")
                                    }
                                }
                            }
                            .setNegativeButton("Anuluj", null).show()
                    }
                } catch (e: Exception) {
                    runOnUiThread { toast(e.message ?: "Nie udało się wczytać kopii zapasowej.") }
                }
            }
            return
        }
        if (requestCode == REQ_EXPORT_TREE) {
            val uri = data.data ?: return
            runCatching {
                contentResolver.takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
            uiPrefs.exportTreeUri = uri.toString()
            toast("Folder eksportu ustawiony. Eksportowane pliki będą trafiać do tego folderu.")
            renderTab(4)
            return
        }
        if (requestCode == REQ_LINKS_IMPORT) {
            val uri = data.data ?: return
            io.execute {
                val text = runCatching {
                    contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
                }.getOrNull()
                val urls = DownloadLogic.extractUrls(text)
                runOnUiThread {
                    if (urls.isEmpty()) toast("W pliku nie znaleziono linków.")
                    else {
                        urls.forEach { enqueueSingle(it, quiet = true) }
                        toast("Dodano ${urls.size} linków z pliku do kolejki.")
                        renderTab(1)
                    }
                }
            }
            return
        }
        if (requestCode == REQ_LINKS_EXPORT) {
            val uri = data.data ?: return
            io.execute {
                val links = store.history(1000).map { it.url }
                    .filter { it.startsWith("http") }.distinct()
                val ok = runCatching {
                    contentResolver.openOutputStream(uri)?.use {
                        it.write(links.joinToString("\n").toByteArray(Charsets.UTF_8))
                    } ?: throw IllegalStateException("brak strumienia")
                }.isSuccess
                runOnUiThread {
                    toast(if (ok) "Wyeksportowano ${links.size} linków z historii."
                          else "Nie udało się wyeksportować linków.")
                }
            }
            return
        }
        if (requestCode == REQ_SUBTITLE_IMPORT) {
            val uri = data.data ?: return
            val item = store.mediaById(pendingSubtitleItemId) ?: return
            io.execute {
                val ok = runCatching {
                    var name = "napisy.srt"
                    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) name = c.getString(0) ?: name
                    }
                    val ext = name.substringAfterLast('.', "srt").lowercase()
                    require(ext in listOf("srt", "vtt")) { "obsługiwane są pliki SRT i VTT" }
                    val dest = File(store.mediaDir,
                        File(item.path).nameWithoutExtension + ".pl." + ext)
                    contentResolver.openInputStream(uri)?.use { input ->
                        dest.outputStream().use { output -> input.copyTo(output) }
                    } ?: throw IllegalStateException("brak strumienia")
                    dest.exists() && dest.length() > 0
                }.getOrDefault(false)
                runOnUiThread {
                    toast(if (ok) "Napisy zaimportowane — odtwarzacz pokaże je przy filmie."
                          else "Nie udało się zaimportować napisów (obsługiwane: SRT, VTT).")
                }
            }
            return
        }
        if (requestCode != REQ_IMPORT) return
        val uris = mutableListOf<Uri>()
        if (data.clipData != null) {
            val clip = data.clipData!!
            for (i in 0 until clip.itemCount) uris.add(clip.getItemAt(i).uri)
        } else {
            data.data?.let { uris.add(it) }
        }
        if (uris.isEmpty()) return
        toast("Importowanie ${uris.size} pliku/plików do prywatnej biblioteki…")
        io.execute {
            var ok = 0
            uris.forEach { uri -> if (importOne(uri)) ok++ }
            runOnUiThread {
                toast(if (ok > 0) "Zaimportowano: $ok. Pliki są w zakładce Pobrane." else "Nie udało się zaimportować pliku.")
                if (ok > 0) renderTab(2)
            }
        }
    }

    private fun importOne(uri: Uri): Boolean {
        return try {
            var displayName = "Import"
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) displayName = c.getString(0) ?: displayName
            }
            val ext = displayName.substringAfterLast('.', "").lowercase()
                .ifEmpty { if ((contentResolver.getType(uri) ?: "").startsWith("audio")) "mp3" else "mp4" }
            val base = Logic.sanitizeFileName(displayName.substringBeforeLast('.'))
            val existing = store.mediaDir.list()?.toSet() ?: emptySet()
            val dest = File(store.mediaDir, Logic.uniqueFileName(base, ext, existing))
            contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            } ?: return false
            val thumb = File(store.thumbsDir, dest.nameWithoutExtension + ".jpg")
            val duration = Engine.extractLocalMetadata(dest, thumb)
            store.insertMedia(
                title = base, file = dest,
                thumb = if (thumb.exists() && thumb.length() > 0) thumb else null,
                platform = "Import z telefonu", sourceUrl = null,
                format = ext, durationMs = duration
            )
            store.addHistory(base, uri.toString(), "Import z telefonu", "OK", "Zaimportowano do prywatnej biblioteki.")
            true
        } catch (e: Exception) {
            false
        }
    }


    private fun buildHistoryCard(column: LinearLayout) {
        val historyCard = card()
        historyCard.addView(text("Historia pobierania", 17f, pal.text, bold = true))
        val history = store.history(30)
        if (history.isEmpty()) {
            historyCard.addView(text("Brak wpisów. Historia pobrań i importów pojawi się tutaj.", 14f, pal.muted), lp(top = 6))
        } else {
            val dateFormat = SimpleDateFormat("d MMM, HH:mm", Locale("pl", "PL"))
            history.forEach { entry ->
                val icon = when (entry.status) { "OK" -> "✓"; "ANULOWANO" -> "○"; else -> "!" }
                val color = when (entry.status) { "OK" -> pal.accent; "ANULOWANO" -> pal.muted; else -> 0xFFFF5252.toInt() }
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(text(icon, 15f, color, bold = true).apply {
                    gravity = Gravity.CENTER
                    background = rounded(pal.surface, 999, pal.stroke)
                    layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
                })
                val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                info.addView(text(entry.title.ifBlank { entry.url }, 14f, pal.text, bold = true).apply { maxLines = 2 })
                info.addView(text("${entry.platform} • ${dateFormat.format(Date(entry.createdAt))}", 12f, pal.muted))
                if (entry.message.isNotBlank()) info.addView(text(entry.message, 12f, pal.muted))
                row.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(10) })
                if (entry.status == "BLAD" && entry.url.isNotBlank()) {
                    row.addView(chip("Ponów", false) {
                        DownloadManager.enqueue(this, DownloadJob(
                            url = entry.url, title = entry.title,
                            platform = Logic.detectPlatform(entry.url),
                            format = entry.format, height = entry.height, force = true
                        ))
                        toast("Ponowiono pobieranie: ${entry.title}")
                    }, lpWrap(left = 8))
                }
                historyCard.addView(row, lp(top = 12))
            }
            historyCard.addView(ghostButton("Wyczyść całą historię") {
                io.execute { store.clearHistory(); runOnUiThread { toast("Historia wyczyszczona."); renderTab(1) } }
            }, lp(top = 14))
        }
        column.addView(historyCard, lp(top = 14))
    }


    // ---------- zakładka Pobieranie (menedżer) ----------
    private fun buildDownloading(column: LinearLayout) {
        tabHeader(column, "⬇", 0xFF2563EB.toInt(), 0xFF06B6D4.toInt(),
            "Pobieranie", "Bieżące pobrania, kolejka, harmonogram i historia.")

        managerBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(managerBox, lp(top = 10))
        refreshManagerBox()

        // ustawienia menedżera
        val mgr = card()
        mgr.addView(text("Menedżer pobierania", 17f, pal.text, bold = true))
        mgr.addView(settingRow("Równoczesne pobrania",
            "${SchedulePrefs.maxParallel(this)} naraz") {
            chooseFromList("Równoczesne pobrania",
                listOf("1 naraz (najstabilniej)", "2 naraz", "3 naraz"),
                SchedulePrefs.maxParallel(this) - 1) { i ->
                SchedulePrefs.setMaxParallel(this, i + 1)
                Schedule.onSettingsChanged(this)
                toast("Równoczesne pobrania: ${i + 1}.")
                renderTab(1)
            }
        }, lp(top = 8))
        mgr.addView(settingRow("Automatyczne ponawianie błędów",
            when (SchedulePrefs.autoRetry(this)) {
                0 -> "Wyłączone"; 1 -> "1 próba"; else -> "${SchedulePrefs.autoRetry(this)} próby"
            }) {
            chooseFromList("Automatyczne ponawianie po błędzie sieciowym",
                listOf("Wyłączone", "1 próba", "2 próby", "3 próby"),
                SchedulePrefs.autoRetry(this)) { i ->
                SchedulePrefs.setAutoRetry(this, i)
                toast(if (i == 0) "Automatyczne ponawianie wyłączone."
                      else "Po błędzie sieciowym pobieranie ponowi się do $i razy.")
                renderTab(1)
            }
        })
        column.addView(mgr, lp(top = 14))

        // harmonogram
        val sched = card()
        sched.addView(text("Harmonogram pobierania", 17f, pal.text, bold = true))
        sched.addView(text(
            "Pobrania dodane przy włączonym harmonogramie poczekają do wybranej godziny " +
            "(np. nocą, gdy internet jest wolniejszy albo tańszy). Godzina jest orientacyjna — " +
            "Android może opóźnić start o kilka–kilkanaście minut, żeby oszczędzać baterię.",
            13f, pal.muted), lp(top = 4))
        sched.addView(switchRow("Harmonogram włączony", SchedulePrefs.scheduleEnabled(this)) {
            SchedulePrefs.setScheduleEnabled(this, it)
            Schedule.onSettingsChanged(this)
            toast(if (it) "Harmonogram włączony — nowe pobrania poczekają do godziny startu."
                  else "Harmonogram wyłączony.")
            renderTab(1)
        })
        if (SchedulePrefs.scheduleEnabled(this)) {
            val hour = SchedulePrefs.scheduleHour(this)
            val minute = SchedulePrefs.scheduleMinute(this)
            sched.addView(settingRow("Godzina rozpoczęcia",
                String.format(Locale("pl", "PL"), "%d:%02d", hour, minute)) {
                android.app.TimePickerDialog(this, { _, h, m ->
                    SchedulePrefs.setScheduleTime(this, h, m)
                    Schedule.onSettingsChanged(this)
                    toast(String.format(Locale("pl", "PL"),
                        "Pobrania będą startować o %d:%02d.", h, m))
                    renderTab(1)
                }, hour, minute, true).show()
            })
            sched.addView(switchRow("Tylko przez Wi-Fi", prefs.wifiOnly) {
                prefs.wifiOnly = it
                Schedule.onSettingsChanged(this)
                renderTab(1)
            })
            sched.addView(switchRow("Tylko na ładowarce", SchedulePrefs.scheduleOnlyCharging(this)) {
                SchedulePrefs.setScheduleOnlyCharging(this, it)
                Schedule.onSettingsChanged(this)
                renderTab(1)
            })
            val from = SchedulePrefs.allowedFromHour(this)
            val to = SchedulePrefs.allowedToHour(this)
            sched.addView(settingRow("Dozwolone godziny",
                if (from < 0) "Bez ograniczeń" else "$from:00 – $to:00") {
                val options = listOf("Bez ograniczeń", "22:00 – 6:00 (noc)", "0:00 – 7:00",
                    "8:00 – 22:00 (dzień)", "Własne…")
                chooseFromList("Dozwolone godziny pobierania", options, 0) { i ->
                    when (i) {
                        0 -> { SchedulePrefs.setAllowedHours(this, -1, -1); renderTab(1) }
                        1 -> { SchedulePrefs.setAllowedHours(this, 22, 6); renderTab(1) }
                        2 -> { SchedulePrefs.setAllowedHours(this, 0, 7); renderTab(1) }
                        3 -> { SchedulePrefs.setAllowedHours(this, 8, 22); renderTab(1) }
                        else -> android.app.TimePickerDialog(this, { _, h1, _ ->
                            android.app.TimePickerDialog(this, { _, h2, _ ->
                                SchedulePrefs.setAllowedHours(this, h1, h2)
                                Schedule.onSettingsChanged(this)
                                toast("Dozwolone godziny: $h1:00 – $h2:00.")
                                renderTab(1)
                            }, to.coerceAtLeast(0), 0, true).show()
                        }, from.coerceAtLeast(0), 0, true).show()
                    }
                    Schedule.onSettingsChanged(this)
                }
            })
            sched.addView(ghostButton("Anuluj zaplanowane pobrania") {
                val summaries = Schedule.cancelScheduled(this)
                summaries.forEach { reportBatchSummaryFromUi(it) }
                toast("Zaplanowane pobrania anulowane, harmonogram wyłączony.")
                renderTab(1)
            }, lp(top = 12))
        }
        column.addView(sched, lp(top = 14))

        // statystyki
        val stats = store.stats()
        val statCard = card()
        statCard.addView(text("Statystyki", 17f, pal.text, bold = true))
        statCard.addView(text(
            "Biblioteka: ${stats.totalFiles} plików (${stats.videoCount} filmów, ${stats.audioCount} audio), " +
            "${Logic.formatSize(stats.totalBytes)} zajętego miejsca.\n" +
            "Łącznie pobrano przez aplikację: ${Logic.formatSize(SchedulePrefs.totalDownloadedBytes(this))} " +
            "(${SchedulePrefs.totalDownloadedCount(this)} plików).\n" +
            "Wolne miejsce na telefonie: ${Logic.formatSize(stats.freeBytes)}.",
            13.5f, pal.muted), lp(top = 6))
        column.addView(statCard, lp(top = 14))

        buildHistoryCard(column)
    }

    private fun refreshManagerBox() {
        val box = managerBox ?: return
        box.removeAllViews()
        val currents = DownloadManager.currents()
        val queued = DownloadManager.queuedJobs()
        if (currents.isEmpty() && queued.isEmpty()) {
            val c = card()
            c.addView(text("Nic się teraz nie pobiera", 16f, pal.text, bold = true))
            c.addView(text("Wklej link na stronie głównej albo udostępnij go do VideoSaver. " +
                "Kolejka przetrwa zamknięcie aplikacji.", 13f, pal.muted), lp(top = 4))
            c.addView(primaryButton("Przejdź do pobierania") { renderTab(0) }, lp(top = 12))
            box.addView(c, lp(top = 6))
            return
        }
        // akcje zbiorcze
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(chip("⏸ Pauza wszystkich", false) {
            DownloadManager.pauseAll(); refreshManagerBox(); refreshDownloadsBox()
        }, lpWrap(right = 7))
        actions.addView(chip("▶ Wznów wszystkie", false) {
            DownloadManager.resumeAll(this); refreshManagerBox(); refreshDownloadsBox()
        }, lpWrap(right = 7))
        actions.addView(chip("✕ Anuluj wszystko", false) {
            val summaries = DownloadManager.cancelAll()
            summaries.forEach { reportBatchSummaryFromUi(it) }
            toast("Anulowano wszystkie pobrania.")
            refreshManagerBox(); refreshDownloadsBox()
        }, lpWrap(right = 7))
        val actionsScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        actionsScroll.addView(actions)
        box.addView(actionsScroll, lp(top = 6))

        currents.forEach { state ->
            val c = card(paddingDp = 12)
            c.addView(text(state.job.title.ifBlank { state.job.url }, 14.5f, pal.text, bold = true)
                .apply { maxLines = 2 })
            val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progressTintList = android.content.res.ColorStateList.valueOf(pal.accent)
                progressBackgroundTintList = android.content.res.ColorStateList.valueOf(pal.stroke)
                if (state.progress < 0) isIndeterminate = true else progress = state.progress.toInt()
            }
            c.addView(progress, lp(top = 8))
            val parts = mutableListOf(state.statusText)
            if (state.progress >= 0) parts.add(
                String.format(Locale("pl", "PL"), "%.1f%%", state.progress))
            Logic.formatSpeed(state.speedBytesPerSec).takeIf { it.isNotEmpty() }?.let { parts.add(it) }
            Logic.formatEta(state.etaSeconds).takeIf { it.isNotEmpty() }?.let { parts.add("pozostało $it") }
            c.addView(text(parts.joinToString(" • "), 12.5f, pal.muted), lp(top = 6))
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(chip("⏸ Pauza", false) {
                DownloadManager.pauseJob(state.job.id)
                toast("Wstrzymano. Plik częściowy zostaje — wznowienie dokończy pobieranie.")
                refreshManagerBox(); refreshDownloadsBox()
            }, lpWrap(right = 7))
            row.addView(chip("✕ Anuluj", false) {
                DownloadManager.requestCancel(state.job.id)
                refreshManagerBox(); refreshDownloadsBox()
            }, lpWrap(right = 7))
            c.addView(row, lp(top = 8))
            box.addView(c, lp(top = 10))
        }

        if (queued.isNotEmpty()) {
            box.addView(text("Kolejka (${queued.size})", 15f, pal.text, bold = true), lp(top = 14))
            queued.forEachIndexed { index, job ->
                val c = card(paddingDp = 12)
                val title = (if (job.priority) "⭐ " else "") +
                    (if (job.paused) "⏸ " else "") +
                    job.title.ifBlank { job.url }
                c.addView(text(title, 13.5f, pal.text, bold = true).apply { maxLines = 2 })
                val meta = mutableListOf<String>()
                meta.add(job.platform.label)
                meta.add(job.format.uppercase())
                if (job.paused) meta.add("wstrzymane")
                if (job.attempts > 0) meta.add("próba ${job.attempts + 1}")
                if (SchedulePrefs.scheduleEnabled(this) && !job.scheduleBypass) meta.add("zaplanowane")
                c.addView(text(meta.joinToString(" • "), 12f, pal.muted), lp(top = 3))
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                if (job.paused) {
                    row.addView(chip("▶ Wznów", false) {
                        DownloadManager.resumeJob(this, job.id)
                        refreshManagerBox(); refreshDownloadsBox()
                    }, lpWrap(right = 7))
                } else {
                    row.addView(chip("▶ Pobierz teraz", false) {
                        DownloadManager.resumeJob(this, job.id)
                        refreshManagerBox(); refreshDownloadsBox()
                    }, lpWrap(right = 7))
                }
                if (index > 0) row.addView(chip("↑", false) {
                    DownloadManager.moveInQueue(job.id, -1); refreshManagerBox()
                }, lpWrap(right = 7))
                if (index < queued.lastIndex) row.addView(chip("↓", false) {
                    DownloadManager.moveInQueue(job.id, 1); refreshManagerBox()
                }, lpWrap(right = 7))
                if (!job.priority) row.addView(chip("⭐ Priorytet", false) {
                    DownloadManager.setPriority(job.id, true); refreshManagerBox()
                }, lpWrap(right = 7))
                row.addView(chip("✕ Usuń", false) {
                    DownloadManager.requestCancel(job.id)?.let { reportBatchSummaryFromUi(it) }
                    refreshManagerBox(); refreshDownloadsBox()
                }, lpWrap(right = 7))
                val rowScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
                rowScroll.addView(row)
                c.addView(rowScroll, lp(top = 8))
                box.addView(c, lp(top = 8))
            }
        }
    }

    // ---------- narzędzia ----------
    private fun buildTools(column: LinearLayout) {
        tabHeader(column, "⚒", pal.accent, pal.accent2,
            "Narzędzia", "Wszystkie narzędzia są darmowe i działają na telefonie.")

        fun toolCard(
            icon: String, c1: Int, c2: Int, title: String, desc: String,
            button: String, action: () -> Unit
        ) {
            val c = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                // subtelny kolorowy gradient karty w kolorze narzędzia
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(blend(c1, pal.card, 0.78f), pal.card)
                ).apply {
                    cornerRadius = dp(22).toFloat()
                    setStroke(dp(1), blend(c1, pal.stroke, 0.45f))
                }
                elevation = dp(3).toFloat()
                setPadding(dp(16), dp(16), dp(16), dp(16))
            }
            val head = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            }
            head.addView(iconTile(icon, c1, c2, 48))
            val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            titles.addView(text(title, 18f, pal.text, bold = true))
            titles.addView(text("ZA DARMO", 10.5f, c1, bold = true), lp(top = 2))
            head.addView(titles, lpWeight(1f, left = 13))
            c.addView(head)
            c.addView(text(desc, 13.5f, pal.muted), lp(top = 11))
            c.addView(text(button, 15f, Color.WHITE, bold = true).apply {
                gravity = Gravity.CENTER
                background = ripple(colorGradient(c1, c2, 999))
                elevation = dp(4).toFloat()
                setPadding(dp(18), dp(13), dp(18), dp(13))
                isClickable = true; isFocusable = true
                setOnClickListener { action() }
            }, lp(top = 13))
            column.addView(c, lp(top = 14))
        }
        toolCard("✂", 0xFFFF2E63.toInt(), 0xFFFF6B35.toInt(), "Edytor filmów",
            "Przycinanie z podglądem fragmentu, prędkość, kompresja, obrót i kadrowanie, głośność. Zapisuje kopię, oryginał zostaje.",
            "Wybierz plik do edycji") { pickLibraryItem("Edytor — wybierz plik") { item ->
                startActivity(Intent(this, EditorActivity::class.java).putExtra("item_id", item.id))
            } }
        toolCard("⇄", 0xFF8B5CF6.toInt(), 0xFF6366F1.toInt(), "Konwerter",
            "Zamiana formatu: MP4, MKV, MP3, M4A, OPUS, FLAC, WAV — z parametrami jakości w edytorze.",
            "Wybierz plik do konwersji") { pickLibraryItem("Konwerter — wybierz plik") { item ->
                val formats = listOf("mp4", "mkv", "mp3", "m4a", "opus", "flac", "wav")
                    .filter { it != item.format.lowercase() }
                chooseFromList("Format docelowy", formats.map { it.uppercase() }, 0) { i ->
                    startActivity(Intent(this, EditorActivity::class.java)
                        .putExtra("item_id", item.id)
                        .putExtra("preset_format", formats[i]))
                }
            } }
        toolCard("🖼", 0xFFF97316.toInt(), 0xFFFACC15.toInt(), "Miniatura z klatki",
            "Wybierz klatkę filmu i zapisz ją jako obraz w galerii (album VideoSaver).",
            "Wybierz film") { pickLibraryItem("Miniatura — wybierz film", videoOnly = true) { item ->
                showThumbnailTool(item)
            } }
        toolCard("CC", 0xFF00C2A8.toInt(), 0xFF38BDF8.toInt(), "Napisy",
            "Pobierz napisy dla filmu z biblioteki (wg ustawień języków), zaimportuj plik SRT/VTT albo wyeksportuj istniejące napisy.",
            "Wybierz film") { pickLibraryItem("Napisy — wybierz film", videoOnly = true) { item ->
                showSubtitlesTool(item)
            } }

        // udostępnianie przez Wi-Fi
        val wifi = card()
        val wifiHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        wifiHead.addView(iconTile("📡", 0xFF2563EB.toInt(), 0xFF06B6D4.toInt(), 48))
        wifiHead.addView(text("Udostępnianie przez Wi-Fi", 18f, pal.text, bold = true),
            lpWeight(1f, left = 13))
        wifi.addView(wifiHead)
        wifi.addView(text(
            "Lokalny serwer w Twojej sieci domowej: inne urządzenie w tej samej sieci Wi-Fi " +
            "może pobrać pliki z biblioteki przez link z kodem. Działa tylko po włączeniu, " +
            "nic nie wychodzi do internetu.",
            13.5f, pal.muted), lp(top = 11))
        val wifiStatus = text(
            if (WifiShare.isRunning) "Włączone: ${WifiShare.shareUrl() ?: ""}" else "Wyłączone.",
            13f, pal.accent)
        wifi.addView(wifiStatus, lp(top = 8))
        wifi.addView(ghostButton(if (WifiShare.isRunning) "Wyłącz udostępnianie" else "Włącz udostępnianie") {
            if (WifiShare.isRunning) {
                WifiShare.stop()
                toast("Udostępnianie przez Wi-Fi wyłączone.")
                renderTab(3)
            } else {
                io.execute {
                    val url = runCatching { WifiShare.start(this) }.getOrNull()
                    runOnUiThread {
                        if (url != null) {
                            toast("Udostępnianie włączone: $url")
                        } else toast("Nie udało się włączyć — sprawdź połączenie Wi-Fi.")
                        renderTab(3)
                    }
                }
            }
        }, lp(top = 12))
        if (WifiShare.isRunning) {
            wifi.addView(ghostButton("Kopiuj link udostępniania") {
                val cm = getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("VideoSaver Wi-Fi", WifiShare.shareUrl() ?: ""))
                toast("Skopiowano link. Otwórz go na innym urządzeniu w tej samej sieci Wi-Fi.")
            }, lp(top = 10))
        }
        column.addView(wifi, lp(top = 14))

        // listy linków
        val links = card()
        val linksHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        linksHead.addView(iconTile("🔗", 0xFF16A34A.toInt(), 0xFF84CC16.toInt(), 48))
        linksHead.addView(text("Listy linków", 18f, pal.text, bold = true), lpWeight(1f, left = 13))
        links.addView(linksHead)
        links.addView(text("Importuj plik tekstowy z linkami (jeden w linii) do kolejki albo wyeksportuj linki z historii.",
            13.5f, pal.muted), lp(top = 11))
        links.addView(ghostButton("Importuj listę linków") {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "text/*"
            }
            runCatching { startActivityForResult(intent, REQ_LINKS_IMPORT) }
                .onFailure { toast("Nie udało się otworzyć wyboru pliku.") }
        }, lp(top = 12))
        links.addView(ghostButton("Eksportuj linki z historii") {
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "text/plain"
                putExtra(Intent.EXTRA_TITLE, "videosaver-linki.txt")
            }
            runCatching { startActivityForResult(intent, REQ_LINKS_EXPORT) }
                .onFailure { toast("Nie udało się otworzyć wyboru pliku.") }
        }, lp(top = 10))
        column.addView(links, lp(top = 14))
    }

    private fun pickLibraryItem(title: String, videoOnly: Boolean = false, onPick: (MediaItem) -> Unit) {
        val items = store.allMedia().filter { !videoOnly || !it.isAudio }
        if (items.isEmpty()) {
            toast("Biblioteka jest pusta — pobierz najpierw film.")
            return
        }
        VsDialog.Builder(this)
            .setTitle(title)
            .setItems(items.map { it.title }.toTypedArray()) { _, which -> onPick(items[which]) }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun showThumbnailTool(item: MediaItem) {
        val duration = item.durationMs.coerceAtLeast(1000)
        var atMs = duration / 2
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(Color.BLACK, 14, pal.stroke)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(190))
        }
        val label = text("", 13f, pal.muted)
        fun loadFrame() {
            label.text = "Klatka: ${Logic.formatDuration(atMs.coerceAtLeast(1))} z ${Logic.formatDuration(duration)}"
            io.execute {
                val bmp = try {
                    val r = android.media.MediaMetadataRetriever()
                    r.setDataSource(item.path)
                    val b = r.getFrameAtTime(atMs * 1000,
                        android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    runCatching { r.release() }
                    b
                } catch (e: Exception) { null }
                if (bmp != null) runOnUiThread { image.setImageBitmap(bmp) }
            }
        }
        val seek = SeekBar(this).apply {
            max = duration.toInt(); progress = atMs.toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) { atMs = p.toLong(); label.text = "Klatka: ${Logic.formatDuration(atMs.coerceAtLeast(1))}" }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) { loadFrame() }
            })
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(6))
            addView(image)
            addView(seek, lp(top = 10))
            addView(label, lp(top = 4))
        }
        loadFrame()
        VsDialog.Builder(this)
            .setTitle("Miniatura: ${item.title}")
            .setView(box)
            .setPositiveButton("Zapisz obraz w galerii") { _, _ ->
                io.execute {
                    val ok = saveFrameToGallery(item, atMs)
                    runOnUiThread {
                        toast(if (ok) "Zapisano miniaturę w galerii (album VideoSaver)."
                              else "Nie udało się zapisać miniatury.")
                    }
                }
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun saveFrameToGallery(item: MediaItem, atMs: Long): Boolean {
        return try {
            val r = android.media.MediaMetadataRetriever()
            r.setDataSource(item.path)
            val bmp = r.getFrameAtTime(atMs * 1000,
                android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            runCatching { r.release() }
            if (bmp == null) return false
            val name = Logic.sanitizeFileName(item.title) + " miniatura.jpg"
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= 29) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_PICTURES + "/VideoSaver")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }
            val uri = contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
            contentResolver.openOutputStream(uri)?.use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 92, out)
            } ?: return false
            if (Build.VERSION.SDK_INT >= 29) {
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                contentResolver.update(uri, done, null, null)
            }
            true
        } catch (e: Exception) { false }
    }

    private fun subtitleFiles(item: MediaItem): List<File> {
        val dir = File(item.path).parentFile ?: return emptyList()
        val base = File(item.path).nameWithoutExtension
        return dir.listFiles()?.filter {
            it.name.startsWith(base) && it.extension.lowercase() in listOf("srt", "vtt")
        }?.sortedBy { it.name } ?: emptyList()
    }

    private fun showSubtitlesTool(item: MediaItem) {
        val existing = subtitleFiles(item)
        val options = mutableListOf<String>()
        if (!item.sourceUrl.isNullOrBlank()) options.add("Pobierz napisy z platformy")
        options.add("Importuj plik SRT/VTT")
        if (existing.isNotEmpty()) options.add("Udostępnij/eksportuj napisy (${existing.size})")
        VsDialog.Builder(this)
            .setTitle("Napisy: ${item.title}")
            .setMessage(if (existing.isEmpty()) "Brak pliku napisów przy tym filmie."
                        else "Pliki napisów: " + existing.joinToString(", ") { it.name })
            .setItems(options.toTypedArray()) { _, which ->
                when (options[which]) {
                    "Pobierz napisy z platformy" -> downloadSubtitles(item)
                    "Importuj plik SRT/VTT" -> {
                        pendingSubtitleItemId = item.id
                        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
                        }
                        runCatching { startActivityForResult(intent, REQ_SUBTITLE_IMPORT) }
                            .onFailure { toast("Nie udało się otworzyć wyboru pliku.") }
                    }
                    else -> {
                        val file = existing.first()
                        val uri = Uri.parse("content://$packageName.fileprovider/media/${Uri.encode(file.name)}")
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        runCatching { startActivity(Intent.createChooser(intent, "Udostępnij napisy")) }
                            .onFailure { toast("Nie udało się udostępnić napisów.") }
                    }
                }
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun downloadSubtitles(item: MediaItem) {
        val url = item.sourceUrl ?: return
        toast("Pobieranie napisów (${prefs.subtitleLangs})…")
        io.execute {
            val ok = try {
                if (!Engine.ensureReady(this)) throw IllegalStateException("Silnik nie jest gotowy.")
                val base = File(item.path).nameWithoutExtension
                val template = File(store.mediaDir, "$base.%(ext)s").absolutePath
                val request = com.yausername.youtubedl_android.YoutubeDLRequest(url)
                request.addOption("--skip-download")
                request.addOption("--write-subs")
                if (prefs.autoSubtitles) request.addOption("--write-auto-subs")
                request.addOption("--sub-langs", DownloadLogic.subtitleLangsArg(prefs.subtitleLangs))
                request.addOption("--sub-format", "srt/best")
                request.addOption("--convert-subs", "srt")
                request.addOption("--no-playlist")
                request.addOption("-o", template)
                com.yausername.youtubedl_android.YoutubeDL.getInstance()
                    .execute(request, "subs-dl-" + System.nanoTime())
                subtitleFiles(item).isNotEmpty()
            } catch (e: Exception) { false }
            runOnUiThread {
                toast(if (ok) "Napisy zapisane przy filmie — odtwarzacz pokaże je automatycznie."
                      else "Nie udało się pobrać napisów (platforma może ich nie mieć w wybranych językach).")
            }
        }
    }

    // ---------- biblioteka ----------
    private fun buildLibrary(column: LinearLayout) {
        tabHeader(column, "▦", 0xFF8B5CF6.toInt(), 0xFFEC4899.toInt(),
            "Biblioteka", "Twoje filmy i muzyka — tylko w aplikacji, poza galerią.")
        val items = store.allMedia()
        val total = items.sumOf { it.sizeBytes }
        column.addView(
            text("${items.size} plików • ${Logic.formatSize(total)} w prywatnej bibliotece • wolne miejsce: ${Logic.formatSize(freeSpaceBytes())}", 13f, pal.muted),
            lp(top = 4)
        )
        val search = EditText(this).apply {
            hint = "Szukaj w bibliotece…"
            setHintTextColor(pal.muted); setTextColor(pal.text); textSize = 15f
            setSingleLine(true)
            background = rounded(pal.surface, 14, pal.stroke)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setText(searchQuery)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    searchQuery = s?.toString() ?: ""
                    refreshLibraryList()
                }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        column.addView(search, lp(top = 14))

        val filterScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val filterRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(
            LibraryFilter.ALL to "Wszystkie", LibraryFilter.VIDEO to "Filmy",
            LibraryFilter.AUDIO to "Muzyka", LibraryFilter.RECENT to "Ostatnio pobrane"
        ).forEach { (f, label) ->
            filterRow.addView(chip(label, filter == f) { filter = f; renderTab(2) }, lpWrap(right = 7))
        }
        val sortLabel = when (sort) {
            LibrarySort.NEWEST -> "Sortuj: najnowsze"
            LibrarySort.OLDEST -> "Sortuj: najstarsze"
            LibrarySort.LARGEST -> "Sortuj: największe"
            LibrarySort.ALPHABETICAL -> "Sortuj: alfabetycznie"
            LibrarySort.LONGEST -> "Sortuj: najdłuższe"
            LibrarySort.SMALLEST -> "Sortuj: najmniejsze"
        }
        filterRow.addView(chip(sortLabel, false) { chooseSort() }, lpWrap(right = 7))
        filterScroll.addView(filterRow)
        column.addView(filterScroll, lp(top = 12))

        // foldery i kolekcje
        val folderScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val folderRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        folderRow.addView(chip("Wszystkie", selectedFolderId == -2L) {
            selectedFolderId = -2L; renderTab(2)
        }, lpWrap(right = 7))
        folderRow.addView(chip("Bez folderu", selectedFolderId == null) {
            selectedFolderId = null; renderTab(2)
        }, lpWrap(right = 7))
        val folders = store.allFolders()
        folders.filter { !it.hidden || hiddenUnlocked }.forEach { folder ->
            folderRow.addView(chip(
                (if (folder.hidden) "🔒 " else "📁 ") + folder.name + " (${folder.itemCount})",
                selectedFolderId == folder.id) {
                selectedFolderId = folder.id; renderTab(2)
            }.apply {
                setOnLongClickListener { showFolderMenu(folder); true }
            }, lpWrap(right = 7))
        }
        if (folders.any { it.hidden } && !hiddenUnlocked) {
            folderRow.addView(chip("🔒 Ukryte foldery", false) { unlockHiddenFolders() }, lpWrap(right = 7))
        }
        folderRow.addView(chip("+ Folder", false) { createFolderDialog() }, lpWrap(right = 7))
        folderRow.addView(chip(if (uiPrefs.libraryGrid) "☰ Lista" else "▦ Siatka", false) {
            uiPrefs.libraryGrid = !uiPrefs.libraryGrid; renderTab(2)
        }, lpWrap(right = 7))
        folderRow.addView(chip("Identyczne pliki", false) { showDuplicateGroups() }, lpWrap(right = 7))
        folderScroll.addView(folderRow)
        column.addView(folderScroll, lp(top = 10))

        val tags = store.allTags()
        if (tags.isNotEmpty()) {
            val tagScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val tagRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            tagRow.addView(chip("Wszystkie tagi", selectedTag == null) {
                selectedTag = null; renderTab(2)
            }, lpWrap(right = 7))
            tags.forEach { tag ->
                tagRow.addView(chip("#$tag", selectedTag == tag) {
                    selectedTag = tag; renderTab(2)
                }, lpWrap(right = 7))
            }
            tagScroll.addView(tagRow)
            column.addView(tagScroll, lp(top = 8))
        }

        selectionBar = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(selectionBar)

        libraryListBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(libraryListBox, lp(top = 6))
        refreshLibraryList()
    }

    private fun chooseSort() {
        val labels = arrayOf("Najnowsze", "Najstarsze", "Największe pliki", "Najmniejsze pliki", "Najdłuższe", "Alfabetycznie (nazwa)")
        val values = arrayOf(LibrarySort.NEWEST, LibrarySort.OLDEST, LibrarySort.LARGEST, LibrarySort.SMALLEST, LibrarySort.LONGEST, LibrarySort.ALPHABETICAL)
        VsDialog.Builder(this)
            .setTitle("Sortowanie")
            .setItems(labels) { _, which -> sort = values[which]; renderTab(2) }
            .show()
    }

    private fun refreshSelectionBar() {
        val bar = selectionBar ?: return
        bar.removeAllViews()
        if (selectedIds.isEmpty()) return
        val c = card()
        c.addView(text("Zaznaczono: ${selectedIds.size}", 15f, pal.text, bold = true))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(ghostButton("Zapisz w galerii") { exportSelected() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(ghostButton("Usuń") { confirmDeleteSelected() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(8) })
        row.addView(ghostButton("Anuluj") { selectedIds.clear(); refreshLibraryList() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(8) })
        c.addView(row, lp(top = 10))
        bar.addView(c)
    }

    private fun refreshLibraryList() {
        val box = libraryListBox ?: return
        refreshSelectionBar()
        box.removeAllViews()
        val all = if (hiddenUnlocked) store.allMedia() else store.visibleMedia()
        selectedIds.retainAll(all.map { it.id }.toSet())
        var scoped = when (selectedFolderId) {
            -2L -> all
            null -> all.filter { it.folderId == null }
            else -> all.filter { it.folderId == selectedFolderId }
        }
        selectedTag?.let { tag -> scoped = LibraryLogic.filterByTag(scoped, tag) }
        val items = Logic.sortItems(
            Logic.filterItems(scoped, filter, searchQuery, System.currentTimeMillis()), sort
        )
        if (items.isEmpty()) {
            val c = card()
            c.addView(text(
                if (all.isEmpty()) "Biblioteka jest pusta" else "Brak wyników",
                18f, pal.text, bold = true
            ))
            c.addView(text(
                if (all.isEmpty()) "Pobrane i zaimportowane pliki pojawią się tutaj. Nie trafiają automatycznie do galerii telefonu."
                else "Zmień wyszukiwanie albo filtr, aby zobaczyć inne pliki.",
                14f, pal.muted
            ), lp(top = 6))
            if (all.isEmpty()) {
                c.addView(primaryButton("Przejdź do pobierania") { renderTab(0) }, lp(top = 14))
                c.addView(ghostButton("Importuj plik z telefonu") { importFromDevice() }, lp(top = 10))
            }
            box.addView(c, lp(top = 10))
            return
        }

        if (uiPrefs.libraryGrid) {
            items.chunked(2).forEach { pair ->
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                pair.forEach { item ->
                    val selected = item.id in selectedIds
                    val c = card(paddingDp = 10).apply {
                        if (selected) background = rounded(pal.surface, 18, pal.accent)
                        isClickable = true; isFocusable = true
                        setOnClickListener {
                            if (selectedIds.isNotEmpty()) {
                                if (selected) selectedIds.remove(item.id) else selectedIds.add(item.id)
                                refreshLibraryList()
                            } else playItem(item)
                        }
                        setOnLongClickListener {
                            if (selected) selectedIds.remove(item.id) else selectedIds.add(item.id)
                            refreshLibraryList(); true
                        }
                    }
                    val thumb = ImageView(this).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        background = rounded(pal.surface, 12)
                        clipToOutline = true
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(92))
                    }
                    c.addView(thumb)
                    loadThumb(item, thumb)
                    c.addView(text((if (selected) "✓ " else "") + item.title, 13.5f, pal.text, bold = true)
                        .apply { maxLines = 2 }, lp(top = 8))
                    c.addView(text(
                        listOfNotNull(
                            if (item.durationMs > 0) Logic.formatDuration(item.durationMs) else null,
                            Logic.formatSize(item.sizeBytes), item.format.uppercase()
                        ).joinToString(" • "), 11.5f, pal.muted), lp(top = 3))
                    c.addView(chip("⋮ Menu", false) { showItemMenu(item) }, lp(top = 8))
                    row.addView(c, LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (pair.indexOf(item) == 0) rightMargin = dp(6) else leftMargin = dp(6)
                    })
                }
                if (pair.size == 1) row.addView(View(this),
                    LinearLayout.LayoutParams(0, 1, 1f))
                box.addView(row, lp(top = 10))
            }
            return
        }
        val dateFormat = SimpleDateFormat("d MMM yyyy, HH:mm", Locale("pl", "PL"))
        items.forEach { item ->
            val selected = item.id in selectedIds
            val c = card().apply {
                if (selected) background = rounded(pal.surface, 18, pal.accent)
                isClickable = true; isFocusable = true
                setOnClickListener {
                    if (selectedIds.isNotEmpty()) {
                        if (selected) selectedIds.remove(item.id) else selectedIds.add(item.id)
                        refreshLibraryList()
                    } else playItem(item)
                }
                setOnLongClickListener {
                    if (selected) selectedIds.remove(item.id) else selectedIds.add(item.id)
                    refreshLibraryList()
                    true
                }
            }
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val thumbBox = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(116), dp(72))
                background = rounded(pal.surface, 12)
            }
            val thumb = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
            thumbBox.addView(thumb)
            val playBadge = text(if (selected) "✓" else "▶", 18f, Color.WHITE, bold = true).apply {
                gravity = Gravity.CENTER
                background = accentGradient(999)
                layoutParams = FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER)
            }
            thumbBox.addView(playBadge)
            row.addView(thumbBox)
            loadThumb(item, thumb)

            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            info.addView(text(item.title, 15f, pal.text, bold = true).apply { maxLines = 2 })
            val meta = mutableListOf<String>()
            meta.add(dateFormat.format(Date(item.createdAt)))
            if (item.durationMs > 0) meta.add(Logic.formatDuration(item.durationMs))
            meta.add(Logic.formatSize(item.sizeBytes))
            meta.add(item.format.uppercase())
            meta.add(item.platform)
            info.addView(text(meta.joinToString(" • "), 12f, pal.muted), lp(top = 4))
            if (item.lastPositionMs > 3000) {
                info.addView(text("Wznów od ${Logic.formatDuration(item.lastPositionMs)}", 12f, pal.accent), lp(top = 2))
            }
            row.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(12) })
            val menuBtn = text("⋮", 24f, pal.muted, bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(8), dp(6), dp(8))
                isClickable = true; isFocusable = true
                setOnClickListener { showItemMenu(item) }
            }
            row.addView(menuBtn)
            c.addView(row)
            box.addView(c, lp(top = 10))
        }
        box.addView(text("Przytrzymaj kartę, aby zaznaczyć wiele plików.", 12f, pal.muted), lp(top = 14))
    }

    private fun loadThumb(item: MediaItem, imageView: ImageView) {
        val path = item.thumbPath ?: return
        thumbCache[path]?.let { imageView.setImageBitmap(it); return }
        io.execute {
            val bmp = runCatching {
                val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                BitmapFactory.decodeFile(path, opts)
            }.getOrNull()
            if (bmp != null) {
                thumbCache[path] = bmp
                runOnUiThread { imageView.setImageBitmap(bmp) }
            }
        }
    }

    private fun playItem(item: MediaItem) {
        val queue = (if (hiddenUnlocked) store.allMedia() else store.visibleMedia())
            .filter { it.isAudio == item.isAudio }
        val intent = Intent(this, PlayerActivity::class.java)
            .putExtra(PlayerActivity.EXTRA_MEDIA_ID, item.id)
            .putExtra("item_id", item.id)
            .putExtra("queue_ids", queue.map { it.id }.toLongArray())
            .putExtra("queue_index", queue.indexOfFirst { it.id == item.id }.coerceAtLeast(0))
        startActivity(intent)
    }

    private fun showItemMenu(item: MediaItem) {
        val labels = mutableListOf(
            "Odtwórz", "Edytuj", "Zapisz w galerii", "Udostępnij",
            "Przenieś do folderu", "Tagi", "Zmień nazwę", "Szczegóły"
        )
        // konwersja zgodności dla filmów (np. AV1 z czarnym ekranem, v1.2.2)
        if (!item.isAudio) labels.add("Konwertuj do MP4 (H.264)")
        labels.add("Usuń")
        VsDialog.Builder(this)
            .setTitle(item.title)
            .setItems(labels.toTypedArray()) { _, which ->
                when (labels[which]) {
                    "Odtwórz" -> playItem(item)
                    "Edytuj" -> startActivity(Intent(this, EditorActivity::class.java)
                        .putExtra("item_id", item.id))
                    "Zapisz w galerii" -> exportItems(listOf(item))
                    "Udostępnij" -> shareItem(item)
                    "Przenieś do folderu" -> moveItemToFolder(item)
                    "Tagi" -> editItemTags(item)
                    "Zmień nazwę" -> renameItem(item)
                    "Szczegóły" -> showDetails(item)
                    "Konwertuj do MP4 (H.264)" ->
                        CompatConvert.convertWithDialog(this, store, item) { converted ->
                            if (converted != null) refreshLibraryList()
                        }
                    "Usuń" -> confirmDelete(listOf(item))
                }
            }
            .show()
    }


    private fun createFolderDialog() {
        val input = EditText(this).apply {
            hint = "Nazwa folderu (np. Muzyka, Filmy z wakacji)"
            setTextColor(pal.text); setHintTextColor(pal.muted)
        }
        VsDialog.Builder(this)
            .setTitle("Nowy folder / kolekcja")
            .setView(input)
            .setPositiveButton("Utwórz") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) { toast("Podaj nazwę folderu."); return@setPositiveButton }
                io.execute {
                    val id = store.createFolder(name)
                    runOnUiThread {
                        if (id > 0) { selectedFolderId = id; toast("Folder „$name” utworzony.") }
                        else toast("Nie udało się utworzyć folderu.")
                        renderTab(2)
                    }
                }
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun showFolderMenu(folder: LibraryFolder) {
        val labels = arrayOf(
            "Zmień nazwę",
            if (folder.hidden) "Pokaż folder" else "Ukryj folder",
            "Usuń folder (pliki zostają)",
            "Usuń folder z plikami"
        )
        VsDialog.Builder(this)
            .setTitle("📁 ${folder.name}")
            .setItems(labels) { _, which ->
                when (which) {
                    0 -> {
                        val input = EditText(this).apply {
                            setText(folder.name); setSelection(text.length)
                            setTextColor(pal.text); setHintTextColor(pal.muted)
                        }
                        VsDialog.Builder(this)
                            .setTitle("Zmień nazwę folderu")
                            .setView(input)
                            .setPositiveButton("Zapisz") { _, _ ->
                                io.execute {
                                    val ok = store.renameFolder(folder.id, input.text.toString().trim())
                                    runOnUiThread {
                                        toast(if (ok) "Zmieniono nazwę folderu."
                                              else "Nie udało się — nazwa może już istnieć.")
                                        renderTab(2)
                                    }
                                }
                            }
                            .setNegativeButton("Anuluj", null).show()
                    }
                    1 -> io.execute {
                        store.setFolderHidden(folder.id, !folder.hidden)
                        runOnUiThread {
                            toast(if (folder.hidden) "Folder jest znowu widoczny."
                                  else "Folder ukryty. Pokażesz go przyciskiem „Ukryte foldery” (PIN/biometria, jeśli ustawione).")
                            if (!folder.hidden && selectedFolderId == folder.id) selectedFolderId = -2L
                            renderTab(2)
                        }
                    }
                    2 -> io.execute {
                        store.deleteFolder(folder.id, moveItemsToRoot = true)
                        runOnUiThread {
                            toast("Folder usunięty, pliki zostały w bibliotece.")
                            selectedFolderId = -2L; renderTab(2)
                        }
                    }
                    3 -> VsDialog.Builder(this)
                        .setTitle("Usunąć folder z plikami?")
                        .setMessage("Wszystkie pliki z folderu „${folder.name}” zostaną trwale usunięte z biblioteki.")
                        .setPositiveButton("Usuń wszystko") { _, _ ->
                            io.execute {
                                store.deleteFolder(folder.id, moveItemsToRoot = false)
                                runOnUiThread {
                                    toast("Folder i pliki usunięte.")
                                    selectedFolderId = -2L; renderTab(2)
                                }
                            }
                        }
                        .setNegativeButton("Anuluj", null).show()
                }
            }
            .show()
    }

    private fun moveItemToFolder(item: MediaItem) {
        val folders = store.allFolders().filter { !it.hidden || hiddenUnlocked }
        val labels = listOf("Bez folderu") + folders.map { "📁 " + it.name } + listOf("+ Nowy folder…")
        VsDialog.Builder(this)
            .setTitle("Przenieś: ${item.title}")
            .setItems(labels.toTypedArray()) { _, which ->
                when {
                    which == 0 -> io.execute {
                        store.setItemFolder(item.id, null)
                        runOnUiThread { toast("Plik przeniesiony poza folder."); refreshLibraryList() }
                    }
                    which == labels.lastIndex -> createFolderDialog()
                    else -> {
                        val folder = folders[which - 1]
                        io.execute {
                            store.setItemFolder(item.id, folder.id)
                            runOnUiThread { toast("Plik w folderze „${folder.name}”."); refreshLibraryList() }
                        }
                    }
                }
            }
            .show()
    }

    private fun editItemTags(item: MediaItem) {
        val input = EditText(this).apply {
            setText(item.tags.joinToString(", "))
            hint = "tagi po przecinku, np. muzyka, wakacje"
            setTextColor(pal.text); setHintTextColor(pal.muted)
        }
        VsDialog.Builder(this)
            .setTitle("Tagi: ${item.title}")
            .setView(input)
            .setPositiveButton("Zapisz") { _, _ ->
                val tags = LibraryLogic.normalizeTags(input.text.toString())
                io.execute {
                    store.setItemTags(item.id, tags)
                    runOnUiThread { toast("Tagi zapisane."); renderTab(2) }
                }
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun showDuplicateGroups() {
        io.execute {
            val groups = store.duplicateGroups()
            runOnUiThread {
                if (groups.isEmpty()) {
                    toast("Nie znaleziono identycznych plików.")
                    return@runOnUiThread
                }
                val labels = groups.map { group ->
                    "${group.first().title} — ${group.size} kopie, " +
                        Logic.formatSize(group.sumOf { it.sizeBytes })
                }
                VsDialog.Builder(this)
                    .setTitle("Identyczne pliki (${groups.size} grup)")
                    .setItems(labels.toTypedArray()) { _, which ->
                        val group = groups[which]
                        val keep = group.maxByOrNull { it.createdAt } ?: group.first()
                        val extras = group.filter { it.id != keep.id }
                        VsDialog.Builder(this)
                            .setTitle(keep.title)
                            .setMessage("Znaleziono ${group.size} kopii. Zostawić najnowszą i usunąć pozostałe (${extras.size})?")
                            .setPositiveButton("Usuń duplikaty") { _, _ ->
                                io.execute {
                                    extras.forEach { store.deleteMedia(it) }
                                    runOnUiThread { toast("Usunięto ${extras.size} duplikatów."); renderTab(2) }
                                }
                            }
                            .setNegativeButton("Anuluj", null).show()
                    }
                    .setNegativeButton("Zamknij", null)
                    .show()
            }
        }
    }

    private fun unlockHiddenFolders() {
        if (prefs.pinHash.isBlank()) {
            hiddenUnlocked = true
            toast("Ukryte foldery pokazane. Ustaw PIN w Ustawieniach, aby chronić je kodem.")
            renderTab(2)
            return
        }
        verifyPinDialog("Ukryte foldery") {
            hiddenUnlocked = true
            renderTab(2)
        }
    }

    private fun showDetails(item: MediaItem) {
        // kodek odczytujemy z pliku (MediaExtractor) poza wątkiem UI (v1.2.2)
        io.execute {
            val probe = MediaProbe.probe(item.path)
            runOnUiThread {
                val dateFormat = SimpleDateFormat("d MMMM yyyy, HH:mm", Locale("pl", "PL"))
                val msg = buildString {
                    append("Nazwa pliku: ${item.fileName}\n")
                    append("Format: ${item.format.uppercase()}\n")
                    if (probe != null && probe.hasVideoTrack) {
                        append("Kodek wideo: ${probe.videoCodecLabel}")
                        if (probe.width > 0 && probe.height > 0)
                            append(" (${probe.width}×${probe.height})")
                        append("\n")
                    }
                    if (probe != null && probe.hasAudioTrack) {
                        append("Kodek dźwięku: ${probe.audioCodecLabel}\n")
                    }
                    if (probe != null && probe.hasVideoTrack) {
                        append(
                            if (probe.likelyBlackScreen)
                                "Odtwarzanie na tym telefonie: może nie działać " +
                                    "(brak sprzętowego dekodera — czarny ekran). " +
                                    "Pomaga „Konwertuj do MP4 (H.264)” z menu pliku.\n"
                            else "Odtwarzanie na tym telefonie: zgodne.\n"
                        )
                    }
                    append("Rozmiar: ${Logic.formatSize(item.sizeBytes)}\n")
                    if (item.durationMs > 0) append("Czas trwania: ${Logic.formatDuration(item.durationMs)}\n")
                    append("Pobrano: ${dateFormat.format(Date(item.createdAt))}\n")
                    append("Źródło: ${item.platform}\n")
                    item.sourceUrl?.let { append("Link: $it\n") }
                    if (item.tags.isNotEmpty()) append("Tagi: " + item.tags.joinToString(", ") { "#$it" } + "\n")
                    append("\nPlik jest w prywatnym folderze aplikacji i nie widnieje w galerii, dopóki go nie wyeksportujesz.")
                }
                VsDialog.Builder(this).setTitle(item.title).setMessage(msg)
                    .setPositiveButton("OK", null).show()
            }
        }
    }

    private fun renameItem(item: MediaItem) {
        val input = EditText(this).apply {
            setText(item.title); setSelection(text.length)
            setTextColor(pal.text); setHintTextColor(pal.muted)
            hint = "Nowa nazwa"
        }
        VsDialog.Builder(this)
            .setTitle("Zmień nazwę")
            .setView(input)
            .setPositiveButton("Zapisz") { _, _ ->
                val newTitle = input.text.toString().trim()
                if (newTitle.isEmpty()) { toast("Nazwa nie może być pusta."); return@setPositiveButton }
                io.execute {
                    val ok = store.renameMedia(item, newTitle)
                    runOnUiThread {
                        toast(if (ok) "Zmieniono nazwę." else "Nie udało się zmienić nazwy.")
                        refreshLibraryList()
                    }
                }
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun confirmDelete(items: List<MediaItem>) {
        VsDialog.Builder(this)
            .setTitle(if (items.size == 1) "Usunąć plik?" else "Usunąć ${items.size} plików?")
            .setMessage("Plik zniknie z prywatnej biblioteki VideoSaver. Kopie wcześniej wyeksportowane do galerii pozostaną.")
            .setPositiveButton("Usuń") { _, _ ->
                io.execute {
                    items.forEach { store.deleteMedia(it); selectedIds.remove(it.id) }
                    runOnUiThread { toast("Usunięto."); refreshLibraryList() }
                }
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun confirmDeleteSelected() {
        val items = store.allMedia().filter { it.id in selectedIds }
        if (items.isNotEmpty()) confirmDelete(items)
    }

    private fun exportSelected() {
        val items = store.allMedia().filter { it.id in selectedIds }
        if (items.isNotEmpty()) exportItems(items)
    }

    private fun exportItems(items: List<MediaItem>) {
        toast("Eksportowanie do galerii…")
        io.execute {
            var ok = 0
            items.forEach { if (exportOne(it)) ok++ }
            runOnUiThread {
                selectedIds.clear()
                toast(when {
                    ok == items.size && items.size == 1 -> "Zapisano w galerii (album VideoSaver)."
                    ok == items.size -> "Zapisano $ok plików w galerii (album VideoSaver)."
                    ok > 0 -> "Zapisano $ok z ${items.size} plików. Pozostałych nie udało się wyeksportować."
                    else -> "Nie udało się zapisać w galerii."
                })
                refreshLibraryList()
            }
        }
    }

    private fun exportOne(item: MediaItem): Boolean {
        return try {
            val file = File(item.path)
            if (!file.exists()) return false
            if (uiPrefs.exportTreeUri.isNotBlank()) return exportToTree(item, file)
            val isAudio = item.isAudio
            val collection = if (isAudio) MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, item.fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, Logic.mimeFor(item.format))
                if (Build.VERSION.SDK_INT >= 29) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH,
                        (if (isAudio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES) + "/VideoSaver")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }
            val uri = contentResolver.insert(collection, values) ?: return false
            contentResolver.openOutputStream(uri)?.use { output ->
                file.inputStream().use { input -> input.copyTo(output) }
            } ?: return false
            if (Build.VERSION.SDK_INT >= 29) {
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                contentResolver.update(uri, done, null, null)
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Eksport do folderu wybranego przez użytkownika (SAF). */
    private fun exportToTree(item: MediaItem, file: File): Boolean {
        return try {
            val treeUri = Uri.parse(uiPrefs.exportTreeUri)
            val docId = android.provider.DocumentsContract.getTreeDocumentId(treeUri)
            val parentUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
            val created = android.provider.DocumentsContract.createDocument(
                contentResolver, parentUri, Logic.mimeFor(item.format), item.fileName)
                ?: return false
            contentResolver.openOutputStream(created)?.use { output ->
                file.inputStream().use { input -> input.copyTo(output) }
            } ?: return false
            true
        } catch (e: Exception) { false }
    }

    private fun shareItem(item: MediaItem) {
        val uri = Uri.parse("content://$packageName.fileprovider/media/${Uri.encode(item.fileName)}")
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = Logic.mimeFor(item.format)
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, item.title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(Intent.createChooser(intent, "Udostępnij plik")) }
            .onFailure { toast("Nie udało się udostępnić pliku.") }
    }

    private fun freeSpaceBytes(): Long = try {
        val stat = StatFs(filesDir.absolutePath)
        stat.availableBlocksLong * stat.blockSizeLong
    } catch (e: Exception) { 0L }

    // ---------- zakładka Ustawienia ----------
    private fun buildMore(column: LinearLayout) {
        tabHeader(column, "⚙", 0xFFF97316.toInt(), 0xFFFACC15.toInt(),
            "Ustawienia", "Wygląd, pobieranie, prywatność i informacje o aplikacji.")

        val settings = card()
        settings.addView(text("Ustawienia", 17f, pal.text, bold = true))
        settings.addView(settingRow("Domyślna jakość wideo", qualityLabel(prefs.defaultQuality)) { chooseDefaultQuality() }, lp(top = 8))
        settings.addView(settingRow("Domyślny format", if (prefs.defaultFormat == "mp3") "MP3 — tylko dźwięk" else "MP4 — film") { chooseDefaultFormat() })
        settings.addView(settingRow("Tryb motywu", when (uiPrefs.themeMode) {
            1 -> "Jasny"; 2 -> "Systemowy"; else -> "Ciemny"
        }) {
            chooseFromList("Tryb motywu", listOf("Ciemny", "Jasny", "Systemowy"), uiPrefs.themeMode) { i ->
                uiPrefs.themeMode = i
                pal = UiPrefs.effectivePalette(this, prefs, uiPrefs)
                buildRoot(); renderTab(4)
            }
        })
        settings.addView(settingRow("Paleta ciemnego motywu", PALETTES[prefs.theme.coerceIn(0, PALETTES.lastIndex)].name) { chooseTheme() })
        settings.addView(settingRow("Kolor przewodni",
            UiPrefs.ACCENTS.getOrNull(uiPrefs.accentIndex)?.first ?: "Z palety") {
            val labels = listOf("Z palety") + UiPrefs.ACCENTS.map { it.first }
            chooseFromList("Kolor przewodni", labels, uiPrefs.accentIndex + 1) { i ->
                uiPrefs.accentIndex = i - 1
                pal = UiPrefs.effectivePalette(this, prefs, uiPrefs)
                buildRoot(); renderTab(4)
            }
        })
        settings.addView(switchRow("Wykrywaj linki ze schowka", uiPrefs.clipboardDetect) {
            uiPrefs.clipboardDetect = it
            toast(if (it) "Przy otwartej aplikacji zaproponuję pobranie linku ze schowka."
                  else "Wykrywanie linków ze schowka wyłączone.")
        })
        settings.addView(switchRow("Powiadomienia o pobieraniu", prefs.notifications) {
            prefs.notifications = it
            toast(if (it) "Powiadomienia włączone." else "Powiadomienia o zakończeniu wyłączone (postęp w trakcie pobierania nadal będzie widoczny).")
        })
        settings.addView(switchRow("Oszczędzanie danych (maks. 480p)", prefs.dataSaverCap) {
            prefs.dataSaverCap = it
            toast(if (it) "Jakość pobierania ograniczona do 480p." else "Ograniczenie jakości wyłączone.")
        })
        settings.addView(switchRow("Pobieraj tylko przez Wi-Fi", prefs.wifiOnly) {
            prefs.wifiOnly = it
            toast(if (it) "Pobieranie będzie działać tylko przez Wi-Fi." else "Pobieranie przez dane komórkowe dozwolone.")
        })
        settings.addView(settingRow(
            "Lokalizacja zapisywania",
            "Prywatny folder aplikacji (niewidoczny w galerii). Eksport do galerii: album VideoSaver, tylko na Twoje żądanie."
        ) {
            VsDialog.Builder(this)
                .setTitle("Lokalizacja zapisywania")
                .setMessage("Wszystkie pobrania zapisują się w prywatnym folderze VideoSaver na telefonie. Inne aplikacje ani galeria ich nie widzą.\n\nAby plik pojawił się w galerii, użyj opcji „Zapisz w galerii” przy pliku albo zaznacz kilka plików w zakładce Pobrane. Eksport trafia do albumu VideoSaver (Movies/VideoSaver dla filmów, Music/VideoSaver dla muzyki).")
                .setPositiveButton("OK", null).show()
        })
        settings.addView(settingRow("Folder eksportu",
            if (uiPrefs.exportTreeUri.isBlank()) "Galeria (album VideoSaver)"
            else "Wybrany folder na telefonie") {
            val options = listOf("Galeria (album VideoSaver)", "Wybierz folder…")
            chooseFromList("Folder eksportu", options, if (uiPrefs.exportTreeUri.isBlank()) 0 else 1) { i ->
                if (i == 0) {
                    uiPrefs.exportTreeUri = ""
                    toast("Eksport będzie trafiał do galerii (album VideoSaver).")
                    renderTab(4)
                } else {
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                    runCatching { startActivityForResult(intent, REQ_EXPORT_TREE) }
                        .onFailure { toast("Nie udało się otworzyć wyboru folderu.") }
                }
            }
        })
        column.addView(settings, lp(top = 16))

        // ikona aplikacji — warianty kolorystyczne tego samego designu
        val iconCard = card()
        iconCard.addView(text("Ikona aplikacji", 17f, pal.text, bold = true))
        iconCard.addView(
            text("Wybierz kolor ikony na ekranie głównym telefonu — np. czarną pod czarny telefon albo różową.", 13f, pal.muted),
            lp(top = 4)
        )
        val selectedIcon = IconVariants.byId(prefs.iconVariant)
        IconVariants.all.chunked(4).forEach { rowVariants ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            rowVariants.forEach { variant ->
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(4), dp(8), dp(4), dp(8))
                    background = if (variant.id == selectedIcon.id) rounded(pal.surface, 16, pal.accent) else null
                    isClickable = true; isFocusable = true
                    setOnClickListener { chooseIconVariant(variant) }
                }
                cell.addView(iconPreview(variant))
                cell.addView(
                    text(
                        (if (variant.id == selectedIcon.id) "✓ " else "") + variant.label,
                        11.5f, if (variant.id == selectedIcon.id) pal.text else pal.muted,
                        bold = variant.id == selectedIcon.id
                    ).apply { gravity = Gravity.CENTER; maxLines = 1 },
                    lp(top = 6)
                )
                row.addView(cell, lpWeight(1f))
            }
            iconCard.addView(row, lp(top = 6))
        }
        column.addView(iconCard, lp(top = 14))


        // pobieranie: formaty, szablony, szybkość, duplikaty, incognito
        val downloadCard = card()
        downloadCard.addView(text("Pobieranie", 17f, pal.text, bold = true))
        downloadCard.addView(settingRow("Format dźwięku", prefs.audioFormat.uppercase()) {
            chooseFromList("Format dźwięku", DownloadLogic.AUDIO_FORMATS.map { it.uppercase() },
                DownloadLogic.AUDIO_FORMATS.indexOf(prefs.audioFormat)) { i ->
                prefs.audioFormat = DownloadLogic.AUDIO_FORMATS[i]; renderTab(4)
            }
        }, lp(top = 8))
        downloadCard.addView(settingRow("Jakość dźwięku",
            DownloadLogic.AUDIO_QUALITIES.firstOrNull { it.first == prefs.audioQuality }?.second ?: "Najlepsza") {
            chooseFromList("Jakość dźwięku", DownloadLogic.AUDIO_QUALITIES.map { it.second },
                DownloadLogic.AUDIO_QUALITIES.indexOfFirst { it.first == prefs.audioQuality }) { i ->
                prefs.audioQuality = DownloadLogic.AUDIO_QUALITIES[i].first; renderTab(4)
            }
        })
        downloadCard.addView(settingRow("Kontener wideo", prefs.videoContainer.uppercase()) {
            chooseFromList("Kontener wideo", DownloadLogic.VIDEO_CONTAINERS.map { it.uppercase() },
                DownloadLogic.VIDEO_CONTAINERS.indexOf(prefs.videoContainer)) { i ->
                prefs.videoContainer = DownloadLogic.VIDEO_CONTAINERS[i]; renderTab(4)
            }
        })
        downloadCard.addView(settingRow("Szablon nazwy pliku",
            DownloadLogic.NAME_TEMPLATES.firstOrNull { it.first == prefs.nameTemplate }?.second ?: "Tytuł") {
            chooseFromList("Szablon nazwy pliku", DownloadLogic.NAME_TEMPLATES.map { it.second },
                DownloadLogic.NAME_TEMPLATES.indexOfFirst { it.first == prefs.nameTemplate }) { i ->
                prefs.nameTemplate = DownloadLogic.NAME_TEMPLATES[i].first; renderTab(4)
            }
        })
        downloadCard.addView(settingRow("Równoległe fragmenty",
            "${prefs.concurrentFragments} (więcej = szybciej, ale platforma może ograniczać)") {
            chooseFromList("Równoległe fragmenty pobierania",
                DownloadLogic.CONCURRENT_CHOICES.map { it.toString() },
                DownloadLogic.CONCURRENT_CHOICES.indexOf(prefs.concurrentFragments)) { i ->
                prefs.concurrentFragments = DownloadLogic.CONCURRENT_CHOICES[i]; renderTab(4)
            }
        })
        downloadCard.addView(settingRow("Limit prędkości",
            if (prefs.rateLimitKbps == 0) "Bez limitu" else "${prefs.rateLimitKbps} KB/s") {
            chooseFromList("Limit prędkości pobierania",
                DownloadLogic.RATE_LIMIT_CHOICES.map { if (it == 0) "Bez limitu" else "$it KB/s" },
                DownloadLogic.RATE_LIMIT_CHOICES.indexOf(prefs.rateLimitKbps)) { i ->
                prefs.rateLimitKbps = DownloadLogic.RATE_LIMIT_CHOICES[i]; renderTab(4)
            }
        })
        downloadCard.addView(switchRow("Nie pobieraj duplikatów", prefs.skipDuplicates) {
            prefs.skipDuplicates = it
            toast(if (it) "Materiał już będący w bibliotece nie pobierze się drugi raz."
                  else "Duplikaty będą pobierane ponownie.")
        })
        downloadCard.addView(switchRow("Tryb incognito (bez historii)", prefs.incognito) {
            prefs.incognito = it
            toast(if (it) "Historia pobierania nie będzie zapisywana. Pliki nadal trafiają do biblioteki."
                  else "Historia pobierania włączona.")
        })
        downloadCard.addView(switchRow("Preferuj zgodność odtwarzania (H.264)", prefs.preferCompatCodecs) {
            prefs.preferCompatCodecs = it
            toast(if (it) "Pobieranie wybierze H.264 + AAC, które odtwarza telefon. Powyżej 1080p może to oznaczać 1080p zamiast 1440p/4K w VP9/AV1."
                  else "Pobieranie wybierze najlepszą jakość bez względu na kodek — VP9/AV1 może dać czarny ekran na tym telefonie.")
        })
        column.addView(downloadCard, lp(top = 14))

        // napisy i metadane
        val subsCard = card()
        subsCard.addView(text("Napisy i metadane", 17f, pal.text, bold = true))
        subsCard.addView(switchRow("Pobieraj napisy", prefs.subtitles) {
            prefs.subtitles = it; renderTab(4)
        })
        if (prefs.subtitles) {
            subsCard.addView(settingRow("Języki napisów", prefs.subtitleLangs.uppercase()) {
                val input = EditText(this).apply {
                    setText(prefs.subtitleLangs)
                    hint = "np. pl,en"
                    setTextColor(pal.text); setHintTextColor(pal.muted)
                }
                VsDialog.Builder(this)
                    .setTitle("Języki napisów")
                    .setMessage("Kody języków po przecinku, np. pl,en,de. Dostępne języki dla konkretnego filmu zobaczysz w „Więcej opcji” po sprawdzeniu linku.")
                    .setView(input)
                    .setPositiveButton("Zapisz") { _, _ ->
                        prefs.subtitleLangs = DownloadLogic.subtitleLangsArg(input.text.toString())
                        renderTab(4)
                    }
                    .setNegativeButton("Anuluj", null).show()
            })
            subsCard.addView(switchRow("Napisy automatyczne", prefs.autoSubtitles) { prefs.autoSubtitles = it })
            subsCard.addView(switchRow("Osadzaj napisy w filmie", prefs.embedSubtitles && !prefs.separateSrt) {
                prefs.embedSubtitles = it; if (it) prefs.separateSrt = false; renderTab(4)
            })
            subsCard.addView(switchRow("Osobny plik .srt", prefs.separateSrt) {
                prefs.separateSrt = it; if (it) prefs.embedSubtitles = false; renderTab(4)
            })
        }
        subsCard.addView(switchRow("Metadane (tytuł, autor)", prefs.embedMetadata) { prefs.embedMetadata = it })
        subsCard.addView(switchRow("Okładka z miniatury", prefs.embedThumbnail) { prefs.embedThumbnail = it })
        subsCard.addView(switchRow("Rozdziały w filmie", prefs.embedChapters) { prefs.embedChapters = it })
        column.addView(subsCard, lp(top = 14))

        // SponsorBlock
        val sponsorCard = card()
        sponsorCard.addView(text("SponsorBlock", 17f, pal.text, bold = true))
        sponsorCard.addView(text(
            "Oznaczanie albo usuwanie segmentów sponsorskich i podobnych w filmach z YouTube (baza SponsorBlock).",
            13f, pal.muted), lp(top = 4))
        sponsorCard.addView(settingRow("Tryb", when (prefs.sponsorBlockMode) {
            1 -> "Oznaczaj segmenty (rozdziały)"
            2 -> "Usuwaj segmenty"
            else -> "Wyłączony"
        }) {
            chooseFromList("SponsorBlock",
                listOf("Wyłączony", "Oznaczaj segmenty (rozdziały)", "Usuwaj segmenty"),
                prefs.sponsorBlockMode) { i ->
                prefs.sponsorBlockMode = i; renderTab(4)
            }
        }, lp(top = 8))
        if (prefs.sponsorBlockMode != 0) {
            val chosen = prefs.sponsorCategories
            sponsorCard.addView(settingRow("Kategorie",
                DownloadLogic.SPONSOR_CATEGORIES.filterKeys { it in chosen }.values
                    .joinToString(", ").ifEmpty { "Brak — wybierz kategorie" }) {
                val ids = DownloadLogic.SPONSOR_CATEGORIES.keys.toList()
                val labels = DownloadLogic.SPONSOR_CATEGORIES.values.toTypedArray()
                val checked = BooleanArray(ids.size) { ids[it] in prefs.sponsorCategories }
                VsDialog.Builder(this)
                    .setTitle("Kategorie SponsorBlock")
                    .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
                    .setPositiveButton("Zapisz") { _, _ ->
                        prefs.sponsorCategories = ids.filterIndexed { i, _ -> checked[i] }.toSet()
                        renderTab(4)
                    }
                    .setNegativeButton("Anuluj", null).show()
            })
        }
        column.addView(sponsorCard, lp(top = 14))

        // kopia zapasowa
        val backupCard = card()
        backupCard.addView(text("Kopia zapasowa", 17f, pal.text, bold = true))
        backupCard.addView(text("Ustawienia i historia pobierania w pliku JSON. Pliki z biblioteki nie są kopiowane.",
            13f, pal.muted), lp(top = 4))
        backupCard.addView(ghostButton("Eksportuj kopię zapasową") {
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/json"
                putExtra(Intent.EXTRA_TITLE, "videosaver-kopia.json")
            }
            runCatching { startActivityForResult(intent, REQ_BACKUP_EXPORT) }
                .onFailure { toast("Nie udało się otworzyć wyboru pliku.") }
        }, lp(top = 12))
        backupCard.addView(ghostButton("Importuj kopię zapasową") {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            runCatching { startActivityForResult(intent, REQ_BACKUP_IMPORT) }
                .onFailure { toast("Nie udało się otworzyć wyboru pliku.") }
        }, lp(top = 10))
        column.addView(backupCard, lp(top = 14))

        // silnik
        val engineCard = card()
        engineCard.addView(text("Silnik pobierania", 17f, pal.text, bold = true))
        engineStatusView = text(Engine.status, 13f, pal.muted)
        engineCard.addView(engineStatusView, lp(top = 6))
        engineCard.addView(ghostButton("Aktualizuj silnik pobierania (yt-dlp)") {
            toast("Sprawdzanie aktualizacji silnika…")
            Engine.updateAsync(this) { msg -> runOnUiThread { toast(msg) } }
        }, lp(top = 12))
        column.addView(engineCard, lp(top = 14))

        // pamięć
        val items = store.allMedia()
        val storage = card()
        storage.addView(text("Zarządzanie pamięcią", 17f, pal.text, bold = true))
        storage.addView(text(
            "Biblioteka: ${items.size} plików, ${Logic.formatSize(items.sumOf { it.sizeBytes })}\nWolne miejsce na telefonie: ${Logic.formatSize(freeSpaceBytes())}",
            14f, pal.muted
        ), lp(top = 6))
        storage.addView(ghostButton("Wyczyść nieudane pobrania z historii") {
            io.execute { store.clearFailedHistory(); runOnUiThread { toast("Wyczyszczono nieudane pobrania."); renderTab(4) } }
        }, lp(top = 12))
        storage.addView(ghostButton("Usuń wszystkie pliki z biblioteki") {
            VsDialog.Builder(this)
                .setTitle("Usunąć całą bibliotekę?")
                .setMessage("Wszystkie pliki z prywatnej biblioteki zostaną trwale usunięte. Kopie w galerii pozostaną.")
                .setPositiveButton("Usuń wszystko") { _, _ ->
                    io.execute {
                        store.deleteAllMedia(); selectedIds.clear()
                        runOnUiThread { toast("Biblioteka wyczyszczona."); renderTab(4) }
                    }
                }
                .setNegativeButton("Anuluj", null).show()
        }, lp(top = 10))
        column.addView(storage, lp(top = 14))

        // prywatność i dane
        val privacyCard = card()
        privacyCard.addView(text("Prywatność i dane", 17f, pal.text, bold = true))
        privacyCard.addView(text(
            "Bez rejestracji i konta. Pliki nie wychodzą na żadne serwery — " +
            "z wyjątkiem pobierania wskazanego materiału i bannera reklamowego.",
            13f, pal.muted), lp(top = 4))
        privacyCard.addView(settingRow("Automatyczne porządkowanie",
            when (prefs.autoOrganize) { 1 -> "Foldery wg platformy"; 2 -> "Foldery wg formatu"; else -> "Wyłączone" }) {
            chooseFromList("Automatyczne porządkowanie",
                listOf("Wyłączone", "Foldery wg platformy (YouTube, TikTok…)", "Foldery wg formatu (MP4, MP3…)"),
                prefs.autoOrganize) { i ->
                prefs.autoOrganize = i
                toast("Automatyczne porządkowanie: " +
                    listOf("wyłączone", "foldery wg platformy", "foldery wg formatu")[i] + ".")
                renderTab(4)
            }
        }, lp(top = 8))
        privacyCard.addView(settingRow("Blokada PIN",
            if (prefs.pinHash.isBlank()) "Wyłączona" else "Włączona") { managePin() }, lp(top = 8))
        if (prefs.pinHash.isNotBlank()) {
            privacyCard.addView(switchRow("Odblokowanie biometrią", prefs.biometricUnlock) {
                prefs.biometricUnlock = it
            })
        }
        privacyCard.addView(ghostButton("Usuń historię pobierania") {
            VsDialog.Builder(this)
                .setTitle("Usunąć historię?")
                .setMessage("Cała historia pobierania zostanie usunięta. Pliki w bibliotece zostają.")
                .setPositiveButton("Usuń") { _, _ ->
                    io.execute { store.clearHistory(); runOnUiThread { toast("Historia usunięta."); renderTab(4) } }
                }
                .setNegativeButton("Anuluj", null).show()
        }, lp(top = 12))
        privacyCard.addView(ghostButton("Wyczyść pamięć podręczną") {
            io.execute {
                var bytes = 0L
                cacheDir.listFiles()?.forEach { f ->
                    bytes += f.length(); runCatching { f.delete() }
                }
                runOnUiThread { toast("Wyczyszczono pamięć podręczną (${Logic.formatSize(bytes)}).") }
            }
        }, lp(top = 10))
        column.addView(privacyCard, lp(top = 14))

        // informacje
        val infoCard = card()
        infoCard.addView(text("Informacje", 17f, pal.text, bold = true))
        infoCard.addView(settingRow("Pomoc", "Jak pobierać, eksportować i odtwarzać") { showHelp() }, lp(top = 8))
        infoCard.addView(settingRow("Prywatność reklam", when (prefs.adsConsent) {
            1 -> "Banner Start.io: reklamy spersonalizowane"
            0 -> "Banner Start.io: reklamy niespersonalizowane"
            else -> "Banner Start.io: nie wybrano"
        }) { showAdsConsentDialog { startAds(); renderTab(4) } })
        infoCard.addView(settingRow("Polityka prywatności", "Brak konta, pliki lokalnie, banner Start.io") { showPrivacy() })
        infoCard.addView(settingRow("O aplikacji", "VideoSaver 1.2.0 • licencja GPL-3.0") { showAbout() })
        column.addView(infoCard, lp(top = 14))

        column.addView(
            text("Pobieraj tylko własne materiały i takie, do których masz prawa. Szanuj prawa autorskie oraz regulaminy platform.", 12f, pal.muted),
            lp(top = 16)
        )
    }

    private fun chooseFromList(title: String, labels: List<String>, selected: Int, onPick: (Int) -> Unit) {
        VsDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(labels.toTypedArray(), selected.coerceAtLeast(0)) { dialog, which ->
                dialog.dismiss()
                onPick(which)
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun qualityLabel(height: Int): String = if (height <= 0) "Najlepsza dostępna" else "${height}p"

    private fun settingRow(title: String, subtitle: String, onClick: () -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(10), dp(4), dp(10))
            isClickable = true; isFocusable = true
            setOnClickListener { onClick() }
        }
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        info.addView(text(title, 15f, pal.text, bold = true))
        info.addView(text(subtitle, 13f, pal.muted), lp(top = 2))
        row.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(text("›", 18f, pal.accent, bold = true).apply {
            gravity = Gravity.CENTER
            background = rounded(blend(pal.accent, pal.card, 0.82f), 999)
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
        })
        return row
    }

    private fun switchRow(title: String, initial: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        var state = initial
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(10), dp(4), dp(10))
        }
        row.addView(text(title, 15f, pal.text, bold = true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        lateinit var toggle: TextView
        fun refresh() {
            toggle.text = if (state) "WŁ" else "WYŁ"
            toggle.setTextColor(if (state) Color.WHITE else pal.muted)
            toggle.background = ripple(if (state) accentGradient(999) else rounded(pal.surface, 999, pal.stroke))
        }
        toggle = text("", 13f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(8), dp(16), dp(8))
            isClickable = true; isFocusable = true
            setOnClickListener { state = !state; refresh(); onChange(state) }
        }
        refresh()
        row.addView(toggle)
        return row
    }

    /** Podgląd wariantu ikony rysowany tymi samymi kolorami co zasoby launchera. */
    private fun iconPreview(variant: IconVariant): FrameLayout {
        val box = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(56))
            background = rounded(variant.background, 14, pal.stroke)
        }
        val circle = View(this).apply {
            background = rounded(variant.circle, 999)
            layoutParams = FrameLayout.LayoutParams(dp(42), dp(42), Gravity.CENTER)
        }
        box.addView(circle)
        val play = text("▶", 26f, variant.play, bold = true).apply {
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        box.addView(play)
        val arrow = text("⬇", 13f, variant.arrow, bold = true).apply {
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ).apply { topMargin = dp(3); leftMargin = dp(4) }
        }
        box.addView(arrow)
        return box
    }

    private fun chooseIconVariant(variant: IconVariant) {
        if (variant.id == prefs.iconVariant) {
            toast("Ikona „${variant.label}” jest już wybrana.")
            return
        }
        try {
            val pm = packageManager
            val states = IconVariants.enabledStates(variant.id)
            // najpierw włącz nowy alias, potem wyłącz pozostałe —
            // ani przez chwilę nie ma sytuacji bez ikony w launcherze
            val ordered = states.entries.sortedByDescending { it.value }
            ordered.forEach { (alias, enabled) ->
                pm.setComponentEnabledSetting(
                    ComponentName(packageName, packageName + alias),
                    if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
            prefs.iconVariant = variant.id
            renderTab(4)
            VsDialog.Builder(this)
                .setTitle("Ikona zmieniona: ${variant.label}")
                .setMessage(
                    "Ikona VideoSaver zmieni się na ekranie głównym telefonu. " +
                        "Jeśli stara ikona jeszcze chwilę widać, to normalne — launcher odświeży ją za moment. " +
                        "Aplikacja może się też na chwilę zamknąć, to standardowe zachowanie Androida przy zmianie ikony."
                )
                .setPositiveButton("OK", null)
                .show()
        } catch (e: Exception) {
            toast("Nie udało się zmienić ikony. Spróbuj ponownie.")
        }
    }

    private fun chooseDefaultQuality() {
        val heights = listOf(0, 2160, 1440, 1080, 720, 480, 360, 240)
        val labels = heights.map { qualityLabel(it) }.toTypedArray()
        VsDialog.Builder(this)
            .setTitle("Domyślna jakość wideo")
            .setItems(labels) { _, which ->
                prefs.defaultQuality = heights[which]
                selectedHeight = heights[which]
                renderTab(4)
            }.show()
    }

    private fun chooseDefaultFormat() {
        VsDialog.Builder(this)
            .setTitle("Domyślny format")
            .setItems(arrayOf("MP4 — film", "MP3 — tylko dźwięk")) { _, which ->
                prefs.defaultFormat = if (which == 1) "mp3" else "mp4"
                selectedFormat = prefs.defaultFormat
                renderTab(4)
            }.show()
    }

    private fun chooseTheme() {
        VsDialog.Builder(this)
            .setTitle("Motyw")
            .setItems(PALETTES.map { it.name }.toTypedArray()) { _, which ->
                prefs.theme = which
                pal = UiPrefs.effectivePalette(this, prefs, uiPrefs)
                buildRoot()
                renderTab(4)
            }.show()
    }

    private fun showTextDialog(title: String, body: String) {
        val scroll = ScrollView(this)
        val tv = text(body, 14f, pal.text).apply { setPadding(dp(20), dp(16), dp(20), dp(16)) }
        scroll.addView(tv)
        VsDialog.Builder(this).setTitle(title).setView(scroll).setPositiveButton("OK", null).show()
    }


    // ---------- blokada PIN / biometria ----------
    private fun showLockScreen() {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(28), dp(28), dp(28))
        }
        column.addView(text("🔒", 44f, pal.text).apply { gravity = Gravity.CENTER })
        column.addView(text("VideoSaver jest zablokowany", 21f, pal.text, bold = true)
            .apply { gravity = Gravity.CENTER }, lp(top = 12))
        column.addView(text("Wpisz PIN, aby otworzyć bibliotekę.", 14f, pal.muted)
            .apply { gravity = Gravity.CENTER }, lp(top = 6))
        val input = pinInput()
        column.addView(input, lp(top = 18))
        column.addView(primaryButton("Odblokuj") {
            if (LibraryLogic.verifyPin(input.text.toString(), prefs.pinHash)) {
                appUnlocked = true
                hiddenUnlocked = true
                buildRoot()
                renderTab(0)
            } else toast("Nieprawidłowy PIN.")
        }, lp(top = 14))
        if (prefs.biometricUnlock) {
            column.addView(ghostButton("Odblokuj biometrią") {
                biometricPrompt {
                    appUnlocked = true
                    hiddenUnlocked = true
                    buildRoot()
                    renderTab(0)
                }
            }, lp(top = 10))
            column.post { biometricPrompt {
                appUnlocked = true
                hiddenUnlocked = true
                buildRoot()
                renderTab(0)
            } }
        }
        contentBox.removeAllViews()
        contentBox.addView(column)
        navBox.visibility = View.GONE
        bannerBox.visibility = View.GONE
    }

    private fun pinInput(): EditText = EditText(this).apply {
        hint = "PIN (4–8 cyfr)"
        inputType = android.text.InputType.TYPE_CLASS_NUMBER or
            android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        setHintTextColor(pal.muted); setTextColor(pal.text); textSize = 18f
        gravity = Gravity.CENTER
        background = rounded(pal.surface, 14, pal.stroke)
        setPadding(dp(14), dp(12), dp(14), dp(12))
    }

    private fun biometricPrompt(onSuccess: () -> Unit) {
        if (Build.VERSION.SDK_INT < 28) {
            toast("Biometria wymaga Androida 9 lub nowszego — użyj PIN-u.")
            return
        }
        val prompt = android.hardware.biometrics.BiometricPrompt.Builder(this)
            .setTitle("VideoSaver")
            .setSubtitle("Potwierdź tożsamość, aby odblokować")
            .setNegativeButton("Użyj PIN-u", mainExecutor) { _, _ -> }
            .build()
        prompt.authenticate(
            android.os.CancellationSignal(), mainExecutor,
            object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(
                    result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult?
                ) = onSuccess()
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    if (errorCode != android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED &&
                        errorCode != 13 /* BIOMETRIC_ERROR_NEGATIVE_BUTTON */) {
                        toast("Biometria niedostępna: ${errString ?: "błąd"}. Użyj PIN-u.")
                    }
                }
            }
        )
    }

    private fun verifyPinDialog(title: String, onSuccess: () -> Unit) {
        val input = pinInput()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, 0)
            addView(input)
        }
        val dialog = VsDialog.Builder(this)
            .setTitle(title)
            .setMessage("Wpisz PIN aplikacji.")
            .setView(box)
            .setPositiveButton("Odblokuj") { _, _ ->
                if (LibraryLogic.verifyPin(input.text.toString(), prefs.pinHash)) onSuccess()
                else toast("Nieprawidłowy PIN.")
            }
            .setNegativeButton("Anuluj", null)
        if (prefs.biometricUnlock) {
            dialog.setNeutralButton("Biometria") { _, _ -> biometricPrompt(onSuccess) }
        }
        dialog.show()
    }

    private fun managePin() {
        if (prefs.pinHash.isBlank()) {
            val input = pinInput()
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(6), 0, 0)
                addView(input)
            }
            VsDialog.Builder(this)
                .setTitle("Ustaw PIN")
                .setMessage("PIN (4–8 cyfr) będzie wymagany przy otwarciu aplikacji i do pokazania ukrytych folderów. Zapamiętaj go — bez PIN-u nie otworzysz aplikacji (pomaga odinstalowanie, ale usuwa bibliotekę).")
                .setView(box)
                .setPositiveButton("Ustaw PIN") { _, _ ->
                    val pin = input.text.toString()
                    if (!LibraryLogic.isValidPin(pin)) {
                        toast("PIN musi mieć 4–8 cyfr.")
                        return@setPositiveButton
                    }
                    prefs.pinHash = LibraryLogic.hashPin(pin)
                    appUnlocked = true
                    toast("PIN ustawiony. Blokada zadziała przy następnym otwarciu aplikacji.")
                    renderTab(4)
                }
                .setNegativeButton("Anuluj", null)
                .show()
        } else {
            VsDialog.Builder(this)
                .setTitle("Blokada PIN")
                .setItems(arrayOf("Zmień PIN", "Wyłącz PIN")) { _, which ->
                    verifyPinDialog("Potwierdź PIN") {
                        if (which == 1) {
                            prefs.pinHash = ""
                            prefs.biometricUnlock = false
                            toast("Blokada PIN wyłączona.")
                            renderTab(4)
                        } else {
                            prefs.pinHash = ""
                            managePin()
                        }
                    }
                }
                .setNegativeButton("Anuluj", null)
                .show()
        }
    }

    private fun showHelp() = showTextDialog("Pomoc", """
        Jak pobrać film
        1. Skopiuj link do filmu (np. w YouTube lub TikToku: Udostępnij → Kopiuj link), albo udostępnij go bezpośrednio do VideoSaver.
        2. Wklej link na stronie głównej (przycisk „Wklej” bierze go ze schowka).
        3. Opcjonalnie dotknij „Sprawdź link”, aby zobaczyć podgląd i realne jakości.
        4. Wybierz format MP4 (film) albo MP3 (tylko dźwięk) oraz jakość i dotknij „Pobierz”.

        Playlisty
        Jeśli wkleisz link z playlistą (np. z YouTube), aplikacja zapyta, czy pobrać tylko ten jeden film, wybrane filmy z listy, czy całą playlistę. Filmy z playlisty pobierają się po kolei do prywatnej biblioteki, a na końcu dostaniesz podsumowanie, ile się udało. Z jednej playlisty pobierze się maksymalnie 200 filmów.

        Gdzie zapisują się pliki
        Wszystkie pobrania trafiają do prywatnej biblioteki VideoSaver (zakładka Biblioteka). Nie pojawiają się w galerii telefonu. Aby zapisać plik w galerii, otwórz menu „⋮” przy pliku i wybierz „Zapisz w galerii”, albo przytrzymaj kilka kart, zaznacz je i wyeksportuj wsadowo.

        Edytor
        W menu „⋮” przy pliku wybierz „Edytuj”. Możesz przyciąć film, zmienić prędkość, wyciągnąć dźwięk do MP3, skompresować, obrócić, wykadrować (16:9, 9:16, 1:1) i zmienić głośność. Edytor jest darmowy i działa na telefonie; zapisuje kopię do biblioteki, oryginał zostaje bez zmian.

        Odtwarzacz
        Dotknij kartę pliku, aby odtworzyć go w aplikacji. Odtwarzacz pamięta miejsce przerwania, ma przewijanie, regulację głośności i jasności oraz pełny ekran.

        Gdy pobieranie nie działa
        • Sprawdź połączenie z internetem.
        • Zaktualizuj silnik pobierania w zakładce Ustawienia.
        • Filmy prywatne, z ograniczeniem wiekowym albo wymagające logowania na platformie nie pobiorą się — aplikacja nie omija zabezpieczeń platform.
        • Jeśli włączony jest tryb „Tylko Wi-Fi”, połącz się z siecią Wi-Fi.

        Import
        Przycisk „Importuj plik z telefonu” kopiuje wybrany film lub muzykę do prywatnej biblioteki, bez ruszania oryginału.

        Więcej opcji pobierania
        Pod wyborem formatu znajdziesz zwijaną sekcję „Więcej opcji”: kontener MP4/MKV albo format dźwięku (MP3/M4A/OPUS/FLAC/WAV) i jego jakość, napisy z wyborem języka, oraz fragment filmu od–do. Możesz też wkleić kilka linków naraz — wszystkie trafią do kolejki. Udostępniając link do „VideoSaver — szybkie pobieranie”, pobierzesz go od razu wg domyślnych ustawień, bez otwierania aplikacji.

        Zakładka Pobieranie
        Menedżer pobierania: bieżące pobrania z prędkością i czasem do końca, kolejka z priorytetami i przesuwaniem, pauza i wznowienie, harmonogram (godzina startu, tylko Wi-Fi, tylko na ładowarce, dozwolone godziny) oraz historia z ponawianiem nieudanych pobrań jednym tapnięciem.

        Biblioteka
        Foldery i kolekcje, tagi, widok siatki i listy, sortowanie, wyszukiwarka, zaznaczanie wielu plików i masowy eksport/usuwanie, wykrywanie identycznych plików. Folder możesz ukryć — pokaże się po odblokowaniu PIN-em/biometrią.

        Narzędzia
        Edytor, konwerter formatów, miniatura z wybranej klatki, napisy (pobieranie, import i eksport SRT/VTT), udostępnianie plików przez Wi-Fi w sieci domowej oraz import/eksport list linków.

        Odtwarzacz
        Pełny ekran, gesty głośności i jasności, prędkość, napisy z pliku przy filmie, Picture-in-Picture. Muzyka gra w tle ze sterowaniem z powiadomienia i ekranu blokady, z kolejką, powtarzaniem i losowaniem.

        Ustawienia
        Motyw ciemny/jasny/systemowy i kolor przewodni, ikona aplikacji (8 kolorów), metadane i okładka, rozdziały, SponsorBlock, szablony nazw, równoległe fragmenty i limit prędkości, duplikaty, incognito, kopia zapasowa, PIN i biometria, wykrywanie linków ze schowka oraz folder eksportu.
    """.trimIndent())

    private fun showPrivacy() = showTextDialog("Polityka prywatności", """
        VideoSaver nie wymaga konta i nie zbiera danych o Tobie.

        • Brak konta i logowania.
        • Brak analityki i śledzenia przez aplikację. Jedyna reklama to banner sieci Start.io w zakładkach Biblioteka i Ustawienia; cała aplikacja, w tym edytor filmów, jest darmowa i niczego nie odblokowujesz reklamami.
        • Start.io może przetwarzać identyfikator reklamowy i podstawowe dane o urządzeniu, aby wyświetlić banner. Przy pierwszym uruchomieniu wybierasz, czy reklamy mają być spersonalizowane; wybór zmienisz w zakładce Ustawienia → Prywatność reklam.
        • Pobrane pliki, miniatury, historia pobierania i ustawienia są przechowywane wyłącznie lokalnie na Twoim telefonie, w prywatnym folderze aplikacji.
        • Aplikacja łączy się z internetem tylko po to, aby: pobrać wskazany przez Ciebie materiał z platformy, pobrać jego miniaturę, zaktualizować silnik pobierania (yt-dlp) oraz wyświetlić banner reklamowy Start.io.
        • Linki, które wklejasz, nie są wysyłane nigdzie poza platformę, z której pobierasz materiał.
        • Eksport do galerii/folderu, udostępnianie pliku i udostępnianie przez Wi-Fi (lokalny serwer w Twojej sieci domowej, z kodem w linku) następują wyłącznie na Twoje wyraźne działanie.
        • Wykrywanie linków ze schowka działa tylko po włączeniu w ustawieniach i tylko przy otwartej aplikacji.
        • Blokada PIN/biometria chroni dostęp do aplikacji lokalnie; PIN nie jest nigdzie wysyłany.
        • Usunięcie aplikacji usuwa jej prywatną bibliotekę wraz z plikami. Kopie wyeksportowane do galerii pozostają pod Twoją kontrolą.

        Pobieraj tylko własne materiały i takie, do których masz prawa. Szanuj prawa autorskie oraz regulaminy platform.
    """.trimIndent())

    private fun showAbout() = showTextDialog("O aplikacji", """
        VideoSaver 1.2.0

        Pobieranie i zarządzanie filmami oraz muzyką w prywatnej bibliotece na telefonie, z ręcznym eksportem do galerii.

        Silnik pobierania: yt-dlp przez bibliotekę youtubedl-android (ten sam silnik, którego używa aplikacja Seal). Scalanie formatów i konwersja do MP3: FFmpeg.

        Licencja: VideoSaver jest udostępniany na licencji GNU GPL-3.0, tak jak biblioteka youtubedl-android. Kod źródłowy bibliotek: github.com/yausername/youtubedl-android oraz github.com/yt-dlp/yt-dlp.

        Aplikacja nie jest powiązana z YouTube, TikTokiem, Instagramem ani innymi platformami. Pobieraj tylko własne materiały i takie, do których masz prawa; szanuj prawa autorskie i regulaminy platform. Aplikacja nie omija zabezpieczeń ani ograniczeń platform (m.in. filmów prywatnych i wymagających logowania).
    """.trimIndent())
}
