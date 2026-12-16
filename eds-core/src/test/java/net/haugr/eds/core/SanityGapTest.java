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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.core.enums.HashAlgorithm;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.managers.SanityManager;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.model.EncryptedDataStore;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.DataPart;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.fakes.FakeUserTransaction;
import org.junit.jupiter.api.Test;

/**
 * The sanity check of stored content which has a gap: a part missing with
 * parts after it. It is damage, marked as a changed byte is, and it does not
 * keep the check from the objects behind it.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SanityGapTest extends DatabaseSetup {

    private static final int GAP_SIZE = 300_000;

    @Test
    void testGapIsMarkedFailedAndCounted() {
        final long gap = addObject("gap", true);

        new SanitizerBean(entityManager, settings).sanitize();

        assertEquals(SanityStatus.FAILED, statusOf(gap));
        final SanityReport.Snapshot report = SanityReport.current();
        assertEquals(1, report.checked());
        assertEquals(1, report.flawed());
        assertEquals(1, report.failedTotal());
    }

    @Test
    void testObjectBehindAGapIsCheckedInTheSameRun() {
        final long gap = addObject("gap", true);
        final long healthy = addObject("healthy", false);

        new SanitizerBean(entityManager, settings).sanitize();

        assertEquals(SanityStatus.FAILED, statusOf(gap));
        assertEquals(SanityStatus.OK, statusOf(healthy));
        assertTrue(checkedRecently(healthy));
        assertEquals(2, SanityReport.current().checked());
        assertEquals(1, SanityReport.current().flawed());
    }

    /**
     * A block of objects which can't be resolved (the read of their checksum
     * fails, as with a failure of the database) is followed by a healthy one,
     * which is checked in the same run: the run goes on after the last id
     * tried, where it would look at the same block again.
     */
    @Test
    void testBlockOfUnresolvedObjectsDoesNotStopTheRun() {
        final long first = addObject("unresolved 1", false);
        final long second = addObject("unresolved 2", false);
        final long healthy = addObject("healthy", false);
        final FailingReads reads = new FailingReads(Set.of(first, second));

        new SanitizerBean(new SanityManager(settings, reads.entityManager()), settings, null, 2).sanitize();

        assertTrue(checkedRecently(healthy));
        assertFalse(checkedRecently(first));
        assertFalse(checkedRecently(second));
        assertEquals(SanityStatus.OK, statusOf(first));
        assertEquals(SanityStatus.OK, statusOf(second));
        assertEquals(1, SanityReport.current().checked());
        assertEquals(0, SanityReport.current().flawed());
        assertEquals(3, reads.attempts());
    }

    /** A run stops after as many unresolved objects as the limit, so it is bounded. */
    @Test
    void testUnresolvedObjectsAreBoundedByTheLimit() {
        addObject("unresolved 1", false);
        addObject("unresolved 2", false);
        addObject("unresolved 3", false);
        final Settings limited = newSettings();
        limited.set(StandardSetting.SANITY_MAX_OBJECTS.getKey(), "2");
        final FailingReads reads = new FailingReads(null);

        new SanitizerBean(new SanityManager(limited, reads.entityManager()), limited, null, 2).sanitize();

        assertEquals(2, reads.attempts());
        assertEquals(0, SanityReport.current().checked());
    }

    @Test
    void testLimitOfOneMovesOnAcrossRuns() {
        final long gap = addObject("gap", true);
        final long healthy = addObject("healthy", false);
        final Settings limited = newSettings();
        limited.set(StandardSetting.SANITY_MAX_OBJECTS.getKey(), "1");

        new SanitizerBean(entityManager, limited).sanitize();
        assertEquals(SanityStatus.FAILED, statusOf(gap));
        assertFalse(checkedRecently(healthy));
        assertEquals(1, SanityReport.current().checked());

        new SanitizerBean(entityManager, limited).sanitize();
        assertTrue(checkedRecently(healthy));
        assertEquals(1, SanityReport.current().checked());
        assertEquals(0, SanityReport.current().flawed());
        assertEquals(1, SanityReport.current().failedTotal());
    }

    /**
     * A batch size of 0 makes the read of the content fail with an exception,
     * as a failure of the database does: the objects are not resolved, are
     * not marked, and are not counted as checked.
     */
    @Test
    void testFailureToReadIsNeitherMarkedNorCountedAndDoesNotBlock() {
        final long gap = addObject("gap", true);
        final long healthy = addObject("healthy", false);
        final Settings failing = newSettings();
        failing.set(StandardSetting.STREAM_READ_BATCH_SIZE.getKey(), "0");
        failing.set(StandardSetting.SANITY_MAX_OBJECTS.getKey(), "1");

        new SanitizerBean(entityManager, failing).sanitize();

        assertEquals(SanityStatus.OK, statusOf(gap));
        assertEquals(SanityStatus.OK, statusOf(healthy));
        assertEquals(0, SanityReport.current().checked());
        assertEquals(0, SanityReport.current().flawed());
        assertEquals(0, SanityReport.current().failedTotal());

        new SanitizerBean(entityManager, settings).sanitize();

        assertEquals(SanityStatus.FAILED, statusOf(gap));
        assertTrue(checkedRecently(healthy));
    }

    /**
     * A read fails and the transaction is rolled back by the reaper (its timeout), so its commit throws as well: the object is
     * unresolved, the ones behind it are checked, and the next run does not stop at it either.
     */
    @Test
    void testAnObjectWhoseTransactionAlwaysFailsDoesNotStopTheOnesBehind() {
        final long first = addObject("failing", false);
        final long second = addObject("second", false);
        final long third = addObject("third", false);
        final long fourth = addObject("fourth", false);
        final FakeUserTransaction transaction = new FakeUserTransaction().timingOut();
        final FailingReads reads = new FailingReads(Set.of(first), transaction::setRollbackOnly);
        final SanitizerBean bean = new SanitizerBean(new SanityManager(settings, reads.entityManager()), settings, transaction, 2);

        assertDoesNotThrow(bean::sanitize);

        assertFalse(checkedRecently(first));
        assertTrue(checkedRecently(second));
        assertTrue(checkedRecently(third));
        assertTrue(checkedRecently(fourth));
        assertEquals(3, SanityReport.current().checked());

        assertDoesNotThrow(bean::sanitize);

        assertFalse(checkedRecently(first));
        assertEquals(0, SanityReport.current().checked());
        // Four reads in the first run, one in the second: the others were not due again.
        assertEquals(5, reads.attempts());
    }

    /** The limit of unresolved objects holds for transactions which failed, too. */
    @Test
    void testTransactionFailuresAreBoundedByTheLimit() {
        addObject("failing 1", false);
        addObject("failing 2", false);
        addObject("failing 3", false);
        final Settings limited = newSettings();
        limited.set(StandardSetting.SANITY_MAX_OBJECTS.getKey(), "2");
        final FakeUserTransaction transaction = new FakeUserTransaction().timingOut();
        final FailingReads reads = new FailingReads(null, transaction::setRollbackOnly);

        assertDoesNotThrow(() -> new SanitizerBean(new SanityManager(limited, reads.entityManager()), limited, transaction, 2).sanitize());

        assertEquals(2, reads.attempts());
    }

    /** Transactions which fail one after the other stop the run, as each may have cost up to the transaction timeout. */
    @Test
    void testTransactionsWhichFailInARowStopTheRun() {
        final int count = SanitizerBean.MAX_TRANSACTION_FAILURES_IN_A_ROW + 2;
        for (int i = 0; i < count; i++) {
            addObject("failing " + i, false);
        }
        final FakeUserTransaction transaction = new FakeUserTransaction().timingOut();
        final FailingReads reads = new FailingReads(null, transaction::setRollbackOnly);

        assertDoesNotThrow(() -> new SanitizerBean(new SanityManager(settings, reads.entityManager()), settings, transaction, 2).sanitize());

        assertEquals(SanitizerBean.MAX_TRANSACTION_FAILURES_IN_A_ROW, reads.attempts());
        assertEquals(0, SanityReport.current().checked());
    }

    /** A run which stopped for its failures in a row ends in order, also when the database is gone and the next batch could not be asked for. */
    @Test
    void testTheStopForFailuresInARowDoesNotAskForAnotherBatch() {
        final int count = SanitizerBean.MAX_TRANSACTION_FAILURES_IN_A_ROW + 2;
        for (int i = 0; i < count; i++) {
            addObject("failing " + i, false);
        }
        final FakeUserTransaction transaction = new FakeUserTransaction().timingOut();
        final FailingReads reads = new FailingReads(null, transaction::setRollbackOnly).withTheCursorFailingAfterTheFirstBatch();

        assertDoesNotThrow(() -> new SanitizerBean(new SanityManager(settings, reads.entityManager()), settings, transaction, SanitizerBean.MAX_TRANSACTION_FAILURES_IN_A_ROW).sanitize());

        assertEquals(SanitizerBean.MAX_TRANSACTION_FAILURES_IN_A_ROW, reads.attempts());
    }

    /** Failures with an object checked in between do not add up. */
    @Test
    void testTransactionFailuresWithCheckedObjectsBetweenDoNotStopTheRun() {
        final Set<Long> failing = new HashSet<>();
        for (int i = 0; i < 2 * SanitizerBean.MAX_TRANSACTION_FAILURES_IN_A_ROW; i++) {
            final long id = addObject("object " + i, false);
            if ((i % 2) == 0) {
                failing.add(id);
            }
        }
        final FakeUserTransaction transaction = new FakeUserTransaction().timingOut();
        final FailingReads reads = new FailingReads(failing, transaction::setRollbackOnly);

        assertDoesNotThrow(() -> new SanitizerBean(new SanityManager(settings, reads.entityManager()), settings, transaction, 3).sanitize());

        assertEquals(SanitizerBean.MAX_TRANSACTION_FAILURES_IN_A_ROW, SanityReport.current().checked());
    }

    @Test
    void testFindNextBatchGoesOnAfterAnId() {
        final long first = addObject("first", false);
        final long second = addObject("second", false);
        final long third = addObject("third", false);
        final SanityManager manager = new SanityManager(settings, entityManager);

        assertEquals(List.of(first, second, third), manager.findNextBatch(100, 0L));
        assertEquals(List.of(second, third), manager.findNextBatch(100, first));
        assertEquals(List.of(third), manager.findNextBatch(1, second));
        assertTrue(manager.findNextBatch(100, third).isEmpty());
    }

    /**
     * A result is stored only for the content which was read first: content which was replaced between the read and
     * the write (it has another checksum then) is not marked, nor counted as checked, and is looked at again later.
     * It guards what the guarded write already does.
     */
    @Test
    void testContentReplacedBetweenTheReadAndTheWriteIsUnresolved() {
        final long id = addObject("replaced", false);
        final SanityManager manager = new SanityManager(settings, acting("data.updateSanityStatusIfChecksum", false, () -> entityManager
                .createQuery("update DataEntity d set d.checksum = :checksum where d.id = :id")
                .setParameter("checksum", "SHA-512:another")
                .setParameter("id", id)
                .executeUpdate()));

        new SanitizerBean(manager).sanitize();

        assertEquals(SanityStatus.OK, statusOf(id));
        assertFalse(checkedRecently(id));
        assertEquals(0, SanityReport.current().checked());
    }

    // =========================================================================
    // Internal Helper Methods
    // =========================================================================

    /** Adds an object which is due for a check, and removes a part from the middle of its content if asked. */
    private long addObject(final String name, final boolean withGap) {
        final ShareBean share = prepareShareBean();
        final ProcessDataResponse added = share.processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, name, GAP_SIZE));
        assertTrue(added.isOk(), added.getReturnMessage());
        final DataDao dao = new DataDao(entityManager);
        final long id = (Long) dao.findContentInfo(dao.findMetadataByMemberAndExternalId(dao.findMemberByName(MEMBER_1).getId(), added.getDataId()))[0];

        // The content is stored again in parts of the smallest size, so it has a middle.
        final byte[] stored = dao.withConnection(connection -> EncryptedDataStore.read(connection, id, 0, GAP_SIZE + 100_000));
        final String checksum = dao.withConnection(connection -> EncryptedDataStore.write(connection, id, new ByteArrayInputStream(stored), stored.length,
                HashAlgorithm.SHA_512, DataPart.MIN_SIZE));
        entityManager.createQuery("update DataEntity d set d.checksum = :checksum, d.sanityChecked = :checked, d.sanityStatus = :status where d.id = :id")
                .setParameter("checksum", checksum)
                .setParameter("checked", Utilities.newDate().minusYears(10))
                .setParameter("status", SanityStatus.OK)
                .setParameter("id", id)
                .executeUpdate();
        if (withGap) {
            final int removed = entityManager.createNativeQuery("delete from eds_data_parts where data_id = ? and part_offset = ?")
                    .setParameter(1, id)
                    .setParameter(2, DataPart.HEAD_SIZE)
                    .executeUpdate();
            assertEquals(1, removed);
        }

        return id;
    }

    private SanityStatus statusOf(final long id) {
        entityManager.clear();
        return (SanityStatus) entityManager.createQuery("select d.sanityStatus from DataEntity d where d.id = :id").setParameter("id", id).getSingleResult();
    }

    private boolean checkedRecently(final long id) {
        entityManager.clear();
        final LocalDateTime checked = (LocalDateTime) entityManager.createQuery("select d.sanityChecked from DataEntity d where d.id = :id")
                .setParameter("id", id).getSingleResult();

        return checked.isAfter(Utilities.newDate().minusDays(1));
    }

    /**
     * An entity manager whose read of the checksum of the given objects (all, if none are given) fails, as a failure of the database does.
     */
    private final class FailingReads {

        private final Set<Long> failing;
        private final Runnable onFailure;
        private final AtomicInteger attempts = new AtomicInteger();
        private final AtomicInteger batches = new AtomicInteger();
        private volatile boolean cursorFailsAfterTheFirstBatch = false;

        private FailingReads(final Set<Long> failing) {
            this(failing, () -> { });
        }

        /** @param onFailure Runs just before a read fails, as an event of the transaction does */
        private FailingReads(final Set<Long> failing, final Runnable onFailure) {
            this.failing = failing;
            this.onFailure = onFailure;
        }

        private int attempts() {
            return attempts.get();
        }

        /** The query for the next batch fails from its second use on, as when the database is gone. */
        private FailingReads withTheCursorFailingAfterTheFirstBatch() {
            cursorFailsAfterTheFirstBatch = true;
            return this;
        }

        private EntityManager entityManager() {
            return (EntityManager) Proxy.newProxyInstance(EntityManager.class.getClassLoader(), new Class<?>[] { EntityManager.class },
                    (proxy, method, arguments) -> {
                        if ("createNamedQuery".equals(method.getName()) && "data.findIdsForSanityCheck".equals(arguments[0])
                                && (batches.incrementAndGet() > 1) && cursorFailsAfterTheFirstBatch) {
                            throw new IllegalStateException("The database is gone.");
                        }
                        final Object result = delegate(entityManager, method, arguments);
                        final boolean checksum = "createNamedQuery".equals(method.getName()) && "data.findChecksum".equals(arguments[0]);
                        return checksum ? failingQuery((Query) result) : result;
                    });
        }

        private Query failingQuery(final Query query) {
            return (Query) Proxy.newProxyInstance(Query.class.getClassLoader(), new Class<?>[] { Query.class }, new java.lang.reflect.InvocationHandler() {
                private Object id;

                @Override
                public Object invoke(final Object proxy, final java.lang.reflect.Method method, final Object[] arguments) throws Throwable {
                    if ("setParameter".equals(method.getName()) && "id".equals(arguments[0])) {
                        id = arguments[1];
                    }
                    if ("getSingleResult".equals(method.getName())) {
                        attempts.incrementAndGet();
                        if ((failing == null) || failing.contains(id)) {
                            onFailure.run();
                            throw new IllegalStateException("The database failed.");
                        }
                    }
                    final Object result = delegate(query, method, arguments);

                    return (result == query) ? proxy : result;
                }
            });
        }

        private Object delegate(final Object target, final java.lang.reflect.Method method, final Object[] arguments) throws Throwable {
            try {
                return method.invoke(target, arguments);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }
    }
}
