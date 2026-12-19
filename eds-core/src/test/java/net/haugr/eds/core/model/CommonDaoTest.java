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
package net.haugr.eds.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.core.LogCapture;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.fakes.FakeEntityManager;
import net.haugr.eds.core.setup.fakes.FakeQuery;
import org.junit.jupiter.api.Test;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceException;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.services.ConflictFailures;
import net.haugr.eds.core.enums.MasterKeyState;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.model.entities.MasterKeyEntity;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import jakarta.persistence.Query;
import java.lang.reflect.Proxy;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * @author Kim Jensen
 * @since EDS 1.0
 */
final class CommonDaoTest extends DatabaseSetup {

    /** Deletes the row of a Circle, as another transaction does, while the entity stays in the persistence context. */
    private void deleteRowOf(final CircleEntity circle) {
        entityManager.flush();
        entityManager.createNativeQuery("DELETE FROM eds_trustees WHERE circle_id = ?").setParameter(1, circle.getId()).executeUpdate();
        entityManager.createNativeQuery("DELETE FROM eds_circles WHERE id = ?").setParameter(1, circle.getId()).executeUpdate();
    }

    @Test
    void testLockCircleOfACircleDeletedMeanwhileIsNoSuchCircle() {
        final CircleEntity circle = dao.find(CircleEntity.class, CIRCLE_1_ID);
        deleteRowOf(circle);

        final EDSException refused = assertThrows(EDSException.class, () -> dao.lockCircle(circle));

        assertEquals(ReturnCode.IDENTIFICATION_WARNING, refused.getReturnCode());
        assertEquals("No Circle could be found with the given Id.", refused.getMessage());
        assertEquals(CommonDao.NO_SUCH_CIRCLE, refused.getMessage());
    }

    @Test
    void testLockCirclesOfACircleDeletedMeanwhileIsBusy() {
        final CircleEntity circle = dao.find(CircleEntity.class, CIRCLE_1_ID);
        deleteRowOf(circle);

        final List<CircleEntity> circles = List.of(circle);

        final EDSException refused = assertThrows(EDSException.class, () -> dao.lockCircles(circles));

        assertEquals(ReturnCode.SERVICE_BUSY, refused.getReturnCode());
        assertEquals("A Circle of the account was deleted at the same moment; try again.", refused.getMessage());
    }

    @Test
    void testLockCircleAndLockCirclesOfACircleWhichIsThereStillLock() {
        final CircleEntity circle = dao.find(CircleEntity.class, CIRCLE_1_ID);

        dao.lockCircle(circle);
        dao.lockCircles(List.of(circle));

        assertEquals(CIRCLE_1_ID, circle.getExternalId());
    }

    @Test
    void testNullResultList() {
        try (EntityManager manager = new FakeEntityManager()) {
            final String jql = "select v from VersionEntity v order by v.id desc";
            final Query query = manager.createQuery(jql);
            query.setHint(FakeQuery.NULLABLE, Boolean.TRUE);
            final List<?> found = CommonDao.findList(query);

            assertNotNull(found);
            assertTrue(found.isEmpty());
        }
    }

    @Test
    void testAQueryWhichTheDatabaseRefusesIsAnErrorOfTheDatabase() {
        final Query query = failingQuery(new PersistenceException("wrapped", new SQLException("an error", "53100")));

        final EDSException refused = assertThrows(EDSException.class, () -> CommonDao.findList(query));

        assertEquals(ReturnCode.DATABASE_ERROR, refused.getReturnCode());
        assertEquals("The database could not answer the query.", refused.getMessage());
    }

    @Test
    void testAStarvedPoolInAQueryIsBusyNotAnErrorOfTheDatabase() {
        final PersistenceException failure = new PersistenceException("Unable to acquire JDBC Connection", new SQLException("Sorry, acquisition timeout!"));
        final Query query = failingQuery(failure);

        try (LogCapture log = LogCapture.of(CommonDao.class)) {
            final EDSException busy = assertThrows(EDSException.class, () -> CommonDao.findList(query));

            assertEquals(ReturnCode.SERVICE_BUSY, busy.getReturnCode());
            assertEquals(ConflictFailures.STARVED, busy.getMessage());
            assertSame(failure, busy.getCause());
            // The operator sees that the pool is starved: one line, with a fixed word and the class, none of the text of the database.
            assertEquals(List.of("The query was answered as busy, no free connection: PersistenceException"), log.infos());
        }
    }

    @Test
    void testAConflictInAQueryIsBusy() {
        final PersistenceException failure = new PersistenceException("wrapped", new SQLException("deadlock detected", "40P01"));
        final Query query = failingQuery(failure);

        try (LogCapture log = LogCapture.of(CommonDao.class)) {
            final EDSException busy = assertThrows(EDSException.class, () -> CommonDao.findList(query));

            assertEquals(ReturnCode.SERVICE_BUSY, busy.getReturnCode());
            assertEquals(ConflictFailures.MESSAGE, busy.getMessage());
            assertSame(failure, busy.getCause());
            assertEquals(List.of("The query was answered as busy, conflict: PersistenceException"), log.infos());
        }
    }

    @Test
    void testTheBusyAnswerOfAQueryIsLoggedAtDebugWithoutTheTextOfTheException() {
        final PersistenceException failure = new PersistenceException("could not execute statement, Key (name_lower)=(secret name) already exists.", new SQLException("deadlock detected", "40P01"));
        final Query query = failingQuery(failure);

        try (LogCapture log = LogCapture.ofDebug(CommonDao.class)) {
            assertThrows(EDSException.class, () -> CommonDao.findList(query));

            // The class only: the text of the exception can hold the values of a key, and so can its stack.
            assertEquals(List.of("The query was answered as busy: PersistenceException"), log.debugs());
        }
    }

