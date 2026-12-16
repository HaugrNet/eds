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
package net.haugr.eds.core.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.PersistenceException;
import jakarta.transaction.RollbackException;
import jakarta.ws.rs.core.Response;
import java.sql.SQLException;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.model.Settings;
import org.hibernate.PessimisticLockException;
import org.hibernate.exception.DataException;
import org.junit.jupiter.api.Test;

/**
 * A request which lost a race with another one for the same rows (a deadlock,
 * a row changed or deleted meanwhile, a foreign key) is answered as a busy
 * stone with a fixed message, not as an error which tells the database's.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ConflictFailuresTest {

    private final Settings settings = Settings.getInstance();

    @Test
    void testTheStatesOfAConflict() {
        for (final String state : new String[] { "40P01", "40001", "23503", "23506", "55P03", "23505", "90131" }) {
            assertTrue(ConflictFailures.isConflict(new PersistenceException("wrapped", new SQLException("the database says", state))), state);
        }
        assertFalse(ConflictFailures.isConflict(new PersistenceException("wrapped", new SQLException("no space", "53100"))));
        assertFalse(ConflictFailures.isConflict(new PersistenceException("wrapped", new SQLException("no state"))));
        assertFalse(ConflictFailures.isConflict(new IllegalStateException("something else")));
    }

    @Test
    void testTheTypesOfAConflict() {
        assertTrue(ConflictFailures.isConflict(new OptimisticLockException("Row was updated or deleted by another transaction")));
        assertTrue(ConflictFailures.isConflict(new IllegalStateException("Could not commit", new OptimisticLockException("stale"))));
        assertTrue(ConflictFailures.isConflict(new IllegalStateException("outer", new IllegalArgumentException("middle", new org.hibernate.StaleStateException("Unexpected row count")))));
        assertFalse(ConflictFailures.isConflict(null));
    }

    @Test
    void testAWaitForALockWhichSessionDoWorkReportsIsAConflict() {
        // Session.doWork (the statement of the login lock) reports a lock timeout
        // as the exception of Hibernate, not of JPA.
        final SQLException timeout = new SQLException("Timeout trying to lock table", "50200");
        final PessimisticLockException failure =
                new PessimisticLockException("error executing work", timeout, "update");
        assertTrue(ConflictFailures.isConflict(failure));
    }

    @Test
    void testALongChainOfCausesIsGivenUpOn() {
        Throwable chain = new SQLException("deadlock", "40P01");
        for (int i = 0; i < 30; i++) {
            chain = new IllegalStateException("layer " + i, chain);
        }
        assertFalse(ConflictFailures.isConflict(chain));
    }

    @Test
    void testAConflictIsAnsweredAsABusyStoneWithAFixedMessage() {
        try (Response response = CommonService.runStreamRequest(settings,
                () -> {
                    throw new PersistenceException("ERROR: deadlock detected, Detail: Process 1 waits for ShareLock on transaction 4711", new SQLException("deadlock", "40P01"));
                }, "POST /test")) {
            assertEquals(503, response.getStatus());
            final EDSResponse entity = (EDSResponse) response.getEntity();
            assertEquals(ReturnCode.SERVICE_BUSY.getCode(), entity.getReturnCode());
            assertEquals(ConflictFailures.MESSAGE, entity.getReturnMessage());
        }
    }

    @Test
    void testAStarvedPoolIsAnsweredAsABusyStoneWithItsOwnMessage() {
        try (Response response = CommonService.runStreamRequest(settings,
                () -> {
                    throw new PersistenceException("Unable to acquire JDBC Connection", new SQLException("Sorry, acquisition timeout!"));
                }, "POST /test")) {
            assertEquals(503, response.getStatus());
            final EDSResponse entity = (EDSResponse) response.getEntity();
            assertEquals(ReturnCode.SERVICE_BUSY.getCode(), entity.getReturnCode());
            assertEquals(ConflictFailures.STARVED, entity.getReturnMessage());
        }
    }

    @Test
    void testAStarvedPoolIsRecognisedByItsTextWithoutAState() {
        final PersistenceException starved = new PersistenceException("Unable to acquire JDBC Connection", new SQLException("Sorry, acquisition timeout!"));
        assertTrue(ConflictFailures.isStarved(starved));
        assertFalse(ConflictFailures.isConflict(starved));
        assertEquals(ConflictFailures.STARVED, ConflictFailures.busyMessage(starved));

        // Another failure without a state, a text of the same words with a state (the database's own), the interruption of a revocation: not starved.
        assertFalse(ConflictFailures.isStarved(new PersistenceException("wrapped", new SQLException("no state"))));
        assertFalse(ConflictFailures.isStarved(new PersistenceException("wrapped", new SQLException("Sorry, acquisition timeout!", "53100"))));
        assertFalse(ConflictFailures.isStarved(new PersistenceException("wrapped", new SQLException("Interrupted while acquiring"))));
        assertFalse(ConflictFailures.isStarved(null));
        assertNull(ConflictFailures.busyMessage(new PersistenceException("wrapped", new SQLException("no state"))));
        assertNull(ConflictFailures.busyMessage(null));
    }

    @Test
    void testAConflictHasItsOwnBusyMessage() {
        assertEquals(ConflictFailures.MESSAGE, ConflictFailures.busyMessage(new PersistenceException("wrapped", new SQLException("deadlock", "40P01"))));
        assertNull(ConflictFailures.busyMessage(new PersistenceException("wrapped", new SQLException("no space", "53100"))));
    }

    /** The database's own refusal of U+0000, as a flush at the commit reports it (a RollbackException without a constructor for a cause). */
    private static Throwable theDatabaseRefusesNul() {
        final RollbackException rollback = new RollbackException("Transaction rolled back");
        rollback.initCause(new DataException("could not execute statement", new SQLException("invalid byte sequence for encoding \"UTF8\": 0x00", "22021")));
        return rollback;
    }

    @Test
    void testTheRefusalOfTheDatabaseForACharacterItCanNotStoreIsRecognised() {
        assertTrue(ConflictFailures.isUnstorable(theDatabaseRefusesNul()));
        assertTrue(ConflictFailures.isUnstorable(new PersistenceException("wrapped", new SQLException("no such character", "22021"))));
        assertFalse(ConflictFailures.isUnstorable(new PersistenceException("wrapped", new SQLException("a deadlock", "40P01"))));
        assertFalse(ConflictFailures.isUnstorable(new PersistenceException("wrapped", new SQLException("no state"))));
        assertFalse(ConflictFailures.isUnstorable(new RollbackException("Transaction rolled back")));
        assertFalse(ConflictFailures.isUnstorable(null));
    }

    @Test
    void testAValueWhichCanNotBeStoredIsRefusedNotAnsweredAsBusyOrAsAnError() {
        // The commit fails with a RollbackException, which alone would be called a conflict (try again).
        assertTrue(ConflictFailures.isConflict(theDatabaseRefusesNul()));

        final EDSResponse response = CommonService.failed(theDatabaseRefusesNul(), "POST /test");

        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals(ConflictFailures.UNSTORABLE, response.getReturnMessage());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(),
                CommonService.failed(new IllegalStateException("outer", new PersistenceException("wrapped", new SQLException("no such character", "22021"))), "POST /test").getReturnCode());
    }

    @Test
    void testAnotherFailureIsStillAnError() {
        try (Response response = CommonService.runStreamRequest(settings, () -> {
            throw new IllegalStateException("broken");
        }, "POST /test")) {
            assertEquals(500, response.getStatus());
            assertEquals(ReturnCode.ERROR.getCode(), ((EDSResponse) response.getEntity()).getReturnCode());
        }
    }

    /**
     * A transaction which was left marked rollback-only (the bean fails with DATABASE_ERROR, no cause) is answered as an
     * error with a reference, not with that code; one which the transaction manager rolled back at the commit has a
     * RollbackException among its causes, and is answered as a busy stone.
     */
    @Test
    void testATransactionWhichFailedIsAnsweredAsAnErrorUnlessTheTransactionManagerRolledItBack() {
        final EDSResponse marked = CommonService.failed(new EDSException(ReturnCode.DATABASE_ERROR, "The transaction failed."), "POST /test");
        final EDSResponse rolledBack = CommonService.failed(
                new EDSException(ReturnCode.DATABASE_ERROR, "The transaction failed.", new RollbackException("The transaction was rolled back.")), "POST /test");

        assertEquals(ReturnCode.ERROR.getCode(), marked.getReturnCode());
        assertEquals(ReturnCode.SERVICE_BUSY.getCode(), rolledBack.getReturnCode());
    }
}
