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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.core.enums.HashAlgorithm;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.managers.SanityManager;
import net.haugr.eds.core.stream.WriteLimit;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.DataEntity;
import net.haugr.eds.core.managers.ProcessDataManager;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.fakes.FakeEntityManager;
import net.haugr.eds.core.setup.fakes.FakeUserTransaction;
import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Assertions;
import java.io.ByteArrayInputStream;
import net.haugr.eds.core.model.Checksum;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.model.DueObject;
import net.haugr.eds.core.model.EncryptedDataStore;
import org.junit.jupiter.api.Test;

/**
 * @author Kim Jensen
 * @since EDS 1.0
 */
final class SanitizerBeanTest extends DatabaseSetup {

    private static final String STORES_THE_VERDICT = "SELECT id FROM eds_data WHERE id = ? AND checksum";

    @Test
    void testEmptyConstructor() {
        final SanitizerBean bean = new SanitizerBean();

        assertNotNull(bean);
    }

    @Test
    void testEntityManagerConstructor() {
        final SanitizerBean bean = new SanitizerBean(entityManager, settings);

        assertNotNull(bean);
    }

    /** The check after the start is asked for, and the start itself leaves it to the schedule: it doesn't wait for a disk full of content. */
    @Test
    void testTheStartReadsNoContent() {
        prepareInvalidData();
        final AtomicBoolean read = new AtomicBoolean(false);

        prepareStartupBean("true", new SanitizerBean(acting("data.findChecksum", false, () -> read.set(true)), settings));

        assertFalse(read.get());
        assertEquals(6, prepareSanityManager().findNextBatch(prepareSanityManager().findDueDate(), 100, DueObject.FRONT).size());
    }

    /** What was marked before the start is known when it has ended, and without a check: that is switched off here. */
    @Test
    void testTheStartCountsTheMarkedObjects() {
        prepareInvalidData();
        prepareSanitizeBean().sanitize();
        final long marked = prepareSanityManager().countFailed();
        assertEquals(3, marked, "the damaged ones of the 6 which are due");
        // The report of a stone which has just been started: the count of before is gone.
        SanityReport.counted(0, SanityReport.marks());
        SanityReport.countFailed();

        prepareStartupBean("false");

        assertEquals(marked, SanityReport.current().failedTotal());
        assertTrue(SanityReport.current().failedKnown());
    }

    @Test
    void testStartupBeanWithEmptyVersionTable() {
        final int deleted = entityManager
                .createNativeQuery("delete from eds_versions where id > 0")
                .executeUpdate();
        assertTrue(deleted >= 1);

        final StartupBean bean = prepareStartupBean("true");
        Assertions.assertFalse(getBeanSettings(bean).isReady());
    }

    @Test
    void testStartupBeanWithDifferentVersion() {
        final int inserted = entityManager
                .createNativeQuery("insert into eds_versions (schema_version, eds_version) values (9999, '99.9.9')")
                .executeUpdate();
        assertEquals(1, inserted);

        final StartupBean bean = prepareStartupBean("true");
        Assertions.assertFalse(getBeanSettings(bean).isReady());
    }

    @Test
    void testStartupBeanWithDatabaseProblem() {
        final Settings settings = newSettings();
        final StartupBean bean = prepareFlawedStartupBean(settings);

        // The isReady flag is by default set to true in our system. But, as
        // we're running the flawed Startup Bean, which has DB problems - the
        // flag will be set to false.
        assertTrue(settings.isReady());
        bean.startup();
        assertFalse(settings.isReady());
    }

    @Test
    void testSanitizeBean() {
        final SanityManager manager = prepareSanityManager();
        final SanitizerBean bean = new SanitizerBean(manager);
        prepareInvalidData();

        // Check that there is nothing to scan/check at first
        final List<DueObject> idsBefore = manager.findNextBatch(manager.findDueDate(), 100, DueObject.FRONT);
        assertEquals(6, idsBefore.size());

        // Run the actual sanitizing
        bean.sanitize();

        // Finally, verify that all records have been sanitized.
        final List<DueObject> idsAfter = manager.findNextBatch(manager.findDueDate(), 100, DueObject.FRONT);
        assertTrue(idsAfter.isEmpty());
    }

    @Test
    void testSanitizeBeanWithDatabaseProblem() {
        final SanityManager manager = prepareSanityManager();
        final SanityStatus status = manager.processEntity(123L).status();

        assertEquals(SanityStatus.BLOCKED, status);
    }

