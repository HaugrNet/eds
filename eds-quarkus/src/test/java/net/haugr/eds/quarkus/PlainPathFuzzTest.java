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
package net.haugr.eds.quarkus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.vertx.core.http.HttpMethod;
import io.vertx.core.http.impl.HttpUtils;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

/**
 * <p>What the plain form of a path guarantees (T5-1b), proven over generated paths and with the functions of the
 * stone as the oracles: for every path which passes, what Vert.x makes of it is the path itself, so the size class
 * and the upload test of the stone read what the proxy read; and a proxy which decodes everything before it
 * decides sees an upload exactly where the stone does.</p>
 *
 * <p>The paths are built of the words an API path has and of the tricks which make a path non-plain, then
 * changed at random, so that a good part of them passes the prefix; the test fails if too few do.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PlainPathFuzzTest {

    private static final int PATHS = 100_000;

    private static final HttpMethod[] METHODS = { HttpMethod.GET, HttpMethod.POST, HttpMethod.PUT, HttpMethod.DELETE, HttpMethod.HEAD, HttpMethod.OPTIONS,
            HttpMethod.PATCH };
    private static final String[] PREFIXES = { "/api/v1", "/api/v1", "/api/v1", "/api/v1", "/api/v1", "/api/v1", "/api/v1", "/api//v1", "/Api/v1", "/api/v1x", "//api/v1" };
    // What most segments are, so that a good part of the paths passes; the tricks are the rest.
    private static final String[] PLAIN = { "data", "dataTypes", "status", "keys", "content", "login", "processDataType", "U", "a-b", "thumbnail", "addData",
            "members", "x.y", "4c5bc2c6-0fa5-4c3a-9d1e-1a2b3c4d5e6f" };
    private static final String[] WORDS = { "data", "dataTypes", "status", "keys", "content", "login", "processDataType", "U", "a-b", ".", "..", "...", "",
            "%2e", "%2E", "%2f", "%2F", "%41", "%7E", "a%2Fb", "%25", "%0A", "%5C", ";x", "x.", "~", "thumbnail", "addData", "members", "x%2F..%2Fdata",
            "a+b", "!$&'()*+,:=@", "x@y:z", "%20", "%C3%A6", "%F0%9F%98%80", "%E2%82%AC%20x", "a%2Fb%5Cc", "%2B", "%3D" };
    private static final String MUTATIONS = "/.%0123456789ABCDEFabcdef;\\-~+!$&'()*,:=@";

    @Test
    void testAPathWhichPassesIsReadAlikeByTheStoneAndByAProxy() {
        final SplittableRandom random = new SplittableRandom(14);
        Count count = new Count(0, 0);
        for (int i = 0; i < PATHS; i++) {
            final String uri = generate(random);
            final String path = PlainPathTest.pathOf(uri);
            if (PlainPathTest.of(uri) == null) {
                count = count.plus(check(uri, path));
            }
        }
        // A fuzz which passes nothing proves nothing.
        assertTrue(count.passed() >= PATHS / 5, "Only " + count.passed() + " of " + PATHS + " paths of the fuzz are plain.");
        // Nor does one which has no upload in it, which is what (iii) is about.
        assertTrue(count.uploads() >= 100, "Only " + count.uploads() + " plain uploads in the fuzz.");
    }

    private record Count(int passed, int uploads) {
        Count plus(final Count other) {
            return new Count(passed + other.passed, uploads + other.uploads);
        }
    }

    // The paths which pass and are in the API; the others are not the claim, but they are counted for the size of the sample.
    private static Count check(final String uri, final String path) {
        if (!"/api/v1".equals(path) && !path.startsWith("/api/v1/")) {
            return new Count(0, 0);
        }
        int uploads = 0;
        final String normalised = HttpUtils.normalizePath(path);
        // (i) the identity: nothing of the path is changed by the reading of Vert.x.
        assertEquals(path, normalised, uri);
        final String decoded = decodedAll(path);
        for (final HttpMethod method : METHODS) {
            // (ii) the class, and the upload, are those of the raw path as well.
            assertEquals(BodyLimit.classOf(method, normalised), BodyLimit.classOf(method, path), method + " " + uri);
            assertEquals(BodyLimit.isUpload(method, normalised), BodyLimit.isUpload(method, path), method + " " + uri);
            uploads += BodyLimit.isUpload(method, path) ? 1 : 0;
            // (iii) a proxy which decodes everything: an upload on both readings or on neither.
            assertEquals(BodyLimit.isUpload(method, path), BodyLimit.isUpload(method, decoded), method + " " + uri + " decoded " + decoded);
            if (BodyLimit.classOf(method, path) != BodyLimit.classOf(method, decoded)) {
                assertTrue(inAName(path), "The class changes by decoding, with no escape in a name: " + method + ' ' + uri);
            }
        }
        return new Count(1, uploads);
    }

    // The two positions of the names, as the stone says them: the one segment after /dataTypes and after /status/keys.
    private static boolean inAName(final String path) {
        final String[] segments = path.substring(1).split("/", -1);
        int at = -1;
        if ((segments.length > 3) && "dataTypes".equals(segments[2])) {
            at = 3;
        } else if ((segments.length > 4) && "status".equals(segments[2]) && "keys".equals(segments[3])) {
            at = 4;
        }
        return (at > 0) && (segments[at].contains("%2F") || segments[at].contains("%5C"));
    }

    private static String generate(final SplittableRandom random) {
        final StringBuilder uri = new StringBuilder(PREFIXES[random.nextInt(PREFIXES.length)]);
        if (random.nextInt(6) == 0) {
            // The shape of the upload, which is what the proxy and the stone must read alike.
            final String[] words = random.nextBoolean() ? WORDS : PLAIN;
            uri.append("/data/").append(words[random.nextInt(words.length)]).append("/content").append(random.nextBoolean() ? "/" : "");
        }
        for (int segments = random.nextInt(4); segments > 0; segments--) {
            final String[] words = random.nextInt(4) == 0 ? WORDS : PLAIN;
            uri.append('/').append(words[random.nextInt(words.length)]);
        }
        for (int changes = random.nextInt(8) / 5; changes > 0; changes--) {
            final int at = random.nextInt(uri.length() + 1);
            final char c = MUTATIONS.charAt(random.nextInt(MUTATIONS.length()));
            if (random.nextBoolean() || (at == uri.length())) {
                uri.insert(at, c);
            } else {
                uri.setCharAt(at, c);
            }
        }
        if (random.nextInt(4) == 0) {
            uri.append("?q=").append(WORDS[random.nextInt(WORDS.length)]);
        }
        return uri.toString();
    }

    /**
     * What a proxy which decodes everything before it decides sees (nginx's {@code $uri}): every escape decoded
     * as UTF-8, the slashes merged, the dot segments resolved. Written here and not taken from Vert.x, which is the
     * other reading.
     */
    static String decodedAll(final String path) {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int i = 0;
        while (i < path.length()) {
            final char c = path.charAt(i);
            if ((c == '%') && (i + 2 < path.length()) && isHex(path.charAt(i + 1)) && isHex(path.charAt(i + 2))) {
                bytes.write(Integer.parseInt(path.substring(i + 1, i + 3), 16));
                i += 3;
            } else {
                final byte[] utf8 = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
                bytes.write(utf8, 0, utf8.length);
                i++;
            }
        }
        final List<String> kept = new ArrayList<>();
        final String[] segments = bytes.toString(StandardCharsets.UTF_8).split("/", -1);
        for (int at = 0; at < segments.length; at++) {
            final boolean last = at == segments.length - 1;
            if ("..".equals(segments[at])) {
                if (!kept.isEmpty()) {
                    kept.removeLast();
                }
                if (last) {
                    kept.add("");
                }
            } else if (".".equals(segments[at])) {
                if (last) {
                    kept.add("");
                }
            } else if (!segments[at].isEmpty() || last) {
                kept.add(segments[at]);
            }
        }
        final String joined = "/" + String.join("/", kept);
        return joined.startsWith("//") ? joined.substring(1) : joined;
    }

    private static boolean isHex(final char c) {
        return Character.digit(c, 16) >= 0;
    }

    @Test
    void testTheOracleOfTheProxyReadsAsItsModelSays() {
        // The model is only as good as its own cases: the decoded slash, the dots, the merged slashes.
        assertEquals("/api/v1/data/U/content", decodedAll("/api/v1/x/y/..%2F..%2Fdata%2FU%2Fcontent"));
        assertEquals("/a/b", decodedAll("/a//b"));
        assertEquals("/a/", decodedAll("/a/b/.."));
        assertEquals("/b", decodedAll("/a/../b"));
        assertEquals("/a/b", decodedAll("/a%2Fb"));
        assertEquals("/%ZZ", decodedAll("/%25ZZ"));
        assertNotNull(decodedAll("/%"));
    }
}
