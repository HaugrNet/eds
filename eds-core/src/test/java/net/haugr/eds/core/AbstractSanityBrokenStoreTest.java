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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.stream.Stream;
import net.haugr.eds.core.enums.HashAlgorithm;
import net.haugr.eds.core.managers.SanityManager;
import net.haugr.eds.core.model.EncryptedDataStore;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.StoreTestDatabases;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>Runs of the sanity check over a store which can't be read as it should,
 * with real reads and real transactions, and the ways back which RUNNING.md
 * tells. How the store is broken is up to the class of the database.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class AbstractSanityBrokenStoreTest {

    /** Enough for more than one page of the index by which PostgreSQL finds the pieces of a large value. */
    private static final int SIZE = 1_300_000;

    private static LockDatabase database;

    private final Settings settings = Settings.independent();
    private EntityManager entityManager;
    private SanityManager manager;
    private SanitizerBean bean;

    protected static void use(final LockDatabase lockDatabase) {
        database = lockDatabase;
    }

    @BeforeEach
    void open() throws SQLException {
        execute("DELETE FROM eds_data");
        connect();
        bean.sanitize();
        assertEquals(0, SanityReport.current().failedTotal());
        assertEquals(0, SanityReport.current().uncheckable());
    }

    private void connect() {
        entityManager = database.factory().createEntityManager();
        manager = new SanityManager(settings, entityManager);
        bean = new SanitizerBean(manager, settings, new EntityManagerTransactions(entityManager, lockTimeout()));
    }

    @AfterEach
    void close() {
        entityManager.close();
    }

    /** @return The statement which limits how long a transaction waits for a lock */
    protected abstract String lockTimeout();

    /** Makes the content of one Data Object, the last which was added, unreadable. The database may be another one after it ({@link #use}), and nothing is connected to it here. */
    protected abstract void breakTheLast(long id) throws SQLException;

    /** Mends it as RUNNING.md says. */
    protected abstract void mend() throws SQLException;

    /** @return The SQL state with which the database refuses to read what is broken */
    protected abstract String state();

    @Test
    void testContentWhichCannotBeReadRaisesTheAlarmUntilItIsMended() throws SQLException {
        final List<Long> ids = List.of(add(1), add(2), add(3));
        entityManager.close();
        breakTheLast(ids.getLast());
        connect();

        // A read which fails is no verdict, such as a gap: nothing is marked.
        final long broken = ids.getLast();
        entityManager.getTransaction().begin();
        assertThrows(PersistenceException.class, () -> manager.processEntity(broken));
        entityManager.getTransaction().rollback();

        try (LogCapture log = LogCapture.of(SanitizerBean.class)) {
            bean.sanitize();
            assertTrue(log.errors().getFirst().contains("internal Id " + ids.getLast() + ",") && log.errors().getFirst().contains("SQL state " + state()), log.errors().toString());
        }

        assertEquals(1, SanityReport.current().uncheckable());
        assertEquals(2, SanityReport.current().run().checked(), "the others are checked");
        assertEquals(0, SanityReport.current().failedTotal());
        assertEquals(1, count("SELECT COUNT(*) FROM eds_data WHERE sanity_status = 'OK' AND sanity_checked < TIMESTAMP '2002-01-01 00:00:00' AND id = " + ids.getLast()));

        mend();
        bean.sanitize();

        assertEquals(0, SanityReport.current().uncheckable());
        assertEquals(1, SanityReport.current().run().checked());
        assertEquals(0, SanityReport.current().failedTotal());
        assertEquals(3, count("SELECT COUNT(*) FROM eds_data WHERE sanity_status = 'OK' AND sanity_checked > TIMESTAMP '2002-01-01 00:00:00'"));
    }

    /** A damaged index can also leave parts out without an error: the check can't tell that from a gap, so what it marked is checked again. */
    @Test
    void testWhatWasMarkedIsCheckedAgainAfterTheStatementOfTheManual() throws SQLException, IOException {
        final long mended = add(1);
        final long damaged = add(2);
        execute("CREATE TABLE kept_part AS SELECT * FROM eds_data_parts WHERE part_offset = 0 AND data_id = " + mended);
        execute("DELETE FROM eds_data_parts WHERE part_offset = 0");
        bean.sanitize();
        assertEquals(2, SanityReport.current().failedTotal());

        execute("INSERT INTO eds_data_parts SELECT * FROM kept_part");
        execute("DROP TABLE kept_part");
        bean.sanitize();
        assertEquals(2, SanityReport.current().failedTotal(), "a run doesn't look at what is marked");

        execute(statementOfTheManual());
        bean.sanitize();

        assertEquals(1, SanityReport.current().failedTotal());
        assertEquals(1, count("SELECT COUNT(*) FROM eds_data WHERE sanity_status = 'OK' AND id = " + mended));
        assertEquals(1, count("SELECT COUNT(*) FROM eds_data WHERE sanity_status = 'FAILED' AND id = " + damaged));
    }

    private static String statementOfTheManual() throws IOException {
        try (Stream<String> lines = Files.lines(Path.of("..", "RUNNING.md"))) {
            final List<String> found = lines.map(String::trim).filter(line -> line.startsWith("UPDATE eds_data SET sanity_status = 'OK'")).toList();
            assertEquals(1, found.size());
            return found.getFirst().replace(";", "");
        }
    }

    /** Adds a Data Object with content which is due for its check, and returns its internal Id. */
    private static long add(final long seed) throws SQLException {
        try (Connection connection = database.dataSource().getConnection()) {
            final long id = StoreTestDatabases.createDataRow(connection);
            final String checksum = EncryptedDataStore.write(connection, id, new StoreTestDatabases.GeneratedStream(seed, SIZE), SIZE, HashAlgorithm.SHA_512);
            try (PreparedStatement statement = connection.prepareStatement("UPDATE eds_data SET checksum = ?, sanity_status = 'OK', sanity_checked = TIMESTAMP '2001-01-01 00:00:00' WHERE id = ?")) {
                statement.setString(1, checksum);
                statement.setLong(2, id);
                assertEquals(1, statement.executeUpdate());
            }
            return id;
        }
    }

    protected static void execute(final String sql) throws SQLException {
        try (Connection connection = database.dataSource().getConnection(); PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.execute();
        }
    }

    protected static long count(final String sql) throws SQLException {
        return Long.parseLong(text(sql));
    }

    protected static String text(final String sql) throws SQLException {
        try (Connection connection = database.dataSource().getConnection();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet result = statement.executeQuery()) {
            assertTrue(result.next());
            return result.getString(1);
        }
    }
}
