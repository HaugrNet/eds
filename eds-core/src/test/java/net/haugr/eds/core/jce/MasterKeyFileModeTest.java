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
package net.haugr.eds.core.jce;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A MasterKey file which the group or others may read is still read, and the
 * stone warns of it once.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeyFileModeTest {

    @TempDir
    Path directory;

    @BeforeEach
    void posixOnly() {
        assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"), "POSIX file modes");
    }

    private Path file(final String name, final String mode) throws IOException {
        final Path path = Files.write(directory.resolve(name), new byte[32]);
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(mode));
        return path;
    }

    @Test
    void testAFileOnlyItsOwnerReadsIsNotExposed() throws IOException {
        final Path path = file("own", "rw-------");

        assertFalse(MasterKeyFileMode.exposed(path));
        assertFalse(MasterKeyFileMode.warnIfExposed(path));
        assertFalse(MasterKeyFileMode.exposed(file("readonly", "r--------")));
    }

    @Test
    void testAFileTheGroupOrOthersReadIsExposed() throws IOException {
        assertTrue(MasterKeyFileMode.exposed(file("group", "rw-r-----")));
        assertTrue(MasterKeyFileMode.exposed(file("others", "rw----r--")));
        assertTrue(MasterKeyFileMode.exposed(file("all", "rw-r--r--")));
        // Writing or running alone gives nobody the secret.
        assertFalse(MasterKeyFileMode.exposed(file("written", "rw--w---x")));
    }

    @Test
    void testTheWarningIsGivenOnceForAFile() throws IOException {
        final Path path = file("once", "rw-r--r--");

        assertTrue(MasterKeyFileMode.warnIfExposed(path));
        assertFalse(MasterKeyFileMode.warnIfExposed(path));
        assertFalse(MasterKeyFileMode.warnIfExposed(directory.resolve(".").resolve("once")));
    }

    @Test
    void testTheFilesRememberedAreBoundedAndTheOldestIsWarnedAboutAgain() throws IOException {
        final Path first = file("bounded-0", "rw-r--r--");
        assertTrue(MasterKeyFileMode.warnIfExposed(first));
        for (int i = 1; i <= MasterKeyFileMode.MAX_WARNED; i++) {
            assertTrue(MasterKeyFileMode.warnIfExposed(file("bounded-" + i, "rw-r--r--")));
        }

        // The first was forgotten for the room of the newest.
        assertTrue(MasterKeyFileMode.warnIfExposed(first));
    }

    @Test
    void testAFileWhoseModesCantBeReadIsNotExposed() {
        assertFalse(MasterKeyFileMode.exposed(directory.resolve("missing")));
        assertFalse(MasterKeyFileMode.warnIfExposed(directory.resolve("missing")));
    }

    @Test
    void testTheSourceIsReadAndWarnedAbout() throws IOException {
        final Path path = file("source", "rw-r--r--");

        assertArrayEquals(new byte[32], MasterKey.readMasterKeySecretFromUrl(path.toUri().toString()));
        // The read has warned already.
        assertFalse(MasterKeyFileMode.warnIfExposed(path));
    }
}
