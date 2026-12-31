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

import jakarta.transaction.Status;
import java.io.ByteArrayInputStream;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.core.enums.HashAlgorithm;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.jce.DataFormat;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.model.EncryptedDataStore;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.fakes.FakeTransactionRegistry;
import org.junit.jupiter.api.Test;

/**
 * The count of the health check of the sanity checks, where a fetch of inline content marks a Data Object as failed:
 * the mark is counted when the transaction of the request has committed, not before and not if it is rolled back,
 * and a sanity run which counts meanwhile does not set the count back. The transaction of the container is the one
 * of {@link FakeTransactionRegistry}.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SanityCountCommitTest extends DatabaseSetup {

    private static final int SIZE = 3 * DataFormat.DEFAULT_CHUNK_SIZE + 1000;

    private final FakeTransactionRegistry registry = new FakeTransactionRegistry();

    @Test
    void testAnInlineFetchCountsItsMarkWhenItHasCommitted() {
        final String dataId = uploadWithAWrongChecksum("counted at the commit");
        final ShareBean bean = new ShareBean(entityManager, settings, registry);
        final long before = SanityReport.current().failedTotal();
        registry.begin();

        final FetchDataResponse response = fetchInline(bean, dataId);

        assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals(before, SanityReport.current().failedTotal(), "nothing is counted before the commit");
        registry.commit();
        assertEquals(before + 1, SanityReport.current().failedTotal(), "the mark is counted once it is committed");
    }

    /** The checksum fits here and only the decryption finds the damage: the request is not rolled back, as the mark would go with it. */
    @Test
    void testAnInlineFetchWhoseDecryptionFailsCommitsItsMark() {
        final String dataId = uploadWithAWrongChecksum("found by the decryption");
        final byte[] stored = generateData(SIZE);
        final long id = entityManager.createQuery("select d.id from DataEntity d where d.metadata.externalId = :id", Long.class).setParameter("id", dataId).getSingleResult();
        // The header stays, as one of another version is not called damage.
        final byte[] header = new DataDao(entityManager).withConnection(connection -> EncryptedDataStore.read(connection, id, 0, DataFormat.HEADER_BYTES));
        System.arraycopy(header, 0, stored, 0, header.length);
        new DataDao(entityManager).withConnection(connection ->
                EncryptedDataStore.write(connection, id, new ByteArrayInputStream(stored), stored.length, HashAlgorithm.SHA_512));
        final ShareBean bean = new ShareBean(entityManager, settings, registry);
        final long before = SanityReport.current().failedTotal();
        registry.begin();

        assertEquals(ReturnCode.CRYPTO_ERROR.getCode(), fetchInline(bean, dataId).getReturnCode());
        assertEquals(Status.STATUS_ACTIVE, registry.getTransactionStatus(), "the transaction can commit");
        assertEquals(before, SanityReport.current().failedTotal(), "nothing is counted before the commit");
        registry.commit();
        assertEquals(before + 1, SanityReport.current().failedTotal(), "the mark is counted once it is committed");
    }

    @Test
    void testAnInlineFetchWhichIsRolledBackCountsNothing() {
        final String dataId = uploadWithAWrongChecksum("rolled back");
        final ShareBean bean = new ShareBean(entityManager, settings, registry);
        final long before = SanityReport.current().failedTotal();
        registry.begin();
        assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), fetchInline(bean, dataId).getReturnCode());

        registry.rollback();

        assertEquals(before, SanityReport.current().failedTotal(), "a mark which is rolled back is not counted");
    }

    @Test
    void testAnInlineFetchWithoutATransactionCountsAtOnce() {
        final String dataId = uploadWithAWrongChecksum("counted at once");
        final long before = SanityReport.current().failedTotal();

        assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), fetchInline(prepareShareBean(), dataId).getReturnCode());
        assertEquals(before + 1, SanityReport.current().failedTotal());

        // Marked already: the second fetch finds the damage again, and changes nothing.
        assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), fetchInline(prepareShareBean(), dataId).getReturnCode());
        assertEquals(before + 1, SanityReport.current().failedTotal());
    }

    /**
     * A mark is committed and counted right after the run has counted the Data Objects which are marked as failed, so
     * its count does not hold it: the run does not set the count of the health check back to its own.
     */
    @Test
    void testARecountDoesNotEraseAMarkCountedWhileItCounted() {
        prepareSanitizerBean(acting("data.countWithStatus", true, SanityReport::contentFailed), settings).sanitize();

        assertEquals(countFailed() + 1, SanityReport.current().failedTotal());
    }

    private long countFailed() {
        return (Long) entityManager.createNamedQuery("data.countWithStatus").setParameter("status", SanityStatus.FAILED).getSingleResult();
    }

    /** Stores content in the first Circle, and changes its stored checksum, so a read of it finds it damaged. */
    private String uploadWithAWrongChecksum(final String name) {
        final ShareBean bean = prepareShareBean();
        final byte[] token = login(MEMBER_1);
        final byte[] content = generateData(SIZE);
        final ProcessDataRequest request = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, name, 0);
        final ProcessDataResponse registered = bean.processData(request);
        assertTrue(registered.isOk(), registered.getReturnMessage());
        final ProcessDataResponse uploaded = bean.uploadContent(token, registered.getDataId(), new ByteArrayInputStream(content), content.length, null);
        assertTrue(uploaded.isOk(), uploaded.getReturnMessage());
        final long id = bean.prepareContent(token, registered.getDataId(), null, null).dataId();
        assertEquals(1, entityManager.createQuery("update DataEntity d set d.checksum = :checksum where d.id = :id")
                .setParameter("checksum", "not a checksum of the content").setParameter("id", id).executeUpdate());
        entityManager.clear();

        return registered.getDataId();
    }

    private static FetchDataResponse fetchInline(final ShareBean bean, final String dataId) {
        final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_1);
        request.setCircleId(CIRCLE_1_ID);
        request.setDataId(dataId);

        return bean.fetchData(request);
    }

    private byte[] login(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);

        return prepareManagementBean().processMember(request).getSession();
    }
}
