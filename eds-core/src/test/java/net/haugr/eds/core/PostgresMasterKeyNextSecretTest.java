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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.sql.DataSource;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.MasterKeyRequest;
import net.haugr.eds.api.requests.MasterKeyRotationRequest;
import net.haugr.eds.api.responses.MasterKeyResponse;
import net.haugr.eds.api.responses.MasterKeyRotationResponse;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.SchemaManager;
import net.haugr.eds.core.model.StoreTestDatabases;
import net.haugr.eds.core.model.entities.MasterKeyEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.Seals;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * <p>S1 criterion 11, on PostgreSQL ({@code lockSetup} is PostgreSQL only): a request which gives the next key while the
 * request which starts the replacement waits for the lock of the setup. The start has read the key the stone holds before
 * it waits (as {@code MasterKeyRotationManager} does), so the stone must never take a different key meanwhile: the same
 * key is a success, another one is refused, and the row {@code NEXT} which the start then writes is made from the key
 * which is held. It runs only with a PostgreSQL test database ({@link StoreTestDatabases}).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PostgresMasterKeyNextSecretTest extends DatabaseSetup {

    private static final long WAIT_SECONDS = 30;
    private static final String CURRENT = TEST_MASTERKEY_SECRET;
    private static final String FIRST = NEW_MASTERKEY_SECRET;
    private static final String SECOND = passphraseOf("Another Next MasterKey");

    @AfterEach
    void alone() {
        MasterKey.getInstance().setNextSecret(null);
        MasterKey.getInstance().lock();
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
            return new ManagementBean(em, new SchemaManager(database), Settings.getInstance(), null, null).masterKey(request);
        } finally {
            em.getTransaction().commit();
        }
    }

    @Test
    void testAKeyGivenWhileTheReplacementStartsWaitsIsTheOneTheRowIsMadeFrom() throws Exception {
        final String url = StoreTestDatabases.postgresqlUrl("eds_next_secret");
        assumeTrue(url != null, "No PostgreSQL test database configured");
        final DataSource database = StoreTestDatabases.postgresql(url);
        StoreTestDatabases.freshSchema(database);
        installTestMasterKey();
        final Properties login = Objects.requireNonNull(org.postgresql.Driver.parseURL(url, null),
                "The URL of the PostgreSQL test database can't be parsed.");
        // Stopped with shutdownNow() in the finally: closing would wait for a task which may be stuck.
        @SuppressWarnings("pmd:CloseResource")
        final ExecutorService stones = Executors.newFixedThreadPool(3);
        try (EntityManagerFactory factory = Persistence.createEntityManagerFactory("net.haugr.jpa", Map.of(
                "jakarta.persistence.jdbc.driver", "org.postgresql.Driver",
                "jakarta.persistence.jdbc.url", url,
                "jakarta.persistence.jdbc.user", login.getProperty("user"),
                "jakarta.persistence.jdbc.password", login.getProperty("password")));
             EntityManager one = factory.createEntityManager();
             EntityManager holder = factory.createEntityManager()) {
            // The rows of the test data are sealed with the key of the test, as a stone which has run for a while has them.
            one.getTransaction().begin();
            Seals.resealAll(one);
            one.getTransaction().commit();
            assertEquals(ReturnCode.SUCCESS.getCode(), give(one, database, CURRENT, FIRST).getReturnCode());

            // Another stone holds the setup, so the start of the replacement waits after it has read the key it holds.
            holder.getTransaction().begin();
            new CommonDao(holder).lockSetup();
            final Future<MasterKeyRotationResponse> start = stones.submit(() -> startTheReplacement(factory, database));
            assertThrows(TimeoutException.class, () -> start.get(1500, TimeUnit.MILLISECONDS), "the start waits for the setup");

            // Meanwhile the same key is a success, and another is refused: the stone holds one, and keeps it.
            try (EntityManager same = factory.createEntityManager(); EntityManager other = factory.createEntityManager()) {
                assertEquals(ReturnCode.SUCCESS.getCode(), give(same, database, CURRENT, FIRST).getReturnCode());
                assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), give(other, database, CURRENT, SECOND).getReturnCode());
            }
            assertArrayEquals(bytes(FIRST), MasterKey.getInstance().getNextSecret());

            holder.getTransaction().rollback();
            final MasterKeyRotationResponse started = start.get(WAIT_SECONDS, TimeUnit.SECONDS);
            assertTrue(started.isOk(), started.getReturnMessage());

            // The row NEXT is made from the key which is held.
            final MasterKeyEntity next = new CommonDao(one).findNextMasterKey();
            assertNotNull(next);
            assertEquals(2, next.getVersion());
            final MasterKey.Material expected = MasterKey.derive(bytes(FIRST), Base64.getDecoder().decode(next.getKdfSalt()),
                    next.getKdfIterations());
            assertEquals(expected.kcv(), next.getKcv());
        } finally {
            stones.shutdownNow();
        }
    }

    private static MasterKeyRotationResponse startTheReplacement(final EntityManagerFactory factory, final DataSource database) {
        try (EntityManager em = factory.createEntityManager()) {
            final MasterKeyRotationRequest request = prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT);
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
