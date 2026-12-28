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

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Arrays;
import java.util.stream.IntStream;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.FetchMemberRequest;
import net.haugr.eds.api.requests.MasterKeyRequest;
import net.haugr.eds.api.responses.FetchMemberResponse;
import net.haugr.eds.api.responses.MasterKeyResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.managers.LoginDelay;
import net.haugr.eds.core.managers.MasterKeyManager;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.MasterKeyEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>Tests for the MasterKey lifecycle (BEHAVIOUR.md, "The MasterKey"): loading
 * at startup, unlocking and first setup; the MasterKey is never changed. The test MasterKey is
 * installed again before each test, and the database changes are rolled
 * back.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
final class ManagementBeanMasterKeyTest extends DatabaseSetup {

    private static final String LOCKED_MESSAGE = "EDS is locked, the MasterKey is not loaded.";

    @BeforeEach
    void quickFailures() {
        // The time a failed read of a source for an unauthenticated request lasts at least is the full deadline in the stone.
        MasterKey.setUnauthenticatedFailureMillis(0);
        MasterKey.forgetUnauthenticatedRead();
    }

    @AfterEach
    void alone() {
        MasterKey.setUnauthenticatedFailureMillis(MasterKey.DEADLINE_MILLIS);
        MasterKey.forgetUnauthenticatedRead();
        System.clearProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY);
        System.clearProperty(MasterKeyManager.PRIVATE_SOURCES_PROPERTY);
        // Two tests switch the lock of the accounts on; the settings are those of every class of the JVM.
        settings.set(StandardSetting.AUTH_MAX_FAILED_ATTEMPTS, StandardSetting.AUTH_MAX_FAILED_ATTEMPTS.getValue());
    }

    /** The source the stone is configured with, as the operator gives it; empty for none. */
    private static void configure(final String url) {
        System.setProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY, url);
    }

    // =========================================================================
    // Request validation
    // =========================================================================

    @Test
    void testUpdateMasterKeyWithNullRequest() {
        final ManagementBean bean = prepareManagementBean();

        // Null is passed on purpose, to check how it is refused.
        final MasterKeyResponse response = bean.masterKey(null);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("Cannot Process a NULL Object.", response.getReturnMessage());
    }

    @Test
    void testUpdateMasterKeyWithEmptyRequest() {
        final ManagementBean bean = prepareManagementBean();
        final MasterKeyRequest request = new MasterKeyRequest();

        final MasterKeyResponse response = bean.masterKey(request);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("""
                Request Object contained errors:
                Key: credential, Error: The Session (Credential) is missing.
                Key: secret, Error: Either the secret or the URL must be given to alter the MasterKey.
                Key: url, Error: Either the secret or the URL must be given to alter the MasterKey.""", response.getReturnMessage());
    }

    @Test
    void testUpdateMasterKeyAsMember() {
        final ManagementBean bean = prepareManagementBean();
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, MEMBER_1);
        request.setSecret(bytes(NEW_MASTERKEY_SECRET));

        final MasterKeyResponse response = bean.masterKey(request);
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("Invalid credentials.", response.getReturnMessage());
    }

    // =========================================================================
    // Unlocked EDS
    // =========================================================================

    /**
     * A refused account does the same work as a wrong passphrase of the
     * Stone Administrator, and is answered the same way, so neither the
     * answer nor the time tells whose name is the Stone Administrator's.
     */
    @Test
    void testARefusedAccountIsAnsweredAndTimedLikeAWrongPassphrase() {
        final ManagementBean bean = prepareManagementBean();
        final MasterKeyRequest wrong = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        wrong.setCredential(bytes("root"));
        wrong.setSecret(bytes(NEW_MASTERKEY_SECRET));
        final long beforeWrong = net.haugr.eds.core.jce.Crypto.passwordKeyDerivations();
        final MasterKeyResponse wrongResponse = bean.masterKey(wrong);
        final long forWrong = net.haugr.eds.core.jce.Crypto.passwordKeyDerivations() - beforeWrong;

        final MasterKeyRequest other = prepareRequest(MasterKeyRequest.class, MEMBER_1);
        other.setSecret(bytes(NEW_MASTERKEY_SECRET));
        final long beforeOther = net.haugr.eds.core.jce.Crypto.passwordKeyDerivations();
        final MasterKeyResponse otherResponse = bean.masterKey(other);
        final long forOther = net.haugr.eds.core.jce.Crypto.passwordKeyDerivations() - beforeOther;

        assertEquals(wrongResponse.getReturnCode(), otherResponse.getReturnCode());
        assertEquals(wrongResponse.getReturnMessage(), otherResponse.getReturnMessage());
        assertEquals(1L, forWrong);
        assertEquals(forWrong, forOther);
    }

    /**
     * The name is compared as a login compares it (the full fold of the
     * column name_lower): a login by a spelling which folds to the name finds
     * the account (the dotless {@code ı} folds to {@code i}), and the name of
     * the Stone Administrator is compared the same; a look-alike which does not
     * fold to it (a Cyrillic {@code а}) finds nothing, and is no name of the
     * Stone Administrator either.
     */
    @Test
    void testTheNameIsComparedAsALoginComparesIt() {
        final ManagementBean bean = prepareManagementBean();
        final MasterKeyRequest dotless = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        dotless.setAccountName("admın");
        dotless.setSecret(bytes(TEST_MASTERKEY_SECRET));
        final MasterKeyResponse folded = bean.masterKey(dotless);
        assertEquals(ReturnCode.SUCCESS.getCode(), folded.getReturnCode(), folded.getReturnMessage());

        final MasterKeyRequest cyrillic = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        cyrillic.setAccountName("\u0430dmin");
        cyrillic.setSecret(bytes(TEST_MASTERKEY_SECRET));
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), bean.masterKey(cyrillic).getReturnCode());

        final MasterKeyRequest upper = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        upper.setAccountName(Constants.ADMIN_ACCOUNT.toUpperCase(java.util.Locale.ROOT));
        upper.setSecret(bytes(TEST_MASTERKEY_SECRET));
        final MasterKeyResponse response = bean.masterKey(upper);
        assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode(), response.getReturnMessage());
    }

    /** The account name is bounded for every credential type, also for a Session, so a very long one is refused before it is compared. */
    @Test
    void testAVeryLongAccountNameIsRefusedAtOnceAsTooLong() {
        final ManagementBean bean = prepareManagementBean();
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setCredentialType(CredentialType.SESSION);
        request.setAccountName(MANY_MARKS);
        request.setSecret(bytes(NEW_MASTERKEY_SECRET));

        final MasterKeyResponse response = assertTimeout(Duration.ofSeconds(3), () -> bean.masterKey(request));
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("""
                Request Object contained errors:
                Key: accountName, Error: AccountName is missing, null or invalid.""", response.getReturnMessage());
    }

    /**
     * The MasterKey request takes no Session: an unlocked stone treats the type SESSION as PASSPHRASE, so the name and the
     * passphrase of the Stone Administrator are accepted with it. (RECOVERY is another matter: its credential is the
     * account recovery code.)
     */
    @Test
    void testTheStoneAdministratorIsAcceptedWithTheTypeSession() {
        final ManagementBean bean = prepareManagementBean();
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setCredentialType(CredentialType.SESSION);
        request.setSecret(bytes(TEST_MASTERKEY_SECRET));

        final MasterKeyResponse response = bean.masterKey(request);
        assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode(), response.getReturnMessage());
    }

    @Test
    void testUpdateMasterKeyAsAdminWithWrongCredentials() {
        final ManagementBean bean = prepareManagementBean();
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setCredential(bytes("root"));
        request.setSecret(bytes(NEW_MASTERKEY_SECRET));

        final MasterKeyResponse response = bean.masterKey(request);
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("Invalid credentials.", response.getReturnMessage());
    }

    @Test
    void testUpdateMasterKeyToCurrent() {
        final ManagementBean bean = prepareManagementBean();
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSecret(bytes(TEST_MASTERKEY_SECRET));

        final MasterKeyResponse response = bean.masterKey(request);
        assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode());
        assertEquals("MasterKey unlocked.", response.getReturnMessage());
        assertEquals(1, MasterKey.getInstance().getVersion());
    }

    /**
     * The secret of a request is wiped when it has been used, whatever the answer (MasterKeyManager.perform, in a finally).
     * Only this wipe can be tested from outside: the secrets which the stone reads itself from a source (lockedWithSourceOf,
     * confirmSource) are local arrays, which no test can reach without a hook in the production code, so their wipes are not guarded.
     */
    @Test
    void testTheSecretOfARequestIsWipedWhateverTheAnswer() {
        final ManagementBean bean = prepareManagementBean();

        for (final String secret : new String[] {TEST_MASTERKEY_SECRET, NEW_MASTERKEY_SECRET}) {
            final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
            request.setSecret(bytes(secret));
            final byte[] held = request.getSecret();
            assertTrue(held.length > 0 && held[0] != 0, "The request holds the secret before");

            // The same secret as the stone's is unlocked-and-confirmed; another is refused.
            final MasterKeyResponse response = bean.masterKey(request);

            assertEquals(TEST_MASTERKEY_SECRET.equals(secret), response.isOk(), response.getReturnMessage());
            assertTrue(IntStream.range(0, held.length).allMatch(i -> held[i] == 0), "The secret of the request is wiped, answered " + response.getReturnCode());
        }

        // A request which is refused before anything is read (the account is no Administrator) wipes it too.
        final MasterKeyRequest member = prepareRequest(MasterKeyRequest.class, MEMBER_1);
        member.setSecret(bytes(NEW_MASTERKEY_SECRET));
        final byte[] held = member.getSecret();
        assertFalse(bean.masterKey(member).isOk());
        assertTrue(IntStream.range(0, held.length).allMatch(i -> held[i] == 0), "The secret of a refused request is wiped");
    }

    /**
     * The MasterKey is never changed: an unlocked stone refuses another secret,
     * and nothing is wrapped anew, so the version, the key check value and the
     * accounts stay as they were.
     */
    @Test
    void testADifferentSecretOnAnUnlockedStoneIsRefused() {
        deleteNonAdminMembers();
        final String kcvBefore = MasterKey.getInstance().getKcv();
        final String saltBefore = dao.findMemberByName(Constants.ADMIN_ACCOUNT).getSalt();

        final ManagementBean bean = prepareManagementBean();
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSecret(bytes(NEW_MASTERKEY_SECRET));

        final MasterKeyResponse response = bean.masterKey(request);
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode());
        assertEquals(MasterKeyManager.DIFFERENT_SECRET, response.getReturnMessage());

        assertEquals(1, MasterKey.getInstance().getVersion());
        assertEquals(kcvBefore, MasterKey.getInstance().getKcv());
        final MasterKeyEntity stored = dao.findCurrentMasterKey();
        assertEquals(1, stored.getVersion());
        assertEquals(kcvBefore, stored.getKcv());
        assertEquals(saltBefore, dao.findMemberByName(Constants.ADMIN_ACCOUNT).getSalt());

        final FetchMemberResponse fetched = bean.fetchMembers(prepareRequest(FetchMemberRequest.class, Constants.ADMIN_ACCOUNT));
        assertTrue(fetched.isOk(), fetched.getReturnMessage());
    }

    /**
     * The database keeps no source of the MasterKey: a URL of a request is only read, also when it holds the
     * MasterKey, on an unlocked stone and when a locked one is unlocked from it. Fails without the change, as the URL
     * was stored as a setting, which every administrator could read.
     */
    @Test
    void testTheUrlOfARequestIsNeverStored() throws IOException {
        final String url = writeMasterKeyFile("shared_master_key.bin", TEST_MASTERKEY_SECRET);
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setUrl(url);
        final MasterKeyResponse confirmed = prepareManagementBean().masterKey(request);
        assertEquals(ReturnCode.SUCCESS.getCode(), confirmed.getReturnCode(), confirmed.getReturnMessage());

        // Locked, and unlocked from the source the stone is configured with.
        MasterKey.getInstance().lock();
        configure(url);
        // An answered request is wiped, its credential too (MasterKeyRequest.wipe): one request for each call.
        final MasterKeyRequest again = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        again.setUrl(url);
        final MasterKeyResponse unlocked = prepareManagementBean().masterKey(again);
        assertEquals(ReturnCode.SUCCESS.getCode(), unlocked.getReturnCode(), unlocked.getReturnMessage());

        entityManager.flush();
        assertNull(dao.findSettingByName(MasterKeyManager.STORED_SOURCE));
        assertFalse(settings.keys().contains(MasterKeyManager.STORED_SOURCE));
    }

    /**
     * An unlocked stone confirms a source only: one which holds another secret, which can't be read, or whose secret
     * is too weak, is answered alike, and not before the floor, so neither the answer nor its time tells the Stone
     * Administrator about files or hosts. Fails without the change, as each had an answer of its own (405, 502 with
     * the kind of failure) at once.
     */
    @Test
    void testAnUnlockedStoneAnswersEverySourceItCantConfirmAlike() throws IOException {
        MasterKey.setUnauthenticatedFailureMillis(300);
        final Path file = Files.createTempFile("secret_master_key", ".bin");
        file.toFile().deleteOnExit();
        final String different = file.toString();
        Files.write(file, generateData(8192));
        final ManagementBean bean = prepareManagementBean();

        for (final String url : List.of("file://" + different, "file://" + tempDir() + "not_existing_file.bin", "file://" + tempDir(),
                writeMasterKeyFile("weak_master_key.bin", "aaaa"))) {
            final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
            request.setUrl(url);
            final long started = System.nanoTime();
            final MasterKeyResponse response = bean.masterKey(request);
            final long millis = (System.nanoTime() - started) / 1_000_000;
            assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode(), url);
            assertEquals(MasterKeyManager.SOURCE_NOT_CONFIRMED, response.getReturnMessage(), url);
            assertTrue(millis >= 300, url + " answered after " + millis + " ms");
        }
        assertEquals(1, MasterKey.getInstance().getVersion());
        assertTrue(MasterKey.getInstance().isUnlocked());
    }

    /**
     * The Stone Administrator is not the one who runs the host: an unlocked stone reads a source the request names at
     * a public address only, unless the operator allows the others. Fails without the change, as the listener on the
     * loopback was connected to.
     */
    @Test
    void testAnUnlockedStoneReadsNoSourceAtAPrivateAddressUnlessAllowed() throws IOException {
        try (LocalListener listener = LocalListener.answering()) {
            final ManagementBean bean = prepareManagementBean();
            final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
            request.setUrl("https://127.0.0.1:" + listener.port() + "/secret");

            final MasterKeyResponse refused = bean.masterKey(request);
            assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), refused.getReturnCode());
            assertEquals(MasterKeyManager.SOURCE_NOT_CONFIRMED, refused.getReturnMessage());
            assertEquals(0, listener.accepted(), "no connection to a loopback address");

            System.setProperty(MasterKeyManager.PRIVATE_SOURCES_PROPERTY, "true");
            // An answered request is wiped, its credential too (MasterKeyRequest.wipe): one request for each call.
            final MasterKeyRequest again = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
            again.setUrl(request.getUrl());
            final MasterKeyResponse allowed = bean.masterKey(again);
            assertEquals(MasterKeyManager.SOURCE_NOT_CONFIRMED, allowed.getReturnMessage(), "the listener gives no secret");
            assertEquals(1, listener.accepted(), "allowed by the operator, it is read");
        }
    }

    /**
     * Without the passphrase, nothing is fetched: before, the URL
     * was read first, so anyone who knew the name of the Stone
     * Administrator could make the stone fetch any URL.
     */
    @Test
    void testNothingIsFetchedWithoutThePassphrase() throws IOException {
        try (LocalListener listener = LocalListener.answering()) {
            final ManagementBean bean = prepareManagementBean();
            final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
            request.setCredential(bytes("root"));
            request.setUrl("https://127.0.0.1:" + listener.port() + "/secret");

            final MasterKeyResponse response = bean.masterKey(request);
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode());
            assertEquals("Invalid credentials.", response.getReturnMessage());
            assertEquals(0, listener.accepted(), "The URL may not be fetched before the passphrase is checked.");
        }
    }

    /**
     * While EDS is locked, the secret must be read before the passphrase can
     * be checked. A source which can't be read is answered as a wrong
     * secret, so the answer tells nothing about files or hosts,
     * and the log has the kind of failure, without the URL.
     */
    @Test
    void testAnUnreadableSourceWhileLockedIsAnsweredAsAWrongSecret() throws IOException {
        MasterKey.getInstance().lock();
        final ManagementBean bean = prepareManagementBean();

        try (LocalListener silent = LocalListener.silent()) {
            // The first fails without the fix, before /dev/zero is tried,
            // which was read until the memory ran out: a missing file, a
            // query (which may hold a secret), a device, another scheme, and
            // a server which never answers.
            for (final String url : List.of("file://" + tempDir() + "no-such-file-x7", "file://" + tempDir() + "no-such-file-x7?key=s3cr3t",
                    "file:///dev/zero", "http://127.0.0.1:1/secret", "https://127.0.0.1:" + silent.port() + "/secret")) {
                assertAnsweredAsAWrongSecret(bean, url);
            }
        }
    }

    /**
     * While others hold both slots for reading a source, the Stone
     * Administrator is told so, not that the secret is wrong; the refusal
     * depends on no URL, so it tells an attacker nothing.
     */
    @Test
    void testBusySourcesWhileLockedAreSaidAsSuch() throws Exception {
        MasterKey.getInstance().lock();
        final ManagementBean bean = prepareManagementBean();

        try (LocalListener silent = LocalListener.silent()) {
            final String url = "https://127.0.0.1:" + silent.port() + "/secret";
            final List<Thread> readers = new java.util.ArrayList<>();
            for (int i = 0; i < MasterKey.MAX_FETCHES; i++) {
                readers.add(Thread.ofVirtual().start(() -> assertThrows(EDSException.class, () -> MasterKey.readMasterKeySecretFromUrl(url))));
            }
            final long until = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
            while (silent.accepted() < MasterKey.MAX_FETCHES) {
                assertTrue(System.nanoTime() < until, "The readers didn't connect.");
                java.util.concurrent.locks.LockSupport.parkNanos(java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(10));
            }

            final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
            request.setUrl("file:///anything");
            configure(url);
            MasterKey.forgetUnauthenticatedRead();
            final MasterKeyResponse response = bean.masterKey(request);
            assertEquals(ReturnCode.NETWORK_ERROR.getCode(), response.getReturnCode());
            assertEquals(MasterKey.SOURCES_BUSY, response.getReturnMessage());
            assertFalse(MasterKey.getInstance().isUnlocked());

            for (final Thread reader : readers) {
                reader.join(java.time.Duration.ofSeconds(20));
            }
        }
    }

    /** A request which names a URL, to a stone which is configured with that source (a locked stone with accounts reads only its own). */
    private void assertAnsweredAsAWrongSecret(final ManagementBean bean, final String url) {
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setUrl(url);
        configure(url);
        MasterKey.forgetUnauthenticatedRead();

        try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
            final MasterKeyResponse response = bean.masterKey(request);
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode(), url);
            assertEquals("Invalid credentials.", response.getReturnMessage(), url);
            assertThat(log.warnings()).singleElement().asString()
                    .startsWith("The MasterKey source the stone is configured with is not used for a request while EDS is locked: The MasterKey source ")
                    .doesNotContain("no-such-file-x7").doesNotContain("s3cr3t").doesNotContain("127.0.0.1");
        }
        assertFalse(MasterKey.getInstance().isUnlocked(), url);
    }

    // The paths are the test's own resources and temporary files.
    @SuppressWarnings("findsecbugs:PATH_TRAVERSAL_IN")
    @Test
    void testASourceIsNotReadWithAWrongPassphrase() throws IOException {
        final String path = tempDir() + "unauthenticated_master_key.bin";
        Files.write(Paths.get(path), generateData(8192));

        final ManagementBean bean = prepareManagementBean();
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setCredential(bytes("root"));
        request.setUrl("file://" + path);

        final MasterKeyResponse response = bean.masterKey(request);
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("Invalid credentials.", response.getReturnMessage());
    }

    /**
     * A refused secret changes nothing: with Members, Circles and Data in place,
     * the outer layers, the Data Object and the reading of both stay as they
     * were, and the stone still unlocks with the secret it has always had.
     */
    @Test
    void testARefusedSecretLeavesMembersCirclesAndDataAsTheyWere() {
        final ShareBean shareBean = prepareShareBean();
        final ProcessDataRequest addRequest = prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "refused secret data", 200_000);
        final byte[] content = Arrays.copyOf(addRequest.getData(), addRequest.getData().length);
        final ProcessDataResponse added = shareBean.processData(addRequest);
        assertTrue(added.isOk(), added.getReturnMessage());
        final byte[] storedBefore = storedData(added.getDataId());
        final String trusteeBefore = firstTrusteeKey();

        final ManagementBean bean = prepareManagementBean();
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSecret(bytes(NEW_MASTERKEY_SECRET));
        final MasterKeyResponse response = bean.masterKey(request);
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals(1, MasterKey.getInstance().getVersion());
        assertEquals(1, dao.findCurrentMasterKey().getVersion());

        assertEquals(trusteeBefore, firstTrusteeKey());
        assertArrayEquals(storedBefore, storedData(added.getDataId()));

        // The data reads as before, also by another Trustee of the Circle.
        final FetchDataRequest fetch1 = prepareRequest(FetchDataRequest.class, MEMBER_1);
        fetch1.setDataId(added.getDataId());
        final FetchDataResponse fetched1 = shareBean.fetchData(fetch1);
        assertTrue(fetched1.isOk(), fetched1.getReturnMessage());
        assertArrayEquals(content, fetched1.getData());
        final FetchDataRequest fetch2 = prepareRequest(FetchDataRequest.class, MEMBER_2);
        fetch2.setDataId(added.getDataId());
        assertArrayEquals(content, shareBean.fetchData(fetch2).getData());

        // The MasterKey it has always had still unlocks the stone, and the
        // other one doesn't.
        MasterKey.getInstance().lock();
        final MasterKeyRequest other = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        other.setSecret(bytes(NEW_MASTERKEY_SECRET));
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), bean.masterKey(other).getReturnCode());
        final MasterKeyRequest own = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        own.setSecret(bytes(TEST_MASTERKEY_SECRET));
        assertEquals(ReturnCode.SUCCESS.getCode(), bean.masterKey(own).getReturnCode());
        final FetchDataRequest again = prepareRequest(FetchDataRequest.class, MEMBER_2);
        again.setDataId(added.getDataId());
        assertArrayEquals(content, shareBean.fetchData(again).getData());
    }

    @Test
    void testARefusedSecretEndsNoSessionAndVoidsNoInvitation() {
        final ManagementBean bean = prepareManagementBean();
        final ProcessMemberRequest login = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        login.setAction(Action.LOGIN);
        final ProcessMemberResponse loginResponse = bean.processMember(login);
        assertTrue(loginResponse.isOk());
        final ProcessMemberRequest invite = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        invite.setAction(Action.INVITE);
        invite.setNewAccountName("refused invitee");
        assertTrue(bean.processMember(invite).isOk());

        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSecret(bytes(NEW_MASTERKEY_SECRET));
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), bean.masterKey(request).getReturnCode());

        assertNotNull(dao.findMemberByName("refused invitee"));
        final FetchMemberResponse viaSession = bean.fetchMembers(prepareSessionRequest(FetchMemberRequest.class, loginResponse.getSession()));
        assertTrue(viaSession.isOk(), viaSession.getReturnMessage());
    }

    // =========================================================================
    // Locked EDS
    // =========================================================================

    @Test
    void testRequestsFailWhileLocked() {
        MasterKey.getInstance().lock();

        final ManagementBean bean = prepareManagementBean();
        final FetchMemberResponse response = bean.fetchMembers(prepareRequest(FetchMemberRequest.class, Constants.ADMIN_ACCOUNT));
        assertEquals(ReturnCode.CRYPTO_ERROR.getCode(), response.getReturnCode());
        assertEquals(LOCKED_MESSAGE, response.getReturnMessage());
    }

    @Test
    void testUnlockWithCorrectMasterKey() {
        MasterKey.getInstance().lock();

        final ManagementBean bean = prepareManagementBean();
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSecret(bytes(TEST_MASTERKEY_SECRET));

        final MasterKeyResponse response = bean.masterKey(request);
        assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode());
        assertEquals("MasterKey unlocked.", response.getReturnMessage());
        assertTrue(MasterKey.getInstance().isUnlocked());
        assertTrue(bean.fetchMembers(prepareRequest(FetchMemberRequest.class, MEMBER_1)).isOk());
    }

    /**
     * A wrong MasterKey is rejected by the key check value, before anything
     * is decrypted, and EDS stays locked.
     */
    @Test
    void testUnlockWithWrongMasterKeyIsRejectedByKcv() {
        MasterKey.getInstance().lock();

        final ManagementBean bean = prepareManagementBean();
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSecret(bytes(NEW_MASTERKEY_SECRET));

        final MasterKeyResponse response = bean.masterKey(request);
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("Invalid credentials.", response.getReturnMessage());
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    @Test
    void testUnlockWithWrongAdminCredentialsStaysLocked() {
        MasterKey.getInstance().lock();

        final ManagementBean bean = prepareManagementBean();
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setCredential(bytes("root"));
        request.setSecret(bytes(TEST_MASTERKEY_SECRET));

        final MasterKeyResponse response = bean.masterKey(request);
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode());
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    @Test
    void testFirstSetup() {
        deleteAllMembers();
        deleteMasterKeyRecords();
        MasterKey.getInstance().lock();

        final ManagementBean bean = prepareManagementBean();
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSecret(bytes(NEW_MASTERKEY_SECRET));

        final MasterKeyResponse response = bean.masterKey(request);
        assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode());
        assertEquals("MasterKey unlocked.", response.getReturnMessage());

        final MasterKeyEntity stored = dao.findCurrentMasterKey();
        assertNotNull(stored);
        assertEquals(1, stored.getVersion());
        // A new database: its own random salt, stretched 600,000 times.
        assertEquals(MasterKey.DEFAULT_ITERATIONS, stored.getKdfIterations());
        assertEquals(MasterKey.derive(bytes(NEW_MASTERKEY_SECRET), java.util.Base64.getDecoder().decode(stored.getKdfSalt()),
                stored.getKdfIterations()).kcv(), stored.getKcv());
        assertNotNull(dao.findMemberByName(Constants.ADMIN_ACCOUNT));
    }

    /**
     * A stone without accounts: the first MasterKey comes with the first
     * account's passphrase, and if that can't be the passphrase of an
     * account, as it's too weak, EDS must stay locked, although the MasterKey
     * itself was right.
     */
    @Test
    void testFirstSetupWithWeakPassphraseStaysLocked() {
        deleteAllMembers();
        deleteMasterKeyRecords();
        MasterKey.getInstance().lock();

        final ManagementBean bean = prepareManagementBean();
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, "sysop");
        request.setCredential(bytes("weak"));
        request.setSecret(bytes(NEW_MASTERKEY_SECRET));

        final MasterKeyResponse response = bean.masterKey(request);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    /**
     * The name of the Stone Administrator is not given by the stone: who
     * gives a stone without accounts its first MasterKey becomes it, under
     * the name given. After that, the name "admin" is a name like any other.
     */
    @Test
    void testFirstSetupUnderAnotherName() {
        deleteAllMembers();
        deleteMasterKeyRecords();
        MasterKey.getInstance().lock();

        final ManagementBean bean = prepareManagementBean();
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, "sysop");
        request.setSecret(bytes(NEW_MASTERKEY_SECRET));

        final MasterKeyResponse response = bean.masterKey(request);
        assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals(net.haugr.eds.api.common.MemberRole.ADMIN, dao.findMemberByName("sysop").getMemberRole());
        assertNull(dao.findMemberByName(Constants.ADMIN_ACCOUNT));
        assertEquals(1L, dao.countMembers());

        // Nobody else may give the MasterKey, also not under the name "admin".
        final MasterKeyRequest other = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        other.setSecret(bytes(NEW_MASTERKEY_SECRET));
        final MasterKeyResponse refused = bean.masterKey(other);
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), refused.getReturnCode());
        assertEquals("Invalid credentials.", refused.getReturnMessage());
        assertNull(dao.findMemberByName(Constants.ADMIN_ACCOUNT));

        // The one who became it may, again.
        final MasterKeyRequest again = prepareRequest(MasterKeyRequest.class, "sysop");
        again.setSecret(bytes(NEW_MASTERKEY_SECRET));
        assertEquals(ReturnCode.SUCCESS.getCode(), bean.masterKey(again).getReturnCode());
    }

    /**
     * Another account with the role of an administrator is not the Stone
     * Administrator, and may not give the MasterKey.
     */
    @Test
    void testUpdateMasterKeyAsOtherAdministrator() {
        final ManagementBean bean = prepareManagementBean();
        final net.haugr.eds.api.requests.ProcessMemberRequest create = prepareRequest(net.haugr.eds.api.requests.ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        create.setAction(net.haugr.eds.api.common.Action.CREATE);
        create.setNewAccountName("second admin");
        create.setNewCredential(credentialOf("second admin"));
        create.setMemberRole(net.haugr.eds.api.common.MemberRole.ADMIN);
        assertTrue(bean.processMember(create).isOk());

        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, "second admin");
        request.setSecret(bytes(NEW_MASTERKEY_SECRET));
        final MasterKeyResponse response = bean.masterKey(request);
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("Invalid credentials.", response.getReturnMessage());
    }

    @Test
    void testFirstSetupWithWeakSecret() {
        deleteAllMembers();
        deleteMasterKeyRecords();
        MasterKey.getInstance().lock();

        final ManagementBean bean = prepareManagementBean();
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSecret(bytes(Constants.ADMIN_ACCOUNT));

        final MasterKeyResponse response = bean.masterKey(request);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), response.getReturnCode());
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    // =========================================================================
    // Startup
    // =========================================================================

    /**
     * There is no fallback MasterKey: without a source, EDS stays locked.
     */
    @Test
    void testStartupWithoutSourceStaysLocked() {
        MasterKey.getInstance().lock();
        final Settings mySettings = newSettings();
        configure("");

        assertFalse(new MasterKeyManager(mySettings, entityManager).loadAtStartup());
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    @Test
    void testStartupWithUnreadableSourceStaysLocked() {
        MasterKey.getInstance().lock();
        final Settings mySettings = newSettings();
        configure("file://" + tempDir() + "not_existing_file.bin");

        assertFalse(new MasterKeyManager(mySettings, entityManager).loadAtStartup());
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    @Test
    void testStartupWithWrongSourceStaysLocked() throws IOException {
        MasterKey.getInstance().lock();
        final Settings mySettings = newSettings();
        configure(writeMasterKeyFile("wrong_master_key.bin", NEW_MASTERKEY_SECRET));

        assertFalse(new MasterKeyManager(mySettings, entityManager).loadAtStartup());
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    @Test
    void testStartupWithCorrectSource() throws IOException {
        MasterKey.getInstance().lock();
        final Settings mySettings = newSettings();
        configure(writeMasterKeyFile("test_master_key.bin", TEST_MASTERKEY_SECRET));

        assertTrue(new MasterKeyManager(mySettings, entityManager).loadAtStartup());
        assertTrue(MasterKey.getInstance().isUnlocked());
        assertEquals(1, MasterKey.getInstance().getVersion());
    }

    @Test
    void testStartupFirstSetup() throws IOException {
        deleteAllMembers();
        deleteMasterKeyRecords();
        MasterKey.getInstance().lock();
        final Settings mySettings = newSettings();
        configure(writeMasterKeyFile("new_master_key.bin", NEW_MASTERKEY_SECRET));

        assertTrue(new MasterKeyManager(mySettings, entityManager).loadAtStartup());
        final MasterKeyEntity stored = dao.findCurrentMasterKey();
        assertEquals(1, stored.getVersion());
        // The salt is random for each database, and the iterations are those of a real stretch.
        assertEquals(MasterKey.DEFAULT_ITERATIONS, stored.getKdfIterations());
        assertEquals(MasterKey.SALT_BYTES, java.util.Base64.getDecoder().decode(stored.getKdfSalt()).length);
    }

    /**
     * The salt and the iterations of the stretch are what the database names: with another salt, or a number of
     * iterations which isn't acceptable, the right source gives another key, or none, and EDS stays locked.
     */
    @Test
    void testStartupWithAStretchWhichIsNotTheStoredOneStaysLocked() throws IOException {
        final Settings mySettings = newSettings();
        configure(writeMasterKeyFile("test_master_key.bin", TEST_MASTERKEY_SECRET));
        final String salt = dao.findCurrentMasterKey().getKdfSalt();

        for (final Object[] altered : new Object[][] {
                { "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", TEST_KDF_ITERATIONS, "another salt" },
                { "not base64 !", TEST_KDF_ITERATIONS, "a salt which is not Base64" },
                { "AAAA", TEST_KDF_ITERATIONS, "a salt which is too short" },
                { salt, TEST_KDF_ITERATIONS + 1, "other iterations" },
                { salt, MasterKey.MIN_ITERATIONS - 1, "too few iterations" },
                { salt, MasterKey.MAX_ITERATIONS + 1, "too many iterations" } }) {
            MasterKey.getInstance().lock();
            storeStretch((String) altered[0], (Integer) altered[1]);

            assertFalse(new MasterKeyManager(mySettings, entityManager).loadAtStartup(), String.valueOf(altered[2]));
            assertFalse(MasterKey.getInstance().isUnlocked(), String.valueOf(altered[2]));
        }
        storeStretch(salt, TEST_KDF_ITERATIONS);

        assertTrue(new MasterKeyManager(mySettings, entityManager).loadAtStartup());
    }


    // =========================================================================
    // What an unauthenticated request may make a locked stone read
    // =========================================================================

    /**
     * A locked stone which has accounts can't check the passphrase before the secret is read, so a request
     * which names a URL reads none of its own choosing: it was fetched, at any address, by whoever knew the
     * name of the Stone Administrator. Fails without the fix, as the listener is then connected to.
     */
    @Test
    void testALockedStoneWithAccountsNeverReadsTheUrlOfARequest() throws IOException {
        MasterKey.getInstance().lock();
        MasterKey.setUnauthenticatedFailureMillis(0);
        final ManagementBean bean = prepareManagementBean();
        try (LocalListener listener = LocalListener.answering()) {
            configure("");
            for (final String url : List.of("https://127.0.0.1:" + listener.port() + "/secret", "https://localhost:" + listener.port() + "/secret",
                    "file://" + tempDir() + "any-file", "http://127.0.0.1:" + listener.port())) {
                final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
                request.setUrl(url);
                try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
                    final MasterKeyResponse response = bean.masterKey(request);
                    assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode(), url);
                    assertEquals("Invalid credentials.", response.getReturnMessage(), url);
                    assertThat(log.warnings()).singleElement().asString().contains("none is configured").doesNotContain("127.0.0.1");
                }
            }
            assertEquals(0, listener.accepted(), "The URL of an unauthenticated request is never fetched.");
        } finally {
            MasterKey.setUnauthenticatedFailureMillis(MasterKey.DEADLINE_MILLIS);
        }
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    /** The stone reads the source it is configured with, whatever the request names, and not again at once for another request. */
    @Test
    void testALockedStoneWithAccountsReadsItsOwnSourceAtMostOnceInAWhile() throws IOException {
        MasterKey.getInstance().lock();
        MasterKey.setUnauthenticatedFailureMillis(0);
        MasterKey.forgetUnauthenticatedRead();
        final ManagementBean bean = prepareManagementBean();
        try (LocalListener own = LocalListener.answering(); LocalListener named = LocalListener.answering()) {
            configure("https://127.0.0.1:" + own.port() + "/own");
            final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
            request.setUrl("https://127.0.0.1:" + named.port() + "/named");

            for (int i = 0; i < 3; i++) {
                final MasterKeyResponse response = bean.masterKey(request);
                assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode());
                assertEquals("Invalid credentials.", response.getReturnMessage());
            }
            assertEquals(1, own.accepted(), "its own source, and once: the next requests are refused without a read");
            assertEquals(0, named.accepted(), "the source the request names is not read");
        } finally {
            MasterKey.setUnauthenticatedFailureMillis(MasterKey.DEADLINE_MILLIS);
            MasterKey.forgetUnauthenticatedRead();
        }
    }

    /** The configured source unlocks the stone, as it does at startup, when the Stone Administrator's passphrase is right. */
    @Test
    void testALockedStoneIsUnlockedFromItsConfiguredSourceByTheStoneAdministrator() throws IOException {
        MasterKey.getInstance().lock();
        MasterKey.forgetUnauthenticatedRead();
        final ManagementBean bean = prepareManagementBean();
        try {
            configure(writeMasterKeyFile("configured_master_key.bin", TEST_MASTERKEY_SECRET));
            final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
            request.setUrl("file:///whatever-the-request-names");
            final MasterKeyResponse response = bean.masterKey(request);
            assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode(), response.getReturnMessage());
            assertTrue(MasterKey.getInstance().isUnlocked());
        } finally {
            MasterKey.forgetUnauthenticatedRead();
        }
    }

    /**
     * The claimer of a stone without accounts names the source: whatever fails, also a readable file whose secret is
     * too weak, is answered as a wrong secret, and not sooner than the floor, so neither the answer nor the time tells
     * of the address or the file. Fails without the change, as a weak file was answered as too weak, at once.
     */
    @Test
    void testAFailedSourceOfAClaimTakesAtLeastTheFloorWhateverTheFailure() throws IOException {
        deleteAllMembers();
        deleteMasterKeyRecords();
        MasterKey.getInstance().lock();
        MasterKey.setUnauthenticatedFailureMillis(400);
        final ManagementBean bean = prepareManagementBean();
        try (LocalListener closing = LocalListener.answering()) {
            // A loopback address, a file which isn't there, a directory, a file which is too weak to be a MasterKey.
            for (final String source : List.of("https://127.0.0.1:" + closing.port() + "/x", "file://" + tempDir() + "no-such-file-x8", "file://" + tempDir(),
                    writeMasterKeyFile("weak_claim_key.bin", "aaaa"))) {
                final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
                request.setUrl(source);
                final long started = System.nanoTime();
                final MasterKeyResponse response = bean.masterKey(request);
                final long millis = (System.nanoTime() - started) / 1_000_000;
                assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode(), source);
                assertEquals("Invalid credentials.", response.getReturnMessage(), source);
                assertTrue(millis >= 400, "'" + source + "' answered after " + millis + " ms");
            }
            assertEquals(0, closing.accepted());
        }
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    /**
     * A file which other users of the computer may read is no secret (a file of the system is the same on every computer of
     * its kind): the claim of a fresh stone doesn't take it as the source of its MasterKey, whatever it holds, and is answered
     * as a wrong secret. Fails without the change, as the stone only warned and set itself up with it.
     */
    @Test
    void testAFreshStoneIsNotSetUpFromAFileWhichOthersMayRead() throws IOException {
        assumeTrue(hasModes(), "The file system has no modes");
        deleteAllMembers();
        deleteMasterKeyRecords();
        MasterKey.getInstance().lock();
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setUrl(writeMasterKeyFile("public_master_key.bin", NEW_MASTERKEY_SECRET, "rw-r--r--"));

        final MasterKeyResponse response = prepareManagementBean().masterKey(request);

        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertFalse(MasterKey.getInstance().isUnlocked());
        assertNull(dao.findCurrentMasterKey());
        assertEquals(0L, dao.countMembers());
    }

    /** An unlocked stone confirms no source in a file which others may read either, also when it holds the MasterKey. */
    @Test
    void testAnUnlockedStoneConfirmsNoFileWhichOthersMayRead() throws IOException {
        assumeTrue(hasModes(), "The file system has no modes");
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setUrl(writeMasterKeyFile("group_master_key.bin", TEST_MASTERKEY_SECRET, "rw-r-----"));

        final MasterKeyResponse response = prepareManagementBean().masterKey(request);

        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals(MasterKeyManager.SOURCE_NOT_CONFIRMED, response.getReturnMessage());
        assertTrue(MasterKey.getInstance().isUnlocked());
    }

    /** A source of the claimer which holds a secret of the strength of a MasterKey sets the stone up, and is not stored. */
    @Test
    void testAFreshStoneIsSetUpFromTheSourceItsClaimerNames() throws IOException {
        deleteAllMembers();
        deleteMasterKeyRecords();
        MasterKey.getInstance().lock();
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setUrl(writeMasterKeyFile("claimed_master_key.bin", NEW_MASTERKEY_SECRET));

        final MasterKeyResponse response = prepareManagementBean().masterKey(request);
        assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertTrue(MasterKey.getInstance().isUnlocked());
        assertNotNull(dao.findMemberByName(Constants.ADMIN_ACCOUNT));
        assertNull(dao.findSettingByName(MasterKeyManager.STORED_SOURCE));
    }

    /**
     * The source a locked stone with accounts reads is the one it is configured with, so its failure depends on
     * nothing the request gave: it is answered at once, and holds no thread of the stone. Fails without the change, as
     * every such request waited for the floor.
     */
    @Test
    void testAFailedConfiguredSourceIsAnsweredAtOnce() {
        MasterKey.getInstance().lock();
        MasterKey.setUnauthenticatedFailureMillis(5_000);
        final ManagementBean bean = prepareManagementBean();
        for (final String source : List.of("file://" + tempDir() + "no-such-file-x9", "")) {
            configure(source);
            MasterKey.forgetUnauthenticatedRead();
            final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
            request.setUrl("file:///x");
            final long started = System.nanoTime();
            final MasterKeyResponse response = bean.masterKey(request);
            final long millis = (System.nanoTime() - started) / 1_000_000;
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode(), source);
            assertTrue(millis < 5_000, "'" + source + "' answered after " + millis + " ms");
        }
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    // =========================================================================
    // Who a locked stone is unlocked for
    // =========================================================================

    /**
     * A locked stone doesn't tell whose name is the Stone Administrator's: a request with another name is answered as
     * one with the Stone Administrator's name and a wrong passphrase, after the same work, whether the secret is wrong
     * or right. Fails without the change, as another name was answered at once that EDS is locked.
     */
    @Test
    void testALockedStoneDoesNotTellTheNameOfTheStoneAdministrator() {
        MasterKey.getInstance().lock();
        final ManagementBean bean = prepareManagementBean();

        for (final String secret : List.of(NEW_MASTERKEY_SECRET, TEST_MASTERKEY_SECRET)) {
            final MasterKeyRequest admin = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
            admin.setCredential(bytes("not the passphrase of the administrator"));
            admin.setSecret(bytes(secret));
            final long beforeAdmin = Crypto.passwordKeyDerivations();
            final MasterKeyResponse adminResponse = bean.masterKey(admin);
            final long forAdmin = Crypto.passwordKeyDerivations() - beforeAdmin;

            final MasterKeyRequest other = prepareRequest(MasterKeyRequest.class, "nobody of this stone");
            other.setSecret(bytes(secret));
            final long beforeOther = Crypto.passwordKeyDerivations();
            final MasterKeyResponse otherResponse = bean.masterKey(other);
            final long forOther = Crypto.passwordKeyDerivations() - beforeOther;

            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), adminResponse.getReturnCode(), secret);
            assertEquals(adminResponse.getReturnCode(), otherResponse.getReturnCode(), secret);
            assertEquals(adminResponse.getReturnMessage(), otherResponse.getReturnMessage(), secret);
            assertEquals(forAdmin, forOther, secret);
            assertFalse(MasterKey.getInstance().isUnlocked(), secret);
        }
    }

    /**
     * A wrong passphrase of the MasterKey request waits for its turn in the delay with no place to check passphrases
     * held, also on a locked stone, whose request runs inside such a place until it is answered, and the same for the
     * Stone Administrator and for any other name (the answer and its time tell nothing of the names). Fails without the
     * change, as the wait of a locked stone's request was inside the place.
     */
    @Test
    void testAWrongPassphraseOfTheMasterKeyRequestWaitsWithNoPlaceHeld() {
        for (final boolean locked : List.of(true, false)) {
            if (locked) {
                MasterKey.getInstance().lock();
            } else {
                installTestMasterKey();
            }
            final Settings mine = newSettings();
            mine.set(StandardSetting.AUTH_DELAY_FREE_ATTEMPTS, "0");
            mine.set(StandardSetting.AUTH_DELAY_BASE_MILLIS, "1000");
            mine.set(StandardSetting.AUTH_DELAY_MAX_MILLIS, "1500");
            mine.set(StandardSetting.AUTH_CONCURRENT_PASSPHRASES, "1");
            mine.set(StandardSetting.AUTH_PASSPHRASE_WAIT_MILLIS, "0");
            final List<Boolean> free = new java.util.ArrayList<>();
            final List<Long> slept = new java.util.ArrayList<>();
            final ManagementBean bean = new ManagementBean(entityManager, schemaManager, mine, null, null, new AuthLimitBean(entityManager, mine,
                    new LoginDelay(() -> 1_000_000_000L, nanos -> {
                        slept.add(nanos);
                        free.add(placeIsFreeForAnotherThread(mine));
                    })));

            for (final String account : List.of(Constants.ADMIN_ACCOUNT, "nobody of this stone")) {
                // The first is free; the second waits for the ceiling.
                for (int i = 0; i < 2; i++) {
                    final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, account);
                    request.setCredential(bytes("not the passphrase of " + account));
                    request.setSecret(bytes(TEST_MASTERKEY_SECRET));
                    assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), bean.masterKey(request).getReturnCode(), account);
                }
            }
            final long ceiling = java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(1500);
            assertEquals(List.of(ceiling, ceiling), slept, "locked: " + locked);
            assertEquals(List.of(true, true), free, "locked: " + locked);
            assertEquals(!locked, MasterKey.getInstance().isUnlocked());
        }
    }

    private static boolean placeIsFreeForAnotherThread(final Settings mine) {
        final java.util.concurrent.atomic.AtomicBoolean free = new java.util.concurrent.atomic.AtomicBoolean();
        onAnotherThread(() -> {
            try (var _ = new Crypto(mine).passphrasePlace()) {
                free.set(true);
            } catch (EDSException _) {
                free.set(false);
            }
        });
        return free.get();
    }

    /**
     * The key is not installed before the Stone Administrator is authenticated: while the passphrase is checked, every
     * other request finds the stone locked, with a wrong passphrase and with the right one. Fails without the change,
     * as the key was installed first, and the stone served others until the passphrase failed.
     */
    @Test
    void testNoOtherRequestIsServedWhileThePassphraseIsChecked() {
        for (final byte[] passphrase : List.of(bytes("not the passphrase of the administrator"), credentialOf(Constants.ADMIN_ACCOUNT))) {
            MasterKey.getInstance().lock();
            final List<Boolean> seen = new java.util.concurrent.CopyOnWriteArrayList<>();
            // The lock is on, so that the attempt is counted, before the passphrase is checked.
            settings.set(StandardSetting.AUTH_MAX_FAILED_ATTEMPTS, "100");
            final ManagementBean bean = beanWithAttempts(new AuthLimitBean(entityManager, settings) {
                @Override
                public boolean begin(final long memberId) {
                    seen.add(unlockedForAnotherThread());
                    return super.begin(memberId);
                }
            });
            final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
            request.setCredential(passphrase.clone());
            request.setSecret(bytes(TEST_MASTERKEY_SECRET));

            bean.masterKey(request);
            assertEquals(List.of(false), seen);
        }
        assertTrue(MasterKey.getInstance().isUnlocked(), "the right passphrase unlocks it, afterwards");
    }

    /**
     * A request which fails leaves the stone as it is: one which another request unlocked meanwhile stays unlocked.
     * Fails without the change, as the failed request locked the stone again.
     */
    @Test
    void testAFailedUnlockDoesNotLockAStoneWhichAnotherUnlocked() {
        MasterKey.getInstance().lock();
        // The lock is on, so that the attempt is counted, before the passphrase is checked.
        settings.set(StandardSetting.AUTH_MAX_FAILED_ATTEMPTS, "100");
        final ManagementBean bean = beanWithAttempts(new AuthLimitBean(entityManager, settings) {
            @Override
            public boolean begin(final long memberId) {
                // Another request unlocks the stone while this one's passphrase is checked.
                onAnotherThread(DatabaseSetup::installTestMasterKey);
                return super.begin(memberId);
            }
        });
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setCredential(bytes("not the passphrase of the administrator"));
        request.setSecret(bytes(TEST_MASTERKEY_SECRET));

        final MasterKeyResponse response = bean.masterKey(request);
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode());
        assertTrue(MasterKey.getInstance().isUnlocked());
    }

    /**
     * What a locked stone does for a request, the stretch of the secret and the read of a source, it does in a place
     * to check a passphrase, so requests which nobody authenticated can't take every processor or thread: when no
     * place is free, the request is answered as busy, before anything is read or stretched. Fails without the change,
     * as the secret was stretched outside of the places.
     */
    @Test
    void testALockedStoneStretchesASecretOnlyInAPlaceToCheckAPassphrase() throws InterruptedException {
        MasterKey.getInstance().lock();
        final Settings limited = newSettings();
        limited.set(StandardSetting.AUTH_CONCURRENT_PASSPHRASES, "1");
        limited.set(StandardSetting.AUTH_PASSPHRASE_WAIT_MILLIS, "0");
        final java.util.concurrent.CountDownLatch held = new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        final Thread holder = Thread.ofVirtual().start(() -> {
            try (var _ = new Crypto(limited).passphrasePlace()) {
                held.countDown();
                done.await();
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
            }
        });
        try {
            assertTrue(held.await(10, java.util.concurrent.TimeUnit.SECONDS));
            // Another secret: it is refused by its key check value, after the stretch, if the stretch is made.
            final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
            request.setSecret(bytes(NEW_MASTERKEY_SECRET));
            final MasterKeyResponse response = prepareManagementBean(limited).masterKey(request);
            assertEquals(ReturnCode.SERVICE_BUSY.getCode(), response.getReturnCode(), response.getReturnMessage());
            assertFalse(MasterKey.getInstance().isUnlocked());
        } finally {
            done.countDown();
            holder.join();
        }
    }

    private ManagementBean beanWithAttempts(final AuthLimitBean attempts) {
        // An unlock sets the memory of the stone from the rows: what the tests hold in memory only is put back, as the
        // bean of the fixture does.
        return new ManagementBean(entityManager, schemaManager, settings, null, null, attempts) {

            @Override
            public MasterKeyResponse masterKey(final MasterKeyRequest request) {
                return keepingTheMemory(settings, () -> super.masterKey(request));
            }
        };
    }

    private static boolean unlockedForAnotherThread() {
        final java.util.concurrent.atomic.AtomicBoolean unlocked = new java.util.concurrent.atomic.AtomicBoolean();
        onAnotherThread(() -> unlocked.set(MasterKey.getInstance().isUnlocked()));
        return unlocked.get();
    }

    private static void onAnotherThread(final Runnable action) {
        try {
            Thread.ofVirtual().start(action).join();
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * A stone without accounts reads the URL its claimer names, but not at a loopback or private address, unless
     * the operator allows it.
     */
    @Test
    void testAFreshLockedStoneReadsNoUrlAtAPrivateAddressUnlessAllowed() throws IOException {
        deleteAllMembers();
        deleteMasterKeyRecords();
        MasterKey.getInstance().lock();
        MasterKey.setUnauthenticatedFailureMillis(0);
        final ManagementBean bean = prepareManagementBean();
        try (LocalListener listener = LocalListener.answering()) {
            final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
            request.setUrl("https://127.0.0.1:" + listener.port() + "/secret");
            final MasterKeyResponse refused = bean.masterKey(request);
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), refused.getReturnCode());
            assertEquals("Invalid credentials.", refused.getReturnMessage());
            assertEquals(0, listener.accepted(), "no connection to a loopback address");

            System.setProperty(MasterKeyManager.PRIVATE_SOURCES_PROPERTY, "true");
            try {
                final MasterKeyResponse allowed = bean.masterKey(request);
                assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), allowed.getReturnCode(), "the listener gives no secret");
                assertEquals(1, listener.accepted(), "allowed by the operator, it is read");
            } finally {
                System.clearProperty(MasterKeyManager.PRIVATE_SOURCES_PROPERTY);
            }
        } finally {
            MasterKey.setUnauthenticatedFailureMillis(MasterKey.DEADLINE_MILLIS);
        }
    }

    // =========================================================================
    // Internal helper methods
    // =========================================================================

    private void storeStretch(final String salt, final int iterations) {
        entityManager.createNativeQuery("UPDATE eds_masterkey SET kdf_salt = ?1, kdf_iterations = ?2")
                .setParameter(1, salt).setParameter(2, iterations).executeUpdate();
        entityManager.clear();
    }

    private static byte[] bytes(final String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static String tempDir() {
        return System.getProperty("java.io.tmpdir") + File.separator;
    }

    // The paths are the test's own resources and temporary files.
    @SuppressWarnings("findsecbugs:PATH_TRAVERSAL_IN")
    private static String writeMasterKeyFile(final String name, final String secret) throws IOException {
        return writeMasterKeyFile(name, secret, "rw-------");
    }

    /** A source file of the given mode, where the file system has modes. */
    // The paths are the test's own temporary files.
    @SuppressWarnings("findsecbugs:PATH_TRAVERSAL_IN")
    private static String writeMasterKeyFile(final String name, final String secret, final String mode) throws IOException {
        final Path path = Paths.get(tempDir() + name);
        Files.writeString(path, secret, StandardCharsets.UTF_8);
        if (hasModes()) {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(mode));
        }
        return "file://" + path;
    }

    private static boolean hasModes() {
        return FileSystems.getDefault().supportedFileAttributeViews().contains("posix");
    }

    private void deleteNonAdminMembers() {
        final List<MemberEntity> members = dao.findAllAscending(MemberEntity.class, "id");
        for (final MemberEntity member : members) {
            if (!Constants.ADMIN_ACCOUNT.equals(member.getName())) {
                dao.delete(member);
            }
        }
    }

    private void deleteAllMembers() {
        for (final MemberEntity member : dao.findAllAscending(MemberEntity.class, "id")) {
            dao.delete(member);
        }
        deleteCircles(entityManager);
    }

    private byte[] storedData(final String dataId) {
        // What is in the database, part by part, whatever the EntityManager holds.
        final java.io.ByteArrayOutputStream stored = new java.io.ByteArrayOutputStream();
        final java.util.List<?> parts = entityManager.createNativeQuery("SELECT p.part FROM eds_data_parts p JOIN eds_data d ON d.id = p.data_id " +
                        "JOIN eds_metadata m ON m.id = d.metadata_id WHERE m.external_id = :id ORDER BY p.part_offset")
                .setParameter("id", dataId)
                .getResultList();
        for (final Object part : parts) {
            stored.writeBytes((byte[]) part);
        }
        return stored.toByteArray();
    }

    private String firstTrusteeKey() {
        return (String) entityManager.createQuery("select t.circleKey from TrusteeEntity t order by t.id")
                .setMaxResults(1)
                .getSingleResult();
    }

    private void deleteMasterKeyRecords() {
        entityManager.createQuery("delete from MasterKeyEntity").executeUpdate();
        // A database without a MasterKey has no settings stored either: those of the test data are sealed with the key of
        // the test, and a first setup checks the rows which are there with its own key before it sets the memory from them.
        entityManager.createQuery("delete from SettingEntity").executeUpdate();
    }
}
