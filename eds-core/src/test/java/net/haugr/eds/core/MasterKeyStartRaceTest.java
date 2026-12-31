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
import jakarta.persistence.PersistenceException;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.FetchMemberRequest;
import net.haugr.eds.api.requests.MasterKeyRequest;
import net.haugr.eds.api.responses.MasterKeyResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.managers.MasterKeyManager;
import net.haugr.eds.core.model.RowResealer;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.fakes.FakeTransactionRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * <p>The start of the stone loads its key while a request may unlock the
 * stone, or may have done so already. The start serves nothing before it
 * has checked its settings, takes out the key which it installed itself if
 * it could not, and leaves the key and the settings of a request alone,
 * unless that key is another one.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeyStartRaceTest extends DatabaseSetup {

    private static final String LIMIT = StandardSetting.AUTH_MAX_FAILED_ATTEMPTS.getKey();
    /** What the unlock by request checked; the rows of the test data have another value. */
    private static final String CHECKED = "7";
    private static final String VERSIONS = "masterkey.findAllByVersion";
    /** The first read of a setting by its name at a start is the one of the manifest, for its lock. */
    private static final String SETTINGS = "setting.findByName";
    private static final byte[] NEXT = "The next MasterKey of the start race".getBytes(StandardCharsets.UTF_8);

    private final MasterKey masterKey = MasterKey.getInstance();
    private final Settings mine = Settings.independent();

    @TempDir
    Path directory;

    @BeforeEach
    void withASource() throws IOException {
        final Path file = directory.resolve("masterkey.txt");
        Files.writeString(file, TEST_MASTERKEY_SECRET, StandardCharsets.UTF_8);
        System.setProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY, "file://" + file);
        masterKey.lock();
    }

    @AfterEach
    void withoutASource() {
        System.clearProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY);
        System.clearProperty(RowResealer.PROPERTY);
        installTestMasterKey();
    }

    /** What an unlock by request leaves, made on another thread: its key, the next secret beside it, and the settings it checked. */
    private void unlocked(final Runnable install) {
        CompletableFuture.runAsync(() -> {
            mine.set(LIMIT, CHECKED);
            install.run();
            masterKey.setNextSecret(NEXT);
        }).join();
    }

    private static void installOther(final int version) {
        MasterKey.getInstance().install(deriveTestKey(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8)), version);
    }

    /** The EntityManager of the test, which runs the action before each query with this name is made. */
    private EntityManager before(final String query, final Runnable action) {
        return (EntityManager) Proxy.newProxyInstance(MasterKeyStartRaceTest.class.getClassLoader(), new Class<?>[]{EntityManager.class}, (_, method, args) -> {
            if ("createNamedQuery".equals(method.getName()) && query.equals(args[0])) {
                action.run();
            }
            try {
                return method.invoke(entityManager, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
    }

    private ManagementBean bean(final EntityManager database) {
        return new ManagementBean(database, schemaManager, mine, null, null);
    }

    private static void lose() {
        throw new PersistenceException("The connection was lost.");
    }

    private void loseItOnceUnlocked() {
        if (masterKey.isUnlocked()) {
            lose();
        }
    }

    private void assertKept() {
        assertTrue(masterKey.isUnlocked());
        assertTrue(mine.isReady());
        assertEquals(CHECKED, mine.get(LIMIT));
        assertTrue(masterKey.hasNextSecret());
    }

    /** Before the settings are read nothing is wrong with them: the stone is locked, and a request can unlock it and find it ready. */
    @Test
    void testAConnectionWhichIsLostAfterTheKeyLeavesTheStoneLocked() {
        final ManagementBean bean = bean(before(VERSIONS, this::loseItOnceUnlocked));

        assertThrows(PersistenceException.class, bean::loadMasterKey);

        assertFalse(masterKey.isUnlocked());
        assertTrue(mine.isReady());
    }

    /** The key is there, the settings are not checked yet: every request is refused, the MasterKey request too, which could write for the account. */
    @Test
    void testTheStoneServesNothingBeforeItsSettingsAreChecked() {
        final List<String> seen = new ArrayList<>();
        final MasterKeyRequest unlock = unlock();

        assertTrue(bean(before(SETTINGS, () -> {
            if (seen.isEmpty()) {
                seen.add("unlocked: " + masterKey.isUnlocked() + ", ready: " + mine.isReady());
                seen.add(String.valueOf(bean(entityManager).fetchMembers(prepareRequest(FetchMemberRequest.class, Constants.ADMIN_ACCOUNT)).getReturnCode()));
                seen.add(String.valueOf(bean(entityManager).masterKey(unlock).getReturnCode()));
            }
        })).loadMasterKey());

        final String notReady = String.valueOf(ReturnCode.DATABASE_ERROR.getCode());
        assertEquals(List.of("unlocked: true, ready: false", notReady, notReady), seen);
        assertTrue(mine.isReady());
        assertTrue(bean(entityManager).fetchMembers(prepareRequest(FetchMemberRequest.class, Constants.ADMIN_ACCOUNT)).isOk());
    }

    /** A request gives the stone the same key while the start reads the table: its key, its next secret and its settings stay. */
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void testTheStartLeavesTheUnlockOfARequestWithTheSameKey(final boolean lost) {
        final List<Integer> reads = new ArrayList<>();
        final ManagementBean bean = bean(before(VERSIONS, () -> {
            reads.add(reads.size());
            if (reads.size() == 1) {
                unlocked(DatabaseSetup::installTestMasterKey);
            } else if (lost) {
                lose();
            }
        }));

        if (lost) {
            assertThrows(PersistenceException.class, bean::loadMasterKey);
        } else {
            assertTrue(bean.loadMasterKey());
        }

        assertKept();
    }

    /** The stone locked itself during the load, and a request gave it the same key again: that one is not the start's to take out. */
    @Test
    void testAStartWhichFailsTakesOutOnlyTheKeyItInstalled() {
        final ManagementBean bean = bean(before(SETTINGS, () -> {
            masterKey.lock();
            unlocked(DatabaseSetup::installTestMasterKey);
            lose();
        }));

        assertThrows(PersistenceException.class, bean::loadMasterKey);

        assertKept();
    }

    @Test
    void testAStartWhichCannotReadItsSourceLeavesAnUnlockedStoneUnlocked() {
        System.setProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY, "file://" + directory.resolve("missing.txt"));
        unlocked(DatabaseSetup::installTestMasterKey);

        assertFalse(bean(entityManager).loadMasterKey());

        assertKept();
    }

    /** A request with the same key is answered while the start still checks its settings: what it was told holds, whatever comes of the start. */
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void testAnUnlockWhichWasAnsweredDuringTheStartStands(final boolean lost) {
        final CountDownLatch installed = new CountDownLatch(1);
        final CountDownLatch answered = new CountDownLatch(1);
        final List<CompletableFuture<Boolean>> starts = new ArrayList<>();
        final ManagementBean starting = bean(before(SETTINGS, () -> {
            installed.countDown();
            await(answered);
            if (lost) {
                lose();
            }
        }));
        mine.set(LIMIT, CHECKED);

        final MasterKeyResponse response = bean(before(VERSIONS, () -> {
            if (starts.isEmpty()) {
                starts.add(CompletableFuture.supplyAsync(starting::loadMasterKey));
                await(installed);
            }
        })).masterKey(unlock());
        final String checked = mine.get(LIMIT);
        final boolean served = mine.isReady();
        answered.countDown();
        final boolean loaded = starts.getFirst().exceptionally(_ -> false).join();

        assertTrue(response.isOk(), response.getReturnMessage());
        assertEquals("0", checked, "the settings which the request checked");
        assertFalse(served, "the start is at work");
        assertEquals(!lost, loaded);
        assertTrue(masterKey.isUnlocked());
        assertTrue(mine.isReady());
        assertEquals("0", mine.get(LIMIT));
    }

    /** The settings failed for a request which came before the start; the start seals them anew, so the stone is ready. */
    @Test
    void testAStartWhichChecksTheSettingsMakesTheStoneReadyAgain() {
        System.setProperty(RowResealer.PROPERTY, "true");
        assertEquals(1, entityManager.createNativeQuery("UPDATE eds_settings SET setting = '999' WHERE name = ?1").setParameter(1, LIMIT).executeUpdate());
        entityManager.clear();
        final FakeTransactionRegistry registry = new FakeTransactionRegistry();
        final List<Integer> codes = new ArrayList<>();
        registry.begin();

        final boolean loaded = new ManagementBean(before(VERSIONS, () -> {
            if (codes.isEmpty()) {
                codes.add(0);
                codes.set(0, bean(entityManager).masterKey(unlock()).getReturnCode());
            }
        }), mine, registry).loadMasterKey();
        assertFalse(mine.isReady(), "not before the commit");
        registry.commit();

        assertEquals(List.of(ReturnCode.INTEGRITY_ERROR.getCode()), codes);
        assertTrue(loaded);
        assertTrue(masterKey.isUnlocked());
        assertEquals("999", mine.get(LIMIT));
        assertTrue(mine.isReady());
    }

    private static MasterKeyRequest unlock() {
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSecret(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));

        return request;
    }

    private static void await(final CountDownLatch latch) {
        try {
            assertTrue(latch.await(30, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** The table names the start's key: whoever unlocked the stone with another one does not keep it, whatever its version. */
    @ParameterizedTest
    @ValueSource(ints = { 1, 5 })
    void testTheStartReplacesAnotherKeyAndItsSettings(final int version) {
        unlocked(() -> installOther(version));

        try (LogCapture log = LogCapture.of(MasterKey.class)) {
            assertTrue(bean(entityManager).loadMasterKey());
            assertTrue(log.warnings().stream().anyMatch(line -> line.contains("is replaced by the version 1 of its source")), log.warnings().toString());
        }

        assertEquals(List.of(1), masterKey.loadedVersions());
        assertEquals(deriveTestKey(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8)).kcv(), masterKey.getKcv());
        assertEquals("0", mine.get(LIMIT));
        assertFalse(masterKey.hasNextSecret());
        assertTrue(mine.isReady());
    }

    /** The seals which the start made anew are rolled back: its key goes, but not that of a request. */
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void testAStartWhichSealedAnewAndDoesNotCommitTakesItsKeyOut(final boolean ofARequest) {
        final FakeTransactionRegistry registry = new FakeTransactionRegistry();
        System.setProperty(RowResealer.PROPERTY, "true");
        if (ofARequest) {
            unlocked(DatabaseSetup::installTestMasterKey);
        }
        registry.begin();
        assertTrue(new ManagementBean(entityManager, mine, registry).loadMasterKey());
        assertTrue(masterKey.isUnlocked());

        try (LogCapture log = LogCapture.of(ManagementBean.class)) {
            registry.rollback();
            assertTrue(log.warnings().stream().anyMatch(line -> line.contains("was not committed")), log.warnings().toString());
        }

        assertEquals(ofARequest, masterKey.isUnlocked());
        assertTrue(mine.isReady());
    }
}
