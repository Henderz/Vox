// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import helium314.keyboard.latin.dictation.text.splitByPhrases

/**
 * The text that was dictated but not inserted yet. Only exists in memory, and never logs or prints its content.
 * What is displayed is created from the draft, never the other way round. Used on the main thread.
 */
internal class DictationDraft(
    /** Neighboring phrases are improved together, so a pause doesn't split a sentence. */
    private val improver: TextImprover,
    private val onChanged: () -> Unit = { },
) : PhraseReceiver {
    constructor(improve: (String) -> String = { it }) : this(TextImprover(improve))

    private sealed interface Piece
    private class Phrase(
        val id: Long,
        /** What the model heard, the last version if it's still [changing]. */
        var original: String,
        var changing: Boolean,
    ) : Piece {
        /** What is displayed from now on. Null if it still depends on the phrases next to it. */
        var fixedText: String? = null
        /** Changed by the user, so [original] must not be displayed any more. */
        var edited = false
    }
    private class LineBreak : Piece

    /** A place for phrases that were said before something else in the draft, but are still being transcribed. */
    private class Gap : Piece

    /** A part of the displayed text, [changing] if it's still being spoken or transcribed. */
    class Part(val text: String, val changing: Boolean)

    private val pieces = mutableListOf<Piece>()
    private val gaps = ArrayDeque<Gap>()
    private val lockedIds = mutableSetOf<Long>()
    // set when the content was moved to another draft, which then gets the phrases that are still missing
    private var movedTo: DictationDraft? = null
    private var movedToGap: Gap? = null
    private var active = true

    override val isActive: Boolean get() = movedTo?.isActive ?: active

    val isEmpty get() = pieces.none { it is Phrase || it is LineBreak }
    /** The id of the phrase being spoken. */
    val changingPhraseId get() = (pieces.lastOrNull { it is Phrase } as? Phrase)?.takeIf { it.changing }?.id

    /** Displays and inserts what the model heard, except for phrases that were edited. */
    var showsOriginal = false
        set(value) {
            field = value
            onChanged()
        }

    private fun List<Phrase>.original() = joinToString(" ") { it.original }
    private fun improve(phrases: List<Phrase>) = improver.improve(phrases.original())

    /** Whether the cleanup model still has to improve what is displayed. */
    val isImproving get() = !showsOriginal && runs().any { improver.isPending(it.original()) }

    /** Whether it makes a difference if [showsOriginal]. */
    val isImproved get() = pieces.any { it is Phrase && it.fixedText != null && !it.edited && it.fixedText != it.original }
        || runs().any { run -> improve(run) != run.original() }

    private fun isInRun(piece: Piece) = piece is Phrase && !piece.changing && piece.fixedText == null

    /**
     * Phrases that are processed together. A new run starts after a sentence when there is enough text, so the last phrase
     * doesn't change everything before it, and a long draft doesn't need more and more time.
     */
    private fun runs(): List<List<Phrase>> {
        val runs = mutableListOf<MutableList<Phrase>>()
        var previous: Piece? = null
        var length = 0
        for (piece in pieces) {
            if (piece is Phrase && isInRun(piece)) {
                val isComplete = length > MAX_RUN_LENGTH || length > MIN_RUN_LENGTH && runs.last().last().original.trimEnd().last() in ".?!"
                if (previous?.let(::isInRun) == true && !isComplete) {
                    runs.last().add(piece)
                } else {
                    runs.add(mutableListOf(piece))
                    length = 0
                }
                length += piece.original.length
            }
            previous = piece
        }
        return runs
    }

    fun parts(): List<Part> {
        val parts = mutableListOf<Part>()
        var needsSpace = false
        fun add(text: String, changing: Boolean) {
            if (text.isEmpty()) return
            if (needsSpace && !text.startsWith('\n')) parts.add(Part(" ", false))
            parts.add(Part(text, changing))
            needsSpace = !text.endsWith('\n')
        }
        val runs = if (showsOriginal) emptyMap() else runs().associateBy { it.first() }
        for (piece in pieces) when (piece) {
            is Gap -> { }
            is LineBreak -> add("\n", false)
            is Phrase -> {
                val fixed = piece.fixedText
                if (fixed != null && (piece.edited || !showsOriginal)) add(fixed, false)
                else if (piece.changing || showsOriginal) add(piece.original, piece.changing)
                else runs[piece]?.let { add(improve(it), false) } // contains all phrases of the run
            }
        }
        return parts
    }

    fun text() = parts().joinToString("") { it.text }

    override fun onLive(id: Long, text: String) = receive(id, text, true, null)
    override fun onPhrase(id: Long, text: String) = receive(id, text, false, null)

    private fun receive(id: Long, text: String, changing: Boolean, gap: Gap?) {
        movedTo?.let { return it.receive(id, text, changing, gap ?: gaps.firstOrNull() ?: movedToGap) }
        if (!active || id in lockedIds) return
        val existing = pieces.filterIsInstance<Phrase>().firstOrNull { it.id == id }
        if (existing != null) {
            existing.original = text
            existing.changing = changing
            if (text.isBlank()) pieces.remove(existing)
        } else if (text.isNotBlank()) {
            val before = gap ?: gaps.firstOrNull()
            val index = pieces.indexOfFirst { it === before }
            pieces.add(if (index < 0) pieces.size else index, Phrase(id, text, changing))
        }
        onChanged()
    }

    /** Returns what must be called when everything said before the line break was transcribed. */
    fun addLineBreak(): () -> Unit {
        val gap = Gap()
        gaps.addLast(gap)
        pieces.add(gap)
        pieces.add(LineBreak())
        onChanged()
        return { closeGap(gap) }
    }

    private fun closeGap(gap: Gap) {
        gaps.remove(gap)
        pieces.remove(gap)
        movedTo?.closeGap(gap) // the content may have been moved
    }

    /**
     * Removes the last word or line break. A phrase that is still changing is locked as it's displayed first, so later
     * results for it are ignored. Returns the id of this phrase, its audio is not needed any more.
     */
    fun deleteWord(): Long? {
        var locked: Long? = null
        while (true) {
            val piece = pieces.lastOrNull { it !is Gap } ?: break
            if (piece !is Phrase) {
                pieces.remove(piece)
                break
            }
            if (piece.changing) {
                lock(piece)
                locked = piece.id
                piece.fixedText = piece.original
            } else if (showsOriginal) {
                if (!piece.edited) piece.fixedText = piece.original
            } else {
                // the text must not change because of the phrases that are not next to each other any more
                fixRun(piece)
            }
            val text = piece.fixedText.orEmpty()
            val shorter = if (text.endsWith('\n')) text.dropLast(1)
                else text.trimEnd().dropLastWhile { !it.isWhitespace() }.trimEnd(' ')
            piece.edited = true
            piece.fixedText = shorter
            if (shorter.isEmpty()) pieces.remove(piece)
            // nothing is displayed for a phrase that only consists of fillers
            if (text.isNotBlank() || text.endsWith('\n')) break
        }
        onChanged()
        return locked
    }

    /** Keeps what is displayed now for the run that ends with [last]. */
    private fun fixRun(last: Phrase) {
        val run = runs().firstOrNull { it.last() === last } ?: return
        val originals = run.map { it.original }
        val texts = splitByPhrases(originals, improve(run)) ?: originals.map(improver::improve)
        run.zip(texts) { phrase, text -> phrase.fixedText = text }
    }

    private fun lock(phrase: Phrase) {
        lockedIds.add(phrase.id)
        phrase.changing = false
    }

    /** No more phrases are accepted, what is displayed now stays. */
    fun close() {
        pieces.forEach { if (it is Phrase && it.changing) lock(it) }
        active = false
    }

    /**
     * Puts the content of [other] in front. If [other] is not [close]d, phrases it still gets are added there too.
     * Returns what must be called when it got all of them.
     */
    fun putInFront(other: DictationDraft): () -> Unit {
        val gap = Gap()
        pieces.add(0, gap)
        pieces.addAll(0, other.pieces)
        lockedIds.addAll(other.lockedIds)
        other.pieces.clear()
        if (other.active) {
            other.movedTo = this
            other.movedToGap = gap
        } else {
            pieces.remove(gap)
        }
        onChanged()
        return { closeGap(gap) }
    }

    /** Moves what is displayed now to a new draft that gets no more phrases. */
    fun takeText(): DictationDraft {
        val taken = DictationDraft(improver)
        taken.showsOriginal = showsOriginal
        pieces.forEach { if (it is Phrase && it.changing) lock(it) }
        taken.pieces.addAll(pieces.filter { it !is Gap })
        pieces.removeAll(taken.pieces)
        taken.close()
        onChanged()
        return taken
    }

    fun erase() {
        active = false
        pieces.clear()
        gaps.clear()
        improver.erase()
        onChanged()
    }

    companion object {
        // characters, this is about 100 and 250 words
        private const val MIN_RUN_LENGTH = 600
        private const val MAX_RUN_LENGTH = 1500
    }
}
