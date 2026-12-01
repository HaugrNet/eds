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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.FetchDataResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.FetchMemberRequest;
import net.haugr.eds.api.requests.MasterKeyRequest;
import net.haugr.eds.api.responses.FetchMemberResponse;
import net.haugr.eds.api.responses.MasterKeyResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.managers.MasterKeyManager;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.SettingsSeal;
import net.haugr.eds.core.peers.SettingsSharing;
import net.haugr.eds.core.model.entities.MasterKeyEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.SettingEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>Tests for the MasterKey lifecycle (PLAN.md, Crypto §1 and phase C2): loading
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
        SettingsSharing.install(null);
        MasterKey.setUnauthenticatedFailureMillis(MasterKey.DEADLINE_MILLIS);
        MasterKey.forgetUnauthenticatedRead();
    }

    // =========================================================================
    // Request validation
    // =========================================================================

    @Test
    void testUpdateMasterKeyWithNullRequest() {
        final ManagementBean bean = prepareManagementBean();

        // Null is passed on purpose, to check how it is refused.
        @SuppressWarnings("findbugs:NP_NULL_PARAM_DEREF_ALL_TARGETS_DANGEROUS")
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
     * The MasterKey is never changed: an unlocked stone refuses another secret,
     * and nothing is wrapped anew, so the version, the key check value and the
     * accounts stay as they were.
     */
    @Test
    void testADifferentSecretOnAnUnlockedStoneIsRefused() {
        deleteNonAdminMembers();
        final String kcvBefore = MasterKey.getInstance().getKcv();
        final String saltBefore = dao.findMemberByName(Constants.ADMIN_ACCOUNT).getSalt();
        final String urlBefore = currentMasterKeyUrl();

        final ManagementBean bean = prepareManagementBean();
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSecret(bytes(NEW_MASTERKEY_SECRET));

        final MasterKeyResponse response = bean.masterKey(request);
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode());
        assertEquals("The secret is not the MasterKey of this EDS, and the MasterKey can't be changed.", response.getReturnMessage());

        assertEquals(1, MasterKey.getInstance().getVersion());
        assertEquals(kcvBefore, MasterKey.getInstance().getKcv());
        final MasterKeyEntity stored = dao.findCurrentMasterKey();
        assertEquals(1, stored.getVersion());
        assertEquals(kcvBefore, stored.getKcv());
        assertEquals(saltBefore, dao.findMemberByName(Constants.ADMIN_ACCOUNT).getSalt());
        assertEquals(urlBefore, currentMasterKeyUrl());

        final FetchMemberResponse fetched = bean.fetchMembers(prepareRequest(FetchMemberRequest.class, Constants.ADMIN_ACCOUNT));
        assertTrue(fetched.isOk(), fetched.getReturnMessage());
    }

    /**
     * The stored URL is shared by all stones of the database: a request with a
     * secret doesn't blank it, and tells nobody, as nothing changed.
     */
    @Test
    void testASecretLeavesTheStoredUrlAsItWas() {
        final String stored = "file:///run/secrets/eds-masterkey";
        final SettingEntity entity = dao.findSettingByKey(StandardSetting.MASTERKEY_URL);
        final SettingEntity setting = (entity != null) ? entity : new SettingEntity();
        setting.setName(StandardSetting.MASTERKEY_URL.getKey());
        setting.setSetting(stored);
        dao.save(setting);
        SettingsSeal.renew(dao);
        // Written while the key is there: the seals are made at the flush.
        entityManager.flush();
        settings.set(StandardSetting.MASTERKEY_URL, stored);
        MasterKey.getInstance().lock();
        final AtomicInteger told = new AtomicInteger();
        SettingsSharing.install(told::incrementAndGet);

        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSecret(bytes(TEST_MASTERKEY_SECRET));
        final MasterKeyResponse response = prepareManagementBean().masterKey(request);

        assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode());
        assertEquals(stored, currentMasterKeyUrl());
        assertEquals(stored, settings.getMasterKeyURL());
        assertEquals(0, told.get());
    }

    /**
     * A URL which is stored is set in the memory of the stone too, and the
     * other stones are told to read the settings again.
     */
    @Test
    void testAStoredUrlIsSetInMemoryAndToldToTheOtherStones() throws IOException {
        final String url = writeMasterKeyFile("shared_master_key.bin", TEST_MASTERKEY_SECRET);
        final AtomicInteger told = new AtomicInteger();
        SettingsSharing.install(told::incrementAndGet);

        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setUrl(url);
        final MasterKeyResponse response = prepareManagementBean().masterKey(request);

        assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode());
        assertEquals(url, currentMasterKeyUrl());
        assertEquals(url, settings.getMasterKeyURL());
        assertEquals(1, told.get());

        // The same URL again changes nothing, and tells nobody.
        assertEquals(ReturnCode.SUCCESS.getCode(), prepareManagementBean().masterKey(request).getReturnCode());
        assertEquals(1, told.get());
    }

    // The paths are the test's own resources and temporary files.
    @SuppressWarnings("findsecbugs:PATH_TRAVERSAL_IN")
    @Test
    void testADifferentSecretFromAUrlIsRefusedAndTheUrlIsNotKept() throws IOException {
        deleteNonAdminMembers();
        final String before = currentMasterKeyUrl();
        final String path = tempDir() + "secret_master_key.bin";
        Files.write(Paths.get(path), generateData(8192));

        final ManagementBean bean = prepareManagementBean();
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setUrl("file://" + path);

        final MasterKeyResponse response = bean.masterKey(request);
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), response.getReturnCode());
        assertEquals(before, currentMasterKeyUrl());
        assertEquals(1, MasterKey.getInstance().getVersion());
    }

    @Test
    void testUpdateMasterKeyWithUnreachableURL() {
        final String path = tempDir() + "not_existing_file.bin";
        final ManagementBean bean = prepareManagementBean();
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setUrl("file://" + path);

        final MasterKeyResponse response = bean.masterKey(request);
        assertEquals(ReturnCode.NETWORK_ERROR.getCode(), response.getReturnCode());
        // A fixed message, without the URL.
        assertEquals("The MasterKey source could not be read (not a regular file).", response.getReturnMessage());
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
            final String configured = settings.getMasterKeyURL();
            settings.set(StandardSetting.MASTERKEY_URL.getKey(), url);
            MasterKey.forgetUnauthenticatedRead();
            try {
                final MasterKeyResponse response = bean.masterKey(request);
                assertEquals(ReturnCode.NETWORK_ERROR.getCode(), response.getReturnCode());
                assertEquals(MasterKey.SOURCES_BUSY, response.getReturnMessage());
            } finally {
                settings.set(StandardSetting.MASTERKEY_URL.getKey(), configured);
            }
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
        final String configured = settings.getMasterKeyURL();
        settings.set(StandardSetting.MASTERKEY_URL.getKey(), url);
        MasterKey.forgetUnauthenticatedRead();

        try (LogCapture log = LogCapture.of(MasterKeyManager.class)) {
            final MasterKeyResponse response = bean.masterKey(request);
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode(), url);
            assertEquals("Invalid credentials.", response.getReturnMessage(), url);
            assertThat(log.warnings()).singleElement().asString()
                    .startsWith("The MasterKey request's source could not be read while EDS is locked: The MasterKey source ")
                    .doesNotContain("no-such-file-x7").doesNotContain("s3cr3t").doesNotContain("127.0.0.1");
        } finally {
            settings.set(StandardSetting.MASTERKEY_URL.getKey(), configured);
        }
        assertFalse(MasterKey.getInstance().isUnlocked(), url);
    }

    // The paths are the test's own resources and temporary files.
    @SuppressWarnings("findsecbugs:PATH_TRAVERSAL_IN")
    @Test
    void testUpdateMasterKeyUrlWithWrongCredentialsKeepsSetting() throws IOException {
        final String before = currentMasterKeyUrl();
        final String path = tempDir() + "unauthenticated_master_key.bin";
        Files.write(Paths.get(path), generateData(8192));

        final ManagementBean bean = prepareManagementBean();
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setCredential(bytes("root"));
        request.setUrl("file://" + path);

        final MasterKeyResponse response = bean.masterKey(request);
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("Invalid credentials.", response.getReturnMessage());
        assertEquals(before, currentMasterKeyUrl());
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
        mySettings.set(StandardSetting.MASTERKEY_URL.getKey(), "");

        assertFalse(new MasterKeyManager(mySettings, entityManager).loadAtStartup());
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    @Test
    void testStartupWithUnreadableSourceStaysLocked() {
        MasterKey.getInstance().lock();
        final Settings mySettings = newSettings();
        mySettings.set(StandardSetting.MASTERKEY_URL.getKey(), "file://" + tempDir() + "not_existing_file.bin");

        assertFalse(new MasterKeyManager(mySettings, entityManager).loadAtStartup());
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    @Test
    void testStartupWithWrongSourceStaysLocked() throws IOException {
        MasterKey.getInstance().lock();
        final Settings mySettings = newSettings();
        mySettings.set(StandardSetting.MASTERKEY_URL.getKey(), writeMasterKeyFile("wrong_master_key.bin", NEW_MASTERKEY_SECRET));

        assertFalse(new MasterKeyManager(mySettings, entityManager).loadAtStartup());
        assertFalse(MasterKey.getInstance().isUnlocked());
    }

    @Test
    void testStartupWithCorrectSource() throws IOException {
        MasterKey.getInstance().lock();
        final Settings mySettings = newSettings();
        mySettings.set(StandardSetting.MASTERKEY_URL.getKey(), writeMasterKeyFile("test_master_key.bin", TEST_MASTERKEY_SECRET));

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
        mySettings.set(StandardSetting.MASTERKEY_URL.getKey(), writeMasterKeyFile("new_master_key.bin", NEW_MASTERKEY_SECRET));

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
        mySettings.set(StandardSetting.MASTERKEY_URL.getKey(), writeMasterKeyFile("test_master_key.bin", TEST_MASTERKEY_SECRET));
        final String salt = dao.findCurrentMasterKey().getKdfSalt();

        for (final Object[] altered : new Object[][] {
                { "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", TEST_KDF_ITERATIONS, "another salt" },
                { "not base64 !", TEST_KDF_ITERATIONS, "a salt which is not Base64" },
                { "AAAA", TEST_KDF_ITERATIONS, "a salt which is too short" },
                { salt, TEST_KDF_ITERATIONS + 1, "other iterations" },
                { salt, MasterKey.MIN_ITERATIONS - 1, "too few iterations" } }) {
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
        final String configured = settings.getMasterKeyURL();
        try (LocalListener listener = LocalListener.answering()) {
            settings.set(StandardSetting.MASTERKEY_URL.getKey(), "");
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
            settings.set(StandardSetting.MASTERKEY_URL.getKey(), configured);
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
        final String configured = settings.getMasterKeyURL();
        try (LocalListener own = LocalListener.answering(); LocalListener named = LocalListener.answering()) {
            settings.set(StandardSetting.MASTERKEY_URL.getKey(), "https://127.0.0.1:" + own.port() + "/own");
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
            settings.set(StandardSetting.MASTERKEY_URL.getKey(), configured);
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
        final String configured = settings.getMasterKeyURL();
        try {
            settings.set(StandardSetting.MASTERKEY_URL.getKey(), writeMasterKeyFile("configured_master_key.bin", TEST_MASTERKEY_SECRET));
            final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
            request.setUrl("file:///whatever-the-request-names");
            final MasterKeyResponse response = bean.masterKey(request);
            assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode(), response.getReturnMessage());
            assertTrue(MasterKey.getInstance().isUnlocked());
        } finally {
            settings.set(StandardSetting.MASTERKEY_URL.getKey(), configured);
            MasterKey.forgetUnauthenticatedRead();
        }
    }

    /** Whatever fails is answered as a wrong secret, and not sooner than the floor, so the time tells nothing of the address or file. */
    @Test
    void testAFailedReadWhileLockedTakesAtLeastTheFloorWhateverTheFailure() throws IOException {
        MasterKey.getInstance().lock();
        MasterKey.setUnauthenticatedFailureMillis(400);
        final ManagementBean bean = prepareManagementBean();
        final String configured = settings.getMasterKeyURL();
        try (LocalListener closing = LocalListener.answering()) {
            // A closed port, a file which isn't there, a listener which closes at once, nothing configured.
            for (final String source : List.of("https://127.0.0.1:1/x", "file://" + tempDir() + "no-such-file-x8", "https://127.0.0.1:" + closing.port() + "/x", "")) {
                settings.set(StandardSetting.MASTERKEY_URL.getKey(), source);
                MasterKey.forgetUnauthenticatedRead();
                final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
                request.setUrl("file:///x");
                final long started = System.nanoTime();
                final MasterKeyResponse response = bean.masterKey(request);
                final long millis = (System.nanoTime() - started) / 1_000_000;
                assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode());
                assertTrue(millis >= 400, "'" + source + "' answered after " + millis + " ms");
            }
        } finally {
            settings.set(StandardSetting.MASTERKEY_URL.getKey(), configured);
            MasterKey.setUnauthenticatedFailureMillis(MasterKey.DEADLINE_MILLIS);
            MasterKey.forgetUnauthenticatedRead();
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
        final String path = tempDir() + name;
        Files.writeString(Paths.get(path), secret, StandardCharsets.UTF_8);
        return "file://" + path;
    }

    private String currentMasterKeyUrl() {
        final SettingEntity entity = dao.findSettingByKey(StandardSetting.MASTERKEY_URL);
        return (entity != null) ? entity.getSetting() : null;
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
    }
}
