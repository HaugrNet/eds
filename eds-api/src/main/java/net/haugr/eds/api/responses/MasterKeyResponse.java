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
package net.haugr.eds.api.responses;

import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import net.haugr.eds.api.common.ByteArrayAdapter;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.Utilities;

import jakarta.json.bind.annotation.JsonbProperty;
import jakarta.json.bind.annotation.JsonbTypeAdapter;
import java.io.Serial;

/**
 * <p>The response from the MasterKey request is limited to error information,
 * or information about the successful changing or altering a key. The message
 * from the response will provide more detailed information about what happened
 * internally.</p>
 *
 * <p>Please see {@link EDSResponse} for information about the result of the
 * processing.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
@Schema(description = "Result of a MasterKey request; returnMessage says what happened.")
public final class MasterKeyResponse extends EDSResponse {

    /** {@link Constants#SERIAL_VERSION_UID}. */
    @Serial
    private static final long serialVersionUID = Constants.SERIAL_VERSION_UID;

    /** The account recovery code. */
    @Schema(description = "The account recovery code of the System Administrator, Base64-encoded, 32 bytes: returned when the stone made a new one, "
            + "when the request claimed a fresh stone, or when the System Administrator gave the MasterKey with the old code "
            + "(credential type RECOVERY), which burns it. Shown only here; the stone keeps no copy.",
            type = SchemaType.STRING, format = "byte")
    @JsonbProperty(Constants.FIELD_RECOVERY_KEY)
    @JsonbTypeAdapter(ByteArrayAdapter.class)
    private byte[] recoveryKey = null;

    // =========================================================================
    // Object Constructors
    // =========================================================================

    /**
     * Empty Constructor, to use if the setters are invoked. This is required
     * for WebServices to work properly.
     */
    public MasterKeyResponse() {
        // Empty Constructor, required for WebServices
    }

    /**
     * Error Constructor, used if an error occurred, and the request could not
     * complete successfully.
     *
     * @param returnCode    The EDS Return Code
     * @param returnMessage The EDS Return Message
     */
    public MasterKeyResponse(final ReturnCode returnCode, final String returnMessage) {
        super(returnCode, returnMessage);
    }

    /**
     * Set the account recovery code.
     *
     * @param recoveryKey The account recovery code, 32 bytes
     */
    public void setRecoveryKey(final byte[] recoveryKey) {
        this.recoveryKey = Utilities.copy(recoveryKey);
    }

    /**
     * Retrieves the account recovery code, which is only returned when a new one was made.
     *
     * @return The account recovery code, or null
     */
    public byte[] getRecoveryKey() {
        return Utilities.copy(recoveryKey);
    }
}
