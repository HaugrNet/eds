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

import java.sql.Connection;
import java.sql.SQLException;

/**
 * <p>A transaction on a connection which commits by itself otherwise. What
 * was not committed when it is closed is undone, whatever ended it, an
 * {@link Error} included: JDBC commits an open transaction when auto-commit is
 * switched on again, and so does the pool when it takes a connection back.</p>
 *
 * <p>Made for a try-with-resources, so a failure of the rollback does not hide
 * what ended the transaction: it is added to it. Auto-commit is not switched on
 * after a rollback which failed.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class LocalTransaction implements AutoCloseable {

    private final Connection connection;
    private final boolean autoCommit;

    private LocalTransaction(final Connection connection, final boolean autoCommit) {
        this.connection = connection;
        this.autoCommit = autoCommit;
    }

    /**
     * Begins a transaction.
     *
     * @param connection The connection, which gets its auto-commit mode back at the end
     * @return The transaction
     * @throws SQLException If the auto-commit mode can't be changed
     */
    static LocalTransaction begin(final Connection connection) throws SQLException {
        final boolean autoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);

        return new LocalTransaction(connection, autoCommit);
    }

    /**
     * Commits what was done so far.
     *
     * @throws SQLException If the commit fails
     */
    void commit() throws SQLException {
        connection.commit();
    }

    // After a commit there is nothing to undo.
    @Override
    public void close() throws SQLException {
        connection.rollback();
        connection.setAutoCommit(autoCommit);
    }
}
