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

import jakarta.persistence.PostLoad;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;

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

    @PrePersist
    @PreUpdate
    void sign(final Sealed entity) {
        entity.reseal();
    }

    @PostLoad
    void check(final Sealed entity) {
        if (!entity.checkedOnLoad() || (SEALING.get() != null)) {
            return;
        }
        if (!entity.isSealed()) {
            RowSealAlarm.failed(entity.sealTable(), entity.sealKey());
            throw new RecordIntegrityException();
        }
    }
}
