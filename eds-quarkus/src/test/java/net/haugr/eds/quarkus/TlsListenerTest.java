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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.GeneralSecurityException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.Map;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.Test;

/**
 * The HTTPS listener of the stone as a client sees it, with the settings the
 * stone ships: TLS 1.3 only, the cipher suite {@code TLS_AES_256_GCM_SHA384}
 * and the key exchange groups {@code SecP384r1MLKEM1024} and
 * {@code secp384r1}. The certificate is made when the test runs (P-384) and is
 * the only one the client trusts, so every refusal below is a refusal of a TLS
 * parameter, not of the certificate.
 *
 * <p>The group {@code SecP384r1MLKEM1024} is in the JDK from 25.0.x on only
 * when it is named; a JDK without it fails the test of the hybrid, on purpose:
 * the post-quantum protection of Tolk then is gone.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
@TestProfile(TlsListenerTest.Secured.class)
final class TlsListenerTest {

    private static final int TLS_PORT = 8444;
    private static final int PLAIN_PORT = 8081;
    private static final String HOST = "localhost";
    private static final String TLS13 = "TLSv1.3";
    private static final String AES256 = "TLS_AES_256_GCM_SHA384";

    /** A stone with a P-384 certificate made for the test, and a public host name for the redirect. */
    public static final class Secured implements QuarkusTestProfile {

        // The class of the profile is loaded by two class loaders (the test's and the application's); the folder is passed by a system property.
        private static final String CERT_PROPERTY = "eds.test.tls.cert";
        private static final String KEY_PROPERTY = "eds.test.tls.key";

        static synchronized void made() {
            if (System.getProperty(CERT_PROPERTY) == null) {
                try {
                    final TestCertificates.Made made = TestCertificates.ec("secp384r1", "SHA384withECDSA");
                    System.setProperty(KEY_PROPERTY, made.keyFile().toString());
                    System.setProperty(CERT_PROPERTY, made.certFile().toString());
                } catch (IOException | GeneralSecurityException e) {
                    throw new IllegalStateException(e);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            }
        }

        static X509Certificate certificate() throws IOException, GeneralSecurityException {
            made();
            try (InputStream in = Files.newInputStream(Path.of(System.getProperty(CERT_PROPERTY)))) {
                return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(in);
            }
        }

        @Override
        public Map<String, String> getConfigOverrides() {
            made();

            return Map.of("EDS_TLS_CERT", System.getProperty(CERT_PROPERTY), "EDS_TLS_KEY", System.getProperty(KEY_PROPERTY), "eds.public.host", HOST + ":" + TLS_PORT,
                    "quarkus.http.test-ssl-port", Integer.toString(TLS_PORT), "quarkus.http.test-port", Integer.toString(PLAIN_PORT));
        }
    }

    private static SSLContext trusting() throws GeneralSecurityException, IOException {
        final KeyStore trust = KeyStore.getInstance("PKCS12");
        trust.load(null, null);
        trust.setCertificateEntry("stone", Secured.certificate());
        final TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(trust);
        final SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, factory.getTrustManagers(), null);

        return context;
    }

    /** Connects with the parameters given (null: the JDK's own), and returns the answer's suite and protocol. */
    private static String handshake(final String[] protocols, final String[] groups, final String[] suites) throws IOException, GeneralSecurityException {
        try (SSLSocket socket = (SSLSocket) trusting().getSocketFactory().createSocket(HOST, TLS_PORT)) {
            socket.setSoTimeout(10_000);
            final SSLParameters parameters = socket.getSSLParameters();
            parameters.setServerNames(List.of(new SNIHostName(HOST)));
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            if (protocols != null) {
                parameters.setProtocols(protocols);
            }
            if (groups != null) {
                parameters.setNamedGroups(groups);
            }
            if (suites != null) {
                parameters.setCipherSuites(suites);
            }
            socket.setSSLParameters(parameters);
            socket.startHandshake();

            return socket.getSession().getProtocol() + " " + socket.getSession().getCipherSuite();
        }
    }

    private static String[] one(final String value) {
        return new String[] { value };
    }

    @Test
    void testTlsOneTwoIsRefused() {
        assertThrows(SSLException.class, () -> handshake(one("TLSv1.2"), null, null));
    }

    @Test
    void testTlsOneThreeWithThePrimeCurveOf384BitsIsAccepted() throws Exception {
        assertEquals(TLS13 + " " + AES256, handshake(one(TLS13), one("secp384r1"), null));
    }

    @Test
    void testTheHybridOfMlKemOf1024AndP384IsAccepted() throws Exception {
        assertEquals(TLS13 + " " + AES256, handshake(one(TLS13), one("SecP384r1MLKEM1024"), null));
    }

    @Test
    void testAClientWhichOffersEverythingIsServedAtTheBaseline() throws Exception {
        assertEquals(TLS13 + " " + AES256, handshake(null, null, null));
    }

    @Test
    void testGroupsOutsideTheBaselineAreRefused() {
        for (final String group : new String[] { "x25519", "secp256r1", "X25519MLKEM768" }) {
            assertThrows(SSLException.class, () -> handshake(one(TLS13), one(group), null), group);
        }
    }

    @Test
    void testCipherSuitesOutsideTheBaselineAreRefused() {
        for (final String suite : new String[] { "TLS_AES_128_GCM_SHA256", "TLS_CHACHA20_POLY1305_SHA256" }) {
            assertThrows(SSLException.class, () -> handshake(one(TLS13), null, one(suite)), suite);
        }
    }

    @Test
    void testPlainRequestsAreRedirectedToTheHttpsPortWhenACertificateIsSet() throws Exception {
        final HttpResponse<String> response;
        try (HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()) {
            response = client.send(HttpRequest.newBuilder(URI.create("http://" + HOST + ":" + PLAIN_PORT + "/api/v1/circles")).build(), HttpResponse.BodyHandlers.ofString());
        }

        assertEquals(308, response.statusCode());
        final String location = response.headers().firstValue("Location").orElse(null);
        assertNotNull(location);
        assertTrue(location.startsWith("https://" + HOST + ":" + TLS_PORT + "/"), location);
    }

    @Test
    void testTheHttpsPortAnswersTheApiAndSaysStrictTransportSecurity() throws Exception {
        final HttpResponse<String> response;
        try (HttpClient client = HttpClient.newBuilder().sslContext(trusting()).build()) {
            response = client.send(HttpRequest.newBuilder(URI.create("https://" + HOST + ":" + TLS_PORT + "/api/v1/circles")).build(), HttpResponse.BodyHandlers.ofString());
        }

        assertEquals(401, response.statusCode());
        assertEquals("max-age=31536000", response.headers().firstValue("Strict-Transport-Security").orElse(null));
    }
}
