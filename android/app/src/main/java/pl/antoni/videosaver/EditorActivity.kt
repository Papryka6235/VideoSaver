package pl.antoni.videosaver

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import java.io.File
import java.util.concurrent.Executors

/**
 * Edytor filmów — w całości darmowy, działa na telefonie (ffmpeg z silnika
 * pobierania). Zapisuje kopię do prywatnej biblioteki, oryginał zostaje.
 */
class EditorActivity : Activity() {
    private lateinit var store: Store
    private lateinit var pal: Palette
    private var item: MediaItem? = null
    private val io = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())

    private var durationMs = 0L
    private var hasVideo = true
    private var hasAudio = true

    // ustawienia edycji
    private var startMs = 0L
    private var endMs = 0L
    private var speed = 1.0
    private var rotateDeg = 0
    private var crop = CropRatio.ORIGINAL
    private var volumePercent = 100
    private var compressHeight = 0
    private var extractMp3 = false
    private var presetFormat: String? = null
    private var tool = 0 // 0 przycinanie, 1 prędkość, 2 dźwięk, 3 kompresja, 4 obrót/kadr, 5 głośność

    private lateinit var videoView: VideoView
    private lateinit var playBtn: TextView
    private lateinit var timeLabel: TextView
    private lateinit var trimLabel: TextView
    private lateinit var startSeek: SeekBar
    private lateinit var endSeek: SeekBar
    private lateinit var startFrame: ImageView
    private lateinit var endFrame: ImageView
    private lateinit var toolPanel: LinearLayout
    private lateinit var toolChips: LinearLayout
    private lateinit var summaryLabel: TextView
    private var playingFragment = false
    @Volatile private var process: Process? = null
    @Volatile private var cancelled = false

    private val ticker = object : Runnable {
        override fun run() {
            if (::videoView.isInitialized) {
                val pos = runCatching { videoView.currentPosition.toLong() }.getOrDefault(0L)
                timeLabel.text = "${Logic.formatDuration(pos.coerceAtLeast(1))} / ${Logic.formatDuration(durationMs)}"
                if (playingFragment && videoView.isPlaying && pos >= endMs) {
                    videoView.pause(); playingFragment = false; refreshPlayBtn()
                }
                if (!videoView.isPlaying) refreshPlayBtn()
            }
            handler.postDelayed(this, 250)
        }
    }

    // ---------- pomocnicze UI (ta sama kolorystyka co MainActivity) ----------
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
            background = ripple(rounded(pal.card, 14, pal.stroke))
            setPadding(dp(16), dp(11), dp(16), dp(11))
            isClickable = true; isFocusable = true
            setOnClickListener { onClick() }
        }
    private fun chip(label: String, active: Boolean, onClick: () -> Unit): TextView =
        text(label, 13f, if (active) Color.WHITE else pal.muted, bold = active).apply {
            gravity = Gravity.CENTER
            background = ripple(if (active) accentGradient(999) else rounded(pal.card, 999, pal.stroke))
            setPadding(dp(13), dp(8), dp(13), dp(8))
            isClickable = true; isFocusable = true
            setOnClickListener { onClick() }
        }
    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(pal.card, 18, pal.stroke)
        setPadding(dp(14), dp(14), dp(14), dp(14))
    }
    private fun lp(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(top); bottomMargin = dp(bottom)
        }
    private fun lpWrap(right: Int = 0, top: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            rightMargin = dp(right); topMargin = dp(top)
        }
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        val prefs = Prefs(this)
        pal = UiPrefs.effectivePalette(this, prefs, UiPrefs(this))
        val id = intent.getLongExtra("item_id", -1L)
        item = store.mediaById(id)
        val it = item
        if (it == null || !File(it.path).exists()) {
            toast("Nie znaleziono pliku w bibliotece.")
            finish(); return
        }
        presetFormat = intent.getStringExtra("preset_format")
        probe(it)
        if (durationMs <= 0L) durationMs = it.durationMs
        startMs = 0L; endMs = durationMs
        buildUi(it)
        handler.post(ticker)
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        runCatching { videoView.stopPlayback() }
        process?.destroy()
        super.onDestroy()
    }

    private fun probe(it: MediaItem) {
        hasVideo = !it.isAudio
        hasAudio = true
        durationMs = it.durationMs
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(it.path)
            var v = false; var a = false
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("video/")) v = true
                if (mime.startsWith("audio/")) a = true
            }
            if (extractor.trackCount > 0) { hasVideo = v; hasAudio = a }
        } catch (e: Exception) { /* zostają wartości z biblioteki */ }
        finally { runCatching { extractor.release() } }
        if (durationMs <= 0L) {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(it.path)
                durationMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            } catch (e: Exception) { /* 0 */ }
            finally { runCatching { r.release() } }
        }
    }

    private fun settings() = EditorSettings(
        durationMs = durationMs, startMs = startMs, endMs = endMs, speed = speed,
        rotateDeg = rotateDeg, crop = crop, volumePercent = volumePercent,
        compressHeight = compressHeight, extractMp3 = extractMp3,
        hasVideo = hasVideo, hasAudio = hasAudio,
        outputFormatOverride = presetFormat
    )

    private fun buildUi(it: MediaItem) {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.bg)
        }
        val scroll = ScrollView(this)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(14))
        }
        scroll.addView(column)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.setOnApplyWindowInsetsListener { _, insets ->
            val top = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(android.view.WindowInsets.Type.statusBars()).top
                else @Suppress("DEPRECATION") insets.systemWindowInsetTop
            val bottom = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom
                else @Suppress("DEPRECATION") insets.systemWindowInsetBottom
            scroll.setPadding(0, top, 0, bottom)
            insets
        }

        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(text("‹", 30f, pal.accent, bold = true).apply {
            setPadding(dp(2), 0, dp(12), 0); isClickable = true
            setOnClickListener { finish() }
        })
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(text(if (presetFormat != null) "Konwerter → ${presetFormat!!.uppercase()}" else "Edytor", 24f, pal.text, bold = true))
        titles.addView(text(it.title, 13f, pal.muted).apply { maxLines = 1 })
        header.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        column.addView(header)

        // podgląd
        val previewBox = FrameLayout(this).apply {
            background = rounded(Color.BLACK, 18, pal.stroke)
            clipToOutline = true
        }
        videoView = VideoView(this)
        previewBox.addView(videoView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
        if (!hasVideo) {
            previewBox.addView(text("♪", 56f, pal.accent, bold = true).apply { gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        column.addView(previewBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(210)).apply { topMargin = dp(12) })
        videoView.setVideoPath(it.path)
        videoView.setOnPreparedListener { mp -> mp.isLooping = false; videoView.seekTo(1) }

        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        playBtn = ghostButton("▶ Odtwórz") { togglePlay() }
        controls.addView(playBtn, lpWrap(right = 10))
        controls.addView(ghostButton("Odtwórz fragment") { playFragment() }, lpWrap(right = 10))
        timeLabel = text("0:00 / ${Logic.formatDuration(durationMs)}", 13f, pal.muted)
        controls.addView(timeLabel)
        column.addView(controls, lp(top = 10))

        // narzędzia
        val chipsScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        toolChips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        chipsScroll.addView(toolChips)
        column.addView(chipsScroll, lp(top = 14))
        toolPanel = card()
        column.addView(toolPanel, lp(top = 10))
        refreshToolChips()
        refreshToolPanel()

        summaryLabel = text("", 13f, pal.muted)
        column.addView(summaryLabel, lp(top = 12))
        column.addView(primaryButton("Zapisz kopię do biblioteki") { saveCopy() }, lp(top = 8))
        column.addView(text("Oryginał zostaje bez zmian. Edycja działa w całości na telefonie.",
            12f, pal.muted), lp(top = 8))
        refreshSummary()
        setContentView(root)
    }

    private fun toolNames(): List<Pair<Int, String>> {
        val names = mutableListOf(0 to "Przycinanie", 1 to "Prędkość")
        if (hasVideo && hasAudio) names.add(2 to "Dźwięk MP3")
        if (hasVideo) { names.add(3 to "Kompresja"); names.add(4 to "Obrót i kadr") }
        if (hasAudio) names.add(5 to "Głośność")
        return names
    }

    private fun refreshToolChips() {
        toolChips.removeAllViews()
        toolNames().forEach { (index, label) ->
            toolChips.addView(chip(label, tool == index) {
                tool = index; refreshToolChips(); refreshToolPanel()
            }, lpWrap(right = 7))
        }
    }

    private fun refreshToolPanel() {
        toolPanel.removeAllViews()
        when (tool) {
            0 -> buildTrimPanel()
            1 -> {
                toolPanel.addView(text("Prędkość odtwarzania (z dźwiękiem)", 15f, pal.text, bold = true))
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                EditorLogic.SPEEDS.forEach { s ->
                    row.addView(chip(speedLabel(s), speed == s) {
                        speed = s; refreshToolPanel(); refreshSummary()
                    }, lpWrap(right = 7, top = 10))
                }
                val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
                hs.addView(row); toolPanel.addView(hs)
            }
            2 -> {
                toolPanel.addView(text("Wyciągnięcie dźwięku", 15f, pal.text, bold = true))
                toolPanel.addView(text("Zapisze sam dźwięk filmu jako plik MP3 w bibliotece. " +
                    "Możesz połączyć z przycinaniem i prędkością.", 13f, pal.muted), lp(top = 6))
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(chip("Film MP4", !extractMp3) { extractMp3 = false; refreshToolPanel(); refreshSummary() }, lpWrap(right = 7, top = 10))
                row.addView(chip("Tylko dźwięk MP3", extractMp3) { extractMp3 = true; refreshToolPanel(); refreshSummary() }, lpWrap(right = 7, top = 10))
                toolPanel.addView(row)
            }
            3 -> {
                toolPanel.addView(text("Kompresja — mniejszy plik", 15f, pal.text, bold = true))
                toolPanel.addView(text("Niższa rozdzielczość = mniejszy rozmiar, np. przed wysłaniem komuś filmu.", 13f, pal.muted), lp(top = 6))
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                EditorLogic.COMPRESS_HEIGHTS.forEach { h ->
                    val label = if (h == 0) "Bez kompresji" else "do ${h}p"
                    row.addView(chip(label, compressHeight == h) {
                        compressHeight = h; refreshToolPanel(); refreshSummary()
                    }, lpWrap(right = 7, top = 10))
                }
                val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
                hs.addView(row); toolPanel.addView(hs)
                if (compressHeight > 0) {
                    toolPanel.addView(text("Szacowany rozmiar kopii: ok. ${Logic.formatSize(EditorLogic.estimateBytes(settings()))}",
                        13f, pal.accent), lp(top = 10))
                }
            }
            4 -> {
                toolPanel.addView(text("Obrót", 15f, pal.text, bold = true))
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                listOf(0 to "0°", 90 to "90°", 180 to "180°", 270 to "270°").forEach { (deg, label) ->
                    row.addView(chip(label, rotateDeg == deg) {
                        rotateDeg = deg; refreshToolPanel(); refreshSummary()
                    }, lpWrap(right = 7, top = 10))
                }
                toolPanel.addView(row)
                toolPanel.addView(text("Kadrowanie do proporcji", 15f, pal.text, bold = true), lp(top = 14))
                toolPanel.addView(text("16:9 pod YouTube, 9:16 pod TikToka/Shorts, 1:1 kwadrat.", 13f, pal.muted), lp(top = 4))
                val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                CropRatio.values().forEach { c ->
                    row2.addView(chip(c.label, crop == c) {
                        crop = c; refreshToolPanel(); refreshSummary()
                    }, lpWrap(right = 7, top = 10))
                }
                toolPanel.addView(row2)
            }
            else -> {
                toolPanel.addView(text("Głośność kopii", 15f, pal.text, bold = true))
                val volLabel = text(volumeLabel(), 14f, pal.accent, bold = true)
                toolPanel.addView(volLabel, lp(top = 6))
                val seek = SeekBar(this).apply {
                    max = 200; progress = volumePercent
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                            volumePercent = p; volLabel.text = volumeLabel(); refreshSummary()
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) {}
                        override fun onStopTrackingTouch(sb: SeekBar?) {}
                    })
                }
                toolPanel.addView(seek, lp(top = 6))
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(chip("Wycisz", volumePercent == 0) {
                    volumePercent = 0; refreshToolPanel(); refreshSummary()
                }, lpWrap(right = 7, top = 8))
                row.addView(chip("100%", volumePercent == 100) {
                    volumePercent = 100; refreshToolPanel(); refreshSummary()
                }, lpWrap(right = 7, top = 8))
                row.addView(chip("150%", volumePercent == 150) {
                    volumePercent = 150; refreshToolPanel(); refreshSummary()
                }, lpWrap(right = 7, top = 8))
                toolPanel.addView(row)
            }
        }
    }

    private fun speedLabel(s: Double): String =
        (if (s == s.toLong().toDouble()) s.toLong().toString()
         else s.toString().replace('.', ',')) + "×"

    private fun volumeLabel(): String =
        if (volumePercent == 0) "Wyciszony (bez dźwięku)" else "Głośność: $volumePercent%"

    private fun buildTrimPanel() {
        toolPanel.addView(text("Przycinanie", 15f, pal.text, bold = true))
        trimLabel = text(trimText(), 13f, pal.muted)
        toolPanel.addView(trimLabel, lp(top = 4))

        val frames = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        startFrame = frameView(); endFrame = frameView()
        frames.addView(frameCell(startFrame, "Początek"), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        frames.addView(frameCell(endFrame, "Koniec"), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(6) })
        if (hasVideo) toolPanel.addView(frames, lp(top = 10))

        val max = durationMs.coerceAtLeast(1).toInt()
        toolPanel.addView(text("Początek fragmentu", 13f, pal.muted), lp(top = 10))
        startSeek = SeekBar(this).apply {
            this.max = max; progress = startMs.toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    startMs = p.toLong().coerceAtMost(endMs - EditorLogic.MIN_CLIP_MS).coerceAtLeast(0)
                    trimLabel.text = trimText(); refreshSummary()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    startSeek.progress = startMs.toInt()
                    videoView.seekTo(startMs.toInt())
                    loadFrame(startMs, startFrame)
                }
            })
        }
        toolPanel.addView(startSeek)
        toolPanel.addView(text("Koniec fragmentu", 13f, pal.muted), lp(top = 6))
        endSeek = SeekBar(this).apply {
            this.max = max; progress = endMs.toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    endMs = p.toLong().coerceAtLeast(startMs + EditorLogic.MIN_CLIP_MS).coerceAtMost(durationMs)
                    trimLabel.text = trimText(); refreshSummary()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    endSeek.progress = endMs.toInt()
                    videoView.seekTo((endMs - 300).coerceAtLeast(0).toInt())
                    loadFrame(endMs - 300, endFrame)
                }
            })
        }
        toolPanel.addView(endSeek)
        toolPanel.addView(ghostButton("Resetuj przycinanie (cały film)") {
            startMs = 0; endMs = durationMs
            refreshToolPanel(); refreshSummary()
        }, lp(top = 8))
        if (hasVideo) { loadFrame(startMs, startFrame); loadFrame((endMs - 300).coerceAtLeast(0), endFrame) }
    }

    private fun frameView(): ImageView = ImageView(this).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = rounded(Color.BLACK, 12, pal.stroke)
        clipToOutline = true
    }

    private fun frameCell(image: ImageView, label: String): LinearLayout {
        val cell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        cell.addView(image, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(74)))
        cell.addView(text(label, 12f, pal.muted).apply { gravity = Gravity.CENTER }, lp(top = 4))
        return cell
    }

    private fun loadFrame(atMs: Long, into: ImageView) {
        val path = item?.path ?: return
        io.execute {
            val bmp: Bitmap? = try {
                val r = MediaMetadataRetriever()
                r.setDataSource(path)
                val b = r.getFrameAtTime(atMs.coerceAtLeast(0) * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                runCatching { r.release() }
                b
            } catch (e: Exception) { null }
            if (bmp != null) runOnUiThread { into.setImageBitmap(bmp) }
        }
    }

    private fun trimText(): String =
        "Fragment: ${Logic.formatDuration(startMs.coerceAtLeast(1))} – ${Logic.formatDuration(endMs)}" +
            " (długość ${Logic.formatDuration((endMs - startMs).coerceAtLeast(1))})"

    private fun refreshSummary() {
        val s = settings()
        val parts = mutableListOf<String>()
        if (s.isTrimmed) parts.add("przycięcie do ${Logic.formatDuration(s.trimmedMs.coerceAtLeast(1))}")
        if (speed != 1.0) parts.add("prędkość ${speedLabel(speed)}")
        if (extractMp3) parts.add("sam dźwięk MP3")
        if (compressHeight > 0) parts.add("kompresja do ${compressHeight}p")
        if (rotateDeg != 0) parts.add("obrót $rotateDeg°")
        if (crop != CropRatio.ORIGINAL) parts.add("kadr ${crop.label}")
        if (volumePercent != 100) parts.add(if (volumePercent == 0) "wyciszenie" else "głośność $volumePercent%")
        summaryLabel.text = if (parts.isEmpty())
            "Wybierz narzędzie powyżej i ustaw zmiany, potem zapisz kopię."
        else "Kopia: " + parts.joinToString(", ") +
            " • czas ok. ${Logic.formatDuration(s.outputMs.coerceAtLeast(1))}" +
            " • rozmiar ok. ${Logic.formatSize(EditorLogic.estimateBytes(s))}"
    }

    private fun refreshPlayBtn() {
        if (::playBtn.isInitialized)
            playBtn.text = if (videoView.isPlaying) "⏸ Pauza" else "▶ Odtwórz"
    }

    private fun togglePlay() {
        if (videoView.isPlaying) { videoView.pause(); playingFragment = false }
        else videoView.start()
        refreshPlayBtn()
    }

    private fun playFragment() {
        videoView.seekTo(startMs.toInt())
        videoView.start()
        playingFragment = true
        refreshPlayBtn()
    }

    private fun saveCopy() {
        val it = item ?: return
        val s = settings()
        EditorLogic.validate(s)?.let { toast(it); return }
        if (!s.hasChanges) {
            toast("Nie wybrano żadnych zmian — ustaw np. przycinanie albo prędkość.")
            return
        }
        videoView.pause(); playingFragment = false; refreshPlayBtn()
        cancelled = false

        val progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progress = 0
        }
        val progressLabel = text("Przygotowywanie edycji…", 14f, pal.muted)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(8))
            addView(progressLabel)
            addView(progressBar, lp(top = 12))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Zapisywanie kopii")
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
                if (!Engine.ensureReady(this)) throw IllegalStateException(
                    Engine.initError ?: "Silnik edycji nie jest gotowy.")
                val format = EditorLogic.outputFormat(s)
                val baseTitle = it.title + EditorLogic.outputSuffix(s)
                val existing = store.mediaDir.list()?.toSet() ?: emptySet()
                val fileName = Logic.uniqueFileName(Logic.sanitizeFileName(baseTitle), format, existing)
                outFile = File(store.mediaDir, fileName)
                val args = EditorLogic.buildArgs(it.path, outFile.absolutePath, s)
                runFfmpeg(args, s.outputMs) { percent ->
                    runOnUiThread {
                        progressBar.progress = percent
                        progressLabel.text = "Przetwarzanie… $percent%"
                    }
                }
                if (cancelled) throw InterruptedException("anulowano")
                if (!outFile.exists() || outFile.length() == 0L)
                    throw IllegalStateException("Plik wynikowy jest pusty.")
                val thumb = File(store.thumbsDir, outFile.nameWithoutExtension + ".jpg")
                val outDuration = Engine.extractLocalMetadata(outFile, thumb)
                store.insertMedia(
                    title = baseTitle, file = outFile,
                    thumb = if (thumb.exists() && thumb.length() > 0) thumb else null,
                    platform = "Edytor", sourceUrl = it.sourceUrl,
                    format = format, durationMs = if (outDuration > 0) outDuration else s.outputMs
                )
                runOnUiThread {
                    dialog.dismiss()
                    toast("Zapisano kopię w bibliotece: $baseTitle")
                    finish()
                }
            } catch (e: Exception) {
                outFile?.let { f -> runCatching { f.delete() } }
                runOnUiThread {
                    dialog.dismiss()
                    toast(if (cancelled) "Edycja anulowana. Oryginał bez zmian."
                          else EditorLogic.friendlyFfmpegError(e.message))
                }
            }
        }
    }

    /** Uruchamia binarkę ffmpeg z silnika yt-dlp; postęp z linii -progress. */
    private fun runFfmpeg(args: List<String>, totalMs: Long, onProgress: (Int) -> Unit) {
        val nativeDir = applicationInfo.nativeLibraryDir
        val ffmpeg = File(nativeDir, "libffmpeg.so")
        if (!ffmpeg.exists()) throw IllegalStateException("Brak silnika ffmpeg w aplikacji.")
        val libDir = File(noBackupFilesDir, "youtubedl-android/packages/ffmpeg/usr/lib")
        val pb = ProcessBuilder(listOf(ffmpeg.absolutePath) + args)
        pb.redirectErrorStream(true)
        val env = pb.environment()
        env["LD_LIBRARY_PATH"] = listOf(libDir.absolutePath, nativeDir).joinToString(":")
        val proc = pb.start()
        process = proc
        val tail = StringBuilder()
        proc.inputStream.bufferedReader().useLines { lines ->
            for (line in lines) {
                EditorLogic.parseProgressPercent(line, totalMs)?.let(onProgress)
                if (line.isNotBlank() && !line.startsWith("frame=") &&
                    !line.startsWith("out_time") && !line.startsWith("progress=")) {
                    tail.append(line).append('\n')
                    if (tail.length > 4000) tail.delete(0, tail.length - 4000)
                }
            }
        }
        val code = proc.waitFor()
        process = null
        if (cancelled) throw InterruptedException("anulowano")
        if (code != 0) throw IllegalStateException(tail.toString().ifBlank { "ffmpeg zakończył się błędem $code" })
    }
}
