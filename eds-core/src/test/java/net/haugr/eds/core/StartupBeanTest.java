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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.PersistenceException;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.model.SchemaManager;
import net.haugr.eds.core.model.SchemaManager.Outcome;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.fakes.FakeEntityManager;
import net.haugr.eds.core.setup.fakes.FakeUnreachableDataSource;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;

/**
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class StartupBeanTest extends DatabaseSetup {

    @Test
    void testEmptyConstructor() {
        final var bean = new StartupBean();

        assertNotNull(bean);
    }

    @Test
    void testStartupWithEmptyDB() {
        final var entityManager = new FakeEntityManager();
        final var sanitizerBean = prepareSanitizerBean(settings);
        final var bean = new StartupBean(entityManager, sanitizerBean, settings);

        assertEquals(Outcome.FAILED, bean.startup());

        assertFalse(Boolean.parseBoolean(settings.get(StandardSetting.IS_READY.getKey())));
    }

    @Test
    void testStartupWithValidDB() {
        final var sanitizerBean = prepareSanitizerBean();

        final StartupBean bean = new StartupBean(entityManager, sanitizerBean, settings);

        assertEquals(Outcome.READY, bean.startup());

        assertTrue(Boolean.parseBoolean(settings.get(StandardSetting.IS_READY.getKey())));
        assertNull(bean.getLastConnectionError());
    }

    /** A schema which is whole, but whose version row is missing, is refused, and the log says why. */
    @Test
    void testStartupWithoutAVersionRow() {
        // The transaction of the test is rolled back.
        entityManager.createNativeQuery("DELETE FROM eds_versions").executeUpdate();
        final StartupBean bean = new StartupBean(entityManager, prepareSanitizerBean(), settings);

        try (LogCapture log = LogCapture.of(StartupBean.class)) {
            assertEquals(Outcome.FAILED, bean.startup());
            assertEquals(1, log.errors().size(), log.errors().toString());
            assertTrue(log.errors().getFirst().contains("eds_versions has no row"), log.errors().toString());
        }
        assertFalse(Boolean.parseBoolean(settings.get(StandardSetting.IS_READY.getKey())));
    }

    @Test
    void testStartupWithUnreachableDatabase() {
        // The startup must stop before verifying the database, so the
        // EntityManager is never used.
        final var schemaManager = new SchemaManager(new FakeUnreachableDataSource());
        final var bean = new StartupBean(null, prepareSanitizerBean(), schemaManager, settings);

        assertEquals(Outcome.UNREACHABLE, bean.startup());

        assertFalse(Boolean.parseBoolean(settings.get(StandardSetting.IS_READY.getKey())));
        assertEquals(FakeUnreachableDataSource.MESSAGE, bean.getLastConnectionError());
    }

    // The in-memory test database has H2's default account.
    @SuppressWarnings("findsecbugs:HARD_CODE_PASSWORD")
    @Test
    void testStartupWithSchemaManagerAndExistingSchema() {
        // The same in-memory database as the EntityManager of the tests, where
        // the schema exists, so the full startup is run.
        final JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:test;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");
        final var bean = new StartupBean(entityManager, prepareSanitizerBean(), new SchemaManager(dataSource), settings);

        assertEquals(Outcome.READY, bean.startup());

        assertTrue(Boolean.parseBoolean(settings.get(StandardSetting.IS_READY.getKey())));
    }

    /** The count of the Data Objects which are marked as failed is for the health only: the stone starts without it. */
    @Test
    void testStartupWithACountWhichFails() {
        final var sanitizerBean = prepareSanitizerBean(acting("data.countWithStatus", false, () -> {
            throw new PersistenceException("The database failed.");
        }), settings);
        final var bean = new StartupBean(entityManager, sanitizerBean, settings);

        assertEquals(Outcome.READY, bean.startup());

        assertTrue(settings.isReady());
        assertFalse(SanityReport.current().failedKnown());

        // It fails once only: the next count sets the report right.
        sanitizerBean.recount();
        assertTrue(SanityReport.current().failedKnown());
    }
}
