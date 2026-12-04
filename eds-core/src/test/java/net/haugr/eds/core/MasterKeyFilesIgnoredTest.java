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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * <p>The files of a MasterKey which {@code eds.sh} keeps next to itself (in
 * {@code accessories/podman}) are never committed: the next one of a
 * replacement and the retired one are ignored by git, as the current one is.
 * This guards that directory only; the stone script keeps its files in the
 * home of the stone (STONE_HOME), outside the repository.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeyFilesIgnoredTest {

    private static final int SECONDS = 20;

    @ParameterizedTest
    @ValueSource(strings = {"masterkey", "masterkey.next", "masterkey.retired"})
    void testTheFilesOfAMasterKeyAreIgnoredByGit(final String name) throws InterruptedException {
        final Path root = Path.of("..").toAbsolutePath().normalize();
        assumeTrue(Files.isDirectory(root.resolve("accessories/podman")), "accessories/podman is not next to the module");
        assumeTrue(git(root, "rev-parse --is-inside-work-tree") == 0, "There is no git, or the source is not a work tree");

        // 0: ignored; 1: not ignored.
        assertEquals(0, git(root, "check-ignore -q accessories/podman/" + name), name + " is not ignored by git");
    }

    /**
     * The exit code of git, or -1 if it can't be run (the tests then assume it away). The command is constant; the
     * directory and the arguments (constants of this test) come in the environment, and the shell splits the arguments.
     */
    private static int git(final Path root, final String arguments) throws InterruptedException {
        try {
            final ProcessBuilder builder = new ProcessBuilder("bash", "-c", "exec git -C \"$EDS_ROOT\" $EDS_GIT_ARGUMENTS")
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD);
            builder.environment().put("EDS_ROOT", root.toString());
            builder.environment().put("EDS_GIT_ARGUMENTS", arguments);
            final Process process = builder.start();
            if (!process.waitFor(SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return -1;
            }
            return process.exitValue();
        } catch (IOException _) {
            return -1;
        }
    }
}
