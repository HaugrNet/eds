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
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.LongConsumer;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.requests.MasterKeyRotationRequest;
import net.haugr.eds.api.responses.MasterKeyRotationResponse;
import net.haugr.eds.core.enums.MasterKeyState;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.managers.MasterKeyManager;
import net.haugr.eds.core.managers.MasterKeyRotationManager;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.SchemaManager;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.StoreTestDatabases;
import net.haugr.eds.core.model.entities.MasterKeyEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.rotation.MasterKeyRotationJob;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.Seals;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * <p>On PostgreSQL, with the transactions of a stone: a row of the old MasterKey is left after the take-over and the stone
 * is started again, and a start which waits for the setup while the retirement of the old MasterKey commits. It runs only with
 * a PostgreSQL test database ({@link StoreTestDatabases}).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PostgresMasterKeyOlderVersionTest extends DatabaseSetup {

    private static final long WAIT_SECONDS = 60;

    @TempDir
    private Path sources;

    @AfterEach
    void alone() {
        MasterKey.getInstance().setNextSecret(null);
        MasterKey.getInstance().lock();
        System.clearProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY);
        System.clearProperty(MasterKeyManager.NEXT_URL_PROPERTY);
    }

    /** The stone stops here: what the wait of the job throws. */
    private static final class Stopped extends RuntimeException {

        private static final long serialVersionUID = 1L;
    }

    /** What a test does with the PostgreSQL database. */
    @FunctionalInterface
    private interface Work {
        void run(LockDatabase database, EntityManagerFactory factory) throws Exception;
    }

    private static void onPostgresql(final Work work) throws Exception {
        final String url = StoreTestDatabases.postgresqlUrl("eds_older_version");
        assumeTrue(url != null, "No PostgreSQL test database configured");
        final LockDatabase database = LockDatabase.postgresql(url, "eds-older-version");
        installTestMasterKey();
        try (EntityManagerFactory factory = database.factory()) {
            inTransaction(factory, em -> {
                Seals.resealAll(em);
                return em;
            });
            work.run(database, factory);
        }
        database.drop();
    }

    private static <T> T inTransaction(final EntityManagerFactory factory, final Function<EntityManager, T> work) {
        try (EntityManager em = factory.createEntityManager()) {
            em.getTransaction().begin();
            final T result;
            try {
                result = work.apply(em);
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
            return result;
        }
    }

    private static MasterKeyRotationJob job(final EntityManagerFactory factory, final LongConsumer afterTheTakeOver) {
        final MasterKeyRotationJob.Steps steps = new MasterKeyRotationJob.Steps() {
            @Override
            public <T> T run(final Function<MasterKeyRotationManager, T> work) {
                return inTransaction(factory, em -> work.apply(new MasterKeyRotationManager(Settings.getInstance(), em)));
            }
        };
        final MasterKeyRotationJob.Events events = new MasterKeyRotationJob.Events() {
            @Override
            public void flipped(final int version) {
                MasterKey.getInstance().switchTo(version);
            }

            @Override
            public void retired(final List<Integer> versions) {
                versions.forEach(MasterKey.getInstance()::retire);
            }
        };

        return new MasterKeyRotationJob(steps, events, batches -> { }, 0, 1, afterTheTakeOver);
    }

    private void writeSource(final String property, final String secret) throws IOException {
        final Path file = Files.createTempFile(sources, "masterkey-", ".txt");
        Files.writeString(file, secret, StandardCharsets.UTF_8);
        System.setProperty(property, file.toUri().toString());
    }

    /** The replacement up to the take-over, and the stone stopped, with the sources of both for its next start. */
    private void stopAfterTheTakeOver(final LockDatabase database, final EntityManagerFactory factory, final boolean left) throws IOException {
        final MasterKeyRotationResponse started = startTheReplacement(database, factory);
        assertTrue(started.isOk(), started.getReturnMessage());
        final MasterKeyRotationJob stopping = job(factory, millis -> {
            throw new Stopped();
        });
        assertThrows(Stopped.class, stopping::run);
        if (left) {
            // What a transaction leaves which was open across the take-over.
            inTransaction(factory, em -> {
                final long id = new CommonDao(em).find(MemberEntity.class, MEMBER_1_ID).getId();
                em.clear();
                new MasterKeyRotationManager(Settings.getInstance(), em)
                        .rewrapHeld(new MasterKeyRotationManager.StaleRow(MasterKeyRotationManager.Table.MEMBERS, id, "left"), 1);
                return id;
            });
        }
        MasterKey.getInstance().lock();
        writeSource(MasterKeyManager.MASTERKEY_URL_PROPERTY, TEST_MASTERKEY_SECRET);
        writeSource(MasterKeyManager.NEXT_URL_PROPERTY, NEW_MASTERKEY_SECRET);
    }

    private static boolean start(final EntityManagerFactory factory) {
        return inTransaction(factory, em -> new MasterKeyManager(Settings.getInstance(), em).loadAtStartup());
    }

    private static MasterKeyEntity old(final EntityManager em) {
        return new CommonDao(em).findAllMasterKeys().getLast();
    }

    @Test
    void testARowWhichIsLeftOpensAfterARestartAndTheReplacementEnds() throws Exception {
        onPostgresql((database, factory) -> {
            stopAfterTheTakeOver(database, factory, true);
            assertFalse(inTransaction(factory, em -> old(em).getStateSeal()).isEmpty());

            assertTrue(start(factory));
            assertEquals(List.of(1, 2), MasterKey.getInstance().loadedVersions());
            // The load checks the seal of the row, which the old version made.
            assertEquals(MEMBER_1, inTransaction(factory, em -> new CommonDao(em).find(MemberEntity.class, MEMBER_1_ID).getName()));

            assertEquals(MasterKeyRotationJob.Result.DONE, job(factory, millis -> { }).run());
            final MasterKeyEntity retired = inTransaction(factory, PostgresMasterKeyOlderVersionTest::old);
            assertEquals(MasterKeyState.RETIRED, retired.getState());
            assertEquals("", retired.getStateSeal());
            assertEquals(List.of(2), MasterKey.getInstance().loadedVersions());
        });
    }

    private static MasterKeyRotationResponse startTheReplacement(final LockDatabase database, final EntityManagerFactory factory) {
        MasterKey.getInstance().setNextSecret(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));

        return inTransaction(factory, em -> new ManagementBean(em, new SchemaManager(database.dataSource()),
                Settings.getInstance(), null, null).masterKeyRotation(prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT)));
    }

    private static int change(final EntityManagerFactory factory, final String statement) {
        return inTransaction(factory, em -> em.createNativeQuery(statement).executeUpdate());
    }

    /** The seal of the start is as it was written: the replacement goes on after a restart, and a finished one can't be made to look like it. */
    @Test
    void testTheStartOfAReplacementIsSealed() throws Exception {
        onPostgresql((database, factory) -> {
            final MasterKeyRotationResponse started = startTheReplacement(database, factory);
            assertTrue(started.isOk(), started.getReturnMessage());
            MasterKey.getInstance().lock();
            writeSource(MasterKeyManager.MASTERKEY_URL_PROPERTY, TEST_MASTERKEY_SECRET);
            writeSource(MasterKeyManager.NEXT_URL_PROPERTY, NEW_MASTERKEY_SECRET);
            assertTrue(start(factory));
            assertEquals(List.of(1, 2), MasterKey.getInstance().loadedVersions());
            assertEquals(MasterKeyRotationJob.Result.DONE, job(factory, millis -> { }).run());

            assertEquals(1, change(factory, "UPDATE eds_masterkey SET state = 'ACTIVE' WHERE version = 1"));
            assertEquals(1, change(factory, "UPDATE eds_masterkey SET state = 'NEXT' WHERE version = 2"));
            MasterKey.getInstance().lock();
            assertFalse(start(factory));
            assertFalse(MasterKey.getInstance().isUnlocked());

            assertEquals(1, change(factory, "UPDATE eds_masterkey SET state = 'ACTIVE' WHERE version = 2"));
            assertEquals(1, change(factory, "UPDATE eds_masterkey SET state = 'RETIRED' WHERE version = 1"));
            assertTrue(start(factory));
            assertEquals(List.of(2), MasterKey.getInstance().loadedVersions());
        });
    }

    /** The start and the retirement take the lock of the setup, so the start sees the state and its seal as they are after it. */
    @Test
    void testAStartWhichWaitsForTheRetirementLoadsTheNewVersionAlone() throws Exception {
        onPostgresql((database, factory) -> {
            stopAfterTheTakeOver(database, factory, false);
            MasterKey.getInstance().install(inTransaction(factory, em -> {
                final MasterKeyEntity current = new CommonDao(em).findCurrentMasterKey();
                return MasterKey.derive(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8),
                        java.util.Base64.getDecoder().decode(current.getKdfSalt()), current.getKdfIterations());
            }), 2);
            try (EntityManager retiring = factory.createEntityManager()) {
                retiring.getTransaction().begin();
                assertEquals(List.of(1), new MasterKeyRotationManager(Settings.getInstance(), retiring).retire(2));
                MasterKey.getInstance().lock();
                final CompletableFuture<Boolean> starting = CompletableFuture.supplyAsync(() -> start(factory));
                BlockedSessions.awaitStrict(database, 1, starting);
                retiring.getTransaction().commit();

                assertTrue(starting.get(WAIT_SECONDS, TimeUnit.SECONDS));
            }
            assertEquals(List.of(2), MasterKey.getInstance().loadedVersions());
        });
    }
}
