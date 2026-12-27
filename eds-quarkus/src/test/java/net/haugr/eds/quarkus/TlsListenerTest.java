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
import jakarta.inject.Inject;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * The HTTPS listener of the stone as a client sees it, with the settings the
 * stone ships: TLS 1.3 only, the cipher suite {@code TLS_AES_256_GCM_SHA384}
 * and the key exchange groups {@code SecP384r1MLKEM1024},
 * {@code X25519MLKEM768} (the hybrid the browsers offer) and
 * {@code secp384r1}. The certificate is made when the test runs (P-384) and is
 * the only one the client trusts, so every refusal below is a refusal of a TLS
 * parameter, not of the certificate.
 *
 * <p>The group {@code SecP384r1MLKEM1024} is in the JDK from 25.0.x on only
 * when it is named; a JDK without it fails the test of the hybrid, on purpose:
 * the post-quantum protection of Tolk then is gone. Which of the groups a
 * handshake used the JDK does not tell a client; the tests of the group
 * negotiated ask {@code openssl s_client} (3.5 or later, skipped without it),
 * and the order of the preference is the client's, not the stone's.</p>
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
        static final String CERT_PROPERTY = "eds.test.tls.cert";
        static final String KEY_PROPERTY = "eds.test.tls.key";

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

    /** A client which trusts the certificate of the test, and no other. */
    static SSLContext trusting() throws GeneralSecurityException, IOException {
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

    /** The output of {@code openssl s_client} with the groups given, or the test is skipped when the openssl is older than 3.5. */
    private static String opensslOutput(final String groups) throws IOException, InterruptedException {
        final String listing = run("exec openssl list -tls-groups 2>&1", Map.of());
        Assumptions.assumeTrue(listing.contains("X25519MLKEM768"), "openssl 3.5 or later is needed for the hybrid groups");

        return run("exec openssl s_client -connect \"$CLIENT_HOST:$CLIENT_PORT\" -servername \"$CLIENT_HOST\" -tls1_3 -groups \"$CLIENT_GROUPS\" -CAfile \"$CLIENT_CA\" </dev/null 2>&1",
                Map.of("CLIENT_HOST", HOST, "CLIENT_PORT", Integer.toString(TLS_PORT), "CLIENT_GROUPS", groups, "CLIENT_CA", System.getProperty(Secured.CERT_PROPERTY)));
    }

    private static String run(final String command, final Map<String, String> environment) throws IOException, InterruptedException {
        // The command is constant; what varies comes in the environment, as in TestCertificates.
        final ProcessBuilder builder = new ProcessBuilder("bash", "-c", command).redirectErrorStream(true);
        builder.environment().putAll(environment);
        final Process process = builder.start();
        final String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IllegalStateException("the command did not end");
        }

        return output;
    }

    /** The group {@code openssl s_client} says it negotiated. */
    private static String opensslGroup(final String groups) throws IOException, InterruptedException {
        final Matcher matcher = Pattern.compile("Negotiated TLS1.3 group: (\\S+)").matcher(opensslOutput(groups));

        return matcher.find() ? matcher.group(1) : "none";
    }

    /** The protocol and cipher suite {@code openssl s_client} says it got. */
    private static String opensslConnection(final String groups) throws IOException, InterruptedException {
        final Matcher matcher = Pattern.compile("New, (TLSv1\\.3), Cipher is (\\S+)").matcher(opensslOutput(groups));

        return matcher.find() ? matcher.group(1) + " " + matcher.group(2) : "none";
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
    void testTheHybridOfMlKemOf768AndX25519WhichBrowsersOfferIsAccepted() throws Exception {
        assertEquals(TLS13 + " " + AES256, handshake(one(TLS13), one("X25519MLKEM768"), null));
    }

    @Test
    void testAClientWhichOffersEverythingIsServedAtTheBaseline() throws Exception {
        assertEquals(TLS13 + " " + AES256, handshake(null, null, null));
    }

    @Test
    void testGroupsOutsideTheBaselineAreRefused() {
        for (final String group : new String[] { "x25519", "secp256r1" }) {
            assertThrows(SSLException.class, () -> handshake(one(TLS13), one(group), null), group);
        }
    }

    @Inject
    TlsGroupCheck groupCheck;

    @Test
    void testTheStartSaidWhichGroupsAreOfferedAndThatTwoOfThemArePostQuantum() {
        final TlsGroupCheck.Report report = groupCheck.lastReport();

        assertNotNull(report);
        assertEquals(List.of("SecP384r1MLKEM1024", "X25519MLKEM768", "secp384r1"), report.offered());
        assertEquals(List.of("SecP384r1MLKEM1024", "X25519MLKEM768"), report.postQuantum());
        assertTrue(report.notOffered().isEmpty(), report.line());
        assertEquals("client-negotiated", report.policy());
    }

    @Test
    void testAnOpenSslClientWhichOffersTheBrowsersHybridOnlyNegotiatesIt() throws Exception {
        assertEquals("X25519MLKEM768", opensslGroup("X25519MLKEM768"));
    }

    @Test
    void testAnOpenSslClientWhichOffersTheHybridOfP384OnlyNegotiatesIt() throws Exception {
        assertEquals("SecP384r1MLKEM1024", opensslGroup("SecP384r1MLKEM1024"));
    }

    @Test
    void testTheClientsOrderDecidesWhichHybridIsUsedWhenBothAreOffered() throws Exception {
        // The JDK serves the first group of the client which it offers too, whatever the order of the stone's list is.
        assertEquals("X25519MLKEM768", opensslGroup("X25519MLKEM768:SecP384r1MLKEM1024:secp384r1"));
        assertEquals("SecP384r1MLKEM1024", opensslGroup("SecP384r1MLKEM1024:X25519MLKEM768:secp384r1"));
    }

    @Test
    void testAnOpenSslClientWithOnlyP384IsServedClassically() throws Exception {
        // No group is printed for an ECDHE exchange of the prime curve in this form, but the connection is made.
        assertEquals(TLS13 + " " + AES256, opensslConnection("secp384r1"));
    }

    @Test
    void testAClientWhichOffersHttp2IsServedWithHttp11() throws Exception {
        // The JDK client offers h2 and http/1.1. No protocol is chosen in the handshake, which is HTTP/1.1.
        try (HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_2).sslContext(trusting()).build()) {
            final HttpResponse<String> response = client.send(HttpRequest.newBuilder(URI.create("https://" + HOST + ":" + TLS_PORT + "/api/v1/version"))
                    .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode());
            assertEquals(HttpClient.Version.HTTP_1_1, response.version());
        }
        for (final String[] offered : new String[][] { { "h2" }, { "h2", "http/1.1" }, { "http/1.1" } }) {
            try (SSLSocket socket = (SSLSocket) trusting().getSocketFactory().createSocket(HOST, TLS_PORT)) {
                socket.setSoTimeout(10_000);
                final SSLParameters parameters = socket.getSSLParameters();
                parameters.setApplicationProtocols(offered);
                socket.setSSLParameters(parameters);
                socket.startHandshake();
                assertEquals("", socket.getApplicationProtocol(), String.join(",", offered));
            }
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

    /** Sends the head and returns what the stone answers until it closes the connection. */
    private static String answerTo(final String head) throws IOException, GeneralSecurityException {
        try (SSLSocket socket = (SSLSocket) trusting().getSocketFactory().createSocket(HOST, TLS_PORT)) {
            socket.setSoTimeout(10_000);
            socket.getOutputStream().write(("POST /api/v1/version HTTP/1.1\r\nHost: " + HOST + "\r\nContent-Length: 0\r\n" + head).getBytes(StandardCharsets.US_ASCII));

            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void testOneHundredHeadersAreServedAndOneMoreIsRefused() throws Exception {
        // Host, Content-Length and Connection are three of them.
        final String served = answerTo("Connection: close\r\n" + "X: y\r\n".repeat(97) + "\r\n");
        assertTrue(served.startsWith("HTTP/1.1 200 "), served);
        final String refused = answerTo("Connection: close\r\n" + "X: y\r\n".repeat(98) + "\r\n");
        assertTrue(refused.startsWith("HTTP/1.1 431 "), refused);
        final String unfinished = answerTo("X: y\r\n".repeat(100));
        assertTrue(unfinished.startsWith("HTTP/1.1 431 "), unfinished);
    }
}
