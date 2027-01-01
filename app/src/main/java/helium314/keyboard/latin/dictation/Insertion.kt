// SPDX-License-Identifier: GPL-3.0-only AND MIT
// insertion and DictationField are adapted from android/app/src/main/java/ly/anoma/hex/keyboard/Insertion.kt and
// HexKeyboard.kt in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation

/** Adds only the spaces missing at the cursor, or on either side of a selection. */
internal fun insertion(text: String, before: Char?, after: Char?): String {
    val words = text.trim(' ')
    if (words.isEmpty()) return ""
    val opening = "([{“‘"
    val closing = ".,!?:;)]}”’"
    val left = before != null && !before.isWhitespace() && before !in opening && !words.first().isWhitespace() && words.first() !in closing
    val right = after != null && !after.isWhitespace() && after !in closing && !words.last().isWhitespace() && words.last() !in opening
    return (if (left) " " else "") + words + (if (right) " " else "")
}

/** The text field the draft is inserted into. */
internal interface TextTarget {
    val isConnected: Boolean
    val isPassword: Boolean
    /** False if a line break would do something else than adding a line, e.g. run a command. */
    val allowsLineBreaks: Boolean
    /** Finishes a half-typed word. */
    fun finishTyping()
    /** Null if the field doesn't tell. */
    fun textBefore(length: Int): String?
    fun textAfter(length: Int): String?
    /** False if the field is gone. */
    fun commit(text: String): Boolean
}

internal enum class InsertResult { INSERTED, FAILED, UNCONFIRMED }

/**
 * Inserts exactly once, and never tries again. [lastInserted] is the last character inserted into the same field, it's only
 * used if the field doesn't tell what is before the cursor.
 */
internal fun insertOnce(target: TextTarget, text: String, lastInserted: Char?): InsertResult {
    if (!target.isConnected || target.isPassword) return InsertResult.FAILED
    target.finishTyping()
    val lines = if (target.allowsLineBreaks) text else text.replace(Regex(" *\n+ *"), " ")
    val before = target.textBefore(1)?.lastOrNull() ?: lastInserted
    val inserted = insertion(lines, before, target.textAfter(1)?.firstOrNull())
    if (inserted.isEmpty()) return InsertResult.INSERTED
    if (!target.commit(inserted)) return InsertResult.FAILED
    return if (target.textBefore(inserted.length) == inserted) InsertResult.INSERTED else InsertResult.UNCONFIRMED
}

/**
 * Decides whether we are still in the same text field. Browsers and some apps restart the same field, but they also do this
 * when moving to another one, and then often with the same data.
 */
internal class DictationField {
    class Info(val packageName: String?, val fieldId: Int, val inputType: Int, val selectionStart: Int, val selectionEnd: Int)

    private var info: Info? = null
    /** Changes with every new field. */
    var number = 0
        private set

    /**
     * Returns whether it's the same field. [expectedSelection] is where we think the cursor is, [justInserted] is whether the
     * restart may be the reaction of the app to a text we inserted.
     */
    fun started(new: Info, restarting: Boolean, expectedSelection: Pair<Int, Int>, justInserted: Boolean): Boolean {
        val old = info
        info = new
        val same = restarting && old != null && old.packageName == new.packageName && old.inputType == new.inputType
            && old.fieldId == new.fieldId
            && (new.fieldId > 0 || justInserted || expectedSelection == new.selectionStart to new.selectionEnd)
        if (!same) number++
        return same
    }

    fun finished() {
        info = null
        number++
    }
}
