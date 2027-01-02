// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation.ai

/**
 * The message the user works on, with all versions of it. Only exists in memory, and never logs or prints its content.
 * Versions are only added, never changed or removed.
 */
internal class AiSession(val original: String) {
    /** [instruction] is null if the user changed the draft. [basedOn] is the number of another version, 0 for the original. */
    class Version(val text: String, val instruction: String?, val basedOn: Int)

    private val _versions = mutableListOf<Version>()
    val versions: List<Version> get() = _versions

    /** Number of the displayed version, 0 for the original. */
    var viewed = 0
        private set
    val viewedText get() = text(viewed)

    /** The message the user replies to. */
    var copiedMessage: String? = null

    /** The last draft this session knows, to notice when it was changed in the pad. */
    var draft = original
        private set

    // where the user scrolled to in each version
    private val scrollPositions = mutableMapOf<Int, Int>()
    var scrollPosition
        get() = scrollPositions[viewed] ?: 0
        set(value) { scrollPositions[viewed] = value }

    fun text(number: Int) = if (number == 0) original else versions[number - 1].text

    val canGoBack get() = viewed > 0
    val canGoForward get() = viewed < versions.size
    fun goBack() { if (canGoBack) viewed-- }
    fun goForward() { if (canGoForward) viewed++ }

    /** Adds it at the end and displays it. */
    fun add(text: String, instruction: String?, basedOn: Int) {
        _versions.add(Version(text, instruction, basedOn))
        viewed = versions.size
    }

    /** The user continued in the pad, so this is a new version too. */
    fun updateDraft(text: String) {
        if (text.isBlank() || text == draft) return
        draft = text
        add(text, null, viewed)
    }
}
