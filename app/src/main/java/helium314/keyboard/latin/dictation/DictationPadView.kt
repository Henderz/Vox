// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.UnderlineSpan
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.doOnNextLayout
import androidx.core.view.isVisible
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import kotlin.math.log10

/** What the pad displays. */
internal class PadContent(
    @StringRes val state: Int,
    @DrawableRes val stateIcon: Int,
    val parts: List<DictationDraft.Part>,
    val isListening: Boolean,
    @StringRes val mainAction: Int, // pause, resume or retry
    @StringRes val clearAction: Int, // clear, undo or put back
    val canInsert: Boolean,
    val asHeard: Boolean?, // null if there is no difference
)

internal interface PadListener {
    fun onPauseOrResume()
    fun onNewLine()
    fun onClearOrUndo()
    fun onDeleteWord()
    fun onAsHeard()
    fun onInsert(close: Boolean)
    fun onClose()
    fun onButtonTouched(view: View)
}

/** Displays the draft and its controls in place of the keyboard. Has no state of its own, except for scrolling. */
class DictationPadView(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {
    private val state by lazy { findViewById<TextView>(R.id.dictation_state) }
    private val stateIcon by lazy { findViewById<ImageView>(R.id.dictation_state_icon) }
    private val level by lazy { findViewById<SoundLevelView>(R.id.dictation_level) }
    private val scroll by lazy { findViewById<ScrollView>(R.id.dictation_scroll) }
    private val text by lazy { findViewById<TextView>(R.id.dictation_text) }
    private val pause by lazy { findViewById<TextView>(R.id.dictation_pause) }
    private val newLine by lazy { findViewById<TextView>(R.id.dictation_new_line) }
    private val clear by lazy { findViewById<TextView>(R.id.dictation_clear) }
    private val delete by lazy { findViewById<TextView>(R.id.dictation_delete) }
    private val insert by lazy { findViewById<TextView>(R.id.dictation_insert) }
    private val insertClose by lazy { findViewById<TextView>(R.id.dictation_insert_close) }
    private val asHeard by lazy { findViewById<TextView>(R.id.dictation_as_heard) }
    private val close by lazy { findViewById<ImageButton>(R.id.dictation_close) }

    private var textColor = 0
    private var changingTextColor = 0
    private var activeBackground = 0
    private var activeTextColor = 0
    private var content: PadContent? = null
    private var displayedText = ""
    private var showLabels = true
    private var scrollsToEnd = false
    private var listener: PadListener? = null
    internal var textSizeSteps = TextSizeSteps()

    private val repeatDelete = object : Runnable {
        override fun run() {
            listener?.onDeleteWord()
            postDelayed(this, WORD_REPEAT_MS)
        }
    }

    // The parent is as high as its highest child, which has to be the keyboard. Then it measures again with this height.
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        else setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), 0)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        post {
            showLabels = pause.width > resources.displayMetrics.density * MIN_LABEL_WIDTH_DP * resources.configuration.fontScale
            content?.let(::display)
        }
    }

    @SuppressLint("ClickableViewAccessibility") // the delete button also handles normal clicks
    internal fun init(listener: PadListener) {
        this.listener = listener
        val colors = Settings.getValues().mColors
        textColor = ColorUtils.setAlphaComponent(colors.get(ColorType.KEY_TEXT), 255)
        // opaque, because the keyboard is still there
        val background = ColorUtils.setAlphaComponent(colors.get(ColorType.MAIN_BACKGROUND), 255)
        setBackgroundColor(background)
        changingTextColor = ColorUtils.blendARGB(textColor, background, 0.35f)
        text.setTextColor(textColor)
        text.setHintTextColor(changingTextColor)
        state.setTextColor(textColor)
        stateIcon.imageTintList = ColorStateList.valueOf(textColor)
        close.imageTintList = ColorStateList.valueOf(textColor)
        level.setColor(textColor)
        for (button in listOf(pause, newLine, clear, delete))
            styleButton(button, colors.get(ColorType.FUNCTIONAL_KEY_BACKGROUND), textColor)
        val insertBackground = ColorUtils.setAlphaComponent(colors.get(ColorType.ACTION_KEY_BACKGROUND), 255)
        // the icon color of some themes is hard to read for text
        val insertTextColor = listOf(colors.get(ColorType.ACTION_KEY_ICON), textColor, Color.BLACK, Color.WHITE)
            .map { ColorUtils.setAlphaComponent(it, 255) }
            .let { all -> all.firstOrNull { ColorUtils.calculateContrast(it, insertBackground) >= 4.5 } ?: all.first() }
        for (button in listOf(insert, insertClose))
            styleButton(button, insertBackground, insertTextColor)

        styleButton(asHeard, colors.get(ColorType.FUNCTIONAL_KEY_BACKGROUND), textColor)
        activeBackground = insertBackground
        activeTextColor = insertTextColor

        asHeard.setOnClickListener { listener.onAsHeard() }
        pause.setOnClickListener { listener.onPauseOrResume() }
        newLine.setOnClickListener { listener.onNewLine() }
        clear.setOnClickListener { listener.onClearOrUndo() }
        insert.setOnClickListener { listener.onInsert(false) }
        insertClose.setOnClickListener { listener.onInsert(true) }
        close.setOnClickListener { listener.onClose() }
        delete.setOnClickListener { listener.onDeleteWord() } // used by accessibility services
        delete.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.isPressed = true
                    listener.onButtonTouched(view)
                    listener.onDeleteWord()
                    postDelayed(repeatDelete, Settings.getValues().mKeyLongpressTimeout.toLong())
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.isPressed = false
                    removeCallbacks(repeatDelete)
                }
            }
            true
        }
        for (button in listOf(pause, newLine, clear, insert, insertClose, asHeard, close)) button.setOnTouchListener { view, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) listener.onButtonTouched(view)
            false
        }
        setLabel(newLine, R.string.dictation_new_line, R.drawable.ic_dictation_new_line)
        setLabel(delete, R.string.dictation_delete_word, R.drawable.ic_dictation_delete)
        insert.setText(R.string.dictation_insert)
        insertClose.setText(R.string.dictation_insert_close)
    }

    private fun styleButton(button: TextView, background: Int, foreground: Int) {
        val shape = GradientDrawable().apply {
            setColor(background)
            cornerRadius = resources.displayMetrics.density * 8
        }
        button.background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(foreground, 60)), shape, null)
        button.setTextColor(foreground)
        button.accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Button::class.java.name
            }
        }
    }

    private fun setLabel(button: TextView, @StringRes label: Int, @DrawableRes icon: Int) {
        val name = context.getString(label)
        button.contentDescription = name
        button.text = if (showLabels) name else ""
        val drawable = ContextCompat.getDrawable(context, icon)?.mutate() ?: return
        val size = (resources.displayMetrics.density * 20).toInt()
        drawable.setTint(button.currentTextColor)
        drawable.setBounds(0, 0, size, size)
        if (showLabels) {
            button.setCompoundDrawables(null, drawable, null, null)
            button.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11f) // little space, the description is for larger fonts
            button.setPadding(0, size / 10, 0, 0)
        } else {
            button.setCompoundDrawables(null, drawable, null, null)
            button.setPadding(0, size / 2, 0, 0)
        }
    }

    internal fun display(new: PadContent) {
        content = new
        // setting the same text again would make accessibility services repeat it
        val stateText = context.getString(new.state)
        if (state.text.toString() != stateText) state.text = stateText
        stateIcon.setImageResource(new.stateIcon)
        level.isVisible = new.isListening
        setLabel(pause, new.mainAction, if (new.mainAction == R.string.dictation_pause) R.drawable.ic_dictation_pause
            else R.drawable.sym_keyboard_voice_rounded)
        setLabel(clear, new.clearAction, if (new.clearAction == R.string.dictation_clear) R.drawable.ic_bin_rounded
            else R.drawable.ic_undo_rounded)
        setLabel(newLine, R.string.dictation_new_line, R.drawable.ic_dictation_new_line)
        setLabel(delete, R.string.dictation_delete_word, R.drawable.ic_dictation_delete)
        for (button in listOf(insert, insertClose)) {
            button.isEnabled = new.canInsert
            button.alpha = if (new.canInsert) 1f else 0.5f
        }
        asHeard.isVisible = new.asHeard != null
        if (new.asHeard != null && asHeard.isSelected != new.asHeard) {
            asHeard.isSelected = new.asHeard // also announced by accessibility services
            if (new.asHeard) styleButton(asHeard, activeBackground, activeTextColor)
            else styleButton(asHeard, Settings.getValues().mColors.get(ColorType.FUNCTIONAL_KEY_BACKGROUND), textColor)
            // not only the color shows that it's active
            asHeard.setText(if (new.asHeard) R.string.dictation_as_heard_on else R.string.dictation_as_heard)
        }
        displayText(new.parts)
    }

    private fun displayText(parts: List<DictationDraft.Part>) {
        val builder = SpannableStringBuilder()
        for (part in parts) {
            val start = builder.length
            builder.append(part.text)
            if (!part.changing) continue
            builder.setSpan(ForegroundColorSpan(changingTextColor), start, builder.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            builder.setSpan(UnderlineSpan(), start, builder.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val changed = builder.toString() != displayedText
        displayedText = builder.toString()
        text.text = builder
        if (scroll.width > 0 && scroll.height > 0) {
            val width = scroll.width - scroll.paddingLeft - scroll.paddingRight
            textSizeSteps.update { size ->
                text.setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
                text.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                text.measuredHeight <= scroll.height
            }
        }
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSteps.sizeSp)
        // stay where the user scrolled to, until there is new text
        if (changed) scrollsToEnd = true
        if (!scrollsToEnd || scroll.height == 0) return
        scrollsToEnd = false
        text.requestLayout() // may not happen otherwise if the height is the same
        text.doOnNextLayout { scroll.scrollTo(0, text.height) }
    }

    internal fun setLevel(value: Float) = level.setLevel(value)

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(repeatDelete)
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != VISIBLE) removeCallbacks(repeatDelete)
    }

    companion object {
        private const val WORD_REPEAT_MS = 150L // slower than for letters
        private const val MIN_LABEL_WIDTH_DP = 64
    }
}

/** A few bars that show how loud it is. */
class SoundLevelView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var level = 0f

    fun setColor(color: Int) {
        paint.color = color
        invalidate()
    }

    fun setLevel(amplitude: Float) {
        // from -60 to -20 dB, which is quiet room to loud speech
        val decibel = 20 * log10(amplitude.coerceAtLeast(0.00001f))
        level = ((decibel + 60) / 40).coerceIn(0f, 1f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val barWidth = width / (BARS * 2f - 1)
        val filled = (level * BARS + 0.5f).toInt()
        for (i in 0 until BARS) {
            paint.alpha = if (i < filled) 255 else 60
            val barHeight = height * (i + 2f) / (BARS + 1)
            canvas.drawRoundRect(i * 2 * barWidth, height - barHeight, (i * 2 + 1) * barWidth, height.toFloat(), barWidth / 3, barWidth / 3, paint)
        }
    }

    companion object {
        private const val BARS = 6
    }
}
