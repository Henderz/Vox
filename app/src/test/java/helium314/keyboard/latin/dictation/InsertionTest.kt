// SPDX-License-Identifier: GPL-3.0-only AND MIT
// The tests of insertion are ported from android/app/src/test/java/ly/anoma/hex/keyboard/InsertionTest.kt in
// https://github.com/anomalyco/hex, Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class InsertionTest {
    private class Field(
        var text: String = "", var after: String = "",
        override val isPassword: Boolean = false, override val allowsLineBreaks: Boolean = true,
        val readable: Boolean = true, val works: Boolean = true, val drops: Boolean = false,
    ) : TextTarget {
        override var isConnected = true
        var commits = 0
        var typing = ""
        override fun finishTyping() { text += typing; typing = "" }
        override fun textBefore(length: Int) = if (readable) text.takeLast(length) else null
        override fun textAfter(length: Int) = if (readable) after.take(length) else null
        override fun commit(text: String): Boolean {
            commits++
            if (works && !drops) this.text += text
            return works
        }
    }

    @Test fun replacesASelectedWordWithoutJoiningItsNeighbours() {
        assertEquals(" hello ", insertion(" hello ", 'a', 'b'))
    }

    @Test fun respectsWhitespaceAndClosingPunctuationInTheEditor() {
        assertEquals("Hello", insertion("  Hello ", '\n', '!'))
        assertEquals("hello", insertion("hello", '(', ')'))
        assertEquals(", yes", insertion(", yes", 'e', null))
    }

    @Test fun emptyResultMakesNoEdit() {
        assertEquals("", insertion("  ", 'a', 'b'))
        val field = Field("a")
        insertOnce(field, "", null)
        assertEquals(0, field.commits)
    }

    @Test fun successiveInsertsAreJoinedWithSpaces() {
        val field = Field()
        assertEquals(InsertResult.INSERTED, insertOnce(field, "Hello.", null))
        assertEquals(InsertResult.INSERTED, insertOnce(field, "How are you?", '.'))
        assertEquals("Hello. How are you?", field.text)
    }

    @Test fun halfTypedWordIsFinishedFirst() {
        val field = Field("I am ").apply { typing = "her" }
        insertOnce(field, "now", null)
        assertEquals("I am her now", field.text)
    }

    @Test fun lineBreaksAreKeptOnlyWhereTheyAreSafe() {
        val field = Field()
        insertOnce(field, "a\nb", null)
        assertEquals("a\nb", field.text)
        val terminal = Field(allowsLineBreaks = false)
        insertOnce(terminal, "ls\n\nrm x\n", null)
        assertFalse('\n' in terminal.text)
        assertEquals("ls rm x", terminal.text)
    }

    @Test fun unreadableFieldIsNotTriedAgain() {
        val field = Field(readable = false)
        assertEquals(InsertResult.UNCONFIRMED, insertOnce(field, "one", null))
        assertEquals(InsertResult.UNCONFIRMED, insertOnce(field, "two", 'e'))
        assertEquals("one two", field.text)
        assertEquals(2, field.commits)
    }

    @Test fun ignoredTextIsNotReportedAsInserted() {
        val field = Field("x", drops = true)
        assertEquals(InsertResult.UNCONFIRMED, insertOnce(field, "one", null))
        assertEquals(1, field.commits)
    }

    @Test fun passwordAndClosedFieldsGetNothing() {
        val password = Field(isPassword = true).apply { typing = "abc" }
        assertEquals(InsertResult.FAILED, insertOnce(password, "one", null))
        assertEquals("", password.text)
        val closed = Field().apply { isConnected = false }
        assertEquals(InsertResult.FAILED, insertOnce(closed, "one", null))
        assertEquals(0, password.commits + closed.commits)
        assertEquals(InsertResult.FAILED, insertOnce(Field(works = false), "one", null))
    }

    private fun info(app: String = "app", id: Int = 0, type: Int = 1, selection: Int = 5) = DictationField.Info(app, id, type, selection, selection)

    @Test fun restartOfTheSameFieldIsRecognized() {
        val field = DictationField()
        assertFalse(field.started(info(), false, 5 to 5, false))
        val number = field.number
        assertTrue(field.started(info(), true, 5 to 5, false)) // the cursor is where we expect it
        assertTrue(field.started(info(selection = 0), true, 9 to 9, true)) // reaction to our text
        assertEquals(number, field.number)
        assertTrue(DictationField().run { started(info(id = 7), false, 0 to 0, false); started(info(id = 7), true, 0 to 0, false) })
    }

    @Test fun anotherFieldIsRecognized() {
        val field = DictationField()
        field.started(info(), false, 5 to 5, false)
        for (next in listOf(info(selection = 0), info(app = "other"), info(type = 2), info(id = 3))) {
            val number = field.number
            assertFalse(field.started(next, true, 5 to 5, false))
            assertNotEquals(number, field.number)
            field.started(info(), false, 5 to 5, false)
        }
        val number = field.number
        assertFalse(field.started(info(), false, 5 to 5, true)) // not a restart
        field.finished()
        assertFalse(field.started(info(), true, 5 to 5, true))
        assertTrue(field.number > number)
    }
}
