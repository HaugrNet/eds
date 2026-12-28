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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.managers.SanityManager;
import net.haugr.eds.core.model.entities.DataEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.fakes.FakeUserTransaction;
import org.junit.jupiter.api.Test;

/**
 * The count of the health check of the sanity checks, where a sanity run marks Data Objects as failed: each mark is
 * counted when its transaction has committed, so it is in the count also while the run goes on and if a later step
 * of the run fails, and it is counted once by a run which ends. The report is shared by the whole instance, so each
 * test begins with a run which finds nothing.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SanityAbortedRunTest extends DatabaseSetup {

    private static final String CHECKSUM_QUERY = "data.findChecksum";
    private static final String MARK_QUERY = "SELECT id FROM eds_data WHERE id = ? AND checksum";
    private static final String COUNT_QUERY = "data.countWithStatus";
    private static final int ONE_BATCH = 100;

    private final FakeUserTransaction transaction = new FakeUserTransaction();

    @Test
    void testAMarkIsCountedIfTheNextBatchFails() {
        final SanityReport.Snapshot before = cleanRun();
        addDamaged("one");
        // The transaction of the check goes on and commits; the next one, which looks up the next batch, can't begin.
        final SanitizerBean bean = prepareBean(acting(MARK_QUERY, false, transaction::failingBegin), 1);

        assertThrows(EDSException.class, bean::sanitize);

        assertEquals(1, countFailed());
        assertEquals(1, SanityReport.current().failedTotal());
        assertLastRunIsStill(before);
    }

    @Test
    void testMarksAreCountedIfTheLastCountFailsAndOnceByTheNextRun() {
        final SanityReport.Snapshot before = cleanRun();
        addDamaged("one");
        addDamaged("two");
        final SanitizerBean bean = prepareBeanWithAFailingCount();

        assertThrows(IllegalStateException.class, bean::sanitize);

        assertEquals(2, countFailed());
        assertEquals(2, SanityReport.current().failedTotal());
        assertLastRunIsStill(before);

        // The count fails once only: the next run ends. It checks nothing, as only objects which are OK are picked.
        bean.sanitize();
        assertEquals(2, SanityReport.current().failedTotal());
        assertEquals(0, SanityReport.current().run().checked());
    }

    /** Whether the content is sound isn't known after a run which was broken off, and a count doesn't say it either. */
    @Test
    void testARunWhichWasBrokenOffIsToldUntilTheNextOneWhichEnds() {
        cleanRun();
        addDamaged("one");
        final SanitizerBean bean = prepareBean(acting(MARK_QUERY, false, transaction::failingBegin), 1);
        assertFalse(SanityReport.current().checkFailed());

        assertThrows(EDSException.class, bean::sanitize);
        assertTrue(SanityReport.current().checkFailed());
        assertTrue(SanityReport.current().failedKnown(), "no count was tried, so none failed");

        // The failing transaction goes on failing: what follows has one of its own.
        final SanitizerBean next = new SanitizerBean(new SanityManager(settings, entityManager), settings, new FakeUserTransaction(), 1);
        next.recount();
        assertTrue(SanityReport.current().checkFailed(), "a count reads no content");
        assertEquals(1, SanityReport.current().failedTotal());

        SanityReport.contentFailed();
        assertTrue(SanityReport.current().checkFailed(), "nor does a mark of a read take it back");

        next.sanitize();
        assertFalse(SanityReport.current().checkFailed());
        assertEquals(1, SanityReport.current().failedTotal());
    }

    /** The last count of a run fails, or the one of the start: the number is not known, and the marks which are counted meanwhile are kept. */
    @Test
    void testACountWhichFailsIsToldUntilTheNextOneWhichSucceeds() {
        cleanRun();
        final SanitizerBean bean = prepareBeanWithAFailingCount();

        assertThrows(IllegalStateException.class, bean::sanitize);
        assertFalse(SanityReport.current().failedKnown());
        SanityReport.contentFailed();
        assertFalse(SanityReport.current().failedKnown());
        assertEquals(1, SanityReport.current().failedTotal());

        prepareBean(acting(COUNT_QUERY, true, SanityReport::contentFailed), ONE_BATCH).recount();
        assertTrue(SanityReport.current().failedKnown());
        assertEquals(1, SanityReport.current().failedTotal(), "the mark made while it counted, and not the one before");

        prepareBeanWithAFailingCount().recount();
        assertFalse(SanityReport.current().failedKnown());
        bean.sanitize();
        assertTrue(SanityReport.current().failedKnown());
    }

    @Test
    void testAMarkTakenBackAfterAnAbortedRunIsTakenOffByTheNextRun() {
        cleanRun();
        final long id = addDamaged("one");
        final SanitizerBean bean = prepareBeanWithAFailingCount();
        assertThrows(IllegalStateException.class, bean::sanitize);
        assertEquals(1, SanityReport.current().failedTotal());

        setStatus(id, SanityStatus.OK);
        assertEquals(1, SanityReport.current().failedTotal(), "a mark which is taken back stays until a run has ended");
        bean.sanitize();

        assertEquals(0, SanityReport.current().failedTotal());
    }

    @Test
    void testACheckWhichIsRolledBackIsNotCounted() {
        final SanityReport.Snapshot before = cleanRun();
        addDamaged("one");
        final SanitizerBean bean = prepareBean(acting(MARK_QUERY, false, () -> {
            transaction.setRollbackOnly();
            transaction.failingBegin();
        }), 1);

        assertThrows(EDSException.class, bean::sanitize);

        assertEquals(1, transaction.rollbacks());
        assertEquals(0, SanityReport.current().failedTotal());
        assertLastRunIsStill(before);
    }

    @Test
    void testAMarkOfAnotherWhileTheRunCountsIsAddedOnceToItsOwn() {
        cleanRun();
        addDamaged("one");
        addDamaged("two");

        prepareBean(acting(COUNT_QUERY, true, SanityReport::contentFailed), 1).sanitize();

        assertEquals(3, SanityReport.current().failedTotal());
    }

    @Test
    void testARunWhichEndsCountsItsMarksOnce() {
        cleanRun();
        addDamaged("one");
        addDamaged("two");

        prepareBean(entityManager, ONE_BATCH).sanitize();

        assertEquals(2, SanityReport.current().failedTotal());
        assertEquals(2, SanityReport.current().run().flawed());
    }

    @Test
    void testAnObjectMarkedBeforeAnAbortedRunIsNotCountedAgain() {
        cleanRun();
        addDamaged("one");
        prepareBean(entityManager, ONE_BATCH).sanitize();
        assertEquals(1, SanityReport.current().failedTotal());

        assertThrows(IllegalStateException.class, prepareBeanWithAFailingCount()::sanitize);

        assertEquals(1, SanityReport.current().failedTotal());
    }

    @Test
    void testAnObjectMarkedByAFetchWhileItIsCheckedIsCountedOnce() {
        cleanRun();
        final long id = addDamaged("one");

        prepareBean(acting(MARK_QUERY, false, () -> {
            setStatus(id, SanityStatus.FAILED);
            SanityReport.contentFailed();
        }), ONE_BATCH).sanitize();

        assertEquals(1, SanityReport.current().failedTotal());
        assertEquals(0, SanityReport.current().run().flawed());
    }

    /** Both objects are in one batch, so a mark which is counted only at the end of its batch is noticed. */
    @Test
    void testAMarkIsCountedBeforeTheNextObjectIsChecked() {
        cleanRun();
        addDamaged("one");
        addDamaged("two");
        final List<Long> totals = new ArrayList<>();

        prepareBean(watching(name -> {
            if (CHECKSUM_QUERY.equals(name)) {
                totals.add(SanityReport.current().failedTotal());
            }
        }), ONE_BATCH).sanitize();

        assertEquals(List.of(0L, 1L), totals);
        assertEquals(2, SanityReport.current().failedTotal());
    }

    /** The commit fails without an answer about the mark, which the database holds: only the count of the run finds it. */
    @Test
    void testAMarkWhoseCommitIsNotConfirmedIsCountedByTheLastCountOnly() {
        cleanRun();
        addDamaged("one");
        addDamaged("two");
        final List<Long> totals = new ArrayList<>();
        final AtomicBoolean failed = new AtomicBoolean(false);

        try (LogCapture log = LogCapture.of(SanitizerBean.class)) {
            prepareBean(watching(name -> {
                if (name.startsWith(MARK_QUERY) && !failed.getAndSet(true)) {
                    transaction.failingNextCommit(new IllegalStateException("The commit failed."));
                } else if (COUNT_QUERY.equals(name)) {
                    totals.add(SanityReport.current().failedTotal());
                }
            }), 1).sanitize();
            assertEquals(1, log.errors().stream().filter(line -> line.contains("could not be completed")).count());
            assertEquals(1, log.errors().stream().filter(line -> line.contains("failed the sanity check")).count(), "only the one whose mark has committed is called damaged");
        }

        assertEquals(List.of(1L), totals);
        assertEquals(1, SanityReport.current().run().flawed());
        assertEquals(2, countFailed());
        assertEquals(2, SanityReport.current().failedTotal());
    }

    /** A run which finds nothing, and leaves no object which the next run would check. */
    private SanityReport.Snapshot cleanRun() {
        prepareBean(entityManager, ONE_BATCH).sanitize();
        final SanityReport.Snapshot report = SanityReport.current();
        assertEquals(0, report.failedTotal());

        return report;
    }

    private static void assertLastRunIsStill(final SanityReport.Snapshot expected) {
        final SanityReport.Snapshot report = SanityReport.current();
        assertEquals(expected.run().ended(), report.run().ended());
        assertEquals(expected.run().enabled(), report.run().enabled());
        assertEquals(expected.run().checked(), report.run().checked());
        assertEquals(expected.run().flawed(), report.run().flawed());
    }

    private SanitizerBean prepareBean(final EntityManager manager, final int batchSize) {
        return new SanitizerBean(new SanityManager(settings, manager), settings, transaction, batchSize);
    }

    private SanitizerBean prepareBeanWithAFailingCount() {
        return prepareBean(acting(COUNT_QUERY, false, () -> {
            throw new IllegalStateException("The database failed.");
        }), ONE_BATCH);
    }

    /** An entity manager which tells the name of each named query, and the text of each native one, before it is created. */
    private EntityManager watching(final Consumer<String> watcher) {
        return (EntityManager) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{EntityManager.class}, (proxy, method, args) -> {
            if ("createNamedQuery".equals(method.getName()) || "createNativeQuery".equals(method.getName())) {
                watcher.accept((String) args[0]);
            }
            try {
                return method.invoke(entityManager, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
    }

    /** Adds a Data Object which is due for a check, and whose content does not match its checksum. */
    private long addDamaged(final String name) {
        final ProcessDataResponse added = prepareShareBean().processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, name, 1000));
        falsifyChecksum(added, LocalDateTime.of(2000, 1, 1, 0, 0), SanityStatus.OK);
        final long id = entityManager.createQuery("select d from DataEntity d where d.metadata.externalId = :eid", DataEntity.class)
                .setParameter("eid", added.getDataId()).getSingleResult().getId();
        entityManager.flush();
        entityManager.clear();

        return id;
    }

    /** Sets the status as another request does, with the time of now, so the object is not due for a check. */
    private void setStatus(final long id, final SanityStatus status) {
        assertEquals(1, entityManager.createQuery("update DataEntity d set d.sanityStatus = :status, d.sanityChecked = :checked where d.id = :id")
                .setParameter("status", status).setParameter("checked", Utilities.newDate()).setParameter("id", id).executeUpdate());
    }

    private long countFailed() {
        return new SanityManager(settings, entityManager).countFailed();
    }
}
