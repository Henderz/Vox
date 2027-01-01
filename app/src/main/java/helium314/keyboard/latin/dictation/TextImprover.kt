// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

/**
 * Improves finished phrases of one draft: first [prepare], then [clean] if there is a cleanup model, and then [finish].
 * The model needs some time, so until its result arrives the text is improved without it. Used on the main thread.
 */
internal class TextImprover(
    private val prepare: (String) -> String,
    private val finish: (String) -> String = { it },
    /** Calls back later, with null if the text can't be cleaned. */
    private val clean: ((String, (String?) -> Unit) -> Unit)? = null,
    /** A result of [clean] arrived. */
    private val onImproved: () -> Unit = { },
) {
    private class Result(val text: String, val isPending: Boolean)

    // by what was heard, because a draft is displayed a lot more often than it changes
    private val results = object : LinkedHashMap<String, Result>() {
        override fun removeEldestEntry(eldest: Map.Entry<String, Result>?) = size > 500 // never reached by what is displayed
    }

    fun improve(heard: String) = get(heard).text

    /** Whether the text will still change. */
    fun isPending(heard: String) = get(heard).isPending

    fun erase() = results.clear()

    private fun get(heard: String): Result {
        results[heard]?.let { return it }
        val prepared = prepare(heard)
        if (clean == null || prepared.isBlank()) return Result(finish(prepared), false).also { results[heard] = it }
        val pending = Result(withoutModel(heard, prepared), true)
        results[heard] = pending
        clean(prepared) { cleaned ->
            if (results[heard] !== pending) return@clean // erased
            results[heard] = Result(finish(cleaned ?: prepared), false)
            onImproved()
        }
        return pending
    }

    /** If only something was added at the end, the text before keeps what the model changed. Otherwise it would be back for a moment. */
    private fun withoutModel(heard: String, prepared: String): String {
        val before = results.filter { (key, result) -> !result.isPending && heard.startsWith("$key ") }.maxByOrNull { it.key.length }
            ?: return finish(prepared)
        val added = finish(prepare(heard.substring(before.key.length + 1)))
        val text = before.value.text
        return if (text.isEmpty() || text.endsWith('\n') || added.isEmpty() || added.startsWith('\n')) text + added else "$text $added"
    }
}
