// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from the tests of src/dictation/cleanup/v2/itn.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.cleanup

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SpokenNumbersTest {
    @Test fun numbers() {
        for ((spoken, written) in listOf(
            "eight eight four one" to "8841",
            "four oh one seven" to "4017",
            "twenty four hundred" to "2400",
            "two hundred fifty" to "250",
            "one thousand two hundred" to "1200",
            "forty two" to "42",
            "three point five" to "3.5",
            "zero point zero five" to "0.05",
            "twenty four hundred dollars" to "\$2,400",
            "five hundred dollars" to "\$500",
            "forty two dollars and fifty cents" to "\$42.50",
            "twenty euros" to "€20",
            "eighty pounds" to "£80",
            "twenty percent" to "20%",
            "three point five percent" to "3.5%",
            "seven thirty local" to "7:30",
            "seven thirty pm" to "7:30 pm",
            "seven oh five am" to "7:05 am",
            "nine o'clock" to "9:00",
            "twenty first" to "21st",
            "ninth" to "9th",
            "fifty k" to "50k",
            "twelve oh eight" to "1208",
            "twenty oh four" to "2004",
            "twelve oh eight pm" to "12:08 pm",
            "one million two hundred thousand" to "1200000",
            "three billion dollars" to "\$3,000,000,000",
        )) assertEquals(written, SpokenNumbers.number(spoken.split(' ')), spoken)
        for (spoken in listOf(
            "hello world",
            "foo dollars",
            "two two hundred",
            "hundred hundred",
        )) assertNull(SpokenNumbers.number(spoken.split(' ')), spoken)
        assertNull(SpokenNumbers.number(listOf("9".repeat(45), "dollars")))
    }

    @Test fun units() {
        for ((spoken, written) in listOf(
            "two hundred fifty milliseconds" to "250 milliseconds",
            "fifty megabytes" to "50 MB",
            "four gigabytes" to "4 GB",
            "seventy two degrees fahrenheit" to "72 °F",
            "twenty one degrees celsius" to "21 °C",
            "twelve kilograms" to "12 kg",
            "five kilometers" to "5 km",
            "sixty seconds" to "60 seconds",
            "ten minutes" to "10 minutes",
            "twenty five milligrams" to "25 milligrams",
            "three point five gigahertz" to "3.5 GHz",
            "one second" to "1 second",
        )) assertEquals(written, SpokenNumbers.unit(spoken.split(' ')), spoken)
        for (spoken in listOf(
            "many milliseconds",
            "five bananas",
            "twenty second",
        )) assertNull(SpokenNumbers.unit(spoken.split(' ')), spoken)
    }

    @Test fun emails() {
        for ((spoken, written) in listOf(
            "john at foo dot com" to "john@foo.com",
            "priya dot raman at northwind dot io" to "priya.raman@northwind.io",
            "priya.raman at northwind.io" to "priya.raman@northwind.io",
            "alice underscore chen at example dot org" to "alice_chen@example.org",
            "ops at northwind.io" to "ops@northwind.io",
        )) assertEquals(written, SpokenNumbers.email(spoken.split(' ')), spoken)
        for (spoken in listOf(
            "meet at noon",
            "at foo dot com",
            "be ops at northwind.io",
        )) assertNull(SpokenNumbers.email(spoken.split(' ')), spoken)
    }

    @Test fun links() {
        for ((spoken, written) in listOf(
            "foo dot com slash docs" to "foo.com/docs",
            "https colon slash slash docs dot example dot com slash v2" to "https://docs.example.com/v2",
            "w w w dot example dot org" to "www.example.org",
            "northwind.io slash api slash streams" to "northwind.io/api/streams",
        )) assertEquals(written, SpokenNumbers.url(spoken.split(' ')), spoken)
        assertNull(SpokenNumbers.url(listOf("hello", "world")))
    }

    @Test fun code() {
        for ((spoken, written) in listOf(
            "foo underscore bar" to "foo_bar",
            "billing dot t s" to "billing.ts",
            "src slash main dot r s" to "src/main.rs",
            "dash dash dry dash run" to "--dry-run",
            "use state" to "useState",
            "get user by id" to "getUserById",
            "at slash" to "@/",
            "at slash components" to "@/components",
            "tilde slash" to "~/",
            "dot dot slash" to "../",
            "foo colon colon bar" to "foo::bar",
        )) assertEquals(written, SpokenCode.format(spoken.split(' ')), spoken)
        for ((spoken, written) in listOf(
            "foo slash bar" to "foo/bar",
            "src slash main dot rs" to "src/main.rs",
            "api underscore key" to "api_key",
            "dot env" to ".env",
            "dot gitignore" to ".gitignore",
            "dot rs" to ".rs",
            "camel case foo bar" to "fooBar",
            "camel case tuple variant" to "tupleVariant",
            "camelCase blank fill" to "blankFill",
            "lower camel case token count" to "tokenCount",
            "set state" to "setState",
            "on key down" to "onKeyDown",
            "get userId" to "getUserId",
        )) assertEquals(written, SpokenCode.format(spoken.split(' ')), spoken)
        for (spoken in listOf(
            "blank fill blank file",
            "blank fill blank file rule",
            "tuple variant",
            "tuple variant would be great",
            "tokens rose",
            "token count",
            "why did tokens rose rise",
            "why did token count rise",
            "extra slash icon",
            "weird extra slash icon",
            "slash icon",
            "extra slash",
            "slash",
            "slash command",
            "forward slash key",
            "plus button",
            "look at main",
            "camel case",
            "camel case identifier",
            "camel case in typescript",
            "camel case or snake case",
            "use camel case",
            "use tuple variant",
            "on hover",
            "dot product",
            "dot products",
            "vector dot product",
            "matrix dot products",
            "dot notation",
            "dot matrix",
            "dot word",
            "dot summary",
            "the dot release",
            "single",
        )) assertNull(SpokenCode.format(spoken.split(' ')), spoken)
    }

    @Test fun punctuationAroundStays() {
        fun format(kind: SpanKind, text: String) = SpokenNumbers.format(kind, text.split(' '))
        assertEquals("(\$250),", format(SpanKind.NUMBER, "(two hundred fifty dollars),"))
        assertEquals("“ops@northwind.io.”", format(SpanKind.EMAIL, "“ops at northwind.io.”"))
        assertNull(format(SpanKind.NUMBER, "hello,"))
    }

    @Test fun timesNeedSomethingThatShowsTheyAreTimes() {
        assertEquals("20:30", SpokenNumbers.number(listOf("twenty", "thirty", "hours")))
        for ((text, time) in listOf(
            "at seven thirty" to "7:30",
            "by ten thirteen" to "10:13",
            "around twenty three thirty" to "23:30",
            "until 23 59" to "23:59",
            "from zero 30" to "0:30",
            "at 18 05" to "18:05",
            "by 18 00" to "18:00",
        )) {
            val words = text.split(' ')
            assertEquals(time, SpokenNumbers.format(SpanKind.NUMBER, words.drop(1), words[0]), text)
            assertNull(SpokenNumbers.number(words.drop(1)), text)
        }
        assertEquals("21", SpokenNumbers.number(listOf("twenty", "one")))
        assertNull(SpokenNumbers.number(listOf("twenty", "thirty", "pm")))
        assertEquals("7:30 am", SpokenNumbers.number(listOf("seven", "thirty", "a.m.")))
        // years
        assertNull(SpokenNumbers.format(SpanKind.NUMBER, listOf("twenty", "thirty"), "by"))
        for (years in listOf("twenty twenty six", "nineteen forty five", "twenty twenty", "ten thirteen"))
            assertEquals(false, SpokenNumbers.number(years.split(' '))?.contains(':') ?: false, years)
    }

    @Test fun wordsNextToNumbers() {
        for (scale in listOf("hundred", "thousand", "million", "billion"))
            assertNull(SpokenNumbers.format(SpanKind.NUMBER, listOf("one"), "are", scale))
        assertNull(SpokenNumbers.format(SpanKind.NUMBER, listOf("second"), "the", "one"))
        assertNull(SpokenNumbers.format(SpanKind.NUMBER, listOf("second"), "a", "please"))
        assertEquals("100%", SpokenNumbers.format(SpanKind.NUMBER, listOf("one", "hundred", "percent")))
    }
}
