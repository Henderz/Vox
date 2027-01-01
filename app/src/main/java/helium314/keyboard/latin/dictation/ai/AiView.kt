// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation.ai

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.text.method.ScrollingMovementMethod
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnNextLayout
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import helium314.keyboard.latin.R
import helium314.keyboard.latin.dictation.DictationDraft
import helium314.keyboard.latin.dictation.PadStyle
import helium314.keyboard.latin.dictation.SoundLevelView
import helium314.keyboard.latin.dictation.setLabel
import helium314.keyboard.latin.dictation.setUsable
import helium314.keyboard.latin.dictation.styledText

/** What AI mode displays. */
internal class AiContent(
    /** Of the displayed version, 0 for the original. */
    val number: Int,
    val title: String,
    /** Where the version comes from. */
    val caption: String,
    val text: String,
    val scrollPosition: Int,
    val canGoBack: Boolean,
    val canGoForward: Boolean,
    val copiedMessage: String?,
    val status: String?,
    @StringRes val statusAction: Int?,
    val isWaiting: Boolean,
    val instruction: List<DictationDraft.Part>,
    val isListening: Boolean,
    val micState: String,
    val canSend: Boolean,
    val insertLabel: String,
)

/** Quick instructions, and what is sent for them. */
internal enum class QuickInstruction(val viewId: Int, val text: String) {
    FRIENDLIER(R.id.ai_friendlier, "Make it friendlier."),
    PROFESSIONAL(R.id.ai_professional, "Make it more professional."),
    CONFIDENT(R.id.ai_confident, "Make it more confident."),
    SHORTER(R.id.ai_shorter, "Make it shorter."),
}

internal interface AiListener {
    fun onTouched()
    fun onButtonTouched(view: View)
    fun onBack()
    fun onForward()
    fun onScrolled(position: Int)
    fun onClose()
    fun onAddCopied()
    fun onRemoveCopied()
    fun onStatusAction()
    fun onQuick(instruction: QuickInstruction)
    fun onSpeakOrPause()
    fun onDeleteWord()
    fun onRedo()
    fun onCancelInstruction()
    fun onSend()
    fun onInsert()
}

/**
 * Displays one version of the message and everything to change it. Only the text scrolls, the rest always stays visible.
 * Has no state of its own.
 */
