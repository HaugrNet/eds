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
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.PersistenceException;
import jakarta.ws.rs.core.Response;
import java.sql.SQLException;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.core.model.Settings;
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
    void testAnotherFailureIsStillAnError() {
        try (Response response = CommonService.runStreamRequest(settings, () -> {
            throw new IllegalStateException("broken");
        }, "POST /test")) {
            assertEquals(500, response.getStatus());
            assertEquals(ReturnCode.ERROR.getCode(), ((EDSResponse) response.getEntity()).getReturnCode());
        }
    }
}
