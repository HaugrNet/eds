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

import io.smallrye.config.EnvConfigSource;
import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigBuilder;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Map;
import org.eclipse.microprofile.config.spi.ConfigSource;

/**
 * The configuration of the stone as the tests of the transport build it: the
 * factories and sources of the module, the real application.properties of the
 * main resources at the ordinal Quarkus gives it (250), and the sources of the
 * test by hand. A plain builder has no default sources, so nothing of the
 * environment or the system properties is read unless a test asks for it.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class StoneConfigAssembly {

    /** The ordinal of config/application.properties. */
    static final int EXTERNAL_FILE = 260;
    /** The ordinal of a .env file, just below the environment. */
    static final int DOT_ENV = 295;
    /** The ordinal of the environment. */
    static final int ENVIRONMENT = 300;

    private static final int APPLICATION = 250;

    private StoneConfigAssembly() {
    }

    /**
     * The builder with the discovered sources and the real application.properties.
     *
     * @return The builder, without the system properties and the environment
     */
    static SmallRyeConfigBuilder builder() {
        try {
            final PropertiesConfigSource application = new PropertiesConfigSource(
                    Path.of("src", "main", "resources", "application.properties").toUri().toURL(), APPLICATION);

            return new SmallRyeConfigBuilder().addDefaultInterceptors().addDiscoveredSources().withSources(application);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * A plain source, as a properties file of the given ordinal is.
     *
     * @param values  The properties
     * @param ordinal The ordinal
     * @return The source
     */
    static PropertiesConfigSource source(final Map<String, String> values, final int ordinal) {
        return new PropertiesConfigSource(values, "test " + ordinal, ordinal);
    }

    /**
     * A source of environment style names, as the environment and a .env file are: a name of capitals
     * and underscores is found by the name with dots and dashes.
     *
     * @param values  The variables
     * @param ordinal The ordinal
     * @return The source
     */
    static ConfigSource env(final Map<String, String> values, final int ordinal) {
        return new EnvConfigSource(values, ordinal);
    }

    /**
     * The configuration of the real application.properties and the given sources.
     *
     * @param sources The sources of the test
     * @return The configuration
     */
    static SmallRyeConfig config(final ConfigSource... sources) {
        return builder().withSources(sources).build();
    }
}
