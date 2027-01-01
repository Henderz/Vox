// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from the tests of src/dictation/cleanup/v2/clock.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.cleanup

import kotlin.test.Test
import kotlin.test.assertEquals

class SpokenTimesTest {
    @Test fun times() {
        for ((heard, written) in listOf(
            "Let's meet on Thursday at 2.30." to "Let's meet on Thursday at 2:30.",
            "Call me at 10.15 tomorrow" to "Call me at 10:15 tomorrow",
            "done by 4.45, then lunch" to "done by 4:45, then lunch",
            "Lunch is 12.30 pm" to "Lunch is 12:30 pm",
            "Dinner at 7.05pm." to "Dinner at 7:05pm.",
            "7.05PM" to "7:05PM",
            "(2.30pm)" to "(2:30pm)",
            "from 09 to\t08,  30" to "from 09:00 to\t08:30",
            "from 10 to 12, 15 to 17, 30 local" to "from 10:00 to 12:15 to 17, 30 local",
            "at 0000" to "at 00:00",
            "before 1800?" to "before 18:00?",
            "after 0930" to "after 09:30",
            "2030 your time" to "20:30 your time",
            "from 18 to 20, 30" to "from 18:00 to 20:30",
            "9 to 17, 30 local" to "9:00 to 17:30 local",
            "between 0 through 23, 05 utc" to "between 0:00 through 23:05 utc",
        )) assertEquals(written, SpokenTimes.apply(heard))
    }

    @Test fun otherNumbersStay() {
        for (text in listOf(
            "Upgrade to version 2.30 today",
            "Release v2.30 shipped at v2.30",
            "Memory peaked at 2.30 GB",
            "Build pinned at 2.30",
            "The pole is at 2.30 meters",
            "It costs \$2.30 now",
            "Shares trading at 2.30 today",
            "Sold at 2.30 a share",
            "Rates at 0.50 percent",
            "Pi is about 3.14",
            "We ran at 2.305 load",
            "Done at. 2.30 left",
            "1800",
            "in 2026",
            "before 2024",
            "by 2030",
            "from 2019 to 2024",
            "buffer at 2048",
            "since 1800",
            "year 2026 local",
            "port 1800",
            "rfc 1800 utc",
            "iso 2030",
            "over 1800",
            "under 1800",
            "at 1800 people",
            "at 1800, words",
            "by 1800 lines",
            "at 1800 ms",
            "at 1800 px",
            "at 1800 bytes",
            "at 1800 dollars",
            "trading at 1800",
            "at 2400",
            "at 2360",
            "at 9999",
            "at. 1800",
            "18 to 20, 30",
            "from 18 to 20, 30 people",
            "from 18 to 24, 30",
            "from 18 to 20, 60",
            "from 18 to 20, 31",
            "from 18 to 20, 5",
            "in 18 to 20, 30 local",
        )) assertEquals(text, SpokenTimes.apply(text))
    }
}
