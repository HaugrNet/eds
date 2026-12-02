/*
 * EDS, Encrypted Data Share - open source Cryptographic Sharing system.
 * Copyright (c) 2016-2026, haugr.net
 * mailto: eds AT haugr DOT net
 *
 * EDS is free software; you can redistribute it and/or modify it under the
 * terms of the Apache License, as published by the Apache Software Foundation.
 *
 * EDS is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the Apache License for more details.
 *
 * You should have received a copy of the Apache License, version 2, along with
 * this program; If not, you can download a copy of the License
 * here: https://www.apache.org/licenses/
 */
package net.haugr.eds.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * <p>Every stone of a database must take over with the same next MasterKey: a stone which has another one locks
 * itself when the replacement is done. So the instructions (the help of the {@code stone} script, what it says
 * after it makes the next MasterKey, and the guide) say that it is made once and the same file is given to the
 * other stones, and never tell every stone to make its own.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeyReplacementTextsTest {

    @Test
    void testTheNextMasterKeyIsMadeOnceAndTheSameFileGivenToEveryStone() throws IOException {
        final Path root = Path.of("..").toAbsolutePath().normalize();
        final Path script = root.resolve("accessories/podman/stone");
        final Path eds = root.resolve("eds.sh");
        final Path guide = root.resolve("RUNNING.md");
        assumeTrue(Files.isRegularFile(script) && Files.isRegularFile(eds) && Files.isRegularFile(guide), "The scripts are not next to the module");
        final String stone = flat(script);
        final String edsSh = flat(eds);
        final String text = flat(guide);

        assertTrue(stone.contains("made ONCE, on one stone, and the SAME file is given to every other stone"), "the help says it is made once, and the same file given to the others");
        assertTrue(stone.contains("Make it once: give the SAME"), "what the script says after it made the next MasterKey says the same");
        assertTrue(edsSh.contains("Make it once: every other") && edsSh.contains("gets the SAME file (owned by its user, mode 600"), "what eds.sh says after it made the next MasterKey says the same");
        assertTrue(text.contains("Make the new source **once**"), "the guide says the new source is made once");
        assertTrue(text.contains("give the **same** source to every stone of the database"), "the guide says every stone gets the same one");

        // The way it travels, and what the copy needs: neither mail nor an editor, the owner and the mode.
        assertTrue(stone.contains("Never by mail, chat or an editor"), "the help says how not to copy it");
        assertTrue(stone.contains("owned by the user of the stone it is given to, with mode 600"), "the help says the owner and the mode of the copy");
        assertTrue(text.contains("with mode 600"), "the guide says the mode of the copy");

        // A stone without the next MasterKey is told to ask the others, and never simply to make its own.
        assertTrue(stone.contains("If another stone of the database has one, copy that"), "rotate on a stone without the file says to copy it");
        assertTrue(edsSh.contains("If another stone of the database has one, copy that"), "the same in eds.sh");
        for (final String old : List.of("every stone of the database does steps 1 and 2", "There is no next MasterKey: make it with")) {
            assertFalse(stone.contains(old), "no stone is told to make its own next MasterKey: " + old);
            assertFalse(edsSh.contains(old), "no stone is told to make its own next MasterKey: " + old);
        }
        assertTrue(stone.contains("only if it was not copied to another stone"), "--force is not offered once the file is copied");
    }

    // The text of a file with the white space collapsed: a text which is wrapped again says the same.
    private static String flat(final Path file) throws IOException {
        return Files.readString(file, StandardCharsets.UTF_8).replaceAll("\\s+", " ");
    }
}
