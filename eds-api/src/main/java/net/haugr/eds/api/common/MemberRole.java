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
package net.haugr.eds.api.common;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

/**
 * <p>Each Member of EDS has some general permissions defined, which is linked
 * to their Role in the system. The default role for members is "STANDARD", and
 * for administrators it is "ADMIN".</p>
 *
 * @author Kim Jensen
 * @since EDS 1.1
 */
@Schema(description = "A Member's role in EDS. Values: ADMIN (an administrator: creates and invites users, reads the Members and Circles of the stone; "
        + "a stone may have several administrators, but one of them, the Stone Administrator (the account which claimed the stone, "
        + "marked by firstAdministrator), alone changes the settings, the features "
        + "and the Data Types, deletes accounts, gives the MasterKey, makes or unmakes administrators, and runs any Circle), STANDARD (regular Member). An invitation always makes a STANDARD Member.")
public enum MemberRole {

    /** Administrator Role. */
    ADMIN,
    /** Standard Role. */
    STANDARD
}
