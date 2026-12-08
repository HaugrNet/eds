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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.vertx.core.http.impl.HttpUtils;
import java.util.Locale;
import net.haugr.eds.quarkus.PlainPath.Reason;
import org.junit.jupiter.api.Test;

/**
 * <p>The plain form of a path under {@code /api/v1} (T5-1b): the table of what is refused, with the reason, and of
 * what is not, and the way Vert.x reads the paths the rule depends on, so a change of it fails here.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PlainPathTest {

    private static final String API = "/api/v1";
    private static final String ID = "4c5bc2c6-0fa5-4c3a-9d1e-1a2b3c4d5e6f";
    private static final String TYPES = API + "/dataTypes/";
    private static final String KEYS = API + "/status/keys/";

    /** What the request has as its path, as Vert.x cuts it: no query, no scheme and authority. */
    static String pathOf(final String uri) {
        final int query = uri.indexOf('?');
        final String path = (query < 0) ? uri : uri.substring(0, query);
        final int authority = path.indexOf("://");
        return ((authority > 0) && (path.indexOf('/') == authority + 1)) ? path.substring(path.indexOf('/', authority + 3)) : path;
    }

    /** The decision as the filter takes it: the normalised path is that of Vert.x, or null where it refuses the escapes. */
    static Reason of(final String uri) {
        String normalised;
        try {
            normalised = HttpUtils.normalizePath(pathOf(uri));
        } catch (IllegalArgumentException _) {
            normalised = null;
        }
        return PlainPath.refusal(uri, normalised);
    }

    private static void assertPlain(final String... uris) {
        for (final String uri : uris) {
            assertNull(of(uri), uri);
        }
    }

    private static void assertRefused(final Reason reason, final String... uris) {
        for (final String uri : uris) {
            assertEquals(reason, of(uri), uri);
        }
    }

    @Test
    void testPlainPaths() {
        assertPlain(API, API + "/", API + "/version", API + "/data/" + ID + "/content", API + "/data/" + ID + "/content/",
                API + "/data/" + ID + "/content?token=a%2Fb%3D&x=1", API + "/data/" + ID.toUpperCase(Locale.ROOT) + "/content",
                API + "/openapi.json", API + "/socket?x=1", API + "/circles/" + ID + "/features/chat/entries", API + "/circles/" + ID + "/features/my-chat",
                API + "/members/login?a=//..%ZZ", API + "/a.b", API + "/etc.x", API + "/a-b", API + "/-", API + "/a--b", API + "/_x");
    }

    @Test
    void testPlainNames() {
        for (final String base : new String[] { TYPES, KEYS }) {
            assertPlain(base + "a%2Fb", base + "%C3%A6", base + "a%20b", base + "etc.", base + "a%25b", base + "a%23b", base + "a%3Fb", base + "x+y",
                    base + "~", base + "a-b", base + "load1x-type7", base + "resource-type", base + "-", base + "a--b", base + "x%2By", base + "a.b",
                    base + "!$&'()*+,:=@", base + "%C3%A6%F0%9F%98%80", base + "%2F", base + "a%5Cb", base + "...", base + "a..", base + "..a",
                    base + "a%2Fb%2F", base + "%2F.a");
        }
        // The names of the positions are the only segments of their own; the fixed word of the same prefix is plain too.
        assertPlain(TYPES, TYPES + "processDataType", TYPES + "fetchDataTypes", API + "/status/keys", API + "/status");
    }

    @Test
    void testNotRootedInTheApi() {
        // The router takes them to an endpoint of the API all the same.
        assertRefused(Reason.NOT_ROOTED, "//api/v1/version", "/./api/v1/version", "/x/../api/v1/version", "/%61pi/v1/version", "/api//v1/x",
                "///api/v1/x", "//api/v1", "/api/./v1/x");
        assertRefused(Reason.ORIGIN_FORM, "http://h/api/v1/x", "https://h:8443/api/v1/data/" + ID + "/content");
    }

    @Test
    void testEmptyAndDotSegments() {
        assertRefused(Reason.EMPTY, API + "//x", API + "/x//", API + "//", API + "/data//content", TYPES + "/a", API + "/a//b/");
        assertRefused(Reason.DOT, API + "/data/" + ID + "/./content", API + "/data/../x", API + "/.", API + "/..", API + "/a/.", TYPES + "..",
                TYPES + ".", KEYS + "..", API + "/../v1/x");
    }

    @Test
    void testCharactersOfThePlainSegments() {
        assertRefused(Reason.CHARACTER, API + "/data/" + ID + "/content.", API + "/data/" + ID + "/content;x=1", API + "/data/" + ID + ";/content",
                API + "/data/" + ID + "\\content", API + "/data/" + ID + "/content%5C", API + "/data/%2e/content", API + "/data/%2E/content",
                API + "/data/" + ID + "%2fcontent", API + "/data/" + ID + "%2Fcontent", API + "/data/" + ID + "/content%0a", API + "/data/" + ID + "/content%0A",
                API + "/data/" + ID + "/content%00", API + "/data/a%252fb", API + "/%76ersion", API + "/a b", API + "/a\tb", API + "/a#b", API + "/a\u0080b",
                API + "/a\u007fb", API + "/æ", API + "/*", API + "/a+b", API + "/a~b", API + "/a,b", API + "/a:b", API + "/a@b", API + "/...",
                API + "/a.", API + "/a%20b", API + "/a%2Fb");
    }

    @Test
    void testCharactersOfTheNames() {
        for (final String base : new String[] { TYPES, KEYS }) {
            assertRefused(Reason.CHARACTER, base + "a;b", base + "a\\b", base + "a[b", base + "a{b", base + "a\"b", base + "a^b", base + "a b", base + "a#b",
                    base + "a|b", base + "a<b", base + "a>b", base + "a`b", base + "æ", base + "a\u0080", base + "a\u007f");
        }
    }

    @Test
    void testEscapesOfTheNames() {
        for (final String base : new String[] { TYPES, KEYS }) {
            // Upper case hex, two digits, strictly: Vert.x reads %+A as an escape, so the filter must not.
            assertRefused(Reason.ESCAPE, base + "a%2f", base + "%0A", base + "%0a", base + "%00", base + "%1F", base + "%7F", base + "%", base + "%4",
                    base + "%GG", base + "%+A", base + "%-1", base + "a%%b", base + "a%2", base + "%2G", base + "%G2", base + "%c3%a6");
            assertRefused(Reason.UNRESERVED_ESCAPE, base + "%44", base + "process%44ataType", base + "%7E", base + "%7e", base + "%41", base + "%5A",
                    base + "%61", base + "%7a", base + "%30", base + "%2D", base + "%2E", base + "%5F", base + "a%2F%2E%2Fb", base + "%2e%2e");
            // A decoding proxy reads these as a path of its own: the dot components between decoded slashes.
            assertRefused(Reason.DOT, base + "..%2F..%2Fdata%2F" + ID + "%2Fcontent", base + "a%5C..%5Cb", base + "%2F..", base + "..%2F", base + "a%2F.%2Fb",
                    base + "a%2F..%2Fb", base + ".%5C");
        }
    }

    @Test
    void testAMalformedEscapeOnAnyPathIsRefused() {
        assertRefused(Reason.ESCAPE, "/%ZZ", "/assets/x%", "/api/v1/version%ZZ", "/api/v1/dataTypes/%4", "/index.html%", "/a%G0b?x=1", API + "/a%", "/%61pi/v1/%ZZ");
        // The query is no part of the rule.
        assertPlain("/index.html?q=%ZZ", "/api/v1/version?q=%ZZ%", "/x?%");
    }

    @Test
    void testWhatIsNotOfTheApiIsLeftAlone() {
        assertPlain("/", "/index.html", "//index.html", "/assets/a%20b.js", "/apix/v1/x", "/api", "/api/v2/x", "/API/V1/members/login", "/api/V1/x",
                "/q/health", "/a/b/../c", "/a;b", "/api/v1x", "/api/v1;x", "/some/api/v1/x", "/.well-known/x", "/api/v1x/a//b");
    }

    @Test
    void testTheApiGetsItsHeadersAlsoWhereTheEscapesCantBeRead() {
        // The router reads no path with a malformed escape (null): the target as sent decides, for the headers of the 400.
        assertTrue(PlainPath.isApi("/api/v1/version%ZZ", null));
        assertTrue(PlainPath.isApi("/api/v1?x=%ZZ", null));
        assertTrue(PlainPath.isApi("/api/v1", "/api/v1"));
        assertTrue(PlainPath.isApi("/%61pi/v1/x", "/api/v1/x"));
        assertFalse(PlainPath.isApi("/%61pi/v1/%ZZ", null));
        assertFalse(PlainPath.isApi("/index.html%", null));
        assertFalse(PlainPath.isApi("/api/v1x", "/api/v1x"));
        assertFalse(PlainPath.isApi("/api/v1;x", "/api/v1;x"));
    }

    @Test
    void testHowVertxReadsThePaths() {
        // What the rule depends on: a change of Vert.x which makes any of these differ must make this test fail.
        assertEquals("/api/v1/x", HttpUtils.normalizePath("//api/v1//x"));
        assertEquals("/a/b", HttpUtils.normalizePath("/a/./b"));
        assertEquals("/x", HttpUtils.normalizePath("/%2e%2e/x"));
        assertEquals("/x%2fy", HttpUtils.normalizePath("/x%2fy"));
        assertEquals("/x%0ay", HttpUtils.normalizePath("/x%0ay"));
        assertEquals("/A", HttpUtils.normalizePath("/%41"));
        assertEquals("/", HttpUtils.normalizePath("/x/.."));
        assertEquals("/a/", HttpUtils.normalizePath("/a/."));
        assertEquals("/api/v1/a%2F./b", HttpUtils.normalizePath("/api/v1/a%2F%2E/b"));
        // Lax: %+A is read as an escape (so the filter checks the digits itself); the others throw.
        assertDoesNotThrow(() -> HttpUtils.normalizePath("/x%+Ay"));
        assertThrows(IllegalArgumentException.class, () -> HttpUtils.normalizePath("/x%GG"));
        assertThrows(IllegalArgumentException.class, () -> HttpUtils.normalizePath("/x%4"));
        assertThrows(IllegalArgumentException.class, () -> HttpUtils.normalizePath("/x%"));
        assertThrows(IllegalArgumentException.class, () -> HttpUtils.normalizePath("/x%-1"));
        // The marks of a name, and the escapes of its other bytes, are copied as they are.
        assertEquals("/api/v1/a+b/!$&'()*,:=@/%C3%A6/%F0%9F%98%80/%20", HttpUtils.normalizePath("/api/v1/a+b/!$&'()*,:=@/%C3%A6/%F0%9F%98%80/%20"));
    }
}
