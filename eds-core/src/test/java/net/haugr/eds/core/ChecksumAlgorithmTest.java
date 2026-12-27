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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.enums.HashAlgorithm;
import net.haugr.eds.core.enums.SanityStatus;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.managers.SanityManager;
import net.haugr.eds.core.model.Checksum;
import net.haugr.eds.core.model.DataDao;
import net.haugr.eds.core.model.EncryptedDataStore;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * <p>The hash algorithm is stored with each data checksum (PLAN.md, Crypto
 * §4): a change of the algorithm setting applies to the content written
 * from then on, and everything stored keeps verifying with the algorithm
 * it names. A checksum which names no known algorithm, or is not one, fails
 * the content, and is never checked with the current setting.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ChecksumAlgorithmTest extends DatabaseSetup {

    private static final String STORES_THE_VERDICT = "SELECT id FROM eds_data WHERE id = ? AND checksum";

    /** Settings of this test's own, as the algorithm is changed in them. */
    private final Settings mine = newSettings();

    private static HashAlgorithm other(final HashAlgorithm algorithm) {
        return (algorithm == HashAlgorithm.SHA_512) ? HashAlgorithm.SHA_384 : HashAlgorithm.SHA_512;
    }

    // =========================================================================
    // A change of the setting
    // =========================================================================

    @ParameterizedTest
    @EnumSource(HashAlgorithm.class)
    void testContentStoredBeforeAChangeOfTheAlgorithmStillReads(final HashAlgorithm first) {
        final HashAlgorithm second = other(first);
        use(first);
        final byte[] oldBytes = generateData(5000);
        final String oldId = add("written first", oldBytes);

        use(second);
        final FetchDataResponse afterChange = fetch(oldId);
        assertEquals(ReturnCode.SUCCESS.getCode(), afterChange.getReturnCode(), afterChange.getReturnMessage());
        assertArrayEquals(oldBytes, afterChange.getData());
        assertEquals(SanityStatus.OK, statusOf(oldId));
        assertTrue(checksumOf(oldId).startsWith(first.getAlgorithm() + ':'), checksumOf(oldId));

        final byte[] newBytes = generateData(6000);
        final String newId = add("written second", newBytes);
        assertTrue(checksumOf(newId).startsWith(second.getAlgorithm() + ':'), checksumOf(newId));
        assertTrue(checksumOf(oldId).startsWith(first.getAlgorithm() + ':'), "An old checksum is not rewritten by a read.");

        use(first);
        assertArrayEquals(oldBytes, fetch(oldId).getData());
        assertArrayEquals(newBytes, fetch(newId).getData());
        assertEquals(SanityStatus.OK, statusOf(oldId));
        assertEquals(SanityStatus.OK, statusOf(newId));
    }

    @ParameterizedTest
    @EnumSource(HashAlgorithm.class)
    void testTheSanityCheckVerifiesWithTheAlgorithmStored(final HashAlgorithm first) {
        final HashAlgorithm second = other(first);
        use(first);
        final String oldId = add("sanity old", generateData(3000));
        use(second);
        final String newId = add("sanity new", generateData(3000));
        assertNotEquals(checksumOf(oldId).substring(0, 7), checksumOf(newId).substring(0, 7));

        final SanityManager manager = new SanityManager(mine, entityManager);
        assertEquals(SanityStatus.OK, manager.processEntity(dataIdOf(oldId)).status());
        assertEquals(SanityStatus.OK, manager.processEntity(dataIdOf(newId)).status());

        // Damaged content fails, whichever algorithm it was stored with.
        damage(dataIdOf(oldId));
        damage(dataIdOf(newId));
        assertEquals(SanityStatus.FAILED, manager.processEntity(dataIdOf(oldId)).status());
        assertEquals(SanityStatus.FAILED, manager.processEntity(dataIdOf(newId)).status());
    }

    @ParameterizedTest
    @EnumSource(HashAlgorithm.class)
    void testAStreamedUploadIsTaggedWithTheAlgorithmOfTheUpload(final HashAlgorithm first) {
        final HashAlgorithm second = other(first);
        final ShareBean bean = prepareShareBean(mine);
        final byte[] token = login();

        use(first);
        final String known = register("upload, length known");
        final byte[] knownBytes = generateData(100_000);
        assertTrue(bean.uploadContent(token, known, new ByteArrayInputStream(knownBytes), knownBytes.length, null).isOk());
        use(second);
        final String unknown = register("upload, length unknown");
        final byte[] unknownBytes = generateData(120_000);
        assertTrue(bean.uploadContent(token, unknown, new ByteArrayInputStream(unknownBytes), -1, null).isOk());

        assertTrue(checksumOf(known).startsWith(first.getAlgorithm() + ':'), checksumOf(known));
        assertTrue(checksumOf(unknown).startsWith(second.getAlgorithm() + ':'), checksumOf(unknown));
        assertTrue(Checksum.isWellFormed(checksumOf(known)));
        assertTrue(Checksum.isWellFormed(checksumOf(unknown)));
        final SanityManager manager = new SanityManager(mine, entityManager);
        assertEquals(SanityStatus.OK, manager.processEntity(dataIdOf(known)).status());
        assertEquals(SanityStatus.OK, manager.processEntity(dataIdOf(unknown)).status());
        // The sanity check and the stored value stay right whatever the setting is now.
        use(first);
        assertEquals(SanityStatus.OK, manager.processEntity(dataIdOf(unknown)).status());
    }

    @Test
    void testACopyAndAMoveAreTaggedWithTheCurrentAlgorithmAndTheSourceKeepsItsOwn() {
        use(HashAlgorithm.SHA_512);
        final byte[] bytes = generateData(4000);
        final String source = add("to copy", bytes);
        use(HashAlgorithm.SHA_384);

        final ProcessDataRequest copy = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        copy.setAction(Action.COPY);
        copy.setDataId(source);
        copy.setTargetCircleId(CIRCLE_2_ID);
        final ProcessDataResponse copied = prepareShareBean(mine).processData(copy);
        assertTrue(copied.isOk(), copied.getReturnMessage());
        assertTrue(checksumOf(copied.getDataId()).startsWith("SHA-384:"), checksumOf(copied.getDataId()));
        assertTrue(checksumOf(source).startsWith("SHA-512:"), checksumOf(source));
        assertArrayEquals(bytes, fetch(source).getData());
        assertArrayEquals(bytes, fetch(copied.getDataId()).getData());

        final String toMove = add("to move", bytes);
        assertTrue(checksumOf(toMove).startsWith("SHA-384:"), checksumOf(toMove));
        use(HashAlgorithm.SHA_512);
        final ProcessDataRequest move = prepareRequest(ProcessDataRequest.class, MEMBER_1);
        move.setAction(Action.MOVE);
        move.setDataId(toMove);
        move.setTargetCircleId(CIRCLE_2_ID);
        final ProcessDataResponse moved = prepareShareBean(mine).processData(move);
        assertTrue(moved.isOk(), moved.getReturnMessage());
        assertTrue(checksumOf(moved.getDataId()).startsWith("SHA-512:"), checksumOf(moved.getDataId()));
        assertArrayEquals(bytes, fetch(moved.getDataId()).getData());
    }

    // =========================================================================
    // What is not a checksum of this stone
    // =========================================================================

    @Test
    void testAChecksumWhichIsNotOneOfThisStoneFailsTheContent() throws NoSuchAlgorithmException {
        use(HashAlgorithm.SHA_512);
        final String id = add("forged", generateData(2000));
        final long internalId = dataIdOf(id);
        final byte[] stored = new DataDao(entityManager).withConnection(connection -> EncryptedDataStore.read(connection, internalId, 0, 100_000));
        final String right384 = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-384").digest(stored));
        final String right512 = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-512").digest(stored));
        final String right256 = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(stored));
        final String marker = "FORGED-LINE-MARKER";

        final List<String> values = List.of(
                right512,                                       // the form before the algorithm was stored: no legacy reader
                right384,
                "SHA-256:" + right256,                          // right digest, an algorithm which is not allowed
                "SHA3-512:" + right512,
                "sha-512:" + right512,                          // the JCA is case-insensitive, the tag is not
                "SHA-512:" + right384,                          // a valid tag with the digest of another
                "SHA-384:" + right512,
                "SHA-512:" + Base64.getEncoder().encodeToString(new byte[64]), // a valid form, a wrong digest
                "pending",
                "SHA-512:" + right512 + '\n' + marker,          // control characters
                "SHA-512:" + right512 + '\u0000',
                marker + '\n' + marker.repeat(5),
                "X".repeat(300).substring(0, 250));

        for (final String value : values) {
            set(internalId, value, SanityStatus.OK);

            final FetchDataResponse read = fetch(id);
            assertEquals(ReturnCode.INTEGRITY_ERROR.getCode(), read.getReturnCode(), value);
            assertEquals("The Encrypted Data Checksum is invalid, the data appears to have been corrupted.", read.getReturnMessage());
            assertEquals(SanityStatus.FAILED, statusOf(id), value);

            set(internalId, value, SanityStatus.OK);
            final List<String> errors;
            final SanityStatus status;
            try (LogCapture log = LogCapture.of(SanityManager.class)) {
                status = new SanityManager(mine, entityManager).processEntity(internalId).status();
                errors = log.errors();
            }
            assertEquals(SanityStatus.FAILED, status, value);
            assertEquals(SanityStatus.FAILED, statusOf(id), value);
            assertEquals(1, errors.size(), errors.toString());
            assertTrue(errors.getFirst().contains(String.valueOf(internalId)), errors.getFirst());
            assertFalse(errors.getFirst().contains(marker), "The stored text is never logged: " + errors.getFirst());
            assertFalse(errors.getFirst().contains("SHA-"), errors.getFirst());
        }

        // The name of the failure is told for a value which is not a checksum, and not for damage.
        set(internalId, "pending", SanityStatus.OK);
        try (LogCapture log = LogCapture.of(SanityManager.class)) {
            new SanityManager(mine, entityManager).processEntity(internalId);
            assertTrue(log.errors().getFirst().contains("unknown hash algorithm or malformed checksum"), log.errors().getFirst());
        }
        set(internalId, "SHA-512:" + Base64.getEncoder().encodeToString(new byte[64]), SanityStatus.OK);
        try (LogCapture log = LogCapture.of(SanityManager.class)) {
            new SanityManager(mine, entityManager).processEntity(internalId);
            assertTrue(log.errors().getFirst().contains("damaged"), log.errors().getFirst());
        }

        // And the content is fine as soon as its own checksum is back.
        set(internalId, "SHA-512:" + right512, SanityStatus.FAILED);
        assertEquals(ReturnCode.SUCCESS.getCode(), fetch(id).getReturnCode());
        assertEquals(SanityStatus.OK, statusOf(id));
    }

    // =========================================================================
    // Internal Helper Methods
    // =========================================================================

    private void use(final HashAlgorithm algorithm) {
        mine.set(StandardSetting.HASH_ALGORITHM.getKey(), algorithm.name());
    }

    private String add(final String name, final byte[] bytes) {
        final ProcessDataRequest request = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, name, 0);
        // The request wipes what it carries once it is processed.
        request.setData(java.util.Arrays.copyOf(bytes, bytes.length));
        final ProcessDataResponse response = prepareShareBean(mine).processData(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getDataId();
    }

    private String register(final String name) {
        final ProcessDataResponse response = prepareShareBean(mine).processData(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, name, 0));
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getDataId();
    }

    private byte[] login() {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        request.setAction(Action.LOGIN);
        final ProcessMemberResponse response = prepareManagementBean(mine).processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getSession();
    }

    private FetchDataResponse fetch(final String dataId) {
        final FetchDataRequest request = prepareRequest(FetchDataRequest.class, MEMBER_1);
        request.setDataId(dataId);
        return prepareShareBean(mine).fetchData(request);
    }

    private long dataIdOf(final String externalId) {
        return entityManager.createQuery("select d.id from DataEntity d where d.metadata.externalId = :id", Long.class)
                .setParameter("id", externalId).getSingleResult();
    }

    private String checksumOf(final String externalId) {
        return entityManager.createQuery("select d.checksum from DataEntity d where d.metadata.externalId = :id", String.class)
                .setParameter("id", externalId).getSingleResult();
    }

    private SanityStatus statusOf(final String externalId) {
        return entityManager.createQuery("select d.sanityStatus from DataEntity d where d.metadata.externalId = :id", SanityStatus.class)
                .setParameter("id", externalId).getSingleResult();
    }

    private void set(final long internalId, final String checksum, final SanityStatus status) {
        entityManager.createQuery("update DataEntity d set d.checksum = :checksum, d.sanityStatus = :status where d.id = :id")
                .setParameter("checksum", checksum)
                .setParameter("status", status)
                .setParameter("id", internalId)
                .executeUpdate();
        entityManager.clear();
    }

    /** Damages one byte of the stored content, keeping the checksum. */
    private void damage(final long internalId) {
        final String checksum = entityManager.createQuery("select d.checksum from DataEntity d where d.id = :id", String.class)
                .setParameter("id", internalId).getSingleResult();
        final byte[] stored = new DataDao(entityManager).withConnection(connection -> EncryptedDataStore.read(connection, internalId, 0, 100_000));
        stored[stored.length / 2] ^= 1;
        new DataDao(entityManager).withConnection(connection -> EncryptedDataStore.write(connection, internalId, new ByteArrayInputStream(stored), stored.length, HashAlgorithm.SHA_512));
        set(internalId, checksum, SanityStatus.OK);
    }

    /** Replaces the content of the row as an upload does: new parts, the checksum of them, status OK. */
    private void replace(final long internalId) {
        final byte[] bytes = generateData(2000);
        final String checksum = new DataDao(entityManager).withConnection(connection ->
                EncryptedDataStore.write(connection, internalId, new ByteArrayInputStream(bytes), bytes.length, HashAlgorithm.SHA_512));
        set(internalId, checksum, SanityStatus.OK);
    }

    private Object checkedOf(final long internalId) {
        return entityManager.createQuery("select d.sanityChecked from DataEntity d where d.id = :id")
                .setParameter("id", internalId).getSingleResult();
    }

    @Test
    void testContentReplacedAfterTheFirstReadIsNotFailed() {
        final long internalId = dataIdOf(add("replaced while checked", generateData(3000)));
        final Object checked = checkedOf(internalId);
        final SanityManager manager = new SanityManager(mine, acting("data.findChecksum", true, () -> replace(internalId)));

        try (LogCapture log = LogCapture.of(SanityManager.class)) {
            assertEquals(SanityStatus.BLOCKED, manager.processEntity(internalId).status(), "nothing is decided, the check is done again later");
            assertEquals(List.of(), log.errors(), "it is not called damaged");
        }
        assertEquals(SanityStatus.OK, entityManager.createQuery("select d.sanityStatus from DataEntity d where d.id = :id", SanityStatus.class)
                .setParameter("id", internalId).getSingleResult());
        assertEquals(checked, checkedOf(internalId), "the check date is not set");
    }

    @Test
    void testDamageAndALaterReplacementDoNotFailTheHealthyRow() {
        final long internalId = dataIdOf(add("damaged, then replaced", generateData(3000)));
        damage(internalId);
        final SanityManager manager = new SanityManager(mine, acting(STORES_THE_VERDICT, false, () -> replace(internalId)));

        try (LogCapture log = LogCapture.of(SanityManager.class)) {
            assertEquals(SanityStatus.BLOCKED, manager.processEntity(internalId).status());
            assertEquals(List.of(), log.errors(), "it is not called damaged");
        }
        assertEquals(SanityStatus.OK, entityManager.createQuery("select d.sanityStatus from DataEntity d where d.id = :id", SanityStatus.class)
                .setParameter("id", internalId).getSingleResult());
    }

    @Test
    void testAnOkResultIsNotWrittenForReplacedContent() {
        final long internalId = dataIdOf(add("replaced before the result", generateData(3000)));
        final LocalDateTime dateOfTheReplacement = LocalDateTime.of(2020, 1, 1, 0, 0);
        final SanityManager manager = new SanityManager(mine, acting(STORES_THE_VERDICT, false, () -> {
            replace(internalId);
            entityManager.createQuery("update DataEntity d set d.sanityChecked = :checked where d.id = :id")
                    .setParameter("checked", dateOfTheReplacement).setParameter("id", internalId).executeUpdate();
        }));

        assertEquals(SanityStatus.BLOCKED, manager.processEntity(internalId).status(), "the digest was made for the content before");
        assertEquals(SanityStatus.OK, statusOfRow(internalId));
        assertEquals(dateOfTheReplacement, checkedOf(internalId), "the check date is the one of the replacement");
    }

    @Test
    void testAnOkResultDoesNotOverwriteAMarkOfTheSameContent() {
        final long internalId = dataIdOf(add("marked while checked", generateData(3000)));
        final String checksum = entityManager.createQuery("select d.checksum from DataEntity d where d.id = :id", String.class)
                .setParameter("id", internalId).getSingleResult();
        final SanityManager manager = new SanityManager(mine, acting(STORES_THE_VERDICT, false, () -> set(internalId, checksum, SanityStatus.FAILED)));

        assertEquals(SanityStatus.BLOCKED, manager.processEntity(internalId).status(), "a mark which came meanwhile is not taken back");
        assertEquals(SanityStatus.FAILED, statusOfRow(internalId));
    }

    @Test
    void testADamageFoundForARowMarkedMeanwhileLeavesTheMark() {
        final long internalId = dataIdOf(add("damaged and marked while checked", generateData(3000)));
        damage(internalId);
        final String checksum = entityManager.createQuery("select d.checksum from DataEntity d where d.id = :id", String.class)
                .setParameter("id", internalId).getSingleResult();
        final SanityManager manager = new SanityManager(mine, acting(STORES_THE_VERDICT, false, () -> set(internalId, checksum, SanityStatus.FAILED)));

        assertEquals(SanityStatus.BLOCKED, manager.processEntity(internalId).status(), "the mark is there, the job does not write it again");
        assertEquals(SanityStatus.FAILED, statusOfRow(internalId));
    }

    private SanityStatus statusOfRow(final long internalId) {
        return entityManager.createQuery("select d.sanityStatus from DataEntity d where d.id = :id", SanityStatus.class)
                .setParameter("id", internalId).getSingleResult();
    }
}
