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
    private static final Pattern CADDY_LIMIT = Pattern.compile("max_size\\s+(\\d+)MB");
    private static final long FILE_MEBIBYTES = 1100;
    private static final long API_MEBIBYTES = 17;

    @Test
    void testOnlyTheUploadOfAFileMayBeAsLargeAsAFile() throws IOException {
        final Path file = Path.of("..", "accessories", "podman", "stone").toAbsolutePath().normalize();
        assumeTrue(Files.isRegularFile(file), "The stone script is not next to the module");
        final String script = Files.readString(file, StandardCharsets.UTF_8);

        final List<Long> nginx = limits(NGINX_LIMIT, script);
        final List<Long> caddy = limits(CADDY_LIMIT, script);

        // nginx: the limit of the server, and the larger one of the location of the content upload.
        assertEquals(List.of(API_MEBIBYTES, FILE_MEBIBYTES), nginx, "the server allows the API's size, the upload of content a file's");
        final int server = script.indexOf("client_max_body_size 17m;");
        final int upload = script.indexOf("location ~ ^/api/v1/data/[^/]+/content$");
        final int uploadLimit = script.indexOf("client_max_body_size 1100m;");
        assertTrue((server > 0) && (server < upload), "the server's limit comes before the location of the upload");
        assertTrue((uploadLimit > upload) && (uploadLimit < script.indexOf("location / {")), "the file's size is allowed in the location of the upload only");
        // Caddy: the same, in the handle of the upload and in the other.
        assertEquals(List.of(FILE_MEBIBYTES, API_MEBIBYTES), caddy, "the upload may be a file's size, every other request the API's");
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
