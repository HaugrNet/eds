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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockTimeoutException;
import jakarta.persistence.PersistenceException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.jce.RowSeal;
import net.haugr.eds.core.managers.MasterKeyRotationManager;
import net.haugr.eds.core.managers.MasterKeyRotationManager.Left;
import net.haugr.eds.core.managers.MasterKeyRotationManager.StaleRow;
import net.haugr.eds.core.managers.MasterKeyRotationManager.Table;
import net.haugr.eds.core.model.LockTimeout;
import net.haugr.eds.core.model.entities.RowSealAlarm;
import net.haugr.eds.core.rotation.MasterKeyRotationJob;
import net.haugr.eds.core.services.ConflictFailures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The step in which the replacement of the MasterKey waits for one row, on
 * H2: what it does with the row, that it puts back how long the connection waits
 * for a lock, and what the job makes of its failures. That the wait reaches a
 * row which is never free is shown on PostgreSQL
 * ({@link MasterKeyHeldRowPostgresTest}).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeyHeldRowTest extends AbstractMasterKeyHeldRowTest {

    /** What the connections of the test database wait, see {@link LockDatabase#h2(String)}. */
    private static final long OWN_WAIT = 20_000;
    private static final String COUNT_ALL = "SELECT (SELECT COUNT(*) FROM eds_members) + (SELECT COUNT(*) FROM eds_trustees) + (SELECT COUNT(*) FROM eds_invitations)"
            + " + (SELECT COUNT(*) FROM eds_circles) + (SELECT COUNT(*) FROM eds_keys) + (SELECT COUNT(*) FROM eds_features) + (SELECT COUNT(*) FROM eds_circle_features)"
            + " + (SELECT COUNT(*) FROM eds_metadata) + (SELECT COUNT(*) FROM eds_entries) + (SELECT COUNT(*) FROM eds_settings)";

    /** The row of the object, as the job names it. */
    private StaleRow row;

    @Override
    LockDatabase freshDatabase() {
        return LockDatabase.h2("masterkey-held-row-" + UUID.randomUUID());
    }

    @BeforeEach
    void nameTheRow() {
        row = new StaleRow(Table.METADATA, object, objectName);
    }

    @Test
    void testTheWaitIsChangedOnlyWhileTheStepRuns() throws SQLException {
        settings.set(StandardSetting.STREAM_TRANSACTION_TIMEOUT, "3");
        whileTheRowIsHeld(() -> {
            try (EntityManager em = database().factory().createEntityManager()) {
                em.getTransaction().begin();
                final MasterKeyRotationManager manager = new MasterKeyRotationManager(settings, em);
                final PersistenceException held = assertThrows(PersistenceException.class, () -> manager.rewrapHeld(row, NEXT));
                assertTrue(ConflictFailures.isConflict(held), held.toString());
                assertEquals(OWN_WAIT, waitOf(em));
                em.getTransaction().rollback();
            }
        });
        assertEquals(1, versionOfTheSeal());

        final List<Boolean> seen = new ArrayList<>();
        inTransaction(em -> {
            new MasterKeyRotationManager(settings, watched(em, method -> {
                if ("createQuery".equals(method)) {
                    seen.add(waitOf(em) != OWN_WAIT);
                }
            })).rewrapHeld(row, NEXT);
            assertEquals(OWN_WAIT, waitOf(em));
            return row;
        });
        assertEquals(List.of(true), seen);
        assertEquals(NEXT, versionOfTheSeal());
    }

    @Test
    void testAWaitWhichCannotBePutBackHidesNoFailureAndUndoesNoSeal() throws SQLException {
        settings.set(StandardSetting.STREAM_TRANSACTION_TIMEOUT, "3");
        try (LogCapture log = LogCapture.ofDebug(MasterKeyRotationManager.class)) {
            whileTheRowIsHeld(() -> {
                final PersistenceException held = assertThrows(PersistenceException.class, this::rewrapWithoutPuttingBack);
                assertTrue(ConflictFailures.isConflict(held), held.toString());
            });
            assertEquals(1, versionOfTheSeal());

            rewrapWithoutPuttingBack();
            assertEquals(NEXT, versionOfTheSeal());
            assertEquals(2, log.debugs().stream().filter(line -> line.contains("could not be put back") && line.contains("not put back by the test")).count(),
                    log.debugs().toString());
        }
    }

    @Test
    void testARowWhichIsGoneOrSealedIsPassedOverAndATamperedOneLeft() {
        rewrapHeld(new StaleRow(Table.METADATA, Long.MAX_VALUE, "a row which was deleted"), NEXT);
        changeTheType(3);
        final long failures = RowSealAlarm.failures();
        rewrapHeld(row, NEXT);
        assertEquals(1, versionOfTheSeal());
        assertEquals(failures + 1, RowSealAlarm.failures());

        changeTheType(2);
        rewrapHeld(row, NEXT);
        assertEquals(NEXT, versionOfTheSeal());
        rewrapHeld(row, NEXT);
        assertEquals(failures + 1, RowSealAlarm.failures());
    }

    @Test
    void testWhatIsLeftIsCountedAndTheFirstRowsNamed() {
        // More rows than are named; they come after the object.
        for (int i = 0; i < 100; i++) {
            final String name = "another object " + i;
            inTransaction(em -> prepareShareBean(em, settings).processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, name, 10)));
        }
        final long all = inTransaction(em -> ((Number) em.createNativeQuery(COUNT_ALL).getSingleResult()).longValue());
        // The tampered row is counted and named too: it doesn't end the count.
        changeTheType(3);
        final Left before = left();
        assertEquals(all, before.count());
        assertEquals(100, before.rows().size());
        assertEquals(Table.MEMBERS, before.rows().getFirst().table());
        assertEquals(1, before.rows().stream().filter(row::equals).count(), before.rows().toString());

        changeTheType(2);
        rewrapHeld(row, NEXT);
        final Left after = left();
        assertEquals(all - 1, after.count());
        assertFalse(after.rows().contains(row));
    }

    @Test
    void testTheWaitForAHeldRow() {
        assertEquals(300_000, heldWait("3000", "3600"));
        assertEquals(900_000, heldWait("600000", "3600"));
        assertEquals(1_200_000, heldWait("600000", "86400"));
        assertEquals(300_000, heldWait("3000", "86400"));
        assertEquals(15_000, heldWait("3000", "60"));
        assertEquals(750, heldWait("3000", "3"));
        assertEquals(250, heldWait("3000", "1"));
    }

    @Test
    void testAConflictIsWaitedOutAndAnyOtherFailureEndsTheRun() {
        final PersistenceException broken = new PersistenceException("the database is gone");
        final MasterKeyRotationJob fails = job(broken);
        assertSame(broken, assertThrows(PersistenceException.class, fails::run));

        try (LogCapture log = LogCapture.of(MasterKeyRotationJob.class)) {
            assertEquals(MasterKeyRotationJob.Result.DONE, job(new LockTimeoutException("held")).run());
            assertEquals(1, log.warnings().size(), log.warnings().toString());
            assertTrue(log.warnings().getFirst().contains(row.name() + " is kept busy by another transaction"), log.warnings().getFirst());
        }
    }

    /** The job, for which the object gets its old seal back behind the first round, and whose first step for a row which is left fails. */
    private MasterKeyRotationJob job(final RuntimeException failure) {
        final String oldSeal = sealOfTheObject();
        final AtomicInteger state = new AtomicInteger();

        return job(new MasterKeyRotationJob.Steps() {
            @Override
            public <T> T run(final Function<MasterKeyRotationManager, T> work) {
                final T result = inTransaction(em -> work.apply(new MasterKeyRotationManager(settings, watched(em, method -> {
                    // The limit on the wait, which only the step for one row sets.
                    if ("unwrap".equals(method) && state.compareAndSet(1, 2)) {
                        throw failure;
                    }
                }))));
                // The manifest of the settings, the only step which answers true here, is the last one of a round, before what is left is counted.
                if (Boolean.TRUE.equals(result) && state.compareAndSet(0, 1)) {
                    writeTheSeal(oldSeal);
                }
                return result;
            }
        }, version -> { });
    }

    /** The step with an entity manager which refuses the second use of the connection, with which the wait is put back. */
    private void rewrapWithoutPuttingBack() {
        final AtomicInteger uses = new AtomicInteger();
        inTransaction(em -> {
            new MasterKeyRotationManager(settings, watched(em, method -> {
                if ("unwrap".equals(method) && (uses.incrementAndGet() == 2)) {
                    throw new PersistenceException("not put back by the test");
                }
            })).rewrapHeld(row, NEXT);
            return row;
        });
    }

    /** The entity manager, which tells the name of each method before it is called. */
    private static EntityManager watched(final EntityManager em, final Consumer<String> before) {
        return (EntityManager) Proxy.newProxyInstance(EntityManager.class.getClassLoader(), new Class<?>[] { EntityManager.class }, (proxy, method, args) -> {
            before.accept(method.getName());
            try {
                return method.invoke(em, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
    }

    private void whileTheRowIsHeld(final Runnable work) throws SQLException {
        try (Connection holder = database().dataSource().getConnection()) {
            hold(holder, HOLD_OBJECT);
            work.run();
            holder.rollback();
        }
    }

    /** Changes the row in the database, past its seal, which covers the type (2 for the object). */
    private void changeTheType(final int type) {
        inTransaction(em -> em.createNativeQuery("UPDATE eds_metadata SET datatype_id = ? WHERE id = ?").setParameter(1, type).setParameter(2, object).executeUpdate());
    }

    private int versionOfTheSeal() {
        return RowSeal.versionOf(sealOfTheObject());
    }

    private static long waitOf(final EntityManager em) {
        return ((Number) em.createNativeQuery(LockSql.CURRENT_LOCK_TIMEOUT.text(LockSql.Dialect.H2)).getSingleResult()).longValue();
    }

    private long heldWait(final String lockTimeout, final String streamTimeout) {
        System.setProperty(LockTimeout.PROPERTY, lockTimeout);
        settings.set(StandardSetting.STREAM_TRANSACTION_TIMEOUT, streamTimeout);
        return new MasterKeyRotationManager(settings, entityManager).heldWait();
    }
}
