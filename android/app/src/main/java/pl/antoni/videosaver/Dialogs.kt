package pl.antoni.videosaver

import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.animation.AnimationSet
import android.view.animation.DecelerateInterpolator
import android.view.animation.ScaleAnimation
import android.view.animation.TranslateAnimation
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView

/**
 * Wspólny, profesjonalny styl wyskakujących okienek VideoSaver (v1.2.1).
 *
 * Zastępuje domyślne szare AlertDialogi Androida: ciemna/jasna karta zgodna
 * z motywem aplikacji, zaokrąglenia 26 dp, gradientowy kafelek z ikoną,
 * przyciski jako pełne pigułki jeden pod drugim (główna akcja gradientem
 * akcentu, drugorzędne ciemne z ramką, „Anuluj” dyskretny), listy wyboru
 * jako karty i animacja wejścia. API celowo podobne do AlertDialog.Builder,
 * żeby wszystkie dotychczasowe wywołania działały bez zmian logiki.
 */
class VsDialog private constructor(
    private val dialog: Dialog,
    private val buttons: Map<Int, TextView>
) : DialogInterface {

    val window: Window? get() = dialog.window

    fun show() = dialog.show()
    override fun dismiss() = dialog.dismiss()
    override fun cancel() = dialog.cancel()
    fun getButton(which: Int): TextView? = buttons[which]

    companion object {
        const val BUTTON_POSITIVE = DialogInterface.BUTTON_POSITIVE
        const val BUTTON_NEGATIVE = DialogInterface.BUTTON_NEGATIVE
        const val BUTTON_NEUTRAL = DialogInterface.BUTTON_NEUTRAL
    }

    class Builder(private val context: Context) {
        private var title: CharSequence? = null
        private var message: CharSequence? = null
        private var view: View? = null
        private var items: Array<out CharSequence>? = null
        private var itemsListener: ((DialogInterface, Int) -> Unit)? = null
        private var singleChecked = -1
        private var multiChecked: BooleanArray? = null
        private var multiListener: ((DialogInterface, Int, Boolean) -> Unit)? = null
        private var cancelable = true
        private val buttonLabels = mutableMapOf<Int, CharSequence>()
        private val buttonListeners = mutableMapOf<Int, ((DialogInterface, Int) -> Unit)?>()

        fun setTitle(t: CharSequence?): Builder = apply { title = t }
        fun setMessage(m: CharSequence?): Builder = apply { message = m }
        fun setView(v: View?): Builder = apply { view = v }
        fun setCancelable(c: Boolean): Builder = apply { cancelable = c }

        fun setItems(
            items: Array<out CharSequence>,
            listener: ((DialogInterface, Int) -> Unit)?
        ): Builder = apply { this.items = items; itemsListener = listener }

        fun setSingleChoiceItems(
            items: Array<out CharSequence>,
            checkedItem: Int,
            listener: ((DialogInterface, Int) -> Unit)?
        ): Builder = apply {
            this.items = items; singleChecked = checkedItem; itemsListener = listener
        }

        fun setMultiChoiceItems(
            items: Array<out CharSequence>,
            checkedItems: BooleanArray?,
            listener: ((DialogInterface, Int, Boolean) -> Unit)?
        ): Builder = apply {
            this.items = items; multiChecked = checkedItems; multiListener = listener
        }

        fun setPositiveButton(
            label: CharSequence,
            listener: ((DialogInterface, Int) -> Unit)?
        ): Builder = apply {
            buttonLabels[BUTTON_POSITIVE] = label; buttonListeners[BUTTON_POSITIVE] = listener
        }

        fun setNegativeButton(
            label: CharSequence,
            listener: ((DialogInterface, Int) -> Unit)?
        ): Builder = apply {
            buttonLabels[BUTTON_NEGATIVE] = label; buttonListeners[BUTTON_NEGATIVE] = listener
        }

        fun setNeutralButton(
            label: CharSequence,
            listener: ((DialogInterface, Int) -> Unit)?
        ): Builder = apply {
            buttonLabels[BUTTON_NEUTRAL] = label; buttonListeners[BUTTON_NEUTRAL] = listener
        }

        fun show(): VsDialog = create().also { it.show() }

        fun create(): VsDialog {
            val pal = UiPrefs.effectivePalette(context, Prefs(context), UiPrefs(context))
            val density = context.resources.displayMetrics.density
            fun dp(v: Int): Int = (v * density).toInt()
            fun rounded(color: Int, radiusDp: Int, strokeColor: Int? = null) =
                GradientDrawable().apply {
                    setColor(color); cornerRadius = dp(radiusDp).toFloat()
                    if (strokeColor != null) setStroke(dp(1), strokeColor)
                }
            fun gradient(c1: Int, c2: Int, radiusDp: Int) =
                GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(c1, c2)).apply {
                    cornerRadius = dp(radiusDp).toFloat()
                }
            fun ripple(bg: GradientDrawable) =
                RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF), bg, null)
            fun text(s: String, size: Float, color: Int, bold: Boolean = false) =
                TextView(context).apply {
                    text = s; textSize = size; setTextColor(color)
                    if (bold) setTypeface(typeface, Typeface.BOLD)
                    setLineSpacing(0f, 1.18f)
                }
            fun lp(top: Int = 0) = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(top) }

            val dialog = Dialog(context)
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            val buttons = mutableMapOf<Int, TextView>()
            lateinit var vsDialog: VsDialog

            val titleText = title?.toString().orEmpty()
            val loading = titleText.endsWith("…") || titleText.startsWith("Sprawdzam") ||
                titleText.startsWith("Zapisywanie") || titleText.startsWith("Pobieram")

            // --- karta dialogu ---
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR, intArrayOf(pal.surface, pal.card)
                ).apply {
                    cornerRadius = dp(26).toFloat()
                    setStroke(dp(1), pal.stroke)
                }
                setPadding(dp(20), dp(18), dp(20), dp(18))
                elevation = dp(12).toFloat()
            }

            // --- nagłówek: gradientowy kafelek z ikoną + tytuł ---
            if (titleText.isNotBlank()) {
                val header = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val tile = FrameLayout(context).apply {
                    background = gradient(pal.accent, pal.accent2, 15)
                    layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
                }
                if (loading) {
                    tile.addView(ProgressBar(context).apply {
                        isIndeterminate = true
                        indeterminateTintList =
                            android.content.res.ColorStateList.valueOf(Color.WHITE)
                        layoutParams = FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER)
                    })
                } else {
                    tile.addView(text(iconFor(titleText), 21f, Color.WHITE, bold = true).apply {
                        gravity = Gravity.CENTER
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    })
                }
                header.addView(tile)
                header.addView(
                    text(titleText, 19f, pal.text, bold = true),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        leftMargin = dp(13)
                    }
                )
                card.addView(header)
            }

            // --- treść ---
            val msg = message?.toString()
            if (!msg.isNullOrBlank()) {
                card.addView(text(msg, 14.5f, pal.muted), lp(top = if (titleText.isBlank()) 0 else 13))
            }

            // --- widok własny (formularze, lista playlisty, PIN) ---
            view?.let { custom ->
                (custom.parent as? ViewGroup)?.removeView(custom)
                card.addView(custom, lp(top = if (titleText.isBlank() && msg.isNullOrBlank()) 0 else 6))
            }

            // --- lista wyboru jako karty ---
            val listItems = items
            if (listItems != null) {
                val listBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                listItems.forEachIndexed { index, label ->
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = ripple(rounded(pal.surface, 15, pal.stroke))
                        setPadding(dp(14), dp(12), dp(12), dp(12))
                        isClickable = true; isFocusable = true
                    }
                    when {
                        multiChecked != null -> {
                            val cb = CheckBox(context).apply {
                                isChecked = multiChecked!!.getOrElse(index) { false }
                                buttonTintList =
                                    android.content.res.ColorStateList.valueOf(pal.accent)
                                setOnCheckedChangeListener { _, checked ->
                                    multiChecked!![index] = checked
                                    multiListener?.invoke(vsDialog, index, checked)
                                }
                            }
                            row.addView(cb)
                            row.setOnClickListener { cb.isChecked = !cb.isChecked }
                        }
                        singleChecked >= 0 -> {
                            val ring = FrameLayout(context).apply {
                                background = rounded(Color.TRANSPARENT, 999, pal.muted)
                                layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
                            }
                            if (index == singleChecked) {
                                ring.background = rounded(Color.TRANSPARENT, 999, pal.accent)
                                ring.addView(View(context).apply {
                                    background = gradient(pal.accent, pal.accent2, 999)
                                    layoutParams =
                                        FrameLayout.LayoutParams(dp(12), dp(12), Gravity.CENTER)
                                })
                            }
                            row.addView(ring)
                            row.setOnClickListener { itemsListener?.invoke(vsDialog, index) }
                        }
                        else -> row.setOnClickListener {
                            itemsListener?.invoke(vsDialog, index)
                            vsDialog.dismiss()
                        }
                    }
                    row.addView(
                        text(label.toString(), 15f, pal.text, bold = index == singleChecked),
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            leftMargin = dp(10)
                        }
                    )
                    if (multiChecked == null && singleChecked < 0) {
                        row.addView(text("›", 20f, pal.muted, bold = true))
                    }
                    listBox.addView(row, lp(top = if (index == 0) 0 else 8))
                }
                val maxListHeight = (context.resources.displayMetrics.heightPixels * 0.52f).toInt()
                val scroll = ScrollView(context).apply {
                    isVerticalScrollBarEnabled = false
                    addView(listBox)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }
                // ogranicz wysokość listy, żeby dialog nie zajmował całego ekranu
                scroll.post {
                    if (scroll.height > maxListHeight) {
                        scroll.layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, maxListHeight
                        )
                    }
                }
                card.addView(scroll, lp(top = 14))
            }

            // --- przyciski: pełne pigułki jeden pod drugim ---
            val order = listOf(BUTTON_POSITIVE, BUTTON_NEUTRAL, BUTTON_NEGATIVE)
            var firstButton = true
            for (which in order) {
                val label = buttonLabels[which]?.toString() ?: continue
                val isCancel = which == BUTTON_NEGATIVE &&
                    (label.equals("Anuluj", ignoreCase = true) ||
                        label.equals("Ignoruj", ignoreCase = true))
                val btn = when {
                    which == BUTTON_POSITIVE -> text(label, 15.5f, Color.WHITE, bold = true).apply {
                        background = ripple(gradient(pal.accent, pal.accent2, 999))
                        setPadding(dp(18), dp(14), dp(18), dp(14))
                    }
                    isCancel -> text(label, 14.5f, pal.muted, bold = true).apply {
                        background = ripple(rounded(Color.TRANSPARENT, 999))
                        setPadding(dp(18), dp(10), dp(18), dp(6))
                    }
                    else -> text(label, 15f, pal.text, bold = true).apply {
                        background = ripple(rounded(pal.surface, 999, pal.stroke))
                        setPadding(dp(18), dp(13), dp(18), dp(13))
                    }
                }
                btn.gravity = Gravity.CENTER
                btn.isClickable = true; btn.isFocusable = true
                btn.setOnClickListener {
                    if (btn.isEnabled) {
                        buttonListeners[which]?.invoke(vsDialog, which)
                        vsDialog.dismiss()
                    }
                }
                // wyszarzanie przy wyłączonym przycisku (np. „Pobierz zaznaczone (0)”)
                btn.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) {}
                    override fun onViewDetachedFromWindow(v: View) {}
                })
                buttons[which] = btn
                card.addView(btn, lp(top = if (firstButton) 18 else 9))
                firstButton = false
            }

            // --- okno ---
            val screenW = context.resources.displayMetrics.widthPixels
            val width = minOf((screenW * 0.92f).toInt(), dp(430))
            val root = FrameLayout(context).apply {
                setPadding(dp(4), dp(4), dp(4), dp(4))
                addView(
                    card,
                    FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
                )
            }
            dialog.setContentView(root)
            dialog.setCancelable(cancelable)
            dialog.setCanceledOnTouchOutside(cancelable)
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setLayout(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                setGravity(Gravity.CENTER)
                setDimAmount(0.62f)
            }
            vsDialog = VsDialog(dialog, buttons)

            // animacja wejścia: lekki zoom + uniesienie + fade
            dialog.setOnShowListener {
                val set = AnimationSet(true).apply {
                    interpolator = DecelerateInterpolator()
                    duration = 230
                    addAnimation(ScaleAnimation(
                        0.92f, 1f, 0.92f, 1f,
                        android.view.animation.Animation.RELATIVE_TO_SELF, 0.5f,
                        android.view.animation.Animation.RELATIVE_TO_SELF, 0.5f
                    ))
                    addAnimation(TranslateAnimation(0f, 0f, dp(26).toFloat(), 0f))
                    addAnimation(android.view.animation.AlphaAnimation(0f, 1f))
                }
                card.startAnimation(set)
            }
            return vsDialog
        }

        /** Ikona kafelka dobierana do tematu dialogu. */
        private fun iconFor(title: String): String {
            val t = title.lowercase()
            return when {
                "playlista" in t || "playlist" in t -> "☰"
                "usuń" in t || "usun" in t || "kasuj" in t || "wyczyść" in t -> "🗑"
                "pin" in t || "blokada" in t || "odblokuj" in t || "ukryt" in t -> "🔒"
                "błąd" in t || "nie udało" in t || "nieprawidł" in t -> "⚠"
                "napis" in t -> "CC"
                "folder" in t || "kolekcj" in t -> "📁"
                "sortuj" in t -> "⇅"
                "jakość" in t || "format" in t || "rozdzielczość" in t -> "🎬"
                "motyw" in t || "kolor" in t || "ikona" in t -> "🎨"
                "reklam" in t -> "♥"
                "schowk" in t || "link" in t -> "🔗"
                "harmonogram" in t || "godzin" in t -> "🕐"
                "wi-fi" in t || "wifi" in t || "udostępn" in t -> "📡"
                "kopia" in t || "backup" in t -> "💾"
                "pomoc" in t -> "?"
                "informacje" in t || "o aplikacji" in t -> "i"
                "prędkość" in t || "odtwarzania" in t -> "⏩"
                "kolejka" in t -> "☰"
                "duplikat" in t || "już pobrane" in t -> "⧉"
                "tag" in t -> "#"
                else -> "▶"
            }
        }
    }
}
