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
 * environment: curl uses {@code http_proxy} for {@code localhost} too. So every
 * {@code curl} of the scripts and of the guide has {@code -q --noproxy '*'}, except
 * the ones which fetch from a named public host (the allowed list below): those
 * may, and have to, use the proxy. The test looks at every command which runs curl,
 * whatever its URL looks like, so a new form can't slip past it.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ScriptsProxyTest {

    // A command which runs curl: curl as a word, followed by something (not the prose "curl needs ...", not "command -v curl").
    private static final Pattern CURL = Pattern.compile("(^|[\\s|(`$;&{])curl\\s+\\S");
    private static final Pattern NO_PROXY_FIRST = Pattern.compile("curl\\s+-q\\s+--noproxy\\s+(['\"]?)\\*\\1(\\s|$)");
    // The start or the end of a code block; a line of prose may start with a word in the same marks.
    private static final Pattern FENCE = Pattern.compile("```\\w*\\s*");
    // Commands which fetch from a named public host use the proxy of the environment on purpose.
    private static final List<String> PUBLIC_HOSTS = List.of("nodejs.org", "eds-quarkus/.quinoa/cache/node-");
    private static final List<String> FILES = List.of("eds.sh", "accessories/podman/stone", "accessories/test/proxy-uri.sh", "RUNNING.md",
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
            final List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (final String command : commands(name.endsWith(".md") ? fenced(lines) : lines)) {
                if (isCurlCommand(command)) {
                    checked++;
                    if (!NO_PROXY_FIRST.matcher(command).find() && PUBLIC_HOSTS.stream().noneMatch(command::contains)) {
                        bad.add(name + ": " + command.strip());
                    }
                }
            }
        }

        assertTrue(checked > 0, "No curl of a script was found: the test looks at nothing.");
        assertTrue(bad.isEmpty(), "A curl has not got -q --noproxy '*' first, and does not fetch from a public host: " + bad);
    }

    // The lines of the code blocks of a guide: its prose, which talks about curl, is not a command.
    private static List<String> fenced(final List<String> lines) {
        final List<String> code = new ArrayList<>();
        boolean inside = false;
        for (final String line : lines) {
            if (FENCE.matcher(line).matches()) {
                inside = !inside;
            } else if (inside) {
                code.add(line);
            }
        }
        return code;
    }

    // Whether the command runs curl; a line of prose or a check that curl is installed does not.
    private static boolean isCurlCommand(final String command) {
        final String line = command.strip();
        return CURL.matcher(line).find() && !line.startsWith("#") && !line.contains("command -v curl") && !line.contains("This needs curl");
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
