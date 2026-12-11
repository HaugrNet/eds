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
import static net.haugr.eds.quarkus.StoneConfigAssembly.config;
import static net.haugr.eds.quarkus.StoneConfigAssembly.env;
import static net.haugr.eds.quarkus.StoneConfigAssembly.source;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.smallrye.config.ConfigSourceContext;
import io.smallrye.config.ConfigValue;
import io.smallrye.config.SmallRyeConfig;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.eclipse.microprofile.config.spi.ConfigSource;
import org.junit.jupiter.api.Test;

/**
 * The HTTP layer is told to close the plain port for
 * {@code EDS_INSECURE_REQUESTS=disabled}, wherever the value is written which
 * the transport policy reads: the same value in both places.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PlainHttpSelectionTest {

    private static final String SELECTION = "eds.insecure.requests";
    private static final String VARIABLE = "EDS_INSECURE_REQUESTS";
    private static final String EXPLICIT = "QUARKUS_HTTP_INSECURE_REQUESTS";
    private static final String HTTP_LAYER = "quarkus.http.insecure-requests";
    private static final String DISABLED = "disabled";
    private static final String ENABLED = "enabled";
    private static final String NOT_IN_THE_ENVIRONMENT = VARIABLE + " is set in the environment of this run: unset it";

    private static String httpLayer(final SmallRyeConfig config) {
        return config.getConfigValue(HTTP_LAYER).getValue();
    }

    private static List<String> lines(final String service) throws IOException {
        final List<String> lines = new ArrayList<>();
        final ClassLoader loader = PlainHttpSelectionTest.class.getClassLoader();
        for (final URL url : Collections.list(loader.getResources("META-INF/services/" + service))) {
            try (InputStream in = url.openStream()) {
                lines.addAll(List.of(new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")));
            }
        }

        return lines;
    }

    private static ConfigSource sourceFor(final String choice) {
        final ConfigSourceContext context = new ConfigSourceContext() {
            @Override
            public ConfigValue getValue(final String name) {
                return ConfigValue.builder().withName(name).withValue(SELECTION.equals(name) ? choice : null).build();
            }

            @Override
            public Iterator<String> iterateNames() {
                return List.of(SELECTION).iterator();
            }
        };

        return new PlainHttpSelection().getConfigSources(context).iterator().next();
    }

    // The source the factory makes: one key, the ordinal between application.properties and the environment.
    @Test
    void testTheFactoryMakesOneSourceOfTheHttpLayerKeyAtOrdinal275() {
        final ConfigSource source = sourceFor(" Disabled ");

        assertEquals(Set.of(HTTP_LAYER), source.getPropertyNames());
        assertEquals(DISABLED, source.getValue(HTTP_LAYER));
        assertEquals(Map.of(HTTP_LAYER, DISABLED), source.getProperties());
        assertNull(source.getValue("quarkus.http.port"));
        assertEquals(275, source.getOrdinal());
        for (final String choice : new String[] { null, "", "enabled", "redirect", "nonsense" }) {
            assertEquals(ENABLED, sourceFor(choice).getValue(HTTP_LAYER), choice);
        }
    }

    // Criterion 1 (i): config/application.properties, the name eds.insecure.requests.
    @Test
    void testAPlainSourceOfTheExternalFileClosesThePlainPort() {
        assertEquals(DISABLED, httpLayer(config(source(Map.of(SELECTION, DISABLED), EXTERNAL_FILE))));
    }

    // Criterion 1 (ii): a .env file, an env-style name at 295.
    @Test
    void testADotEnvSourceClosesThePlainPort() {
        assertEquals(DISABLED, httpLayer(config(env(Map.of(VARIABLE, DISABLED), DOT_ENV))));
    }

    // Criterion 1 (iii): a profile value.
    @Test
    void testAProfileValueClosesThePlainPort() {
        final SmallRyeConfig config = StoneConfigAssembly.builder().withProfile("prod")
                .withSources(source(Map.of("%prod." + SELECTION, DISABLED), EXTERNAL_FILE)).build();

        assertEquals(DISABLED, httpLayer(config));
    }

    // Criterion 2.
    @Test
    void testAnyOtherValueLeavesThePlainPortOpenAndTheCaseAndSpacesDoNotMatter() {
        for (final String value : new String[] { ENABLED, "redirect", "", " ", "sometimes" }) {
            final SmallRyeConfig config = config(source(Map.of(SELECTION, value), EXTERNAL_FILE));

            assertEquals(ENABLED, httpLayer(config), "[" + value + "]");
        }
        assertEquals(ENABLED, httpLayer(config()));
        assertEquals(DISABLED, httpLayer(config(source(Map.of(SELECTION, " Disabled "), EXTERNAL_FILE))));
    }

    // Criterion 3: the system property still works (a plain builder has no default sources: they are added).
    @Test
    void testASystemPropertyStillClosesThePlainPort() {
        assertNull(System.getenv(VARIABLE), NOT_IN_THE_ENVIRONMENT);
        System.setProperty(SELECTION, DISABLED);
        try {
            assertEquals(DISABLED, httpLayer(StoneConfigAssembly.builder().addDefaultSources().build()));
        } finally {
            System.clearProperty(SELECTION);
        }
    }

    // Criterion 4 (a): an explicit value above 275 wins, the selection being a system property (the old way, a guard).
    @Test
    void testAnExplicitValueAboveTheSelectionWins() {
        assertNull(System.getenv(VARIABLE), NOT_IN_THE_ENVIRONMENT);
        System.setProperty(SELECTION, DISABLED);
        try {
            final SmallRyeConfig config = StoneConfigAssembly.builder().addDefaultSources()
                    .withSources(env(Map.of(EXPLICIT, ENABLED), ENVIRONMENT)).build();

            assertEquals(ENABLED, httpLayer(config));
        } finally {
            System.clearProperty(SELECTION);
        }
    }

    // Criterion 4 (a), the selection from a plain source of 260.
    @Test
    void testAnExplicitValueAboveTheSelectionWinsOverAPlainSource() {
        final SmallRyeConfig config = config(source(Map.of(SELECTION, DISABLED), EXTERNAL_FILE),
                env(Map.of(EXPLICIT, ENABLED), ENVIRONMENT));

        assertEquals(ENABLED, httpLayer(config));
    }

    // Criterion 4 (b): an explicit value below 275 is overridden by the selection.
    @Test
    void testAnExplicitValueBelowTheSelectionIsOverridden() {
        final SmallRyeConfig same = config(source(Map.of(SELECTION, DISABLED, HTTP_LAYER, ENABLED), EXTERNAL_FILE));
        final SmallRyeConfig lower = config(source(Map.of(SELECTION, DISABLED), EXTERNAL_FILE),
                source(Map.of(HTTP_LAYER, ENABLED), 100));

        assertEquals(DISABLED, httpLayer(same));
        assertEquals(DISABLED, httpLayer(lower));
    }

    // Criterion 10: registered as a factory, no longer as a source.
    @Test
    void testTheSelectionIsRegisteredAsAFactoryAndNotAsASource() throws IOException {
        final String name = PlainHttpSelection.class.getName();

        assertTrue(lines("io.smallrye.config.ConfigSourceFactory").contains(name));
        assertFalse(lines("org.eclipse.microprofile.config.spi.ConfigSource").contains(name));
    }
}
