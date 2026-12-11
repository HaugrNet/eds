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

import java.sql.SQLException;
import java.util.Set;

/**
 * <p>Tells whether a failure of a request is a conflict with another request
 * which changed the same rows at the same moment: a deadlock, a
 * serialization failure, a row which was changed or deleted meanwhile, a
 * lock which could not be had, or a foreign key or unique constraint which
 * the other request's change violates. The database has rolled the request
 * back and nothing of it was written, so the answer is that the stone is
 * busy and the request may be sent again, not an error of the stone.</p>
 *
 * <p>It tells the pool of the database having had no free connection for a request
 * ({@link #isStarved(Throwable)}) too: the request was not carried out, and the
 * answer is the same, busy, with a text of its own. {@link #busyMessage(Throwable)}
 * gives the text for either.</p>
 *
 * <p>It also tells the database's refusal of a character it can't store
 * ({@link #isUnstorable(Throwable)}), which is no conflict and is asked first.</p>
 *
 * <p>The request is not repeated by the stone: its credentials are cleared
 * as soon as they are verified, and so can't be used a second time.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class ConflictFailures {

    /** The message of a request which conflicted, the same for every cause, so nothing of the database is told. */
    public static final String MESSAGE = "The request conflicted with another change of the same data and was not carried out; try again shortly.";

    // The text of Agroal 3.2.1 (ConnectionPool and Poolless) when the acquisition timeout passes; a pin test turns red if an upgrade changes it.
    private static final String ACQUISITION_TIMEOUT = "Sorry, acquisition timeout";

    private static final String NO_FREE_CONNECTION = "no free connection";
    private static final String CONFLICT = "conflict";

    /** The message of a request which found no free connection of the database, the same for every cause. */
    public static final String STARVED = "The stone had no free database connection for the request and did not carry it out; try again shortly.";

    // 40001 serialization failure, 40P01 deadlock (PostgreSQL), 55P03 lock not available, 23503 and 23506 a foreign
    // key (PostgreSQL, H2), 23505 a unique constraint, 90131 a concurrent update (H2).
    private static final Set<String> STATES = Set.of("40001", "40P01", "55P03", "23503", "23506", "23505", "90131");
    private static final Set<String> TYPES = Set.of(
            "org.hibernate.StaleStateException",
            "org.hibernate.StaleObjectStateException",
            "org.hibernate.exception.LockAcquisitionException",
            "org.hibernate.exception.LockTimeoutException",
            // What Session.doWork reports for a wait for a lock (the statement of the login lock); JPA's own is below.
            "org.hibernate.PessimisticLockException",
            "jakarta.persistence.OptimisticLockException",
            "jakarta.persistence.PessimisticLockException",
            "jakarta.persistence.LockTimeoutException",
            "jakarta.transaction.RollbackException");
    /** The message of a request with a character the database can't store (U+0000), the same for every field. */
    public static final String UNSTORABLE = "The request holds a character which can't be stored (U+0000).";

    // 22021 character_not_in_repertoire (PostgreSQL): the database's refusal of U+0000, which H2 stores.
    private static final String UNSTORABLE_STATE = "22021";
    private static final int MAX_CAUSES = 12;

    private ConflictFailures() {
        // Utility class, no instances.
    }

    /**
     * Whether the failure, or one of its causes, is a conflict.
     *
     * @param failure The failure
     * @return True for a conflict with another request
     */
    public static boolean isConflict(final Throwable failure) {
        Throwable cause = failure;
        for (int depth = 0; (cause != null) && (depth < MAX_CAUSES); depth++) {
            if (TYPES.contains(cause.getClass().getName())) {
                return true;
            }
            if ((cause instanceof SQLException sql) && (sql.getSQLState() != null) && STATES.contains(sql.getSQLState())) {
                return true;
            }
            cause = cause.getCause();
        }

        return false;
    }

    /**
     * Whether the failure, or one of its causes, is the pool of the database
     * having no free connection within its acquisition timeout (5 s by default).
     * The pool, Agroal 3.2.1, throws an {@code SQLException} without an SQL
     * state and with the text {@link #ACQUISITION_TIMEOUT}; it has no type of
     * its own for it. Any other failure without a state, also the interruption
     * of a request which lost its place, is not taken for it. A failure of
     * the server's own limit of connections (53300) or a refused connection
     * (08xxx) has a state, and is still an error of the database.
     *
     * @param failure The failure
     * @return True for a pool which had no free connection
     */
    public static boolean isStarved(final Throwable failure) {
        Throwable cause = failure;
        for (int depth = 0; (cause != null) && (depth < MAX_CAUSES); depth++) {
            if ((cause instanceof SQLException sql) && (sql.getSQLState() == null) && (sql.getMessage() != null)
                    && sql.getMessage().startsWith(ACQUISITION_TIMEOUT)) {
                return true;
            }
            cause = cause.getCause();
        }

        return false;
    }

    /**
     * The message of the busy answer for the failure: that of a conflict or
     * that of a starved pool, so nothing of the database is told.
     *
     * @param failure The failure
     * @return The message, or null if the stone is not busy but failed
     */
    public static String busyMessage(final Throwable failure) {
        if (isConflict(failure)) {
            return MESSAGE;
        }
        return isStarved(failure) ? STARVED : null;
    }

    /**
     * A fixed word for the cause of a busy answer, for the log: it names the
     * cause without the text of the database, which can hold values.
     *
     * @param failure The failure
     * @return "no free connection" for a starved pool, else "conflict"
     */
    public static String busyCause(final Throwable failure) {
        return isStarved(failure) ? NO_FREE_CONNECTION : CONFLICT;
    }

    /**
     * Whether the failure, or one of its causes, is the database's refusal of a
     * character it can't store. The request can never be carried out as it is,
     * so it is refused, and no retry helps. It has to be asked before
     * {@link #isConflict(Throwable)}: a refusal at the commit arrives as a
     * {@code RollbackException}, which is a conflict by its type.
     *
     * @param failure The failure
     * @return True for a character which can't be stored
     */
    public static boolean isUnstorable(final Throwable failure) {
        Throwable cause = failure;
        for (int depth = 0; (cause != null) && (depth < MAX_CAUSES); depth++) {
            if ((cause instanceof SQLException sql) && UNSTORABLE_STATE.equals(sql.getSQLState())) {
                return true;
            }
            cause = cause.getCause();
        }

        return false;
    }
}
