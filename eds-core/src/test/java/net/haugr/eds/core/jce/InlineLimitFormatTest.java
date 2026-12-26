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
package net.haugr.eds.core.jce;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.core.enums.HashAlgorithm;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.model.EncryptedDataStore;
import net.haugr.eds.core.model.entities.DataEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.stream.ContentDownload;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The inline limit is one of the plaintext, and what is stored is longer,
 * by how much depends on the size of the chunks, which the header says. The
 * stone writes chunks of the default size; the format allows others, and
 * a fetch reads them.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class InlineLimitFormatTest extends DatabaseSetup {

    private static final int LIMIT = 1000;
    private static final String KEY = StandardSetting.DATA_MAX_INLINE_SIZE.getKey();

    private String limitBefore;

    @BeforeEach
    void lowerTheLimit() {
        limitBefore = settings.get(KEY);
        settings.set(KEY, String.valueOf(LIMIT));
    }

    @AfterEach
    void putTheLimitBack() {
        settings.set(KEY, limitBefore);
    }

    /** As stored, about twice as long as content of the limit in chunks of the default size: only its header shows that it is within the limit. */
    @Test
    void testContentInSmallChunksWithinTheLimitIsAnswered() {
        final byte[] content = generateData(LIMIT);
        final String dataId = stored(content, DataFormat.MIN_CHUNK_SIZE);

        final FetchDataResponse fetched = fetch(dataId, false);

        assertTrue(fetched.isOk(), fetched.getReturnMessage());
        assertArrayEquals(content, fetched.getData());
        assertEquals(Long.valueOf(LIMIT), fetched.getMetadata().getFirst().getSize());
    }

    @Test
    void testContentInSmallChunksOverTheLimitIsRefusedWithItsSize() {
        final String dataId = stored(generateData(LIMIT + 1), DataFormat.MIN_CHUNK_SIZE);

        final FetchDataResponse fetched = fetch(dataId, false);

        assertEquals(ReturnCode.CONTENT_TOO_LARGE.getCode(), fetched.getReturnCode(), fetched.getReturnMessage());
        assertNull(fetched.getData());
        assertEquals(Long.valueOf(LIMIT + 1L), fetched.getMetadata().getFirst().getSize());
    }

    /** A header which can't be read says no size: the content is not loaded to find out more, and the metadata is answered without one. */
    @Test
    void testContentOverTheLimitWhoseHeaderCannotBeReadIsNotLoaded() {
        final String dataId = stored(generateData(2 * LIMIT), DataFormat.DEFAULT_CHUNK_SIZE);
        final DataEntity entity = contentOf(dataId);
        final byte[] damaged = entity.getData();
        damaged[0] ^= 1;
        write(entity.getId(), damaged);

        final FetchDataResponse fetched = fetch(dataId, false);
        final FetchDataResponse metadata = fetch(dataId, true);

        assertEquals(ReturnCode.CRYPTO_ERROR.getCode(), fetched.getReturnCode(), fetched.getReturnMessage());
        assertNull(fetched.getData());
        assertTrue(metadata.isOk(), metadata.getReturnMessage());
        assertNull(metadata.getMetadata().getFirst().getSize());
        assertEquals(SanityStatus.OK, contentOf(dataId).getSanityStatus());
    }

    /** Adds the Data Object, and stores its content again in chunks of the given size, under the secret it has. */
    private String stored(final byte[] content, final int chunkSize) {
        final ProcessDataResponse added = prepareShareBean().processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "chunks of " + chunkSize, 1));
        assertTrue(added.isOk(), added.getReturnMessage());
        final ProcessMemberRequest login = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        login.setAction(Action.LOGIN);
        final byte[] token = prepareManagementBean().processMember(login).getSession();
        final ContentDownload download = prepareShareBean().prepareContent(token, added.getDataId(), null, null);
        write(download.dataId(), DataFormat.encrypt(download.circleSecret(), download.context(), content, chunkSize,
                generateData(DataFormat.SALT_BYTES), generateData(DataFormat.PREFIX_BYTES)));

        return added.getDataId();
    }

    private void write(final long id, final byte[] stored) {
        new DataDao(entityManager).withConnection(connection ->
                EncryptedDataStore.write(connection, id, new ByteArrayInputStream(stored), stored.length, HashAlgorithm.SHA_512));
        entityManager.clear();
    }

    private DataEntity contentOf(final String dataId) {
        entityManager.clear();
        return entityManager.createQuery("select d from DataEntity d where d.metadata.externalId = :id", DataEntity.class)
                .setParameter("id", dataId).getSingleResult();
    }

    private FetchDataResponse fetch(final String dataId, final boolean metadataOnly) {
        entityManager.clear();
        final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_1);
        request.setDataId(dataId);
        return prepareShareBean().fetchData(request, metadataOnly);
    }
}
