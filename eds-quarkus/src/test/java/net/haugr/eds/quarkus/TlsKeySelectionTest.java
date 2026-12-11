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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.smallrye.config.ConfigSourceContext;
import io.smallrye.config.ConfigValue;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import org.eclipse.microprofile.config.spi.ConfigSource;
import org.junit.jupiter.api.Test;

/**
 * The key material of the HTTPS listener goes into the TLS bucket of the stone
 * only when both {@code EDS_TLS_CERT} and {@code EDS_TLS_KEY} hold a value:
 * the bucket refuses an empty path, and a script passes a variable which is
 * set but empty.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class TlsKeySelectionTest {

    private static final String CERT = "quarkus.tls.stone.key-store.pem.0.cert";
    private static final String KEY = "quarkus.tls.stone.key-store.pem.0.key";

    private static ConfigSourceContext context(final Map<String, String> values) {
        return new ConfigSourceContext() {
            @Override
            public ConfigValue getValue(final String name) {
                return ConfigValue.builder().withName(name).withValue(values.get(name)).build();
            }

            @Override
            public Iterator<String> iterateNames() {
                return values.keySet().iterator();
            }
        };
    }

    private static List<ConfigSource> sources(final Map<String, String> values) {
        final List<ConfigSource> sources = new ArrayList<>();
        new TlsKeySelection().getConfigSources(context(values)).forEach(sources::add);

        return sources;
    }

    @Test
    void testBothValuesAreMappedToTheKeyStoreOfTheBucket() {
        final List<ConfigSource> sources = sources(Map.of("EDS_TLS_CERT", " /certs/tls.crt ", "EDS_TLS_KEY", "/certs/tls.key"));

        assertEquals(1, sources.size());
        final ConfigSource source = sources.get(0);
        assertEquals("/certs/tls.crt", source.getValue(CERT));
        assertEquals("/certs/tls.key", source.getValue(KEY));
        assertEquals(java.util.Set.of(CERT, KEY), source.getPropertyNames());
        assertEquals(Map.of(CERT, "/certs/tls.crt", KEY, "/certs/tls.key"), source.getProperties());
        assertNull(source.getValue("quarkus.http.port"));
        assertEquals(275, source.getOrdinal());
    }

    @Test
    void testNothingIsMappedWhenAValueIsAbsentEmptyOrBlank() {
        final Map<String, String> none = new HashMap<>();
        assertTrue(sources(none).isEmpty());
        for (final String blank : new String[] { "", " ", "\t \n" }) {
            assertTrue(sources(Map.of("EDS_TLS_CERT", blank, "EDS_TLS_KEY", blank)).isEmpty(), "blank [" + blank + "]");
            assertTrue(sources(Map.of("EDS_TLS_CERT", "/certs/tls.crt", "EDS_TLS_KEY", blank)).isEmpty(), "key blank [" + blank + "]");
            assertTrue(sources(Map.of("EDS_TLS_CERT", blank, "EDS_TLS_KEY", "/certs/tls.key")).isEmpty(), "cert blank [" + blank + "]");
        }
        assertTrue(sources(Map.of("EDS_TLS_CERT", "/certs/tls.crt")).isEmpty());
        assertTrue(sources(Map.of("EDS_TLS_KEY", "/certs/tls.key")).isEmpty());
    }

    @Test
    void testTheFactoryRunsAfterTheSourcesItReads() {
        assertTrue(new TlsKeySelection().getPriority().isPresent());
        assertTrue(new TlsKeySelection().getPriority().getAsInt() >= 1000);
        assertFalse(new TlsKeySelection().getConfigSources(context(Map.of())).iterator().hasNext());
    }
}
