// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

/**
 * The text that was dictated but not inserted yet. Only exists in memory, and never logs or prints its content.
 * What is displayed is created from the draft, never the other way round. Used on the main thread.
 */
internal class DictationDraft(private val onChanged: () -> Unit = { }) : PhraseReceiver {
    private sealed interface Piece
    private class Phrase(
        val id: Long,
        /** what the model heard, the last version if it's still [changing] */
        var original: String,
        var text: String,
        var changing: Boolean,
        var edited: Boolean = false,
    ) : Piece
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

    fun parts(): List<Part> {
        val parts = mutableListOf<Part>()
        var needsSpace = false
        for (piece in pieces) when (piece) {
            is Gap -> { }
            is LineBreak -> {
                parts.add(Part("\n", false))
                needsSpace = false
            }
            is Phrase -> {
                if (needsSpace) parts.add(Part(" ", false))
                parts.add(Part(piece.text, piece.changing))
                needsSpace = true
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
            existing.text = text
            existing.changing = changing
            if (text.isBlank()) pieces.remove(existing)
        } else if (text.isNotBlank()) {
            val before = gap ?: gaps.firstOrNull()
            val index = pieces.indexOfFirst { it === before }
            pieces.add(if (index < 0) pieces.size else index, Phrase(id, text, text, changing))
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
        val piece = pieces.lastOrNull { it !is Gap } ?: return null
        var locked: Long? = null
        if (piece is Phrase) {
            if (piece.changing) {
                lock(piece)
                locked = piece.id
            }
            piece.edited = true
            piece.text = piece.text.trimEnd().dropLastWhile { !it.isWhitespace() }.trimEnd()
            if (piece.text.isEmpty()) pieces.remove(piece)
        } else {
            pieces.remove(piece)
        }
        onChanged()
        return locked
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
        val taken = DictationDraft()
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
        onChanged()
    }
}
