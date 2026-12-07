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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * <p>The reverse proxies which the {@code stone} script describes receive a body
 * whole before the stone can refuse it, so the size they allow is what an
 * anonymous client can make them store: it may be a file's size for the upload of
 * a file only, and no more than what the stone takes for every other request.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ProxyTemplatesTest {

    private static final Pattern NGINX_LIMIT = Pattern.compile("client_max_body_size\\s+(\\d+)m;");
    private static final Pattern CADDY_LIMIT = Pattern.compile("max_size\\s+(\\d+)MiB");
    // The options of the reverse_proxy of the two handles of the Caddy block.
    private static final Pattern CADDY_UPLOAD_HANDLE = Pattern.compile("handle @upload \\{\\s+request_body \\{[^}]*\\}\\s+reverse_proxy [^{]*\\{([^}]*)\\}");
    private static final Pattern CADDY_OTHER_HANDLE = Pattern.compile("handle \\{\\s+request_body \\{[^}]*\\}\\s+reverse_proxy [^{]*\\{([^}]*)\\}");
    private static final Pattern CADDY_OTHER_MAX_SIZE = Pattern.compile("handle \\{\\s+request_body \\{\\s+max_size (\\d+MiB)");
    private static final Pattern CADDY_BUFFERS = Pattern.compile("request_buffers (\\d+MiB)");
    // The lines of the nginx map which decides what is the plain upload: the key, the PUT and the GET/HEAD line.
    private static final Pattern NGINX_MAP_LINE = Pattern.compile("(?m)^\\s*(map \"\\$request_method[^\\n]*|\"~\\^(?:PUT|\\(GET\\|HEAD\\))[^\\n]*)$");
    // Caddy tells the upload of a file by the URI as the client wrote it, with an id which has no dot, no slash and no percent sign.
    private static final String CADDY_MATCHER = "expression \"{http.request.orig_uri}.matches('^/api/v1/data/[0-9A-Za-z_-]+/content/?([?].*)?$')\"";
    private static final long FILE_MEBIBYTES = 1100;
    private static final long API_MEBIBYTES = 17;

    @Test
    void testOnlyTheUploadOfAFileMayBeAsLargeAsAFile() throws IOException {
        final Path root = Path.of("..").toAbsolutePath().normalize();
        final Path file = root.resolve("accessories/podman/stone");
        assumeTrue(Files.isRegularFile(file), "The stone script is not next to the module");
        final String script = Files.readString(file, StandardCharsets.UTF_8);

        // nginx: the limit of the server, and the larger one in the location of the content only, which passes on the plain upload
        // or download only (T5-1): a map of the method, the length and encoding of the body and the URI as the client wrote it.
        assertEquals(List.of(API_MEBIBYTES, FILE_MEBIBYTES), limits(NGINX_LIMIT, script), "the server allows the API's size, the upload of content a file's");
        final int server = script.indexOf("client_max_body_size 17m;");
        final int upload = script.indexOf("location ~ ^/api/v1/data/[^/]+/content/?$");
        final int uploadLimit = script.indexOf("client_max_body_size 1100m;");
        final int guard = script.indexOf("if ($stone_plain_upload = 0) {\n");
        final int refusal = script.indexOf("return 400;", guard);
        final int unbuffered = script.indexOf("proxy_request_buffering off;");
        final int other = script.indexOf("location / {");
        assertTrue((server > 0) && (server < upload), "the server's limit comes before the location of the upload");
        assertTrue((guard > upload) && (refusal > guard) && (unbuffered > refusal) && (unbuffered < other),
                "the location of the content refuses what is not the plain upload or download, before it passes anything on unbuffered");
        assertFalse(script.contains("limit_except"), "the map decides the method too: nothing of the content location is left to limit_except");
        assertTrue(script.contains("map \"$request_method|$http_content_length|$http_transfer_encoding|$request_uri\" $stone_plain_upload {"),
                "the map decides by the method, the body and the URI as sent, the URI last");
        assertTrue(script.indexOf("$stone_plain_upload {") < server, "the map is declared before the server");
        assertTrue((uploadLimit > upload) && (uploadLimit < other), "the file's size is allowed in the location of the upload only");

        // Caddy: the same, in the handle of the upload (PUT only) and in the other, and the guide shows the same.
        assertEquals(List.of(FILE_MEBIBYTES, API_MEBIBYTES), limits(CADDY_LIMIT, script), "the upload may be a file's size, every other request the API's");
        assertTrue(script.contains("method PUT\n"), "the Caddy handle of the upload takes the method PUT only");
        assertTrue(script.contains(CADDY_MATCHER), "Caddy tells the upload by the URI as sent and a plain id");
        assertFalse(script.contains("path_regexp ^"), "Caddy does not match the decoded path any more");
        final Path guide = root.resolve("RUNNING.md");
        if (Files.isRegularFile(guide)) {
            final String text = Files.readString(guide, StandardCharsets.UTF_8);
            assertEquals(List.of(FILE_MEBIBYTES, API_MEBIBYTES), limits(CADDY_LIMIT, text), "the guide has the same limits for Caddy");
            assertTrue(text.contains("method PUT\n"), "the guide's Caddy handle of the upload takes the method PUT only");
            assertTrue(text.contains(CADDY_MATCHER), "the guide's Caddy matcher is the same as the script's");
            assertEquals(mapLines(script), mapLines(text), "the guide's nginx map is the same as the script's");
            assertEquals(3, mapLines(text).size(), "the map has its key, the PUT line and the GET/HEAD line");
        }
    }

    @Test
    void testCaddyReceivesAnOrdinaryBodyWholeBeforeItDialsTheStoneButStreamsAnUpload() throws IOException {
        // HTTP4-2: Caddy passes a body on as it arrives, so a client which sends a byte a second holds a body of the stone
        // for as long as it likes; with request_buffers an ordinary body (17 MiB at most) reaches the stone whole. The upload
        // of a file must not be buffered: it is streamed to the database. Checked with Caddy 2.11 (a body sent a byte at a
        // time reached the stone only once complete, and a 20 MiB upload still streamed).
        final Path root = Path.of("..").toAbsolutePath().normalize();
        final Path file = root.resolve("accessories/podman/stone");
        assumeTrue(Files.isRegularFile(file), "The stone script is not next to the module");
        final List<String> texts = new ArrayList<>();
        texts.add(Files.readString(file, StandardCharsets.UTF_8));
        final Path guide = root.resolve("RUNNING.md");
        if (Files.isRegularFile(guide)) {
            texts.add(Files.readString(guide, StandardCharsets.UTF_8));
        }
        for (final String text : texts) {
            final Matcher upload = CADDY_UPLOAD_HANDLE.matcher(text);
            final Matcher other = CADDY_OTHER_HANDLE.matcher(text);
            assertTrue(upload.find() && other.find(), "the Caddy block has a handle for the upload and one for the rest");
            assertTrue(other.group(1).contains("request_buffers 17MiB"), "an ordinary body is received whole by Caddy first: " + other.group(1));
            // What Caddy buffers is what it allows: the two sizes of the ordinary handle are one number.
            final Matcher allowed = CADDY_OTHER_MAX_SIZE.matcher(text);
            final Matcher buffered = CADDY_BUFFERS.matcher(other.group(1));
            assertTrue(allowed.find() && buffered.find(), "the ordinary handle has a max_size and a request_buffers");
            assertEquals(allowed.group(1), buffered.group(1), "request_buffers equals max_size in the ordinary handle");
            assertFalse(upload.group(1).contains("request_buffers"), "the upload of a file is not buffered: " + upload.group(1));
            assertTrue(upload.group(1).contains("flush_interval -1"), "the upload is passed on as it arrives");
        }
    }

    private static List<String> mapLines(final String text) {
        final Matcher matcher = NGINX_MAP_LINE.matcher(text);
        final List<String> found = new ArrayList<>();
        while (matcher.find()) {
            found.add(matcher.group(1).strip());
        }
        return found;
    }

    private static List<Long> limits(final Pattern pattern, final String text) {
        final Matcher matcher = pattern.matcher(text);
        final List<Long> found = new ArrayList<>();
        while (matcher.find()) {
            found.add(Long.parseLong(matcher.group(1)));
        }
        return found;
    }
}
