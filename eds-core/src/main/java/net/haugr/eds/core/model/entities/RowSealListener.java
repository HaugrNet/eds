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

import net.haugr.eds.core.exceptions.RecordIntegrityException;

/**
 * <p>Seals a {@link Sealed} when it is written and checks the seal when
 * it is loaded. A row which fails answers with a
 * {@link RecordIntegrityException} and is counted by {@link RowSealAlarm}.</p>
 *
 * <p>The check is a callback of the load of the entity, so it covers the
 * entities which are loaded through an association as well as by a query. It
 * doesn't cover a query which returns a column or a count, and an entity
 * which is in the persistence context already isn't loaded, so not checked,
 * a second time.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class RowSealListener {

    private RowSealListener() {
        // The entities call it from their callbacks.
    }

    /** Set while the rows are being sealed anew, which loads them without the check. */
    private static final ThreadLocal<Boolean> SEALING = new ThreadLocal<>();

    /**
     * Runs something in which the sealed rows which are loaded are not
     * checked: the one-shot mode which seals the rows anew.
     *
     * @param action What to run on this thread
     */
    public static void withoutCheck(final Runnable action) {
        SEALING.set(Boolean.TRUE);
        try {
            action.run();
        } finally {
            SEALING.remove();
        }
    }

    /**
     * Whether the rows are being sealed anew on this thread, which loads them without the check.
     *
     * @return True inside {@link #withoutCheck}
     */
    static boolean sealing() {
        return SEALING.get() != null;
    }

    static void sign(final Sealed entity) {
        entity.reseal();
    }

    /**
     * Checks a row which has no seal but a fixed meaning, like the standard types: it fails as a row which fails its
     * seal does, unless the rows are being sealed anew.
     *
     * @param table The table of the row
     * @param key   The key of the row, which holds no secret
     * @param holds Whether the row is what the code expects it to be
     */
    static void checkFixed(final String table, final String key, final boolean holds) {
        if (!holds && !sealing()) {
            RowSealAlarm.failed(table, key);
            throw new RecordIntegrityException();
        }
    }

    /**
     * A row which should be there and is not (a Circle without an ACTIVE key row): fails as a row which fails its
     * seal does, unless the rows are being sealed anew. A query which finds no row loads nothing, so no check of a
     * row runs for it.
     *
     * @param table The table of the row which is missing
     * @param key   What names it in the log, which holds no secret
     */
    public static void missing(final String table, final String key) {
        checkFixed(table, key, false);
    }

    static void check(final Sealed entity) {
        if (!entity.checkedOnLoad() || sealing()) {
            return;
        }
        if (!entity.isSealed() || !entity.isSane()) {
            RowSealAlarm.failed(entity.sealTable(), entity.sealKey());
            throw new RecordIntegrityException();
        }
    }
}
