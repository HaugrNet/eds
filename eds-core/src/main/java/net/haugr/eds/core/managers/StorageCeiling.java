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
package net.haugr.eds.core.managers;

import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.model.EncryptedDataStore;
import net.haugr.eds.core.model.SchemaManager;
import net.haugr.eds.core.model.Settings;
import org.hibernate.Session;

/**
 * <p>The ceiling for all stored content together
 * ({@code eds.data.max.total.size}, see {@link SchemaManager#ceiling}),
 * checked before content is written. It
 * counts the stored, encrypted bytes, as that is what the database holds, and
 * for each object (file, folder, thumbnail, entry, and a Circle as several) the
 * amount which {@link SchemaManager#OBJECT_BYTES} defines, so objects without
 * content are counted too. The data which fits is therefore somewhat less than
 * the ceiling. Not counted: accounts, keys, the Trustee rows of further members,
 * indexes and the overhead of the database itself.</p>
 *
 * <p>With the setting at 0, the ceiling follows the kind of system: 2 GiB on
 * a test system (in-memory H2, whose data lives in the heap and is lost when
 * the server stops), 250 GiB on a production system. A positive value sets
 * the ceiling explicitly, as the opt-in to allow more.</p>
 *
 * <p>The check before the write is made without a lock, so writes running at
 * the same time can each pass it: a lock then would serialise all uploads,
 * which may take long. So a write which adds to the counted total is checked again once
 * it is written, before its commit ({@link #confirm}), under a lock which is
 * held from there until the commit: the writes which reach it check the
 * total one after the other, each with what those before committed, and
 * the one which would pass the ceiling is rolled back. If the storage itself
 * is full, the write fails and is rolled back.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class StorageCeiling {

    static final String REACHED = "The content cannot be stored, the storage limit of EDS is reached.";

    private StorageCeiling() {
        // Utility class.
    }

    /**
     * Refuses the write if it would exceed the ceiling.
     *
     * @param settings   EDS Settings
     * @param dao        Data DAO, for the current transaction
     * @param replacedId Internal Id of the content which is replaced, or -1
     * @param adding     Stored length of the new content
     * @throws EDSException with INSUFFICIENT_STORAGE, if it would exceed the ceiling
     */
    static void check(final Settings settings, final DataDao dao, final long replacedId, final long adding) {
        final long ceiling = ceiling(settings, dao);
        if ((ceiling > 0) && (used(dao, replacedId) + adding > ceiling)) {
            // The usage of the whole EDS isn't given to the Member.
            throw new EDSException(ReturnCode.INSUFFICIENT_STORAGE, REACHED);
        }
    }

    /**
     * The last check, once the request has written, and
     * before its commit: if the request adds to the counted total (stored
     * bytes and the amount for each object), the check is
     * locked (see {@link net.haugr.eds.core.model.CommonDao#lockStoredBytes()})
     * and the total of all Circles read again, with what other writes
     * committed meanwhile, and the request is refused if it passes the
     * ceiling. It must be the last thing a request writes (after the Trustee
     * rows and the stored bytes), so the lock is held only until the commit.
     * A request which adds nothing, or removes more than it adds, takes no
     * lock and is never refused.
     *
     * @param settings EDS Settings
     * @param dao      The DAO which wrote the request, for the current transaction
     * @throws EDSException with INSUFFICIENT_STORAGE, if the total passes the ceiling
     */
    static void confirm(final Settings settings, final CommonDao dao) {
        if (dao.storedBytesAdded() <= 0) {
            return;
        }
        // Always positive: without a setting, the default of the kind of system.
        final long ceiling = ceiling(settings, dao);
        dao.lockStoredBytes();
        if (dao.storedBytes() > ceiling) {
            throw new EDSException(ReturnCode.INSUFFICIENT_STORAGE, REACHED);
        }
    }

    /**
     * The stored bytes which may still be written, for content whose length
     * isn't known before it is read.
     *
     * @param settings   EDS Settings
     * @param dao        Data DAO, for the current transaction
     * @param replacedId Internal Id of the content which is replaced, or -1
     * @return Stored bytes below the ceiling, never negative
     */
    static long remaining(final Settings settings, final DataDao dao, final long replacedId) {
        final long ceiling = ceiling(settings, dao);
        if (ceiling <= 0) {
            return Long.MAX_VALUE;
        }

        return Math.max(0, ceiling - used(dao, replacedId));
    }

    /** The ceiling, read through the connection of the transaction, which every DAO has (the DAO of the Circles is no Data DAO). */
    private static long ceiling(final Settings settings, final CommonDao dao) {
        return dao.entityManager().unwrap(Session.class).doReturningWork(connection -> SchemaManager.ceiling(settings, connection));
    }

    /**
     * The counted total in use: the totals of the Circles, a row for each
     * (PLAN.md, Streaming, "The storage ceiling"), less the content which is
     * replaced, whose own parts are found by its Id. Before, every part of
     * every object was summed on each write.
     */
    private static long used(final DataDao dao, final long replacedId) {
        final long replaced = (replacedId < 0) ? 0 : Math.max(0L, dao.withConnection(connection -> EncryptedDataStore.length(connection, replacedId)));

        return dao.storedBytes() - replaced;
    }
}
