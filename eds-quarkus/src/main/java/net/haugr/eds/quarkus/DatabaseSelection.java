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

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import net.haugr.eds.core.managers.ClaimCode;
import org.eclipse.microprofile.config.spi.ConfigSource;

/**
 * <p>Selects the database for EDS at startup. The rule is deliberately based
 * on the configuration only, never on whether a database is reachable:</p>
 *
 * <ul>
 *   <li>If a database URL is configured, via the system property
 *       {@value #URL_PROPERTY} or the environment variable
 *       {@value #URL_VARIABLE}, PostgreSQL is used. If it cannot be reached,
 *       EDS stays not ready, it does not fall back to H2, as that would
 *       silently replace the real data with an empty database.</li>
 *   <li>Without a database URL, EDS refuses to start, unless it is told that
 *       it is a test stone, via the system property {@value #TEST_PROPERTY}
 *       or the environment variable {@value #TEST_VARIABLE} set to
 *       {@code true}. A test stone uses the in-memory H2 database, and all
 *       data is lost when it stops. A lost URL must never silently turn a
 *       real stone into a test stone.</li>
 * </ul>
 *
 * <p>Both are read from the system property and the environment only, not
 * from a {@code .env} file or application.properties (unlike the TLS key
 * material, {@link TlsKeySelection}): a bare jar needs them in the environment,
 * the scripts pass {@code .env} as environment variables.</p>
 *
 * <p>The selection is applied by providing the "active" flags for the
 * datasources and persistence units, together with the PostgreSQL URL. The
 * ordinal is above application.properties, but below environment variables,
 * so the flags can still be overridden explicitly.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class DatabaseSelection implements ConfigSource {

    /** System property with the PostgreSQL JDBC URL. */
    public static final String URL_PROPERTY = "eds.db.url";
    /** Environment variable with the PostgreSQL JDBC URL. */
    public static final String URL_VARIABLE = "EDS_DB_URL";

    /** System property which says that this is a test stone, with an in-memory database. */
    public static final String TEST_PROPERTY = "eds.test.stone";
    /** Environment variable which says that this is a test stone, with an in-memory database. */
    public static final String TEST_VARIABLE = "EDS_TEST_STONE";

    /** The message of the startup failure, if there is neither a database URL nor a test stone. */
    public static final String NO_DATABASE = "No database is configured (" + URL_VARIABLE + "). "
            + "To run a test stone with an in-memory database, which loses everything when it stops, set "
            + TEST_VARIABLE + "=true.";

    private static final int ORDINAL = 275;

    /**
     * The supported databases, with the name of their datasource and
     * persistence unit.
     */
    public enum Database {

        /** PostgreSQL, used when a database URL is configured. */
        POSTGRESQL("pg"),

        /** H2 in-memory, used by a test stone, which has no database URL. */
        H2("h2");

        private final String unit;

        Database(final String unit) {
            this.unit = unit;
        }

        /**
         * Returns the name of the datasource and persistence unit.
         *
         * @return Datasource and persistence unit name
         */
        public String getUnit() {
            return unit;
        }
    }

    /**
     * Returns the configured PostgreSQL JDBC URL, if any.
     *
     * @return The URL, or null if none is configured
     */
    public static String configuredUrl() {
        String url = System.getProperty(URL_PROPERTY);
        if (url == null || url.isBlank()) {
            url = System.getenv(URL_VARIABLE);
        }

        return (url == null || url.isBlank()) ? null : url.trim();
    }

    /**
     * Tells if this is a test stone, according to the system property
     * {@value #TEST_PROPERTY}, or the environment variable
     * {@value #TEST_VARIABLE}. Only the value {@code true} (ignoring case and
     * spaces) says so, and only without a database URL: a stone with a
     * database is never a test stone, so the flag can't open the claim of a
     * real stone, whatever its environment says.
     *
     * @return True if it is a test stone
     */
    public static boolean isTestStone() {
        return (configuredUrl() == null) && ClaimCode.isTestStone();
    }

    /**
     * Whether the flag of a test stone is set beside a database URL, which
     * makes it ignored.
     *
     * @return True if the flag is set and ignored
     */
    public static boolean isTestFlagIgnored() {
        return (configuredUrl() != null) && ClaimCode.isTestStone();
    }

    /**
     * Returns the database selected by the configuration.
     *
     * @return The selected database
     * @throws IllegalStateException If there is no database URL, and this is not a test stone
     */
    public static Database selected() {
        final Database database = choose(configuredUrl(), isTestStone());
        if (database == null) {
            throw new IllegalStateException(NO_DATABASE);
        }

        return database;
    }

    /**
     * The rule of the selection, without reading the configuration.
     *
     * @param url       The configured database URL, or null if there is none
     * @param testStone True if it is a test stone
     * @return PostgreSQL if there is a URL, otherwise H2 for a test stone, otherwise null
     */
    static Database choose(final String url, final boolean testStone) {
        if (url != null) {
            return Database.POSTGRESQL;
        }

        return testStone ? Database.H2 : null;
    }

    /**
     * {@inheritDoc}
     *
     * <p>Without a database URL, and not as a test stone, neither database is
     * active. This is no error here, as the configuration is also read when
     * EDS is built; the refusal to start is made by {@link #selected()},
     * when EDS starts.</p>
     */
    @Override
    public Map<String, String> getProperties() {
        final Database database = choose(configuredUrl(), isTestStone());
        final Map<String, String> properties = new HashMap<>();

        for (final Database candidate : Database.values()) {
            final String active = String.valueOf(candidate == database);
            properties.put("quarkus.datasource." + candidate.getUnit() + ".active", active);
            properties.put("quarkus.hibernate-orm." + candidate.getUnit() + ".active", active);
        }
        final String url = configuredUrl();
        if (url != null) {
            properties.put("quarkus.datasource.pg.jdbc.url", url);
        }

        return properties;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Set<String> getPropertyNames() {
        return getProperties().keySet();
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String getValue(final String propertyName) {
        return getProperties().get(propertyName);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public String getName() {
        return "EDS Database Selection";
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public int getOrdinal() {
        return ORDINAL;
    }
}
