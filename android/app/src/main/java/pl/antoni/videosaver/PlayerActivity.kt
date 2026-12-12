package pl.antoni.videosaver

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import java.io.File

/** Własny odtwarzacz w aplikacji: pełny ekran, przewijanie, głośność, jasność, wznawianie. */
class PlayerActivity : Activity() {
    companion object { const val EXTRA_MEDIA_ID = "mediaId" }

    private lateinit var store: Store
    private var item: MediaItem? = null
    private lateinit var videoView: VideoView
    private lateinit var controls: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var playButton: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var timeLabel: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var controlsVisible = true
    private var seeking = false
    private var prepared = false
    private var landscape = false
    private var pal: Palette = PALETTES[0]

    private val hideRunnable = Runnable { setControlsVisible(false) }
    private val tickRunnable = object : Runnable {
        override fun run() {
            updateProgress()
            handler.postDelayed(this, 500)
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        pal = PALETTES[Prefs(this).theme.coerceIn(0, PALETTES.lastIndex)]
        val id = intent.getLongExtra(EXTRA_MEDIA_ID, -1L)
        item = store.mediaById(id)
        val media = item
        if (media == null || !File(media.path).exists()) {
            Toast.makeText(this, "Plik nie istnieje w bibliotece.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        buildUi(media)
        videoView.setVideoURI(Uri.fromFile(File(media.path)))
        videoView.setOnPreparedListener { mp ->
            prepared = true
            mp.isLooping = false
            val resume = media.lastPositionMs
            if (resume > 3000 && resume < videoView.duration - 5000) {
                videoView.seekTo(resume.toInt())
                Toast.makeText(this, "Wznowiono od ${Logic.formatDuration(resume)}", Toast.LENGTH_SHORT).show()
            }
            videoView.start()
            playButton.text = "❚❚"
            scheduleHide()
        }
        videoView.setOnCompletionListener {
            playButton.text = "▶"
            store.setLastPosition(media.id, 0)
            setControlsVisible(true)
        }
        videoView.setOnErrorListener { _, _, _ ->
            Toast.makeText(this, "Nie udało się odtworzyć tego pliku (format może nie być obsługiwany przez odtwarzacz).", Toast.LENGTH_LONG).show()
            true
        }
        handler.post(tickRunnable)
    }

    private fun buildUi(media: MediaItem) {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        videoView = VideoView(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER)
            setOnClickListener { setControlsVisible(!controlsVisible) }
        }
        root.addView(videoView)

        if (media.isAudio) {
            val cover = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = FrameLayout.LayoutParams(dp(240), dp(240), Gravity.CENTER)
                background = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(pal.accent, pal.accent2)
                ).apply { cornerRadius = dp(24).toFloat() }
            }
            cover.setOnClickListener { setControlsVisible(!controlsVisible) }
            media.thumbPath?.let { path ->
                BitmapFactory.decodeFile(path)?.let { cover.setImageBitmap(it) }
            }
            root.addView(cover)
            val note = TextView(this).apply {
                text = "♪"; textSize = 64f; setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                layoutParams = FrameLayout.LayoutParams(dp(240), dp(240), Gravity.CENTER)
            }
            if (media.thumbPath == null) root.addView(note)
        }

        // górny pasek: wstecz + tytuł (odsunięty od paska statusu)
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(36), dp(16), dp(12))
            setBackgroundColor(0x66000000)
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP)
        }
        val back = TextView(this).apply {
            text = "←"; textSize = 26f; setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(10), dp(6), dp(14), dp(6))
            isClickable = true; isFocusable = true
            setOnClickListener { finish() }
        }
        topBar.addView(back)
        topBar.addView(TextView(this).apply {
            text = media.title; textSize = 16f; setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD); maxLines = 2
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(topBar)

        // dolne kontrolki
        controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(26))
            setBackgroundColor(0x66000000)
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        }
        val seekRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        timeLabel = TextView(this).apply { text = "0:00 / 0:00"; textSize = 13f; setTextColor(Color.WHITE) }
        seekBar = SeekBar(this).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(pal.accent)
            thumbTintList = android.content.res.ColorStateList.valueOf(pal.accent)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser && prepared && videoView.duration > 0) {
                        val target = (videoView.duration.toLong() * progress / 1000).toInt()
                        timeLabel.text = "${Logic.formatDuration(target.toLong())} / ${Logic.formatDuration(videoView.duration.toLong())}"
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) { seeking = true; handler.removeCallbacks(hideRunnable) }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    seeking = false
                    if (prepared && videoView.duration > 0) {
                        videoView.seekTo((videoView.duration.toLong() * (sb?.progress ?: 0) / 1000).toInt())
                    }
                    scheduleHide()
                }
            })
        }
        seekRow.addView(seekBar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        seekRow.addView(timeLabel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(10) })
        controls.addView(seekRow)

        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        playButton = controlButton("▶") { togglePlay() }
        buttons.addView(playButton)
        buttons.addView(controlButton("−10 s") { seekBy(-10_000) })
        buttons.addView(controlButton("+10 s") { seekBy(10_000) })
        buttons.addView(controlButton("⛶ Pełny ekran") { toggleFullscreen() })
        controls.addView(buttons)

        controls.addView(sliderRow("Głośność", volumePercent()) { percent ->
            val am = getSystemService(AudioManager::class.java)
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, (max * percent / 100).coerceIn(0, max), 0)
        })
        controls.addView(sliderRow("Jasność", brightnessPercent()) { percent ->
            val attrs = window.attributes
            attrs.screenBrightness = (percent / 100f).coerceIn(0.02f, 1f)
            window.attributes = attrs
        })
        root.addView(controls)
        setContentView(root)
        applyImmersive()
    }

    private fun controlButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label; textSize = 16f; setTextColor(Color.WHITE)
        setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            setColor(pal.accent); cornerRadius = dp(999).toFloat()
        }
        setPadding(dp(18), dp(10), dp(18), dp(10))
        isClickable = true; isFocusable = true
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(10) }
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
                override fun onStartTrackingTouch(sb: SeekBar?) { handler.removeCallbacks(hideRunnable) }
                override fun onStopTrackingTouch(sb: SeekBar?) { scheduleHide() }
            })
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    private fun volumePercent(): Int {
        val am = getSystemService(AudioManager::class.java)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max
    }

    private fun brightnessPercent(): Int {
        val b = window.attributes.screenBrightness
        return if (b < 0) 60 else (b * 100).toInt().coerceIn(2, 100)
    }

    private fun togglePlay() {
        if (!prepared) return
        if (videoView.isPlaying) {
            videoView.pause(); playButton.text = "▶"; savePosition()
        } else {
            videoView.start(); playButton.text = "❚❚"
        }
    }

    private fun seekBy(deltaMs: Int) {
        if (!prepared) return
        val target = (videoView.currentPosition + deltaMs).coerceIn(0, videoView.duration.coerceAtLeast(0))
        videoView.seekTo(target)
    }

    private fun toggleFullscreen() {
        landscape = !landscape
        requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        applyImmersive()
    }

    private fun applyImmersive() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)
        }
    }

    private fun setControlsVisible(visible: Boolean) {
        controlsVisible = visible
        val v = if (visible) View.VISIBLE else View.GONE
        controls.visibility = v
        topBar.visibility = v
        if (visible) scheduleHide() else handler.removeCallbacks(hideRunnable)
    }

    private fun scheduleHide() {
        handler.removeCallbacks(hideRunnable)
        if (controlsVisible) handler.postDelayed(hideRunnable, 3500)
    }

    private fun updateProgress() {
        if (!prepared || seeking) return
        val duration = videoView.duration
        val position = videoView.currentPosition
        if (duration > 0) {
            seekBar.progress = (position.toLong() * 1000 / duration).toInt()
            timeLabel.text = "${Logic.formatDuration(position.toLong())} / ${Logic.formatDuration(duration.toLong())}"
        }
        if (videoView.isPlaying) playButton.text = "❚❚" else if (playButton.text == "❚❚") playButton.text = "▶"
    }

    private fun savePosition() {
        val media = item ?: return
        if (!prepared) return
        val pos = videoView.currentPosition.toLong()
        val duration = videoView.duration.toLong()
        store.setLastPosition(media.id, if (duration > 0 && pos > duration - 3000) 0 else pos)
    }

    override fun onPause() {
        super.onPause()
        savePosition()
        if (::videoView.isInitialized && videoView.isPlaying) videoView.pause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
