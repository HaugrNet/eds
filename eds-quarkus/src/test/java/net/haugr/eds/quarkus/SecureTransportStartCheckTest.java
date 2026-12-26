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

import static net.haugr.eds.quarkus.StoneConfigAssembly.DOT_ENV;
import static net.haugr.eds.quarkus.StoneConfigAssembly.ENVIRONMENT;
import static net.haugr.eds.quarkus.StoneConfigAssembly.EXTERNAL_FILE;
import static net.haugr.eds.quarkus.StoneConfigAssembly.env;
import static net.haugr.eds.quarkus.StoneConfigAssembly.source;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.eclipse.microprofile.config.spi.ConfigSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The stone refuses to start when it is told no plain HTTP and the HTTP layer
 * would still open the plain port, when it is told no plain HTTP and has no
 * certificate, and when the certificate files are set but the TLS
 * configuration of the stone did not get them.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SecureTransportStartCheckTest {

    private static final String CHOICE = "EDS_INSECURE_REQUESTS";
    private static final String EXPLICIT = "QUARKUS_HTTP_INSECURE_REQUESTS";
    private static final String DISABLED = "disabled";
    private static final String CERT_FILE = "/certs/tls.crt";
    private static final String KEY_FILE = "/certs/tls.key";
    private static final Map<String, String> CERTIFICATE = Map.of("EDS_TLS_CERT", CERT_FILE, "EDS_TLS_KEY", KEY_FILE);
    private static final Map<String, String> DISABLED_WITH_CERTIFICATE = Map.of(CHOICE, DISABLED,
            "EDS_TLS_CERT", CERT_FILE, "EDS_TLS_KEY", KEY_FILE);

    private static final String PLAIN_PORT_OPEN_1 = "EDS_INSECURE_REQUESTS=disabled would not close the plain port:"
            + " the HTTP layer has quarkus.http.insecure-requests=";
    private static final String PLAIN_PORT_OPEN_2 = ". Set EDS_INSECURE_REQUESTS in the environment,"
            + " in a .env file in the working directory of the process"
            + " (that is where it is read from, not beside the JAR),"
            + " in config/application.properties there or in application.properties;"
            + " a file given by quarkus.config.locations is not read in time for it."
            + " If QUARKUS_HTTP_INSECURE_REQUESTS is set, remove it or set it to disabled.";
    private static final String NO_CERTIFICATE = "EDS_INSECURE_REQUESTS=disabled needs a TLS certificate"
            + " (EDS_TLS_CERT and EDS_TLS_KEY): without one the stone would serve nothing.";
    private static final String NO_KEY_STORE = "EDS_TLS_CERT and EDS_TLS_KEY are set but the TLS configuration"
            + " 'stone' has no key store: set them in the environment, in a .env file in the working directory"
            + " of the process, in config/application.properties or in application.properties;"
            + " a file given by quarkus.config.locations is not read in time for them.";

    @TempDir
    Path directory;

    private static SmallRyeConfig config(final ConfigSource... sources) {
        return StoneConfigAssembly.config(sources);
    }

    private static String refusal(final SmallRyeConfig config) {
        return assertThrows(IllegalStateException.class, () -> new SecureTransport(config)).getMessage();
    }

    private static void assertStarts(final SmallRyeConfig config, final String message) {
        assertDoesNotThrow(() -> new SecureTransport(config), message);
    }

    // The file of smallrye.config.locations: a plain builder does not process quarkus.config.locations,
    // so that name would load nothing.
    private SmallRyeConfig configWithFile(final String content) throws IOException {
        final Path file = Files.writeString(directory.resolve("ext.properties"), content);
        final SmallRyeConfig config = config(source(Map.of("smallrye.config.locations", file.toUri().toString()),
                EXTERNAL_FILE));
        assertTrue(config.getConfigValue("smallrye.config.locations").getValue().endsWith("ext.properties"));

        return config;
    }

    @Test
    void testADisabledChoiceOnlyInAFileOfTheLocationsIsRefused() throws IOException {
        final SmallRyeConfig config = configWithFile("eds.insecure.requests=disabled\n"
                + "EDS_TLS_CERT=" + CERT_FILE + "\nEDS_TLS_KEY=" + KEY_FILE + "\n");

        assertEquals(DISABLED, config.getConfigValue("eds.insecure.requests").getValue());
        assertTrue(config.getConfigValue("eds.insecure.requests").getSourceName().contains("ext.properties"));
        assertEquals("enabled", config.getConfigValue("quarkus.http.insecure-requests").getValue());
        assertEquals(PLAIN_PORT_OPEN_1 + "enabled" + PLAIN_PORT_OPEN_2, refusal(config));
    }

    @Test
    void testADisabledChoiceAgainstAnExplicitEnabledIsRefusedNamingTheValue() {
        final SmallRyeConfig config = config(env(DISABLED_WITH_CERTIFICATE, DOT_ENV),
                env(Map.of(EXPLICIT, "enabled"), ENVIRONMENT));

        assertEquals(PLAIN_PORT_OPEN_1 + "enabled" + PLAIN_PORT_OPEN_2, refusal(config));
    }

    // The message for a value which is absent: a configuration without the selection (no factory), as a plain
    // builder is. The stone itself always has the key, as the selection gives it.
    @Test
    void testAnAbsentValueOfTheHttpLayerIsNamedAsNotSet() {
        final SmallRyeConfig config = new SmallRyeConfigBuilder()
                .withSources(source(Map.of("eds.insecure.requests", DISABLED), EXTERNAL_FILE)).build();

        assertNull(config.getConfigValue("quarkus.http.insecure-requests").getValue());
        assertEquals(PLAIN_PORT_OPEN_1 + "(not set)" + PLAIN_PORT_OPEN_2, refusal(config));
    }

    @Test
    void testADisabledChoiceWithoutACertificateIsRefused() {
        assertEquals(NO_CERTIFICATE, refusal(config(env(Map.of(CHOICE, DISABLED), DOT_ENV))));
        assertEquals(NO_CERTIFICATE,
                refusal(config(source(Map.of("eds.insecure.requests", " Disabled "), EXTERNAL_FILE))));
    }

    // With a certificate nothing is refused and the policy lets a plain request pass, as before.
    @Test
    void testADisabledChoiceWithACertificateStartsAndThePolicyPassesPlainRequests() {
        final SmallRyeConfig config = config(env(DISABLED_WITH_CERTIFICATE, DOT_ENV));

        assertEquals(TransportPolicy.Plain.PASS, new SecureTransport(config).policy().plain("/", null).plain());
    }

    // The files of the certificate only in a file of the locations.
    @Test
    void testTheCertificateFilesOnlyInAFileOfTheLocationsAreRefused() throws IOException {
        final SmallRyeConfig config = configWithFile("EDS_TLS_CERT=" + CERT_FILE + "\nEDS_TLS_KEY=" + KEY_FILE + "\n");

        assertEquals(CERT_FILE, config.getConfigValue("EDS_TLS_CERT").getValue());
        assertTrue(config.getConfigValue("EDS_TLS_CERT").getSourceName().contains("ext.properties"));
        assertNull(config.getConfigValue(TlsKeySelection.CERT_KEY).getValue());
        assertEquals(NO_KEY_STORE, refusal(config));
    }

    // The other places give the files to the bucket.
    @Test
    void testTheCertificateFilesFromTheOtherPlacesStart() {
        final List<ConfigSource> places = List.of(env(CERTIFICATE, DOT_ENV), source(CERTIFICATE, EXTERNAL_FILE),
                env(CERTIFICATE, ENVIRONMENT));
        for (final ConfigSource place : places) {
            final SmallRyeConfig config = config(place);

            assertStarts(config, place.getName());
        }
    }

    @Test
    void testAStoneWhichIsToldToSpeakHttp2IsRefused() throws IOException {
        final String refused = "The stone speaks HTTP/1.1 only, and quarkus.http.http2 is not false:"
                + " remove the setting (QUARKUS_HTTP_HTTP2 in the environment).";
        for (final String value : new String[] { "true", "TRUE", "1", "yes", "on" }) {
            assertEquals(refused, refusal(config(env(Map.of("QUARKUS_HTTP_HTTP2", value), ENVIRONMENT))), value);
        }
        assertEquals(refused, refusal(config(source(Map.of("quarkus.http.http2", "true"), EXTERNAL_FILE))));
        assertEquals(refused, refusal(configWithFile("quarkus.http.http2=true\n")));
    }

    // With it the bytes in front of a request are not HTTP, and the limit on the number of headers would be off without a word.
    @Test
    void testAStoneWhichIsToldToReadTheProxyProtocolIsRefused() {
        final String refused = "The stone does not read the PROXY protocol, and quarkus.http.proxy.use-proxy-protocol is not false:"
                + " remove the setting (QUARKUS_HTTP_PROXY_USE_PROXY_PROTOCOL in the environment) and let the proxy name the client in X-Forwarded-For (EDS_TRUSTED_PROXIES).";
        assertEquals(refused, refusal(config(env(Map.of("QUARKUS_HTTP_PROXY_USE_PROXY_PROTOCOL", "true"), ENVIRONMENT))));
        assertEquals(refused, refusal(config(source(Map.of("quarkus.http.proxy.use-proxy-protocol", "true"), EXTERNAL_FILE))));
        assertStarts(config(env(Map.of("QUARKUS_HTTP_PROXY_USE_PROXY_PROTOCOL", "false"), ENVIRONMENT)), "said once more");
    }

    @Test
    void testTheShippedConfigurationSwitchesHttp2Off() {
        assertEquals("false", config().getConfigValue("quarkus.http.http2").getValue());
        assertStarts(config(), "as shipped");
        assertStarts(config(env(Map.of("QUARKUS_HTTP_HTTP2", "false"), ENVIRONMENT)), "said once more");
    }

    // Nothing set, nothing said.
    @Test
    void testWithNeitherVariableNothingIsRefused() {
        final SmallRyeConfig none = config();
        final SmallRyeConfig enabled = config(env(Map.of(CHOICE, "enabled"), DOT_ENV));

        assertStarts(none, "nothing set");
        assertStarts(enabled, "enabled");
    }

    // The HTTP layer reads the explicit value trimmed and in any case.
    @Test
    void testTheExplicitValueIsComparedAsTheHttpLayerReadsIt() {
        for (final String value : new String[] { "DISABLED", " Disabled ", DISABLED }) {
            final SmallRyeConfig config = config(env(DISABLED_WITH_CERTIFICATE, DOT_ENV),
                    env(Map.of(EXPLICIT, value), ENVIRONMENT));

            assertStarts(config, value);
        }
    }
}
