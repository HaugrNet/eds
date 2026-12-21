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
 * <p>The nginx example buffers ordinary requests before the stone can refuse them.
 * Only file uploads may use the higher body size limit. The example must also
 * serve the same HTTP challenge files before and after HTTPS is enabled.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ProxyTemplatesTest {

    private static final Pattern NGINX_LIMIT = Pattern.compile("client_max_body_size\\s+(\\d+)m;");
    // The lines of the nginx map which decides what is the plain upload: the key, the PUT and the GET/HEAD line.
    private static final Pattern NGINX_MAP_LINE = Pattern.compile("(?m)^\\s*(map \"\\$request_method[^\\n]*|\"~\\^(?:PUT|\\(GET\\|HEAD\\))[^\\n]*)$");
    private static final long FILE_MEBIBYTES = 1100;
    private static final long API_MEBIBYTES = 17;

    @Test
    void testOnlyTheUploadOfAFileMayBeAsLargeAsAFile() throws IOException {
        final Path root = Path.of("..").toAbsolutePath().normalize();
        final Path file = root.resolve("accessories/podman/stone");
        assumeTrue(Files.isRegularFile(file), "The stone script is not next to the module");
        final String script = Files.readString(file, StandardCharsets.UTF_8);

        // nginx: the limit of the server, and the larger one in the location of the content only, which passes on the plain upload
        // or download only: a map of the method, the length and encoding of the body and the URI as the client wrote it.
        assertEquals(List.of(API_MEBIBYTES, FILE_MEBIBYTES), limits(script), "the server allows the API's size, the upload of content a file's");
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

        final Path guide = root.resolve("RUNNING.md");
        if (Files.isRegularFile(guide)) {
            final String text = Files.readString(guide, StandardCharsets.UTF_8);
            assertEquals(mapLines(script), mapLines(text), "the guide's nginx map is the same as the script's");
            assertEquals(3, mapLines(text).size(), "the map has its key, the PUT line and the GET/HEAD line");
        }
    }

    @Test
    void testCertificateIssuanceAndRenewalUseTheSameWebroot() throws IOException {
        final Path root = Path.of("..").toAbsolutePath().normalize();
        final Path file = root.resolve("accessories/podman/stone");
        final Path guide = root.resolve("RUNNING.md");
        assumeTrue(Files.isRegularFile(file) && Files.isRegularFile(guide), "The proxy example is not next to the module");
        final String script = Files.readString(file, StandardCharsets.UTF_8);
        for (final String text : List.of(script, Files.readString(guide, StandardCharsets.UTF_8))) {
            final String example = String.join(" ", text.lines().map(String::strip).toList());
            assertTrue(example.contains("location ^~ /.well-known/acme-challenge/ { root /var/www/letsencrypt; try_files $uri =404; }"),
                    "nginx serves the HTTP challenge from the Certbot webroot");
            assertTrue(example.contains("certbot certonly --webroot -w /var/www/letsencrypt"), "first issuance uses the same webroot");
            assertTrue(example.contains("certbot renew --cert-name stone.example.com --dry-run --run-deploy-hooks"),
                    "the renewal check exercises the reload hook");
        }
        assertTrue(script.contains("location / { return 301 https://$host$request_uri; }"), "the redirect leaves the challenge location accessible");
    }

    private static List<String> mapLines(final String text) {
        final Matcher matcher = NGINX_MAP_LINE.matcher(text);
        final List<String> found = new ArrayList<>();
        while (matcher.find()) {
            found.add(matcher.group(1).strip());
        }
        return found;
    }

    private static List<Long> limits(final String text) {
        final Matcher matcher = NGINX_LIMIT.matcher(text);
        final List<Long> found = new ArrayList<>();
        while (matcher.find()) {
            found.add(Long.parseLong(matcher.group(1)));
        }
        return found;
    }
}
