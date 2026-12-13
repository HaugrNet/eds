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
package net.haugr.eds.core.model.entities;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * <p>What is done when a row fails its seal: it is counted (for the status
 * numbers), and logged as one ERROR line with the table and the key of the
 * row, never a value. A line is logged at most once a minute for one row, so
 * repeated requests can't flood the log.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class RowSealAlarm {

    private static final Logger LOGGER = LoggerFactory.getLogger(RowSealAlarm.class);
    private static final long QUIET_MILLIS = 60_000L;
    private static final int MAX_REMEMBERED = 1_000;
    private static final AtomicLong FAILURES = new AtomicLong();
    private static final ConcurrentHashMap<String, Long> LAST_LOGGED = new ConcurrentHashMap<>();
    private static final AtomicReference<Runnable> HOOK = new AtomicReference<>();

    private RowSealAlarm() {
        // Utility class.
    }

    /**
     * Installs what the runtime wants to know of each failure; null removes it.
     *
     * @param hook Called for each failure
     */
    public static void install(final Runnable hook) {
        HOOK.set(hook);
    }

    /**
     * The number of rows which failed their seal since the start.
     *
     * @return The number of failures
     */
    public static long failures() {
        return FAILURES.get();
    }

    /**
     * A row failed its seal.
     *
     * @param table The table of the row
     * @param key   The key of the row, which holds no secret
     */
    public static void failed(final String table, final String key) {
        failed(table, key, System.currentTimeMillis());
    }

    static void failed(final String table, final String key, final long now) {
        FAILURES.incrementAndGet();
        if (LAST_LOGGED.size() >= MAX_REMEMBERED) {
            LAST_LOGGED.clear();
        }
        final String row = table + ' ' + key;
        final Long last = LAST_LOGGED.get(row);
        if ((last == null) || ((now - last) >= QUIET_MILLIS)) {
            LAST_LOGGED.put(row, now);
            LOGGER.error("row seal mismatch table={} key={}", table, key);
        }
        final Runnable hook = HOOK.get();
        if (hook != null) {
            hook.run();
        }
    }

    /**
     * A reader was overtaken by the end of a rotation, which deleted a key row between the statement which read a
     * row and the one which read the key: the row is intact, and the request is answered busy. One INFO line, with
     * the table and the key of the row, never a value; not a failed seal, so not counted.
     *
     * @param table The table of the row
     * @param key   The key of the row, which holds no secret
     */
    public static void overtaken(final String table, final String key) {
        LOGGER.info("row overtaken by the end of a rotation, answered busy table={} key={}", table, key);
    }

    /** Forgets what was logged and counted; for the tests. */
    static void reset() {
        FAILURES.set(0);
        LAST_LOGGED.clear();
    }
}
