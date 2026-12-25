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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.sql.DataSource;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.MasterKeyRequest;
import net.haugr.eds.api.requests.MasterKeyRotationRequest;
import net.haugr.eds.api.responses.MasterKeyResponse;
import net.haugr.eds.api.responses.MasterKeyRotationResponse;
import net.haugr.eds.core.enums.MasterKeyState;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.jce.MemberKeyPair;
import net.haugr.eds.core.jce.SecretEDSKey;
import net.haugr.eds.core.managers.MasterKeyManager;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.SettingsSeal;
import net.haugr.eds.core.model.SchemaManager;
import net.haugr.eds.core.model.StoreTestDatabases;
import net.haugr.eds.core.model.entities.MasterKeyEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.RowSealListener;
import net.haugr.eds.core.model.entities.SettingEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.Seals;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * <p>On PostgreSQL ({@code lockSetup} is PostgreSQL only): a request which gives the next key while
 * the request which starts the replacement waits for the lock of the setup. The start has read the key the stone
 * holds before it waits (as {@code MasterKeyRotationManager} does), so the stone must never take a different key
 * meanwhile: the same key is a success, another one is refused, and the row {@code NEXT} which the start then writes
 * is made from the key which is held. And what the wait of a start lets happen: a stone which gets another key
 * meanwhile takes no key of the start beside it, nor the start one of theirs. It runs only with a PostgreSQL test database ({@link StoreTestDatabases}).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PostgresMasterKeyNextSecretTest extends DatabaseSetup {

    private static final long WAIT_SECONDS = 30;
    private static final String CURRENT = TEST_MASTERKEY_SECRET;
    private static final String FIRST = NEW_MASTERKEY_SECRET;
    private static final String SECOND = passphraseOf("Another Next MasterKey");
    private static final String THIRD = passphraseOf("One More Next MasterKey");

    @AfterEach
    void alone() {
        MasterKey.getInstance().setNextSecret(null);
        MasterKey.getInstance().lock();
        System.clearProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY);
        System.clearProperty(MasterKeyManager.NEXT_URL_PROPERTY);
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static MasterKeyResponse give(final EntityManager em, final DataSource database, final String secret,
                                          final String next) {
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, Constants.ADMIN_ACCOUNT);
        request.setSecret(bytes(secret));
        request.setNextSecret(bytes(next));
        em.getTransaction().begin();
        try {
            return keepingTheMemory(Settings.getInstance(),
                    () -> new ManagementBean(em, new SchemaManager(database), Settings.getInstance(), null, null)
                            .masterKey(request));
        } finally {
            em.getTransaction().commit();
        }
    }

    /** What a test does with the PostgreSQL database. */
    @FunctionalInterface
    private interface Work {
        void run(EntityManagerFactory factory, DataSource database, EntityManager one, EntityManager holder)
                throws Exception;
    }

    /** Runs the work on a fresh schema, whose rows are sealed with the key of the test, as a stone which has run for a while has them. */
    private static void onPostgresql(final Work work) throws Exception {
        final String url = StoreTestDatabases.postgresqlUrl("eds_next_secret");
        assumeTrue(url != null, "No PostgreSQL test database configured");
        final DataSource database = StoreTestDatabases.postgresql(url);
        StoreTestDatabases.freshSchema(database);
        installTestMasterKey();
        final Properties login = Objects.requireNonNull(org.postgresql.Driver.parseURL(url, null),
                "The URL of the PostgreSQL test database can't be parsed.");
        try (EntityManagerFactory factory = Persistence.createEntityManagerFactory("net.haugr.jpa", Map.of(
                "jakarta.persistence.jdbc.driver", "org.postgresql.Driver",
                "jakarta.persistence.jdbc.url", url,
                "jakarta.persistence.jdbc.user", login.getProperty("user"),
                "jakarta.persistence.jdbc.password", login.getProperty("password")));
             EntityManager one = factory.createEntityManager();
             EntityManager holder = factory.createEntityManager()) {
            one.getTransaction().begin();
            Seals.resealAll(one);
            one.getTransaction().commit();
            work.run(factory, database, one, holder);
        }
    }

    @Test
    void testAKeyGivenWhileTheReplacementStartsWaitsIsTheOneTheRowIsMadeFrom() throws Exception {
        onPostgresql((factory, database, one, holder) -> {
            assertEquals(ReturnCode.SUCCESS.getCode(), give(one, database, CURRENT, FIRST).getReturnCode());

            // Another stone holds the setup, so the start of the replacement waits after it has read the key it holds.
            holder.getTransaction().begin();
            new CommonDao(holder).lockSetup();
            final CompletableFuture<MasterKeyRotationResponse> start =
                    CompletableFuture.supplyAsync(() -> startTheReplacement(factory, database));
            assertThrows(TimeoutException.class, () -> start.get(1500, TimeUnit.MILLISECONDS),
                    "the start waits for the setup");

            // Meanwhile the same key is a success, and another is refused: the stone holds one, and keeps it.
            try (EntityManager same = factory.createEntityManager();
                 EntityManager other = factory.createEntityManager()) {
                assertEquals(ReturnCode.SUCCESS.getCode(), give(same, database, CURRENT, FIRST).getReturnCode());
                assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(),
                        give(other, database, CURRENT, SECOND).getReturnCode());
            }
            assertArrayEquals(bytes(FIRST), MasterKey.getInstance().getNextSecret(MasterKey.getInstance().getKcv()));

            holder.getTransaction().rollback();
            final MasterKeyRotationResponse started = start.get(WAIT_SECONDS, TimeUnit.SECONDS);
            assertTrue(started.isOk(), started.getReturnMessage());

            // The row NEXT is made from the key which is held.
            final MasterKeyEntity next = new CommonDao(one).findNextMasterKey();
            assertNotNull(next);
            assertEquals(2, next.getVersion());
            final MasterKey.Material expected = MasterKey.derive(bytes(FIRST),
                    Base64.getDecoder().decode(next.getKdfSalt()), next.getKdfIterations());
            assertEquals(expected.kcv(), next.getKcv());
        });
    }

    /**
     * The start of a replacement waits for the setup, and the stone locks itself and is unlocked with another key
     * meanwhile: the start is committed, and the version it made is not loaded beside that key.
     */
    @Test
    void testAStartWhichWaitedLoadsNothingBesideAnotherKey() throws Exception {
        onPostgresql((factory, database, one, holder) -> {
            assertEquals(ReturnCode.SUCCESS.getCode(), give(one, database, CURRENT, FIRST).getReturnCode());
            holder.getTransaction().begin();
            new CommonDao(holder).lockSetup();
            final CompletableFuture<MasterKeyRotationResponse> start =
                    CompletableFuture.supplyAsync(() -> startTheReplacement(factory, database));
            assertThrows(TimeoutException.class, () -> start.get(1500, TimeUnit.MILLISECONDS),
                    "the start waits for the setup");

            MasterKey.getInstance().lock();
            MasterKey.getInstance().install(deriveTestKey(bytes(SECOND)), 1);
            holder.getTransaction().rollback();

            final MasterKeyRotationResponse started = start.get(WAIT_SECONDS, TimeUnit.SECONDS);
            assertTrue(started.isOk(), started.getReturnMessage());
            assertNotNull(new CommonDao(one).findNextMasterKey());
            assertEquals(List.of(1), MasterKey.getInstance().loadedVersions());
            assertFalse(MasterKey.getInstance().hasNextSecret());
        });
    }

    /**
     * A stone which starts waits for the setup. Meanwhile somebody who can write the database unlocks it with a key of
     * his own and gives it a next one, then puts the genuine row back, and leaves a row of his next one: the start
     * loads the genuine key, and neither it nor a look at the database meanwhile loads his, whether the stone has a
     * next source of its own or not.
     */
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void testAStartWhichWaitedKeepsNoNextKeyOfAnotherKey(final boolean withNext) throws Exception {
        System.setProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY, write(CURRENT));
        if (withNext) {
            System.setProperty(MasterKeyManager.NEXT_URL_PROPERTY, write(FIRST));
        }
        onPostgresql((factory, database, one, holder) -> {
            sealWithAnotherKey(one);
            MasterKey.getInstance().lock();
            holder.getTransaction().begin();
            new CommonDao(holder).lockSetup();
            final CompletableFuture<Boolean> start = CompletableFuture.supplyAsync(() -> startTheStone(factory));
            assertThrows(TimeoutException.class, () -> start.get(1500, TimeUnit.MILLISECONDS),
                    "the start waits for the setup");

            try (EntityManager his = factory.createEntityManager()) {
                final MasterKeyResponse response = give(his, database, SECOND, THIRD);
                assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode(), response.getReturnMessage());
            }
            assertTrue(MasterKey.getInstance().hasNextSecret());
            one.getTransaction().begin();
            putTheKey(one, 1, CURRENT, MasterKeyState.ACTIVE);
            putTheKey(one, 2, THIRD, MasterKeyState.NEXT);
            one.getTransaction().commit();
            holder.getTransaction().rollback();

            assertTrue(start.get(WAIT_SECONDS, TimeUnit.SECONDS), "the stone is unlocked by its source");
            look(factory);
            final String genuine = deriveTestKey(bytes(CURRENT)).kcv();
            assertEquals(genuine, MasterKey.getInstance().getKcv());
            assertEquals(List.of(1), MasterKey.getInstance().loadedVersions());
            assertArrayEquals(withNext ? bytes(FIRST) : null, MasterKey.getInstance().getNextSecret(genuine));
        });
    }

    /** The look at the database of every minute. */
    private static void look(final EntityManagerFactory factory) {
        try (EntityManager em = factory.createEntityManager()) {
            new MasterKeyManager(Settings.getInstance(), em).refreshVersions();
        }
    }

    /** A start of the stone, with a look at the database on another thread before each query of the start. */
    private static boolean startTheStone(final EntityManagerFactory factory) {
        try (EntityManager em = factory.createEntityManager()) {
            em.getTransaction().begin();
            try {
                final EntityManager looking = (EntityManager) Proxy.newProxyInstance(
                        EntityManager.class.getClassLoader(), new Class<?>[] { EntityManager.class },
                        (_, method, arguments) -> {
                            if (method.getName().endsWith("Query")) {
                                CompletableFuture.runAsync(() -> look(factory)).join();
                            }
                            return method.invoke(em, arguments);
                        });
                return new MasterKeyManager(Settings.getInstance(), looking).loadAtStartup();
            } finally {
                em.getTransaction().commit();
            }
        }
    }

    /** The database of whoever can write it: the check value, the Stone Administrator and every seal are of his key. */
    private void sealWithAnotherKey(final EntityManager em) {
        MasterKey.getInstance().install(deriveTestKey(bytes(SECOND)), 1);
        em.getTransaction().begin();
        putTheKey(em, 1, SECOND, MasterKeyState.ACTIVE);
        RowSealListener.withoutCheck(() -> {
            final MemberEntity administrator = new CommonDao(em).find(MemberEntity.class, ADMIN_ID);
            final String binding = ADMIN_ID + "|" + administrator.getKeyAlgorithm();
            final MemberKeyPair pair = MemberKeyPair.generate(administrator.getKeyAlgorithm());
            final byte[] salt = generateData(16);
            final SecretEDSKey key = crypto.generatePasswordKey(administrator.getPbeAlgorithm(),
                    credentialOf(Constants.ADMIN_ACCOUNT), salt, administrator.getPbeIterations());
            administrator.setPublicKey(pair.getPublic().armored());
            administrator.setSalt(crypto.sealWithMasterKey("eds/member/salt|" + ADMIN_ID, salt));
            administrator.setPrivateKey(crypto.protectPrivateKeys(key, bytes("eds/member/key|" + binding),
                    "eds/member/key-outer|" + binding, pair));
            em.createQuery("select s from SettingEntity s", SettingEntity.class).getResultList()
                    .forEach(SettingEntity::reseal);
            em.flush();
            SettingsSeal.renew(new CommonDao(em));
        });
        Seals.resealAll(em);
        em.getTransaction().commit();
        em.clear();
    }

    /** Writes a row of the MasterKey, the one of the version if there is one. */
    private static void putTheKey(final EntityManager em, final int version, final String secret,
                                  final MasterKeyState state) {
        final CommonDao dao = new CommonDao(em);
        final MasterKeyEntity row = dao.findAllMasterKeys().stream().filter(stored -> stored.getVersion() == version)
                .findFirst().orElseGet(MasterKeyEntity::new);
        row.setVersion(version);
        row.setKcv(deriveTestKey(bytes(secret)).kcv());
        row.setKdfSalt(Base64.getEncoder().encodeToString(testKdfSalt()));
        row.setKdfIterations(TEST_KDF_ITERATIONS);
        row.setState(state);
        dao.save(row);
        em.flush();
    }

    private static String write(final String secret) throws IOException {
        final Path file = Files.createTempFile("masterkey-", ".txt");
        file.toFile().deleteOnExit();
        Files.write(file, bytes(secret));

        return file.toUri().toString();
    }

    private static MasterKeyRotationResponse startTheReplacement(final EntityManagerFactory factory,
                                                                 final DataSource database) {
        try (EntityManager em = factory.createEntityManager()) {
            final MasterKeyRotationRequest request =
                    prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT);
            em.getTransaction().begin();
            try {
                return new ManagementBean(em, new SchemaManager(database), Settings.getInstance(), null, null)
                        .masterKeyRotation(request);
            } finally {
                em.getTransaction().commit();
            }
        }
    }
}
