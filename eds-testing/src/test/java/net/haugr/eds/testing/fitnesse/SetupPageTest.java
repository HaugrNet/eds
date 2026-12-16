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
package net.haugr.eds.testing.fitnesse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Tests that the Stone Administrator passphrase of the FitNesse Setup page is
 * the one of the {@link ControlEds} fixture. They are written in two places, as
 * the page is read by FitNesse and the fixture by Java, so a difference between
 * them fails here and not as a login which every suite is refused.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SetupPageTest {

    private static final Path SETUP = Path.of("FitNesseRoot", "EDS", "Setup.wiki");
    private static final Pattern ADMIN_PASSPHRASE = Pattern.compile("^!define ADMIN_PASSPHRASE\\s+\\{(.*)}\\s*$");

    @Test
    void testTheAdministratorPassphraseOfThePageIsTheOneOfTheFixture() throws IOException {
        final List<String> lines = Files.readAllLines(SETUP, StandardCharsets.UTF_8);

        final List<String> defined = lines.stream()
                .map(ADMIN_PASSPHRASE::matcher)
                .filter(Matcher::matches)
                .map(matcher -> matcher.group(1))
                .toList();

        assertEquals(1, defined.size(), "The Setup page defines ADMIN_PASSPHRASE once");
        assertFalse(defined.get(0).isBlank());
        assertEquals(ControlEds.ADMIN_PASSPHRASE, defined.get(0));
    }
}
