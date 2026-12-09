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
package net.haugr.eds.core.managers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.UncheckedIOException;
import java.sql.SQLException;
import jakarta.persistence.PersistenceException;
import javax.crypto.AEADBadTagException;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.exceptions.CryptoException;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.services.ConflictFailures;
import net.haugr.eds.core.stream.StreamLimit;
import org.junit.jupiter.api.Test;

/**
 * What a client is told of the cause of an upload which failed: never the text of the JCE.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class UploadFailureMessageTest {

    /** Fails without the change, as the text of the root cause, the JCE's, was told. */
    @Test
    void testAFailureOfTheJceIsToldWithTheTextOfEds() {
        final AEADBadTagException jce = new AEADBadTagException("Tag mismatch");
        assertEquals(CryptoException.FAILED, UploadDataManager.rootMessage(new UncheckedIOException(new IOException(jce))));
        assertEquals(CryptoException.FAILED, UploadDataManager.rootMessage(new IllegalStateException(new CryptoException(jce))));
        assertEquals("The public keys could not be read.",
                UploadDataManager.rootMessage(new IllegalStateException(new CryptoException("The public keys could not be read.", jce))));
    }

    @Test
    void testAnyOtherCauseIsToldWithItsOwnText() {
        assertEquals("Early EOF", UploadDataManager.rootMessage(new UncheckedIOException(new IOException("Early EOF"))));
        assertEquals("closed", UploadDataManager.rootMessage(new IllegalStateException("closed")));
    }

    /**
     * An upload which lost a deadlock (a rotation of the Circle Secret which
     * ended meanwhile, or other writes) is busy, try again: before, it was
     * answered 406 with the database's own text (process IDs, relation OIDs).
     */
    @Test
    void testAnUploadWhichConflictedIsAnsweredBusyWithoutTheTextOfTheDatabase() {
        final String database = "ERROR: deadlock detected Detail: Process 1079 waits for ExclusiveLock on tuple (1,115) of relation 27496";
        final EDSException answer = UploadDataManager.rolledBack(new PersistenceException("could not execute statement", new SQLException(database, "40P01")));
        assertEquals(ReturnCode.SERVICE_BUSY, answer.getReturnCode());
        assertEquals(ConflictFailures.MESSAGE, answer.getMessage());
    }

    /** An upload which found no free connection of the database is busy, try again, not an error of the database. */
    @Test
    void testAnUploadWhichFoundNoFreeConnectionIsAnsweredBusy() {
        final EDSException answer = UploadDataManager.rolledBack(new PersistenceException("Unable to acquire JDBC Connection", new SQLException("Sorry, acquisition timeout!")));
        assertEquals(ReturnCode.SERVICE_BUSY, answer.getReturnCode());
        assertEquals(ConflictFailures.STARVED, answer.getMessage());
    }

    @Test
    void testAnUploadWhichTheDatabaseFailedIsToldWithoutTheTextOfTheDatabase() {
        final String database = "ERROR: could not extend file \"base/25804/27496\": No space left on device";
        final EDSException answer = UploadDataManager.rolledBack(new PersistenceException("could not execute statement", new SQLException(database, "53100")));
        assertEquals(ReturnCode.DATABASE_ERROR, answer.getReturnCode());
        assertEquals(UploadDataManager.DATABASE_FAILED, answer.getMessage());
        assertFalse(answer.getMessage().contains("27496"));
    }

    @Test
    void testABodyWhichEndedEarlyIsToldAsBefore() {
        // The driver reports the failed read of the body as a failure of the write; the cause is the client's.
        final EDSException answer = UploadDataManager.rolledBack(new PersistenceException(new SQLException("I/O error", "08006", new IOException("Early EOF"))));
        assertEquals(ReturnCode.VERIFICATION_WARNING, answer.getReturnCode());
        assertEquals("The upload failed and was rolled back: Early EOF", answer.getMessage());
    }

    /**
     * An upload whose place went to another request is busy, with the fixed text: before, it was answered 406 with
     * the text of the interruption, which is none.
     */
    @Test
    void testAnUploadWhichLostItsPlaceIsAnsweredBusy() {
        final EDSException interrupted = UploadDataManager.rolledBack(new UncheckedIOException(new StreamLimit.Revoked(new InterruptedIOException())));
        assertEquals(ReturnCode.SERVICE_BUSY, interrupted.getReturnCode());
        assertEquals(StreamLimit.REVOKED, interrupted.getMessage());

        final EDSException before = UploadDataManager.rolledBack(new UncheckedIOException(new StreamLimit.Revoked()));
        assertEquals(ReturnCode.SERVICE_BUSY, before.getReturnCode());
        assertEquals(StreamLimit.REVOKED, before.getMessage());

        // A driver which wraps the failed read of the body in an SQLException does not hide it.
        final EDSException wrapped = UploadDataManager.rolledBack(
                new PersistenceException(new SQLException("I/O error", "08006", new StreamLimit.Revoked(new InterruptedIOException()))));
        assertEquals(ReturnCode.SERVICE_BUSY, wrapped.getReturnCode());
        assertEquals(StreamLimit.REVOKED, wrapped.getMessage());
    }

    @Test
    void testACauseWithoutTextIsNeverToldAsNull() {
        assertEquals("InterruptedIOException", UploadDataManager.rootMessage(new UncheckedIOException(new InterruptedIOException())));
        assertFalse(UploadDataManager.rolledBack(new IllegalStateException(new IOException())).getMessage().contains("null"));
    }
}
