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

import jakarta.persistence.EntityManager;
import java.sql.PreparedStatement;
import org.hibernate.Session;

/**
 * <p>The queue before the row of a Member or a Trustee, an advisory lock of
 * PostgreSQL. A request passes it, shared, before it holds or locks the row;
 * who must come to an end takes it alone before it waits for the row, as
 * requests which hold a row one over the other would keep it off for as long as
 * they come: the job which replaces the MasterKey, and a request which deletes or
 * invalidates an account or changes its role. Who takes it alone hasn't passed it
 * before: two who have would wait for each other.</p>
 *
 * <p>The queue only gives the order; what a request relies on is kept by the
 * lock of the row. It comes before the flush: a transaction which has written
 * the row and then waits here for the job is a deadlock. Each pass takes a
 * place in the lock table of the database until the commit, so a transaction
 * which locks many rows doesn't pass, and holds none of them later. The locks
 * have two numbers, the other advisory locks of EDS one, so they never meet.
 * H2 needs no queue: everybody waits for a held row there.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public enum Turnstile {
    /** "EDMB" and "EDTR". */
    MEMBERS(0x45444D42), TRUSTEES(0x45445452);

    private final int table;

    Turnstile(final int table) {
        this.table = table;
    }

    /** Passes the queue of the row, beside the others who pass. */
    void pass(final EntityManager entityManager, final long id) {
        queue(entityManager, false, id);
    }

    /** Takes the queue of the row alone, in a transaction which has no lock yet. */
    public void take(final EntityManager entityManager, final long id) {
        queue(entityManager, true, id);
    }

    /** Not a query, so nothing is flushed. Two IDs with the same lower half share a queue, which only costs time. */
    private void queue(final EntityManager entityManager, final boolean alone, final long id) {
        entityManager.unwrap(Session.class).doWork(connection -> {
            if ("PostgreSQL".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName())) {
                try (PreparedStatement statement = connection.prepareStatement(alone ? "SELECT pg_advisory_xact_lock(?, ?)" : "SELECT pg_advisory_xact_lock_shared(?, ?)")) {
                    statement.setInt(1, table);
                    statement.setInt(2, (int) id);
                    statement.execute();
                }
            }
        });
    }
}
