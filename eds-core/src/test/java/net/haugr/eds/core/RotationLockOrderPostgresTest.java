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

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.SQLException;
import net.haugr.eds.core.model.StoreTestDatabases;
import org.junit.jupiter.api.BeforeAll;

/**
 * <p>The lock order tests on PostgreSQL, the database of the release: the
 * same tests, with its row locks and its way of telling who waits. They run
 * only with a PostgreSQL test database ({@link StoreTestDatabases}), as in
 * -Pit.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class RotationLockOrderPostgresTest extends AbstractRotationLockOrderTest {

    @BeforeAll
    static void openDatabase() throws SQLException {
        // A run has a schema and session name of its own: another run on the same PostgreSQL neither drops
        // this schema nor has its waiting sessions counted here.
        final long run = ProcessHandle.current().pid();
        final String url = StoreTestDatabases.postgresqlUrl("eds_lock_order_" + run);
        assumeTrue(url != null, "No PostgreSQL test database configured");
        use(LockDatabase.postgresql(url, "eds-lock-order-" + run));
    }
}
