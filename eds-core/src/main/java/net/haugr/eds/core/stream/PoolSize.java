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
package net.haugr.eds.core.stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>The size of the pool of database connections, and what the stone may
 * use of it for writes. There is one source: the operator sets it with
 * {@value #PROPERTY} or, if that is not set, the variable {@value #ENV}; the
 * default is {@value #DEFAULT_SIZE}. {@code application.properties} sets
 * {@value #PROPERTY} from the same variable and gives it to both datasources
 * as their maximum size, so the pool and the limit of the writes can't drift
 * apart. Only a whole number from 1 to {@value #LARGEST_SIZE} is taken,
 * anything else is the default. It is not a setting kept in the database.</p>
 *
 * <p>A part of the pool is kept for what is not a write: the reserve is the
 * larger of {@value #MINIMUM_RESERVE} and a fifth of the pool (rounded up),
 * and the rest is the budget of the writes and the downloads together (see
 * {@link WriteLimit}); it is never less than 1.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class PoolSize {

    /** The environment variable with the size of the pool. */
    public static final String ENV = "EDS_DB_POOL_SIZE";
    /** The system property (and the property of the configuration) with the size of the pool. */
    public static final String PROPERTY = "eds.db.pool.size";
    /** The size when nothing is set. */
    public static final int DEFAULT_SIZE = 30;
    /** The largest size which is taken. */
    public static final int LARGEST_SIZE = 100_000;
    /** The connections which are always left for logins, reads and everything which is no write. */
    public static final int MINIMUM_RESERVE = 4;

    private static final Logger LOGGER = LoggerFactory.getLogger(PoolSize.class);

    private PoolSize() {
        // Utility class, no instances.
    }

    /**
     * The size the operator set, or the default.
     *
     * @return Connections, from 1 to {@value #LARGEST_SIZE}
     */
    public static int size() {
        String value = System.getProperty(PROPERTY);
        if ((value == null) || value.isBlank()) {
            value = System.getenv(ENV);
        }
        if ((value == null) || value.isBlank()) {
            return DEFAULT_SIZE;
        }
        try {
            final int parsed = Integer.parseInt(value.trim());
            if ((parsed >= 1) && (parsed <= LARGEST_SIZE)) {
                return parsed;
            }
        } catch (NumberFormatException _) {
            // The default, below.
        }
        LOGGER.warn("{} is not a whole number from 1 to {}: the default of {} is used for the limit of the writes.", ENV, LARGEST_SIZE, DEFAULT_SIZE);

        return DEFAULT_SIZE;
    }

    /**
     * The connections kept for what is no write: a fifth of the pool, at least {@value #MINIMUM_RESERVE}.
     *
     * @param pool The size of the pool
     * @return The reserve
     */
    public static int reserve(final int pool) {
        return Math.max(MINIMUM_RESERVE, (pool + 4) / 5);
    }

    /**
     * The connections the writes and the downloads in use may take together:
     * the pool less the reserve, never less than 1.
     *
     * @param pool The size of the pool
     * @return The budget
     */
    public static int budget(final int pool) {
        return Math.max(1, pool - reserve(pool));
    }
}