    /**
     * The sanity check reads each blob in batches and compares the SHA-512 of
     * the ciphertext; a damaged blob is marked as failed and reported.
     */
    @Test
    void testSanitizeFindsDamagedContent() {
        final ShareBean shareBean = prepareShareBean();
        final ProcessDataResponse added = shareBean.processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "scrubbed", 300_000));
        assertTrue(added.isOk(), added.getReturnMessage());
        final DataDao dao = new DataDao(entityManager);
        final long id = (Long) dao.findContentInfo(dao.findMetadataByMemberAndExternalId(dao.findMemberByName(MEMBER_1).getId(), added.getDataId()))[0];

        // Damage one byte of the stored data, keeping the stored checksum,
        // and make the object due for a check.
        final byte[] stored = dao.withConnection(connection -> EncryptedDataStore.read(connection, id, 0, 400_000));
        stored[stored.length / 2] ^= 1;
        final String checksum = (String) entityManager.createQuery("select d.checksum from DataEntity d where d.id = :id").setParameter("id", id).getSingleResult();
        dao.withConnection(connection -> EncryptedDataStore.write(connection, id, new ByteArrayInputStream(stored), stored.length, HashAlgorithm.SHA_512));
        entityManager.createQuery("update DataEntity d set d.checksum = :checksum, d.sanityChecked = :checked where d.id = :id")
                .setParameter("checksum", checksum)
                .setParameter("checked", Utilities.newDate().minusYears(10))
                .setParameter("id", id)
                .executeUpdate();

        new SanitizerBean(entityManager, settings).sanitize();

        entityManager.clear();
        assertEquals(SanityStatus.FAILED, entityManager.find(DataEntity.class, id).getSanityStatus());
        final SanityReport.Snapshot report = SanityReport.current();
        assertTrue(report.run().enabled());
        assertTrue(report.run().flawed() >= 1);
        assertTrue(report.failedTotal() >= 1);
        assertNotNull(report.run().ended());
    }

    /**
     * Content is checked with the algorithm its checksum was stored with, so
     * a change of the hash algorithm setting doesn't fail the content stored
     * before it.
     */
    @Test
    void testSanitizeKeepsContentOfAnotherHashAlgorithm() throws Exception {
        final ShareBean shareBean = prepareShareBean();
        final ProcessDataResponse added = shareBean.processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "older hash", 100_000));
        assertTrue(added.isOk(), added.getReturnMessage());
        final DataDao dao = new DataDao(entityManager);
        final long id = (Long) dao.findContentInfo(dao.findMetadataByMemberAndExternalId(dao.findMemberByName(MEMBER_1).getId(), added.getDataId()))[0];

        // The checksum as the other algorithm than the current one stores it, with its tag.
        final HashAlgorithm other = (settings.getHashAlgorithm() == HashAlgorithm.SHA_512) ? HashAlgorithm.SHA_384 : HashAlgorithm.SHA_512;
        final byte[] stored = dao.withConnection(connection -> EncryptedDataStore.read(connection, id, 0, 200_000));
        final String checksum = Checksum.format(other, java.security.MessageDigest.getInstance(other.getAlgorithm()).digest(stored));
        entityManager.createQuery("update DataEntity d set d.checksum = :checksum where d.id = :id")
                .setParameter("checksum", checksum)
                .setParameter("id", id)
                .executeUpdate();

        assertEquals(SanityStatus.OK, new SanityManager(settings, entityManager).processEntity(id).status());
    }

    /** A check which the database failed is rolled back; the run goes on with the next object. */
    @Test
    void testACheckWhichTheDatabaseFailedDoesNotEndTheRun() {
        prepareInvalidData();
        final FakeUserTransaction transaction = new FakeUserTransaction();
        final SanitizerBean bean = new SanitizerBean(new SanityManager(settings, acting("data.findChecksum", false, () -> {
            transaction.setRollbackOnly();
            throw new IllegalStateException("The database failed.");
        })), settings, transaction);

        bean.sanitize();

        // The one which could not be resolved is not counted as checked; the other five are.
        assertEquals(5, SanityReport.current().run().checked());
        assertEquals(1, transaction.rollbacks());
        assertTrue(transaction.commits() > 5);
    }

    /** A verdict which the database stored, but whose transaction was marked rollback-only afterwards: the object is unresolved and the run goes on. */
    @Test
    void testAVerdictWhoseTransactionIsMarkedRollbackOnlyAfterwardsDoesNotEndTheRun() {
        prepareInvalidData();
        final FakeUserTransaction transaction = new FakeUserTransaction();
        final SanitizerBean bean = new SanitizerBean(new SanityManager(settings, acting(STORES_THE_VERDICT, false, transaction::setRollbackOnly)),
                settings, transaction);

        assertDoesNotThrow(bean::sanitize);

        assertEquals(5, SanityReport.current().run().checked());
        assertEquals(1, transaction.rollbacks());
    }

    /**
     * A transaction which the reaper rolled back (its timeout ended) after the verdict is unresolved as well; its commit throws, it
     * is already gone, so nothing is rolled back again.
     */
    @Test
    void testATransactionTheReaperRolledBackAfterAGoodVerdictDoesNotEndTheRun() {
        prepareInvalidData();
        final FakeUserTransaction transaction = new FakeUserTransaction().timingOut();
        final SanitizerBean bean = new SanitizerBean(new SanityManager(settings, acting(STORES_THE_VERDICT, false, transaction::setRollbackOnly)),
                settings, transaction);

        assertDoesNotThrow(bean::sanitize);

        assertEquals(5, SanityReport.current().run().checked());
        assertEquals(0, transaction.rollbacks());
    }

    @Test
    void testAFailureOfTheCommitWithAnIllegalStateIsUnresolved() {
        prepareInvalidData();
        final FakeUserTransaction transaction = new FakeUserTransaction();
        final SanitizerBean bean = new SanitizerBean(new SanityManager(settings,
                acting(STORES_THE_VERDICT, false, () -> transaction.failingNextCommit(new IllegalStateException("No transaction.")))),
                settings, transaction);

        assertDoesNotThrow(bean::sanitize);

        assertEquals(5, SanityReport.current().run().checked());
    }

    /** One line at ERROR names the object and says what failed, without the stack, which is kept for DEBUG. */
    @Test
    void testAnObjectWhoseTransactionFailedIsLoggedOnceWithoutStackAtError() {
        prepareInvalidData();
        final FakeUserTransaction transaction = new FakeUserTransaction().timingOut();
        final SanitizerBean bean = new SanitizerBean(new SanityManager(settings, acting(STORES_THE_VERDICT, false, transaction::setRollbackOnly)),
                settings, transaction);

        try (var capture = LogCapture.ofDebug(SanitizerBean.class)) {
            bean.sanitize();

            // The others are three damaged ones, each with a line of its own.
            final List<String> errors = capture.errors().stream().filter(line -> !line.contains("failed the sanity check")).toList();
            assertEquals(1, errors.size(), errors.toString());
            assertTrue(errors.get(0).contains("internal Id"));
            assertTrue(errors.get(0).contains("not confirmed stored"));
            assertEquals(1, capture.debugs().stream().filter(line -> line.contains("RollbackException")).count());
        }
    }

    /** A program error in the transaction code is not an object's failure: it ends the run loudly. */
    @Test
    void testAProgrammingErrorOfTheTransactionStillEndsTheRun() {
        prepareInvalidData();
        final FakeUserTransaction transaction = new FakeUserTransaction();
        final SanitizerBean bean = new SanitizerBean(new SanityManager(settings,
                acting(STORES_THE_VERDICT, false, () -> transaction.failingNextCommit(new NullPointerException("a bug")))),
                settings, transaction);

        assertThrows(NullPointerException.class, bean::sanitize);
    }

    @Test
    void testSanitizeCanBeSwitchedOffAndLimited() {
        final SanityManager manager = prepareSanityManager();
        prepareInvalidData();
        final int due = manager.findNextBatch(manager.findDueDate(), 100, DueObject.FRONT).size();
        assertTrue(due > 2);

        final Settings off = newSettings();
        off.set(StandardSetting.SANITY_INTERVAL.getKey(), "0");
        new SanitizerBean(entityManager, off).sanitize();
        assertEquals(due, manager.findNextBatch(manager.findDueDate(), 100, DueObject.FRONT).size());
        assertFalse(SanityReport.current().run().enabled());

        final Settings limited = newSettings();
        limited.set(StandardSetting.DATA_MAX_TOTAL_SIZE.getKey(), "100");
        limited.set(StandardSetting.SANITY_MAX_PERCENT.getKey(), "1");
        new SanitizerBean(entityManager, limited).sanitize();
        assertEquals(1, SanityReport.current().run().checked());
        assertEquals(due - 1, manager.findNextBatch(manager.findDueDate(), 100, DueObject.FRONT).size());
    }

    // =========================================================================
    // Internal Helper Methods
    // =========================================================================

    private StartupBean prepareStartupBean(final String sanityAtStartup) {
        return prepareStartupBean(sanityAtStartup, prepareSanitizeBean());
    }

    private StartupBean prepareStartupBean(final String sanityAtStartup, final SanitizerBean sanitizerBean) {
        final Settings newSettings = newSettings();
        newSettings.set(StandardSetting.SANITY_STARTUP.getKey(), sanityAtStartup);

        final StartupBean bean = new StartupBean(entityManager, sanitizerBean, newSettings);

        // The Bean is updating the Settings via the DB, so we need to alter
        // the content of the DB to reflect this. As the content has not yet
        // been read out - it is also not cached. Hence, a simple update will
        // suffice.
        final int updated = entityManager
                .createQuery("update SettingEntity set setting = :setting where name = :name")
                .setParameter("name", StandardSetting.SANITY_STARTUP.getKey())
                .setParameter("setting", sanityAtStartup)
                .executeUpdate();
        assertEquals(1, updated);

        // Run the startup, as the runtime does
        bean.startup();

        return bean;
    }

    private StartupBean prepareFlawedStartupBean(final Settings settings) {
        settings.set(StandardSetting.SANITY_STARTUP.getKey(), "true");

        return new StartupBean(new FakeEntityManager(), prepareSanitizeBean(), settings);
    }

    private SanityManager prepareSanityManager() {
        return new SanityManager(settings, entityManager);
    }

    private SanitizerBean prepareSanitizeBean() {
        return new SanitizerBean(prepareSanityManager());
    }

    // Reflection reaches what the test checks; it is not the contract.
    @SuppressWarnings("fb-contrib:RFI_SET_ACCESSIBLE")
    private static Settings getBeanSettings(final StartupBean bean) {
        try {
            final Class<?> clazz = bean.getClass();
            final Field field = clazz.getDeclaredField("settings");
            final boolean isAccessible = field.canAccess(bean);

            field.setAccessible(true);
            final Settings beanSettings = (Settings) field.get(bean);
            field.setAccessible(isAccessible);

            return beanSettings;
        } catch (IllegalAccessException | NoSuchFieldException e) {
            throw new EDSException(ReturnCode.ERROR, "Cannot instantiate Service Object", e);
        }
    }

    private void prepareInvalidData() {
        final ProcessDataManager service = new ProcessDataManager(settings, entityManager);
        service.limitAttempts(new AuthLimitBean(entityManager, settings));
        service.limitWrites(WriteLimit.permissive(null));
        timeWarpChecksum(service.perform(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "Valid Data1", LARGE_SIZE_BYTES)), Utilities.newDate(1L));
        falsifyChecksum(service.perform(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "Invalidated Data1", LARGE_SIZE_BYTES)), Utilities.newDate(2L), SanityStatus.OK);
        falsifyChecksum(service.perform(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "Invalidated Data2", MEDIUM_SIZE_BYTES)), Utilities.newDate(), SanityStatus.OK);
        timeWarpChecksum(service.perform(prepareAddDataRequest(MEMBER_1, CIRCLE_2_ID, "Valid Data2", LARGE_SIZE_BYTES)), Utilities.newDate(3L));
        falsifyChecksum(service.perform(prepareAddDataRequest(MEMBER_1, CIRCLE_2_ID, "Invalidated Data3", LARGE_SIZE_BYTES)), Utilities.newDate(4L), SanityStatus.OK);
        falsifyChecksum(service.perform(prepareAddDataRequest(MEMBER_1, CIRCLE_2_ID, "Invalidated Data4", MEDIUM_SIZE_BYTES)), Utilities.newDate(), SanityStatus.OK);
        timeWarpChecksum(service.perform(prepareAddDataRequest(MEMBER_4, CIRCLE_3_ID, "Valid Data3", LARGE_SIZE_BYTES)), Utilities.newDate(5L));
        falsifyChecksum(service.perform(prepareAddDataRequest(MEMBER_4, CIRCLE_3_ID, "Invalidated Data5", LARGE_SIZE_BYTES)), Utilities.newDate(6L), SanityStatus.OK);
        falsifyChecksum(service.perform(prepareAddDataRequest(MEMBER_4, CIRCLE_3_ID, "Invalidated Data6", MEDIUM_SIZE_BYTES)), Utilities.newDate(), SanityStatus.OK);
    }

    private void timeWarpChecksum(final ProcessDataResponse response, final LocalDateTime sanityCheck) {
        // Now to the tricky part. We wish to test that the checksum is invalid,
        // and thus resulting in a correct error message. As the checksum is
        // controlled internally by EDS, it cannot be altered (rightfully) via
        // the API. Hence, we have to modify it directly in the database!
        final String jql = "select d from DataEntity d where d.metadata.externalId = :eid";
        final DataEntity entity = (DataEntity) entityManager
                .createQuery(jql)
                .setParameter("eid", response.getDataId())
                .getSingleResult();
        entity.setSanityStatus(SanityStatus.OK);
        entity.setSanityChecked(sanityCheck);
        entityManager.persist(entity);
    }
}