class AiView(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {
    private val title by lazy { findViewById<TextView>(R.id.ai_version) }
    private val back by lazy { findViewById<ImageButton>(R.id.ai_back) }
    private val forward by lazy { findViewById<ImageButton>(R.id.ai_forward) }
    private val close by lazy { findViewById<ImageButton>(R.id.ai_close) }
    private val copied by lazy { findViewById<View>(R.id.ai_copied) }
    private val copiedText by lazy { findViewById<TextView>(R.id.ai_copied_text) }
    private val copiedRemove by lazy { findViewById<ImageButton>(R.id.ai_copied_remove) }
    private val scroll by lazy { findViewById<ScrollView>(R.id.ai_scroll) }
    private val caption by lazy { findViewById<TextView>(R.id.ai_caption) }
    private val text by lazy { findViewById<TextView>(R.id.ai_text) }
    private val statusRow by lazy { findViewById<View>(R.id.ai_status_row) }
    private val progress by lazy { findViewById<ProgressBar>(R.id.ai_progress) }
    private val status by lazy { findViewById<TextView>(R.id.ai_status) }
    private val statusAction by lazy { findViewById<TextView>(R.id.ai_status_action) }
    private val micState by lazy { findViewById<TextView>(R.id.ai_mic_state) }
    private val level by lazy { findViewById<SoundLevelView>(R.id.ai_level) }
    private val instruction by lazy { findViewById<TextView>(R.id.ai_instruction) }
    private val mic by lazy { findViewById<TextView>(R.id.ai_mic) }
    private val delete by lazy { findViewById<TextView>(R.id.ai_delete) }
    private val redo by lazy { findViewById<TextView>(R.id.ai_redo) }
    private val cancel by lazy { findViewById<TextView>(R.id.ai_cancel) }
    private val send by lazy { findViewById<TextView>(R.id.ai_send) }
    private val addCopied by lazy { findViewById<TextView>(R.id.ai_add_copied) }
    private val insert by lazy { findViewById<TextView>(R.id.ai_insert) }
    private val quick by lazy { QuickInstruction.entries.map { it to findViewById<TextView>(it.viewId) } }

    private var listener: AiListener? = null
    private var style: PadStyle? = null
    private var displayedNumber = -1
    private var displayedText: String? = null
    // while the text changes, the system also scrolls
    private var isRestoringScroll = false

    @SuppressLint("ClickableViewAccessibility") // only for vibration
    internal fun init(listener: AiListener) {
        this.listener = listener
        val style = PadStyle()
        this.style = style
        setBackgroundColor(style.background)
        for (view in listOf(title, copiedText, text, status, instruction)) view.setTextColor(style.text)
        for (view in listOf(caption, micState)) view.setTextColor(style.changingText)
        instruction.setHintTextColor(style.changingText)
        level.setColor(style.text)
        val tint = ColorStateList.valueOf(style.text)
        progress.indeterminateTintList = tint
        val icons = listOf(back, forward, close, copiedRemove)
        icons.forEach { it.imageTintList = tint }
        val buttons = quick.map { it.second } + listOf(mic, delete, redo, cancel, addCopied, statusAction)
        buttons.forEach(style::button)
        listOf(send, insert).forEach(style::mainButton)
        listOf(instruction, copiedText).forEach { it.movementMethod = ScrollingMovementMethod() }

        back.setOnClickListener { listener.onBack() }
        forward.setOnClickListener { listener.onForward() }
        close.setOnClickListener { listener.onClose() }
        copiedRemove.setOnClickListener { listener.onRemoveCopied() }
        statusAction.setOnClickListener { listener.onStatusAction() }
        quick.forEach { (instruction, button) -> button.setOnClickListener { listener.onQuick(instruction) } }
        mic.setOnClickListener { listener.onSpeakOrPause() }
        delete.setOnClickListener { listener.onDeleteWord() }
        redo.setOnClickListener { listener.onRedo() }
        cancel.setOnClickListener { listener.onCancelInstruction() }
        send.setOnClickListener { listener.onSend() }
        addCopied.setOnClickListener { listener.onAddCopied() }
        insert.setOnClickListener { listener.onInsert() }
        for (button in icons + buttons + send + insert) button.setOnTouchListener { view, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) listener.onButtonTouched(view)
            false
        }
        scroll.setOnScrollChangeListener { _, _, y, _, _ -> if (!isRestoringScroll) listener.onScrolled(y) }

        // the keyboard is never below the status bar, but this is
        val padding = paddingLeft
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            updatePadding(padding + bars.left, padding + bars.top, padding + bars.right, padding + bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(this)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        listener?.onTouched()
        return super.dispatchTouchEvent(event)
    }

    /** The same text is not set again, because accessibility services would repeat it and the position would be lost. */
    private fun TextView.update(new: CharSequence) {
        if (text.toString() != new.toString()) text = new
    }

    internal fun display(new: AiContent) {
        title.update(new.title)
        back.setUsable(new.canGoBack)
        forward.setUsable(new.canGoForward)
        copied.isVisible = new.copiedMessage != null
        copiedText.update(new.copiedMessage.orEmpty())
        displayVersion(new)

        statusRow.isVisible = new.status != null
        status.update(new.status.orEmpty())
        progress.isVisible = new.isWaiting
        statusAction.isVisible = new.statusAction != null
        new.statusAction?.let { statusAction.update(context.getString(it)) }

        quick.forEach { it.second.setUsable(!new.isWaiting) }
        micState.update(new.micState)
        level.isVisible = new.isListening
        setLabel(mic, if (new.isListening) R.string.dictation_pause else R.string.ai_speak,
            if (new.isListening) R.drawable.ic_dictation_pause else R.drawable.sym_keyboard_voice_rounded, true)
        setLabel(delete, R.string.dictation_delete_word, R.drawable.ic_dictation_delete, true)
        setLabel(redo, R.string.ai_redo, R.drawable.ic_undo_rounded, true)
        setLabel(cancel, R.string.ai_cancel, R.drawable.ic_close_rounded, true)
        setLabel(send, R.string.ai_send, R.drawable.sym_keyboard_send_rounded, true)
        val changed = new.instruction.joinToString("") { it.text } != instruction.text.toString()
        instruction.text = styledText(new.instruction, style?.changingText ?: 0)
        if (changed) instruction.doOnNextLayout { scrollToEnd(instruction) }
        for (button in listOf(delete, redo, cancel)) button.setUsable(new.instruction.isNotEmpty() && !new.isWaiting)
        mic.setUsable(!new.isWaiting)
        send.setUsable(new.canSend)
        insert.update(new.insertLabel)
    }

    private fun scrollToEnd(view: TextView) {
        val layout = view.layout ?: return
        view.scrollTo(0, (layout.height - (view.height - view.paddingTop - view.paddingBottom)).coerceAtLeast(0))
    }

    private fun displayVersion(new: AiContent) {
        if (new.number == displayedNumber && new.text == displayedText) return
        displayedNumber = new.number
        displayedText = new.text
        isRestoringScroll = true
        caption.isVisible = new.caption.isNotEmpty()
        caption.text = new.caption
        text.text = new.text
        text.requestLayout() // may not happen otherwise if the height is the same
        scroll.doOnNextLayout {
            scroll.scrollTo(0, new.scrollPosition)
            isRestoringScroll = false
        }
    }

    internal fun setLevel(value: Float) = level.setLevel(value)
}
