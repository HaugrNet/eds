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

import io.smallrye.config.ConfigSourceContext;
import io.smallrye.config.ConfigValue;
import io.smallrye.config.EnvConfigSource;
import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfigBuilder;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import org.eclipse.microprofile.config.Config;
import org.junit.jupiter.api.Test;

/**
 * How the stone finds out from its configuration that it has a certificate:
 * by the key store of the TLS bucket, and never by the old keys of the HTTP
 * layer, which the bucket ignores.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SecureTransportConfigTest {

    private static final String CERT = "quarkus.tls.stone.key-store.pem.0.cert";
    private static final String KEY = "quarkus.tls.stone.key-store.pem.0.key";

    private static Config config(final Map<String, String> values) {
        return new SmallRyeConfigBuilder().withSources(new PropertiesConfigSource(values, "test", 100)).build();
    }

    private static Map<String, String> values(final String... pairs) {
        final Map<String, String> values = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            values.put(pairs[i], pairs[i + 1]);
        }

        return values;
    }

    @Test
    void testACertificateInTheBucketMakesPlainRequestsRedirect() {
        final TransportPolicy.Answer answer = new SecureTransport(config(values(CERT, "/certs/tls.crt", KEY, "/certs/tls.key", "eds.public.host", "stone.example.com")))
                .policy().plain("/api/v1/circles", null);

        assertEquals(TransportPolicy.Plain.REDIRECT, answer.plain());
    }

    @Test
    void testAnyKeyStoreOfTheBucketCountsAsACertificate() {
        for (final String name : new String[] { "quarkus.tls.stone.key-store.p12.path", "quarkus.tls.stone.key-store.jks.path" }) {
            final TransportPolicy.Answer answer = new SecureTransport(config(values(name, "/certs/stone.store", "eds.public.host", "stone.example.com"))).policy()
                    .plain("/", null);
            assertEquals(TransportPolicy.Plain.REDIRECT, answer.plain(), name);
        }
    }

    @Test
    void testAKeyStoreOfTheBucketGivenOnlyByTheEnvironmentCountsAsACertificate() {
        for (final String variable : new String[] { "QUARKUS_TLS_STONE_KEY_STORE_PEM_0_CERT", "QUARKUS_TLS_STONE_KEY_STORE_P12_PATH", "QUARKUS_TLS_STONE_KEY_STORE_JKS_PATH" }) {
            final Config config = new SmallRyeConfigBuilder().withSources(new EnvConfigSource(Map.of(variable, "/certs/x", "EDS_PUBLIC_HOST", "stone.example.com"), 300)).build();
            assertEquals(TransportPolicy.Plain.REDIRECT, new SecureTransport(config).policy().plain("/", null).plain(), variable);
        }
    }

    @Test
    void testTheEnvironmentOverridesTheKeyMaterialOfTheEdsVariables() {
        final Map<String, String> env = Map.of("QUARKUS_TLS_STONE_KEY_STORE_PEM_0_CERT", "/env/tls.crt");
        final Config config = new SmallRyeConfigBuilder().withSources(new EnvConfigSource(env, 300), new TlsKeySelection().getConfigSources(new ConfigSourceContext() {
            @Override
            public ConfigValue getValue(final String name) {
                return ConfigValue.builder().withName(name).withValue(Map.of("EDS_TLS_CERT", "/eds/tls.crt", "EDS_TLS_KEY", "/eds/tls.key").get(name)).build();
            }

            @Override
            public Iterator<String> iterateNames() {
                return List.of("EDS_TLS_CERT", "EDS_TLS_KEY").iterator();
            }
        }).iterator().next()).build();

        assertEquals("/env/tls.crt", config.getConfigValue(CERT).getValue());
        assertEquals("/eds/tls.key", config.getConfigValue(KEY).getValue());
    }

    @Test
    void testWithoutAKeyStoreThePlainPortIsLeftAlone() {
        for (final Map<String, String> values : new Map[] { values(), values(CERT, "", KEY, " "), values("quarkus.tls.stone.protocols", "TLSv1.3"),
                values("quarkus.tls.other.key-store.pem.0.cert", "/certs/tls.crt") }) {
            assertEquals(TransportPolicy.Plain.PASS, new SecureTransport(config(values)).policy().plain("/", null).plain(), values.toString());
        }
    }

    @Test
    void testTheOldKeysOfTheHttpLayerStopTheStoneWithAMessageNamingTheVariables() {
        for (final String name : new String[] { "quarkus.http.ssl.certificate.files", "quarkus.http.ssl.certificate.key-files", "quarkus.http.ssl.certificate.key-store-file" }) {
            final Config config = config(values(name, "/certs/x"));
            final IllegalStateException e = assertThrows(IllegalStateException.class, () -> new SecureTransport(config), name);
            assertTrue(e.getMessage().contains("EDS_TLS_CERT") && e.getMessage().contains("EDS_TLS_KEY") && e.getMessage().contains(name), e.getMessage());
        }
        // An empty value is no setting (a script passes a variable which is set but empty).
        assertEquals(TransportPolicy.Plain.PASS, new SecureTransport(config(values("quarkus.http.ssl.certificate.files", " "))).policy().plain("/", null).plain());
    }

    @Test
    void testOneOfTheTwoVariablesAloneStopsTheStone() {
        for (final Map<String, String> values : new Map[] { values("EDS_TLS_CERT", "/certs/tls.crt"), values("EDS_TLS_KEY", "/certs/tls.key"),
                values("EDS_TLS_CERT", "/certs/tls.crt", "EDS_TLS_KEY", "  ") }) {
            final Config config = config(values);
            final IllegalStateException e = assertThrows(IllegalStateException.class, () -> new SecureTransport(config), values.toString());
            assertTrue(e.getMessage().contains("go together"), e.getMessage());
        }
        // Both, or none (set but empty is none).
        final String both = values("EDS_TLS_CERT", "/certs/tls.crt", "EDS_TLS_KEY", "/certs/tls.key", CERT, "/certs/tls.crt").toString();
        assertEquals(TransportPolicy.Plain.PASS, new SecureTransport(config(values("EDS_TLS_CERT", "", "EDS_TLS_KEY", " "))).policy().plain("/", null).plain(), both);
        assertEquals(TransportPolicy.Plain.UPGRADE_REQUIRED,
                new SecureTransport(config(values("EDS_TLS_CERT", "/certs/tls.crt", "EDS_TLS_KEY", "/certs/tls.key", CERT, "/certs/tls.crt"))).policy().plain("/", null).plain(), both);
    }
}
