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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.vertx.core.Vertx;
import io.vertx.core.http.HttpClientOptions;
import io.vertx.core.http.HttpClientRequest;
import io.vertx.core.http.HttpMethod;
import io.vertx.core.http.HttpVersion;
import jakarta.inject.Inject;
import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import net.haugr.eds.api.common.Constants;
import org.junit.jupiter.api.Test;

/**
 * The plain port speaks HTTP/1.1 only: a client which asks for HTTP/2 is served with HTTP/1.1, one which insists on it is
 * not served. The HTTPS port is tested with its listener (TlsListenerTest).
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsHttpVersionTest {

    private static final String VERSION = Constants.REST_API + Constants.REST_VERSION;

    @TestHTTPResource("/")
    URL root;

    @Inject
    Vertx vertx;

    @Test
    void testAClientWhichAsksForHttp2IsServedWithHttp11() throws IOException, InterruptedException {
        // The JDK client asks for HTTP/2 with an upgrade (h2c) on each new connection.
        try (HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_2).build()) {
            final URI login = URI.create("http://" + root.getHost() + ":" + root.getPort() + Constants.REST_API + "/members/login");
            final HttpResponse<String> response = client.send(HttpRequest.newBuilder(login).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"accountName\":\"nobody\",\"credential\":\"AAAA\"}")).build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode());
            assertEquals(HttpClient.Version.HTTP_1_1, response.version());
            assertTrue(response.body().contains("returnCode"), response.body());
        }
    }

    @Test
    void testAnUpgradeToHttp2IsNotAnswered101() throws IOException {
        // As the nginx example passes it on (without the settings of HTTP/2), and as a client sends it: both are ordinary requests.
        for (final String upgrade : new String[] { "Connection: upgrade\r\nUpgrade: h2c\r\n",
                "Connection: Upgrade, HTTP2-Settings\r\nUpgrade: h2c\r\nHTTP2-Settings: AAMAAABkAAQAoAAAAAIAAAAA\r\n" }) {
            final String answer = BodyTestSupport.headersOnly(root.getHost(), root.getPort(), "POST", VERSION, upgrade + "Content-Length: 0\r\n");
            assertTrue(answer.startsWith("HTTP/1.1 200"), answer);
        }
    }

    @Test
    void testAClientWhichInsistsOnHttp2IsNotServed() {
        final io.vertx.core.http.HttpClient client = vertx.createHttpClient(new HttpClientOptions().setProtocolVersion(HttpVersion.HTTP_2).setHttp2ClearTextUpgrade(false));
        try {
            assertThrows(ExecutionException.class, () -> client.request(HttpMethod.POST, root.getPort(), root.getHost(), VERSION)
                    .compose(HttpClientRequest::send).toCompletionStage().toCompletableFuture().get(10, TimeUnit.SECONDS));
        } finally {
            client.close();
        }
    }
}
