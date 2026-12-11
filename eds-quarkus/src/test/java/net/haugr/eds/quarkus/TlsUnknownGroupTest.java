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

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.List;
import java.util.Map;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.Test;

/**
 * What Quarkus 3.40.1.1 does with a key exchange group name the JDK does not
 * know (found by starting the stone, see PQC-1b): it starts, says nothing, and
 * the JDK drops the name; the groups which are known keep working. The stone's
 * own line ({@link TlsGroupCheck}) is the only thing which says so.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
@TestProfile(TlsUnknownGroupTest.UnknownGroup.class)
final class TlsUnknownGroupTest {

    private static final int TLS_PORT = 8445;
    private static final String HOST = "localhost";

    /** The settings of the stone with a group name which does not exist in the middle of the list. */
    public static final class UnknownGroup implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            TlsListenerTest.Secured.made();

            return Map.of("EDS_TLS_CERT", System.getProperty(TlsListenerTest.Secured.CERT_PROPERTY), "EDS_TLS_KEY", System.getProperty(TlsListenerTest.Secured.KEY_PROPERTY),
                    "eds.public.host", HOST + ":" + TLS_PORT, "quarkus.http.test-ssl-port", Integer.toString(TLS_PORT), "quarkus.http.test-port", "8082",
                    TlsGroupCheck.GROUPS_KEY, "X25519MLKEM768,NoSuchGroup,secp384r1");
        }
    }

    @Inject
    TlsGroupCheck groupCheck;

    @Test
    void testTheStoneStartsAndTheCheckNamesTheGroupTheJdkDoesNotOffer() {
        final TlsGroupCheck.Report report = groupCheck.lastReport();

        assertNotNull(report);
        assertEquals(List.of("NoSuchGroup"), report.notOffered());
        assertEquals(List.of("X25519MLKEM768", "secp384r1"), report.offered());
        assertEquals(List.of("X25519MLKEM768"), report.postQuantum());
        assertTrue(report.warns());
    }

    @Test
    void testTheKnownGroupsAreServedAsBefore() throws IOException, GeneralSecurityException, InterruptedException {
        final KeyStore trust = KeyStore.getInstance("PKCS12");
        trust.load(null, null);
        trust.setCertificateEntry("stone", TlsListenerTest.Secured.certificate());
        final TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(trust);
        final SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, factory.getTrustManagers(), null);

        final HttpResponse<String> response;
        try (HttpClient client = HttpClient.newBuilder().sslContext(context).build()) {
            response = client.send(HttpRequest.newBuilder(URI.create("https://" + HOST + ":" + TLS_PORT + "/api/v1/circles")).build(), HttpResponse.BodyHandlers.ofString());
        }

        assertEquals(401, response.statusCode());
    }
}
