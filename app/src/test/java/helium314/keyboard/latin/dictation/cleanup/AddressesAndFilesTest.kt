// SPDX-License-Identifier: GPL-3.0-only AND MIT
// Ported from the tests of src/dictation/cleanup/v2/post.rs in https://github.com/anomalyco/hex
// Copyright (c) 2026 Christopher Langton, MIT License, see assets/licenses/hex.txt
package helium314.keyboard.latin.dictation.cleanup

import kotlin.test.Test
import kotlin.test.assertEquals

class AddressesAndFilesTest {
    @Test fun spokenAt() {
        for ((heard, written) in listOf(
            "Alex.smith at example.com" to "alex.smith@example.com",
            "Send it to First.Last at Gmail.com." to "Send it to first.last@gmail.com.",
            "Copy (alex.j.smith at mail.company.co.uk), please." to "Copy (alex.j.smith@mail.company.co.uk), please.",
            "Reach J.Doe at acme.org or alex.m at northwind.io." to "Reach j.doe@acme.org or alex.m@northwind.io.",
            "Email first.last at example dot com and first.last at example dot co dot uk." to "Email first.last@example.com and first.last@example.co.uk.",
        )) assertEquals(written, EmailAddresses.joinAt(heard))
        for (text in listOf(
            "Let's meet at noon.",
            "Look at file.rs",
            "Look at example.com",
            "Check billing.ts at github.com",
            "Read README.md at example.org",
            "Compare example.com at acme.io",
            "Upgrade v2.1 at example.com",
            "Meet at 10 a.m. at example.com",
            "Check https://alex.smith at example.com",
            "Email alex.smith at example.com/docs",
            "Alex.smith\nat example.com",
            "Alex.smith. At example.com",
            "Alex.smith at file.rs",
        )) assertEquals(text, EmailAddresses.joinAt(text))
    }

    @Test fun spelledLikeTheNameInTheText() {
        for ((heard, written) in listOf(
            "Hi Elena Morales, I sent the summary to elena.morals@example.com today." to "Hi Elena Morales, I sent the summary to elena.morales@example.com today.",
            "Ask Jonah Lindqvist at jonah.lindquist@acme.org for the staging credentials." to "Ask Jonah Lindqvist at jonah.lindqvist@acme.org for the staging credentials.",
            "Hi Clara Lindholm,\n\nPlease copy clara.lindhom@company.io on the thread." to "Hi Clara Lindholm,\n\nPlease copy clara.lindholm@company.io on the thread.",
        )) assertEquals(written, EmailAddresses.useSpokenNames(heard))
        for (text in listOf(
            "Email Elena Morales at elena.m@example.com.",
            "Email elena.morals@example.com directly.",
            "Email Marco Morales at elena.morals@example.com.",
            "CC Elena Morales and Elena Morals at elena.morals@example.com.",
        )) assertEquals(text, EmailAddresses.useSpokenNames(text))
    }

    @Test fun versionsAndFiles() {
        for ((heard, written) in listOf(
            "v two dot one" to "v2.1",
            "v2 dot 1" to "v2.1",
            "version 2 dot 1" to "version 2.1",
            "Version two dot one." to "Version 2.1.",
            "v 1 dot 2 dot 3" to "v1.2.3",
            "Ship (V twenty four dot zero dot one), please." to "Ship (V24.0.1), please.",
            "main dot rs" to "main.rs",
            "index dot tsx" to "index.tsx",
            "package dot json" to "package.json",
            "cargo dot toml" to "cargo.toml",
            "Cargo dot lock" to "Cargo.lock",
            "readme dot md" to "readme.md",
            "Edit `src/rune_hud dot wgsl`, model dot gguf, and types dot d dot ts." to "Edit `src/rune_hud.wgsl`, model.gguf, and types.d.ts.",
            "Check vocabulary dot h and vocabulary dot cpp." to "Check vocabulary.h and vocabulary.cpp.",
        )) assertEquals(written, VersionsAndFiles.apply(heard))
        for (text in listOf(
            "put a dot on it",
            "connect the dots",
            "go to work",
            "at dot com",
            "send it to user at dot com",
            "hit the dot go button",
            "see a red dot c on the chart",
            "section two dot one of the doc",
            "version two of the roadmap",
            "v two dot com",
            "notes dot in the folder",
            "look dot at that",
            "file dot to send",
        )) assertEquals(text, VersionsAndFiles.apply(text))
    }
}
