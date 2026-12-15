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

import java.util.UUID;

/** The flip of the MasterKey against an acceptance in flight, on H2. */
final class MasterKeyFlipInvitationRaceH2Test extends AbstractMasterKeyFlipInvitationRaceTest {

    @Override
    LockDatabase freshDatabase() {
        return LockDatabase.h2("flip-invitation-race-" + UUID.randomUUID());
    }
}
