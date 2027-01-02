// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictation

import androidx.core.content.edit
import helium314.keyboard.latin.dictation.ai.AiPrompt
import helium314.keyboard.latin.dictation.text.TextRules
import helium314.keyboard.latin.dictation.text.VocabularyTerm
import helium314.keyboard.latin.dictation.text.WordReplacement
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.latin.utils.protectedPrefs
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class DictationSettingsTest {
    private val context get() = RuntimeEnvironment.getApplication()

    // the preferences are cached by the app, so they are not reset between tests
    @BeforeTest fun clear() {
        context.prefs().edit { clear() }
        context.protectedPrefs().edit { clear() }
    }

    @Test fun nothingStoredMeansRecommended() {
        assertEquals(DictationConfig(), DictationSettings.config(context))
        assertEquals(TextRules(), DictationSettings.textRules(context))
    }

    @Test fun everyValueOfEveryOptionWorks() {
        val prefs = context.prefs()
        for (option in DictationOption.entries) {
            assertTrue(option.recommended in option.values, option.name)
            val configs = option.values.map {
                option.write(prefs, it)
                assertEquals(it, option.read(prefs))
                DictationOption.config(prefs)
            }
            // every value makes a difference, except that short pauses can't be longer than a phrase
            val different = if (option == DictationOption.SHORT_PAUSES_AFTER) option.values.count { it <= 10 } else option.values.size
            assertEquals(different, configs.distinct().size, option.name)
            option.write(prefs, option.recommended)
            assertFalse(prefs.contains(option.key)) // so a later recommendation is used
        }
        assertEquals(DictationConfig(), DictationOption.config(prefs))
    }

    @Test fun invalidStoredValuesAreIgnored() {
        context.prefs().edit { putInt(DictationOption.THREADS.key, 500) }
        assertEquals(2, DictationSettings.config(context).threads)
    }

    @Test fun neverIsNotATime() {
        DictationOption.PAUSE_AFTER_SILENCE.write(context.prefs(), OPTION_NEVER)
        DictationOption.KEEP_MODEL.write(context.prefs(), OPTION_NEVER)
        val config = DictationSettings.config(context)
        assertNull(config.pauseAfterSilenceMs)
        assertNull(config.keepModelMs)
        assertNotEquals(DictationConfig(), config)
    }

    @Test fun wordListsAreStored() {
        val replacements = listOf(WordReplacement("my address", "Main Street 1\nSpringfield"), WordReplacement("c++", "C++"))
        val vocabulary = listOf(VocabularyTerm("OpenCode"), VocabularyTerm("Zoë", listOf("zoey")))
        DictationSettings.saveReplacements(context, replacements)
        DictationSettings.saveVocabulary(context, vocabulary)
        val rules = DictationSettings.textRules(context)
        assertEquals(replacements, rules.replacements)
        assertEquals(vocabulary, rules.vocabulary)
        assertEquals("Ask about OpenCode at Main Street 1\nSpringfield.", rules.apply("ask about open code at my address.").replaceFirstChar { it.uppercase() })
        context.protectedPrefs().edit { putString("dictation_vocabulary", "damaged") }
        assertEquals(emptyList(), DictationSettings.vocabulary(context))
    }

    @Test fun cleanupNeedsItsModelAndCanBeTurnedOff() {
        assertFalse(DictationSettings.cleansUp(context))
        val dir = java.io.File(context.noBackupFilesDir, "cleanup_model")
        dir.mkdirs()
        assertTrue(DictationSettings.cleansUp(context))
        context.prefs().edit { putBoolean(DictationSettings.PREF_CLEAN_UP, false) }
        assertFalse(DictationSettings.cleansUp(context))
        dir.delete()
    }

    @Test fun aiPrompt() {
        fun isStored() = context.protectedPrefs().all.keys.any { "prompt" in it }
        assertEquals(AiPrompt.DEFAULT, DictationSettings.aiPrompt(context))
        DictationSettings.saveAiPrompt(context, " Be short.\nAlways. ")
        assertEquals("Be short.\nAlways.", DictationSettings.aiPrompt(context))
        // nothing is stored for the default, so that it can be improved later
        for (reset in listOf(null, "  ", AiPrompt.DEFAULT + "\n")) {
            DictationSettings.saveAiPrompt(context, "x")
            assertTrue(isStored())
            DictationSettings.saveAiPrompt(context, reset)
            assertFalse(isStored())
            assertEquals(AiPrompt.DEFAULT, DictationSettings.aiPrompt(context))
        }
    }
}
