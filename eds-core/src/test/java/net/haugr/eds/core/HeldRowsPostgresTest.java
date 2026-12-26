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
package net.haugr.eds.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import jakarta.persistence.EntityManager;
import java.sql.SQLException;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.core.jce.RowSeal;
import net.haugr.eds.core.managers.MasterKeyRotationManager.Table;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.StoreTestDatabases;
import net.haugr.eds.core.model.entities.MetadataEntity;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * <p>Who waits for a row which a request holds without writing it, and who
 * passes, on PostgreSQL: whoever refers to a row with a foreign key holds it
 * {@code FOR KEY SHARE}, which only a delete, {@code FOR UPDATE} and a change of
 * a column of a unique constraint wait for. PostgreSQL takes a column which is
 * written with its own value for changed when the stored value is compressed or
 * moved out of the row. They run only with a PostgreSQL test database
 * ({@link StoreTestDatabases}), as in -Pit.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class HeldRowsPostgresTest extends AbstractCommittedRequestsTest {

    /** How long the job waits for a lock here before it gives up, in milliseconds; it must not wait at all. */
    private static final long SHORT_WAIT = 2000;

    @BeforeAll
    static void openDatabase() throws SQLException {
        final String url = StoreTestDatabases.postgresqlUrl("eds_held_rows");
        assumeTrue(url != null, "No PostgreSQL test database configured");
        use(LockDatabase.postgresql(url, "eds-held-rows"));
    }

    /** What PostgreSQL tells of the name of a row in lower case, which is in a unique constraint. */
    private static boolean storedAs(final String condition, final String table, final long id) {
        return inTransaction(em -> (Boolean) em.createNativeQuery("SELECT " + condition + " FROM " + table + " WHERE id = ?")
                .setParameter(1, id).getSingleResult());
    }

    /** Different ideographs, which can't be compressed. */
    private static String ideographs(final int from, final int count) {
        return IntStream.range(0, count).mapToObj(i -> String.valueOf((char) (0x4E00 + ((from + i) * 7) % 20000))).collect(Collectors.joining());
    }

    /** The job seals the row anew, to the next version and back, while the other transaction holds it. */
    private void assertTheSweepPasses(final Table table, final long id) {
        addTheNextMasterKey();
        for (final int version : new int[] {NEXT, 1}) {
            final int sealed = inTransaction(em -> {
                new CommonDao(em).limitLockWait(SHORT_WAIT);
                return sweep(em, table, id, version);
            });
            assertEquals(1, sealed, "The sweep passed the row over.");
        }
    }

    /** A copy into the folder has added its row and is not committed, so it holds the folder. */
    private void assertTheSweepPassesAnOpenCopyInto(final String folderId) {
        final long id = idOf(MetadataEntity.class, folderId);
        final String dataId = ok(send(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "copied into " + folderId, 10))).getDataId();
        try (EntityManager em = database().factory().createEntityManager()) {
            em.getTransaction().begin();
            try {
                ok(send(em, data(Action.COPY, dataId, request -> {
                    request.setTargetCircleId(CIRCLE_1_ID);
                    request.setTargetFolderId(folderId);
                })));
                em.flush();
                assertTheSweepPasses(Table.METADATA, id);
                em.getTransaction().commit();
            } finally {
                rollbackIfActive(em);
            }
        }
        assertEquals(1, RowSeal.versionOf(assertLoads("the job", MetadataEntity.class, id)));
    }

    @Test
    void testTheSweepPassesACopyIntoAFolderWhoseNameIsStoredCompressed() {
        final String folderId = newFolder("\u9999".repeat(200) + ideographs(0, 312));
        assertTrue(storedAs("pg_column_compression(name_lower) IS NOT NULL", "eds_metadata", idOf(MetadataEntity.class, folderId)));

        assertTheSweepPassesAnOpenCopyInto(folderId);
    }

    @Test
    void testTheSweepPassesACopyIntoAFolderWhoseNameIsStoredOutOfTheRow() {
        final String folderId = newFolder(ideographs(1000, 511) + "\u023A");
        assertTrue(storedAs("pg_column_compression(name_lower) IS NULL AND pg_column_size(name_lower) = octet_length(name_lower)", "eds_metadata",
                idOf(MetadataEntity.class, folderId)));

        assertTheSweepPassesAnOpenCopyInto(folderId);
    }
}
