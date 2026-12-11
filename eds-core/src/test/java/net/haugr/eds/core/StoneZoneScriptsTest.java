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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * <p>The stone runs in UTC and stores UTC: the image starts the JVM with
 * {@code -Duser.timezone=UTC}, which beats a zone an operator passes with
 * {@code -e TZ=...}, and sets no zone of its own; the scripts which start a stone
 * pass none either (R9-DATA-1). The files are looked at as text, as in
 * {@link ScriptsProxyTest}.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class StoneZoneScriptsTest {

    private static final String ENTRYPOINT =
            "ENTRYPOINT [\"java\", \"-Duser.timezone=UTC\", \"-jar\", \"/app/eds.jar\"]";
    private static final Pattern IMAGE_ZONE = Pattern.compile("TZ|/etc/localtime|/etc/timezone|tzdata");
    private static final Pattern SCRIPT_ZONE = Pattern.compile("TZ=|\\bTZ\\b");

    @Test
    void testTheImageStartsTheJvmInUtcAndSetsNoZoneOfItsOwn() throws IOException {
        final List<String> lines = lines("accessories/podman/Containerfile");

        assertEquals(1, lines.stream().filter(line -> line.strip().equals(ENTRYPOINT)).count(),
                "The ENTRYPOINT is " + ENTRYPOINT);
        final List<String> zone = lines.stream().filter(line -> IMAGE_ZONE.matcher(line).find()).toList();
        assertTrue(zone.isEmpty(), "The image sets no zone of its own: " + zone);
    }

    @Test
    void testTheScriptsWhichStartAStoneSetNoZone() throws IOException {
        for (final String name : List.of("eds.sh", "accessories/podman/stone")) {
            final List<String> zone = lines(name).stream().filter(line -> SCRIPT_ZONE.matcher(line).find()).toList();
            assertTrue(zone.isEmpty(), name + " passes no zone to a stone: " + zone);
        }
    }

    private static List<String> lines(final String name) throws IOException {
        final Path root = Path.of("..").toAbsolutePath().normalize();
        assumeTrue(Files.isRegularFile(root.resolve("eds.sh")), "The scripts are not next to the module");

        return Files.readAllLines(root.resolve(name), StandardCharsets.UTF_8);
    }
}
