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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import net.haugr.eds.core.jce.EntropyVerifier.Result;
import net.haugr.eds.core.jce.EntropyVerifier.Violation;
import org.junit.jupiter.api.Test;

/**
 * The test vectors of the passphrase estimate, which Tolk's tests check as
 * well: the stone rates each as the file says. With the system property
 * {@code eds.vectors.update=true} the test writes the estimates and the
 * violations of the file again, from the stone's estimate.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class EntropyVectorsTest {

    /** The vectors, as Tolk's tests find them too. */
    static final String RESOURCE = "entropy-vectors.txt";
    private static final String SOURCE = "src/test/resources/net/haugr/eds/core/jce/" + RESOURCE;
    private static final EntropyVerifier VERIFIER = new EntropyVerifier();
    private static final int COLUMNS = 6;
    private static final double TOLERANCE = 0.0001;

    @Test
    void testTheStoneRatesTheVectorsAsTheFileSays() throws IOException {
        final List<String> lines = read();
        final List<String> written = new ArrayList<>();
        int vectors = 0;
        for (final String line : lines) {
            if (line.isEmpty() || line.startsWith("#")) {
                written.add(line);
            } else {
                final String[] columns = line.split("\t", -1);
                assertEquals(COLUMNS, columns.length, line);
                final Result result = VERIFIER.verify(secret(columns[0]), Integer.parseInt(columns[2]), Double.parseDouble(columns[3]), context(columns[1]));
                final String bits = String.format(Locale.ROOT, "%.4f", result.estimatedBits());
                final String violations = violations(result);
                written.add(String.join("\t", columns[0], columns[1], columns[2], columns[3], bits, violations));
                if (!Boolean.getBoolean("eds.vectors.update")) {
                    assertEquals(Double.parseDouble(columns[4]), result.estimatedBits(), TOLERANCE, line);
                    assertEquals(columns[5], violations, line);
                }
                vectors++;
            }
        }
        if (Boolean.getBoolean("eds.vectors.update")) {
            Files.writeString(Path.of(SOURCE), String.join("\n", written) + '\n', StandardCharsets.UTF_8);
        }
        assertTrue(vectors > 50, "Too few vectors: " + vectors);
    }

    /** The escapes of a secret: a code point, a raw byte, a backslash. */
    @Test
    void testTheEscapes() {
        assertEquals("a\\\u00E4", new String(secret("a\\\\\\u{E4}"), StandardCharsets.UTF_8));
        assertEquals(1, secret("\\x{FF}").length);
        assertEquals(4, secret("\\u{1F600}").length);
    }

    static byte[] secret(final String escaped) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        int i = 0;
        while (i < escaped.length()) {
            final char c = escaped.charAt(i);
            if ((c == '\\') && (i + 1 < escaped.length()) && (escaped.charAt(i + 1) == '\\')) {
                out.write('\\');
                i += 2;
            } else if ((c == '\\') && (i + 2 < escaped.length()) && (escaped.charAt(i + 2) == '{')) {
                final int end = escaped.indexOf('}', i);
                final int value = Integer.parseInt(escaped.substring(i + 3, end), 16);
                if (escaped.charAt(i + 1) == 'x') {
                    out.write(value);
                } else {
                    out.writeBytes(Character.toString(value).getBytes(StandardCharsets.UTF_8));
                }
                i = end + 1;
            } else {
                final int codePoint = escaped.codePointAt(i);
                out.writeBytes(Character.toString(codePoint).getBytes(StandardCharsets.UTF_8));
                i += Character.charCount(codePoint);
            }
        }

        return out.toByteArray();
    }

    private static String[] context(final String column) {
        return "-".equals(column) ? new String[0] : column.split("\\|");
    }

    private static String violations(final Result result) {
        final String names = result.violations().stream().sorted().map(Violation::name).collect(Collectors.joining(","));

        return names.isEmpty() ? "-" : names;
    }

    private static List<String> read() throws IOException {
        try (InputStream stream = EntropyVectorsTest.class.getResourceAsStream(RESOURCE)) {
            assertNotNull(stream);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }
    }
}
