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
package net.haugr.eds.api.requests;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

/**
 * <p>The request to replace the MasterKey with the next one, which the stones
 * have beside it (RUNNING.md, "Replacing the MasterKey"). It carries only the
 * credentials of the Stone Administrator: the new MasterKey is not sent, each
 * stone has it from its source, or from an earlier MasterKey request.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@Schema(description = "Request to replace the MasterKey (Stone Administrator only). The new MasterKey is not sent: every stone must have it already, from "
        + "its source beside the current one at the start (EDS_MASTERKEY_NEXT_URL) or from nextSecret of POST /masterKey, and the request is refused unless this stone has it, it is not the current "
        + "MasterKey and it has the strength of one. Only one replacement runs at a time.")
public final class MasterKeyRotationRequest extends Authentication {

    // =========================================================================
    // Standard Methods (Constructor, Setters & Getters)
    // =========================================================================

    public MasterKeyRotationRequest() {
        // Generating JavaDoc requires an explicit Constructor, SonarQube
        // requires explicit comment in empty methods, hence this comment
        // for the default, empty, constructor.
    }
}
