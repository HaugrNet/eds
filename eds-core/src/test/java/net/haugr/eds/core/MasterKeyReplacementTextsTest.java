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
        final Path guide = root.resolve("RUNNING.md");
        assumeTrue(Files.isRegularFile(script) && Files.isRegularFile(guide), "The scripts are not next to the module");
        final String stone = Files.readString(script, StandardCharsets.UTF_8);
        final String text = Files.readString(guide, StandardCharsets.UTF_8);

        assertTrue(stone.contains("made ONCE, on one stone, and the\n  SAME file is given to every other stone"), "the help says it is made once, and the same file given to the others");
        assertTrue(stone.contains("Make it once: give the SAME"), "what the script says after it made the next MasterKey says the same");
        assertTrue(text.contains("Make the new source **once**"), "the guide says the new source is made once");
        assertTrue(text.contains("give the **same** source to every stone of the database"), "the guide says every stone gets the same one");
        assertFalse(stone.contains("every stone of the database does steps 1 and 2"), "no stone is told to make its own next MasterKey");
    }
}
