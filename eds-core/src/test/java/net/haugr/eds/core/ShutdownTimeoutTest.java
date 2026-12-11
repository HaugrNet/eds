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

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * <p>The stone finishes the requests it has when it is stopped for at most
 * {@code quarkus.shutdown.timeout}; the container is killed after the
 * {@code --stop-timeout} of the scripts which start it. If the stop timeout
 * were not the longer, the container would be killed in the middle of a
 * request which the stone was still allowed to finish: a write cut off. The
 * three numbers live in three files, so this keeps them apart.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ShutdownTimeoutTest {

    private static final Pattern SHUTDOWN = Pattern.compile("(?m)^quarkus\\.shutdown\\.timeout=(\\d+)([SM])\\s*$");
    private static final Pattern STOP = Pattern.compile("--stop-timeout\\s+(\\d+)");
    private static final int SECONDS_OF_A_MINUTE = 60;

    @Test
    void testTheContainerOutlivesTheShutdownOfTheStone() throws IOException {
        final Path root = Path.of("..").toAbsolutePath().normalize();
        final Path properties = root.resolve("eds-quarkus/src/main/resources/application.properties");
        assumeTrue(Files.isRegularFile(properties), "The properties of the stone are not next to the module");
        final Matcher shutdown = SHUTDOWN.matcher(Files.readString(properties, StandardCharsets.UTF_8));
        assertTrue(shutdown.find(), "application.properties has no quarkus.shutdown.timeout in seconds or minutes");
        final long shutdownSeconds = Long.parseLong(shutdown.group(1)) * ("M".equals(shutdown.group(2)) ? SECONDS_OF_A_MINUTE : 1);

        // The stone script (podman/stone) and the one of the build (eds.sh) both start the container.
        for (final String script : new String[] {"accessories/podman/stone", "eds.sh"}) {
            final Path file = root.resolve(script);
            assumeTrue(Files.isRegularFile(file), script + " is not next to the module");
            final Matcher stop = STOP.matcher(Files.readString(file, StandardCharsets.UTF_8));
            int found = 0;
            while (stop.find()) {
                found++;
                final long stopSeconds = Long.parseLong(stop.group(1));
                assertTrue(stopSeconds > shutdownSeconds,
                        script + " stops the container after " + stopSeconds + " s, the stone may take " + shutdownSeconds + " s to shut down");
            }
            assertTrue(found > 0, script + " has no --stop-timeout");
        }
    }
}
