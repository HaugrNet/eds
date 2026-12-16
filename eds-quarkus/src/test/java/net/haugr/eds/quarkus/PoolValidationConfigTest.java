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
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.agroal.runtime.DataSourceJdbcRuntimeConfig;
import io.quarkus.agroal.runtime.DataSourcesJdbcRuntimeConfig;
import io.quarkus.runtime.configuration.DurationConverter;
import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigBuilder;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Properties;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * The connections of the PostgreSQL pool which the database ended are found
 * by the pool: one which has been idle for half a second is tried before it is
 * handed out, an idle one every 10 seconds, and no try waits longer than 2
 * seconds. The names of the three properties are read by Quarkus as it reads
 * them (an unknown name is only a warning when the stone starts), so a
 * misspelled name or a changed unit turns this test red and not the pool.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PoolValidationConfigTest {

    @Test
    void testTheThreePropertiesOfTheValidationAreMappedByQuarkusWithTheirValues() throws IOException {
        final Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(Path.of("src", "main", "resources", "application.properties"), StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
        final Map<String, String> values = properties.stringPropertyNames().stream().collect(Collectors.toMap(Function.identity(), properties::getProperty));
        final SmallRyeConfig config = new SmallRyeConfigBuilder()
                .addDefaultInterceptors()
                .withConverter(Duration.class, 100, new DurationConverter())
                .withSources(new PropertiesConfigSource(values, "application.properties", 250))
                .withMapping(DataSourcesJdbcRuntimeConfig.class)
                .withValidateUnknown(false)
                .build();

        final DataSourceJdbcRuntimeConfig pg = config.getConfigMapping(DataSourcesJdbcRuntimeConfig.class).dataSources().get("pg").jdbc();

        assertTrue(pg.foregroundValidationInterval().isPresent(), "the foreground validation is on");
        assertEquals(Duration.ofMillis(500), pg.foregroundValidationInterval().get());
        assertEquals(Duration.ofSeconds(10), pg.backgroundValidationInterval());
        assertTrue(pg.validationQueryTimeout().isPresent(), "a try has a time limit");
        assertEquals(Duration.ofSeconds(2), pg.validationQueryTimeout().get());
    }
}
