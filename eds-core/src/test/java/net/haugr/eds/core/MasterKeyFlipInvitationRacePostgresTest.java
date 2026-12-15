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

/** The flip of the MasterKey against an acceptance in flight, on PostgreSQL (-Pit, when a test database is configured). */
final class MasterKeyFlipInvitationRacePostgresTest extends AbstractMasterKeyFlipInvitationRaceTest {

    @Override
    LockDatabase freshDatabase() throws SQLException {
        final String url = StoreTestDatabases.postgresqlUrl("eds_flip_invitation_race");
        assumeTrue(url != null, "No PostgreSQL test database configured");
        return LockDatabase.postgresql(url, "eds-flip-invitation-race");
    }
}