    @Test
    void testAQueryWithACharacterTheDatabaseCanNotStoreIsRefused() {
        final PersistenceException failure = new PersistenceException("wrapped", new SQLException("invalid byte sequence", "22021"));
        final Query query = failingQuery(failure);

        final EDSException refused = assertThrows(EDSException.class, () -> CommonDao.findList(query));

        assertEquals(ReturnCode.VERIFICATION_WARNING, refused.getReturnCode());
        assertEquals(ConflictFailures.UNSTORABLE, refused.getMessage());
        assertSame(failure, refused.getCause());
    }

    /** A query which fails as the database's driver does, with the given failure. */
    private static Query failingQuery(final PersistenceException failure) {
        return (Query) Proxy.newProxyInstance(CommonDaoTest.class.getClassLoader(), new Class<?>[] { Query.class }, (proxy, method, arguments) -> {
            throw failure;
        });
    }

    private MasterKeyEntity masterKeyRow(final int version) {
        final MasterKeyEntity row = new MasterKeyEntity();
        row.setVersion(version);
        row.setKcv("a key check value");
        row.setKdfSalt("AAAAAAAAAAAAAAAAAAAAAA==");
        row.setKdfIterations(MasterKey.MIN_ITERATIONS);
        row.setState(MasterKeyState.RETIRED);

        return row;
    }

    @Test
    void testAUniqueViolationIsAnsweredWithTheRefusalWhichWasGiven() {
        dao.save(masterKeyRow(77));
        final MasterKeyEntity again = masterKeyRow(77);

        final IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> dao.saveChecked(again, () -> new IllegalStateException("taken"), () -> new IllegalArgumentException("referenced")));

        assertEquals("taken", refused.getMessage());
    }

    @Test
    void testAViolationWhichNoRefusalIsGivenForIsLetThrough() {
        dao.save(masterKeyRow(78));
        final MasterKeyEntity again = masterKeyRow(78);

        // Only a refusal for a foreign key is given: a unique constraint is not what it is for.
        assertThrows(PersistenceException.class, () -> dao.saveChecked(again, null, () -> new IllegalArgumentException("referenced")));
    }

    @Test
    void testAFailureWithoutAnSqlStateIsLetThrough() {
        final PersistenceException stale = new PersistenceException("A row changed meanwhile.");
        final PersistenceException stateless = new PersistenceException("No state.", new SQLException("Without a state."));
        final PersistenceException reference = new PersistenceException("Referenced.", new SQLException("A foreign key.", "23503"));

        assertSame(stale, CommonDao.refusal(stale, () -> new IllegalStateException("taken"), () -> new IllegalArgumentException("referenced")));
        assertSame(stateless, CommonDao.refusal(stateless, () -> new IllegalStateException("taken"), () -> new IllegalArgumentException("referenced")));
        assertEquals("referenced", CommonDao.refusal(reference, null, () -> new IllegalArgumentException("referenced")).getMessage());
    }

    @Test
    void testARefusalByConstraintReadsTheNameFromBothDatabasesTexts() {
        final String postgres = "ERROR: insert or update on table \"eds_metadata\" violates foreign key constraint \"metadata_datatype_fk\"";
        final String h2 = "Referential integrity constraint violation: \"METADATA_CIRCLE_FK: PUBLIC.EDS_METADATA FOREIGN KEY(CIRCLE_ID) REFERENCES PUBLIC.EDS_CIRCLES(ID) (7)\"";
        final PersistenceException fromPostgres = new PersistenceException("Postgres.", new SQLException(postgres, "23503"));
        final PersistenceException fromH2 = new PersistenceException("H2.", new SQLException(h2, "23506"));
        final PersistenceException parent = new PersistenceException("Parent.", new SQLException("violates foreign key constraint \"metadata_parent_fk\"", "23503"));
        final PersistenceException unique = new PersistenceException("Unique.", new SQLException("duplicate key", "23505"));
        final PersistenceException stateless = new PersistenceException("No state.", new SQLException("Without a state."));
        final PersistenceException stale = new PersistenceException("A row changed meanwhile.");
        final Function<String, RuntimeException> echo = text -> new IllegalArgumentException(text);
        final Supplier<RuntimeException> taken = () -> new IllegalStateException("taken");

        assertEquals(postgres.toLowerCase(Locale.ROOT), CommonDao.refusalByConstraint(fromPostgres, taken, echo).getMessage());
        assertTrue(CommonDao.refusalByConstraint(fromH2, taken, echo).getMessage().contains("metadata_circle_fk"));
        assertTrue(CommonDao.refusalByConstraint(parent, taken, echo).getMessage().contains("metadata_parent_fk"));
        assertEquals("taken", CommonDao.refusalByConstraint(unique, taken, echo).getMessage());
        assertSame(stateless, CommonDao.refusalByConstraint(stateless, taken, echo));
        assertSame(stale, CommonDao.refusalByConstraint(stale, taken, echo));
        assertSame(fromPostgres, CommonDao.refusalByConstraint(fromPostgres, taken, null));
        assertSame(unique, CommonDao.refusalByConstraint(unique, null, echo));
    }

    @Test
    void testARowIsFoundWithALockOrNot() {
        final MemberEntity member = dao.findMemberByName(Constants.ADMIN_ACCOUNT);

        assertNotNull(dao.find(MemberEntity.class, member.getId()));
        assertEquals(member.getId(), dao.find(MemberEntity.class, member.getId(), LockModeType.PESSIMISTIC_WRITE).getId());
        assertNull(dao.find(MemberEntity.class, -1L, LockModeType.PESSIMISTIC_WRITE));
    }
}
