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
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * <p>A request to the stone carries a passphrase or the MasterKey in clear, so no
 * script or example of the project may send one through the proxy of the
 * environment: curl uses {@code http_proxy} for {@code localhost} too. Every
 * {@code curl} which talks to a stone has {@code --noproxy} (and {@code -q}, so a
 * {@code .curlrc} can't add a proxy). The downloads from other hosts are not
 * covered: those may, and have to, use the proxy.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ScriptsProxyTest {

    private static final Pattern CURL = Pattern.compile("(^|[\\s|(`$])curl\\s+-");
    private static final Pattern STONE = Pattern.compile("localhost|127\\.0\\.0\\.1|\\$\\(apiUrl\\)|\\$EDS|\\$\\{PORT}");
    private static final List<String> FILES = List.of("eds.sh", "accessories/podman/stone", "RUNNING.md",
            "eds-quarkus/src/main/webui/scripts/click/run.sh");

    @Test
    void testEveryCurlWhichTalksToAStoneIgnoresTheProxyOfTheEnvironment() throws IOException {
        final Path root = Path.of("..").toAbsolutePath().normalize();
        assumeTrue(Files.isRegularFile(root.resolve("eds.sh")), "The scripts are not next to the module");
        final List<String> bad = new ArrayList<>();
        int checked = 0;

        for (final String name : FILES) {
            final Path file = root.resolve(name);
            if (!Files.isRegularFile(file)) {
                continue;
            }
            for (final String command : commands(Files.readAllLines(file, StandardCharsets.UTF_8))) {
                if (CURL.matcher(command).find() && STONE.matcher(command).find()) {
                    checked++;
                    if (!command.contains("--noproxy") || !command.contains("curl -q ")) {
                        bad.add(name + ": " + command.strip());
                    }
                }
            }
        }

        assertTrue(checked > 0, "No curl of a script talks to a stone: the test looks at nothing.");
        assertTrue(bad.isEmpty(), "A curl which talks to a stone has no -q --noproxy '*': " + bad);
    }

    /** The lines, with a line which ends in a backslash joined to the next. */
    private static List<String> commands(final List<String> lines) {
        final List<String> commands = new ArrayList<>();
        final StringBuilder command = new StringBuilder();
        for (final String line : lines) {
            if (line.endsWith("\\")) {
                command.append(line, 0, line.length() - 1).append(' ');
            } else {
                commands.add(command.append(line).toString());
                command.setLength(0);
            }
        }
        return commands;
    }
}
