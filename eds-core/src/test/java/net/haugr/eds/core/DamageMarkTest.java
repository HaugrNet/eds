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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import jakarta.transaction.NotSupportedException;
import jakarta.transaction.UserTransaction;
import java.io.ByteArrayInputStream;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.core.enums.HashAlgorithm;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.jce.DataFormat;
import net.haugr.eds.core.model.ConnectionSource;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.model.EncryptedDataStore;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.DataEntity;
import net.haugr.eds.core.model.entities.KeyEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.fakes.FakeTransactionRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Content whose checksum fits and whose decryption fails: an inline fetch, a copy and a move which find it mark the
 * Data Object as failed and count it once, as a download does, and what is not damage of the content marks nothing.
 * A copy or a move runs in transactions of the database here, as in the container: the refused request is rolled
 * back, and the mark is committed after it.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class DamageMarkTest extends DatabaseSetup {

    private static final int INLINE = 1000;
    private static final int LARGE = 200_000;

    @Test
    void testARefusedLargeFetchMarksTheBrokenHeaderAfterRollback() {
        final String dataId = upload("broken header", LARGE);
        final byte[] stored = new byte[(int) DataFormat.ciphertextLength(LARGE, DataFormat.DEFAULT_CHUNK_SIZE)];
        stored[0] = DataFormat.VERSION; // The chunk size is zero.
        write(dataId, stored);
        entityManager.getTransaction().commit();
        try {
            final Transactions transactions = new Transactions(entityManager);
            final ShareBean bean = bean(entityManager, transactions, this::open);
            final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_1);
            request.setDataId(dataId);
            final long before = SanityReport.current().failedTotal();

            final FetchDataResponse refused = bean.fetchData(request);
            assertEquals(ReturnCode.CRYPTO_ERROR.getCode(), refused.getReturnCode(), refused.getReturnMessage());
            assertEquals(List.of("rollback", "commit"), transactions.ended);
            entityManager.getTransaction().begin();
            assertEquals(SanityStatus.FAILED, statusOf(dataId));
            assertEquals(before + 1, SanityReport.current().failedTotal());
        } finally {
            remove(dataId);
        }
    }

    @Test
    void testAnInlineFetchMarksWhatOnlyTheDecryptionFinds() {
        final String dataId = upload("fetched", INLINE);
        damage(dataId);
        final long before = SanityReport.current().failedTotal();

        // The answer is the one of the decryption, as before.
        assertEquals(ReturnCode.CRYPTO_ERROR.getCode(), fetch(dataId).getReturnCode());
        assertEquals(SanityStatus.FAILED, statusOf(dataId));
        assertEquals(before + 1, SanityReport.current().failedTotal());

        // Marked already: found again, and not counted again.
        assertEquals(ReturnCode.CRYPTO_ERROR.getCode(), fetch(dataId).getReturnCode());
        assertEquals(before + 1, SanityReport.current().failedTotal());
    }

    /** A secret which the Member has not got says nothing of the content: neither a fetch nor a copy marks it. */
    @Test
    void testASecretWhichIsNotAvailableIsNoDamage() {
        final String dataId = upload("other secret", INLINE);
        // The secret of another Circle, which is no secret of the Trustee row in this one.
        final KeyEntity other = entityManager.createQuery("select k from KeyEntity k where k.circle.externalId = :id", KeyEntity.class)
                .setParameter("id", CIRCLE_2_ID).setMaxResults(1).getSingleResult();
        assertEquals(1, entityManager.createQuery("update DataEntity d set d.key = :key where d.metadata.externalId = :id")
                .setParameter("key", other).setParameter("id", dataId).executeUpdate());
        entityManager.clear();
        final long before = SanityReport.current().failedTotal();

        assertEquals(ReturnCode.CRYPTO_ERROR.getCode(), fetch(dataId).getReturnCode());
        assertEquals(ReturnCode.CRYPTO_ERROR.getCode(), prepareShareBean().processData(request(Action.COPY, dataId)).getReturnCode());
        assertNotEquals(SanityStatus.FAILED, statusOf(dataId));
        assertEquals(before, SanityReport.current().failedTotal());
    }

    /** In memory and, over the inline limit, streamed. */
    @ParameterizedTest
    @CsvSource({ "COPY, 1000", "COPY, 200000", "MOVE, 1000", "MOVE, 200000" })
    void testARefusedCopyOrMoveMarksItsDamagedSource(final Action action, final int size) {
        final String dataId = committed("source", size, true);
        try {
            final Transactions transactions = new Transactions(entityManager);
            final ShareBean bean = bean(entityManager, transactions, this::open);
            final long before = SanityReport.current().failedTotal();

            final ProcessDataResponse refused = bean.processData(request(action, dataId));
            assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), refused.getReturnCode(), refused.getReturnMessage());
            assertEquals(List.of("rollback", "commit"), transactions.ended, "The request is rolled back, and the mark is committed.");
            entityManager.getTransaction().begin();
            assertEquals(SanityStatus.FAILED, statusOf(dataId));
            assertEquals(1L, objectsNamed("source"), "Nothing is left of the copy.");
            entityManager.getTransaction().rollback();
            assertEquals(before + 1, SanityReport.current().failedTotal());

            // Marked already: found again, and not counted again.
            assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), bean.processData(request(action, dataId)).getReturnCode());
            assertEquals(before + 1, SanityReport.current().failedTotal());
        } finally {
            remove(dataId);
        }
    }

    /** A version of the format which this stone does not know: a newer one may, so the source is refused and not marked. */
    @ParameterizedTest
    @CsvSource({ "COPY, 1000", "COPY, 200000", "MOVE, 1000", "MOVE, 200000" })
    void testASourceOfAnUnknownVersionIsRefusedAndNotMarked(final Action action, final int size) {
        final String dataId = upload("newer", size);
        final byte[] stored = new byte[(int) DataFormat.ciphertextLength(size, DataFormat.DEFAULT_CHUNK_SIZE)];
        stored[0] = DataFormat.VERSION + 1;
        write(dataId, stored);
        entityManager.getTransaction().commit();
        try {
            final Transactions transactions = new Transactions(entityManager);
            final long before = SanityReport.current().failedTotal();

            final ProcessDataResponse refused = bean(entityManager, transactions, this::open).processData(request(action, dataId));
            assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), refused.getReturnCode(), refused.getReturnMessage());
            assertTrue(refused.getReturnMessage().contains("Unsupported data format version"), refused.getReturnMessage());
            assertEquals(List.of("rollback"), transactions.ended, "Nothing is marked.");
            entityManager.getTransaction().begin();
            assertNotEquals(SanityStatus.FAILED, statusOf(dataId));
            entityManager.getTransaction().rollback();
            assertEquals(before, SanityReport.current().failedTotal());
        } finally {
            remove(dataId);
        }
    }

    /** Why the source of a large copy could not be read, which is not the content. */
    private enum Unread {
        /** The reader is interrupted, and ends without a word. */
        STOPPED(ReturnCode.INTEGRITY_ERROR),
        /** The reader fails for a reason nobody foresaw. */
        BROKEN(ReturnCode.INTEGRITY_ERROR),
        /** The database fails. */
        DATABASE(ReturnCode.DATABASE_ERROR);

        private final ReturnCode answer;

        Unread(final ReturnCode answer) {
            this.answer = answer;
        }
    }

    /** The content is sound here, and is not marked, although two of the answers are the one of damage. */
    @ParameterizedTest
    @EnumSource(Unread.class)
    void testASourceWhichCouldNotBeReadIsNoDamage(final Unread reason) {
        final String dataId = committed("unread", LARGE, false);
        try {
            final Transactions transactions = new Transactions(entityManager);
            final ConnectionSource readers = () -> switch (reason) {
                case STOPPED -> {
                    final Connection connection = open();
                    Thread.currentThread().interrupt();
                    yield connection;
                }
                case BROKEN -> throw new IllegalStateException("The source of the connections is broken.");
                case DATABASE -> throw new SQLException("The database is gone.", "XX000");
            };
            final long before = SanityReport.current().failedTotal();

            assertEquals(reason.answer.getCode(), bean(entityManager, transactions, readers).processData(request(Action.COPY, dataId)).getReturnCode());
            assertEquals(List.of("rollback"), transactions.ended, "Nothing is marked.");
            entityManager.getTransaction().begin();
            assertNotEquals(SanityStatus.FAILED, statusOf(dataId));
            entityManager.getTransaction().rollback();
            assertEquals(before, SanityReport.current().failedTotal());
        } finally {
            remove(dataId);
        }
    }

    /** Content which was replaced after the request was rolled back is not marked for the damage of the content before. */
    @Test
    void testContentReplacedBeforeTheMarkIsNotMarked() {
        final String dataId = committed("replaced", INLINE, true);
        final AtomicBoolean written = new AtomicBoolean(false);
        try {
            // As long as what it replaces: the stored bytes of the Circle, which other tests read, are not counted here.
            final int stored = (int) DataFormat.ciphertextLength(INLINE, DataFormat.DEFAULT_CHUNK_SIZE);
            final ShareBean replacing = bean(acting("SKIP LOCKED", false, () -> {
                write(dataId, new byte[stored]);
                written.set(true);
            }), new Transactions(entityManager), this::open);
            final long before = SanityReport.current().failedTotal();

            final ProcessDataResponse refused = replacing.processData(request(Action.COPY, dataId));
            assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), refused.getReturnCode());
            assertTrue(written.get(), "The mark was tried.");
            entityManager.getTransaction().begin();
            assertNotEquals(SanityStatus.FAILED, statusOf(dataId));
            entityManager.getTransaction().rollback();
            assertEquals(before, SanityReport.current().failedTotal());
        } finally {
            remove(dataId);
        }
    }

    /** A mark which can't be made changes nothing of the answer, and is not counted. */
    @Test
    void testAMarkWhichFailsLeavesTheAnswer() {
        final String dataId = committed("not marked", INLINE, true);
        try {
            final Transactions transactions = new Transactions(entityManager);
            transactions.begins = 1;
            final long before = SanityReport.current().failedTotal();

            final ProcessDataResponse refused = bean(entityManager, transactions, this::open).processData(request(Action.COPY, dataId));
            assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), refused.getReturnCode());
            assertEquals(before, SanityReport.current().failedTotal());
        } finally {
            remove(dataId);
        }
    }

    // =========================================================================
    // Internal helper methods
    // =========================================================================

    /** The transactions of the container, which are those of the entity manager here; it tells how each one ended. */
    private static final class Transactions implements UserTransaction {

        private final EntityManager entityManager;
        private final FakeTransactionRegistry registry = new FakeTransactionRegistry();
        private final List<String> ended = new ArrayList<>();
        private int begins = Integer.MAX_VALUE;

        private Transactions(final EntityManager entityManager) {
            this.entityManager = entityManager;
        }

        @Override
        public void begin() throws NotSupportedException {
            if (begins-- <= 0) {
                throw new NotSupportedException("No more transactions.");
            }
            entityManager.getTransaction().begin();
            registry.begin();
        }

        @Override
        public void commit() {
            entityManager.getTransaction().commit();
            registry.commit();
            entityManager.clear();
            ended.add("commit");
        }

        @Override
        public void rollback() {
            entityManager.getTransaction().rollback();
            registry.rollback();
            entityManager.clear();
            ended.add("rollback");
        }

        @Override
        public void setRollbackOnly() {
            registry.setRollbackOnly();
        }

        @Override
        public int getStatus() {
            return registry.getTransactionStatus();
        }

        @Override
        public void setTransactionTimeout(final int seconds) {
            // The transactions of these tests have no timeout.
        }
    }

    private ShareBean bean(final EntityManager em, final Transactions transactions, final ConnectionSource readers) {
        final Settings small = newSettings();
        small.set(StandardSetting.DATA_MAX_INLINE_SIZE.getKey(), String.valueOf(10 * INLINE));
        return new ShareBean(em, small, transactions.registry, transactions, readers);
    }

    private Connection open() throws SQLException {
        return dataSource.getConnection();
    }

    /** Stores content, damaged or sound, and commits it: no transaction is open afterwards, so the requests have their own. */
    private String committed(final String name, final int size, final boolean damaged) {
        final String dataId = upload(name, size);
        if (damaged) {
            damage(dataId);
        }
        entityManager.getTransaction().commit();
        return dataId;
    }

    /** Removes the committed content, and leaves a transaction open for the end of the test. */
    private void remove(final String dataId) {
        if (entityManager.getTransaction().isActive()) {
            entityManager.getTransaction().rollback();
        }
        entityManager.clear();
        entityManager.getTransaction().begin();
        final ProcessDataResponse removed = prepareShareBean().processData(request(Action.DELETE, dataId));
        assertTrue(removed.isOk(), removed.getReturnMessage());
        entityManager.getTransaction().commit();
        entityManager.getTransaction().begin();
    }

    /** Changes the last byte of the stored content, which is of the tag of its last chunk, and stores the checksum of what is there then. */
    private void damage(final String dataId) {
        final long id = contentOf(dataId).getId();
        final byte[] stored = new DataDao(entityManager).withConnection(connection ->
                EncryptedDataStore.read(connection, id, 0, (int) EncryptedDataStore.length(connection, id)));
        assertTrue(stored.length > DataFormat.HEADER_BYTES);
        stored[stored.length - 1] ^= 1;
        write(dataId, stored);
    }

    private void write(final String dataId, final byte[] stored) {
        final long id = contentOf(dataId).getId();
        new DataDao(entityManager).withConnection(connection ->
                EncryptedDataStore.write(connection, id, new ByteArrayInputStream(stored), stored.length, HashAlgorithm.SHA_512));
        entityManager.clear();
    }

    private DataEntity contentOf(final String dataId) {
        return entityManager.createQuery("select d from DataEntity d where d.metadata.externalId = :id", DataEntity.class)
                .setParameter("id", dataId).getSingleResult();
    }

    private SanityStatus statusOf(final String dataId) {
        entityManager.clear();
        return contentOf(dataId).getSanityStatus();
    }

    private long objectsNamed(final String name) {
        return entityManager.createQuery("select count(m) from MetadataEntity m where m.name = :name", Long.class).setParameter("name", name).getSingleResult();
    }

    /** Registers and uploads content. The Session of the upload is ended: the content may be committed, and with it what else is left. */
    private String upload(final String name, final int size) {
        final ShareBean bean = prepareShareBean();
        final ManagementBean members = prepareManagementBean();
        final ProcessDataResponse registered = bean.processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, name, 0));
        assertTrue(registered.isOk(), registered.getReturnMessage());
        final ProcessMemberRequest login = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        login.setAction(Action.LOGIN);
        final byte[] token = members.processMember(login).getSession();
        final ProcessDataResponse uploaded = bean.uploadContent(token, registered.getDataId(), new ByteArrayInputStream(generateData(size)), size, null);
        assertTrue(uploaded.isOk(), uploaded.getReturnMessage());
        final ProcessMemberRequest logout = prepareSessionRequest(ProcessMemberRequest.class, token);
        logout.setAction(Action.LOGOUT);
        assertTrue(members.processMember(logout).isOk());
        return registered.getDataId();
    }

    private FetchDataResponse fetch(final String dataId) {
        final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_1);
        request.setDataId(dataId);
        return prepareShareBean().fetchData(request);
    }

    private static ProcessDataRequest request(final Action action, final String dataId) {
        final ProcessDataRequest request = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        request.setAction(action);
        request.setDataId(dataId);
        if (action != Action.DELETE) {
            request.setTargetCircleId(CIRCLE_2_ID);
        }
        return request;
    }
}
