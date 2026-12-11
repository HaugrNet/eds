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

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import net.haugr.eds.core.stream.PoolSize;
import org.junit.jupiter.api.Test;

/**
 * The pool of the database has one source: the limit of the writes reads the
 * same variable and property as both datasources do, so the two can't drift.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PoolSizeConfigTest {

    @Test
    void testOnePropertyFeedsBothDatasourcesAndItsDefaultIsThePoolOfTheLimit() throws IOException {
        final Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(Path.of("src", "main", "resources", "application.properties"), StandardCharsets.UTF_8)) {
            properties.load(reader);
        }

        assertEquals("${" + PoolSize.ENV + ":" + PoolSize.DEFAULT_SIZE + "}", properties.getProperty(PoolSize.PROPERTY));
        assertEquals("${" + PoolSize.PROPERTY + "}", properties.getProperty("quarkus.datasource.pg.jdbc.max-size"));
        assertEquals("${" + PoolSize.PROPERTY + "}", properties.getProperty("quarkus.datasource.h2.jdbc.max-size"));
    }
}
