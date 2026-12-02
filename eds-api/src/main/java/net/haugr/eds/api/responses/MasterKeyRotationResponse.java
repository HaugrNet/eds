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

import jakarta.json.bind.annotation.JsonbProperty;
import java.io.Serial;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

/**
 * <p>The answer to the request to replace the MasterKey: the replacement has
 * started, and runs in the background. Its progress is in the numbers of the
 * status ({@code masterKeyRotationRemaining}, {@code masterKeyVersion}).</p>
 *
 * <p>Please see {@link EDSResponse} for information about the result of the
 * processing.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@Schema(description = "Result of the request to replace the MasterKey: the version it has now and the version which replaces it.")
public final class MasterKeyRotationResponse extends EDSResponse {

    /** {@link Constants#SERIAL_VERSION_UID}. */
    @Serial
    private static final long serialVersionUID = Constants.SERIAL_VERSION_UID;

    @Schema(description = "The version of the current MasterKey, which seals what is written until the new one takes over.")
    @JsonbProperty(Constants.FIELD_VERSION)
    private Integer version = null;

    @Schema(description = "The version of the MasterKey which replaces it, which every stored value is being sealed with.")
    @JsonbProperty(Constants.FIELD_NEXT_VERSION)
    private Integer nextVersion = null;

    // =========================================================================
    // Object Constructors
    // =========================================================================

    /**
     * Empty Constructor, to use if the setters are invoked. This is required
     * for WebServices to work properly.
     */
    public MasterKeyRotationResponse() {
        // Empty Constructor, required for WebServices
    }

    /**
     * Error Constructor, used if an error occurred, and the request could not
     * complete successfully.
     *
     * @param returnCode    The EDS Return Code
     * @param returnMessage The EDS Return Message
     */
    public MasterKeyRotationResponse(final ReturnCode returnCode, final String returnMessage) {
        super(returnCode, returnMessage);
    }

    public void setVersion(final Integer version) {
        this.version = version;
    }

    public Integer getVersion() {
        return version;
    }

    public void setNextVersion(final Integer nextVersion) {
        this.nextVersion = nextVersion;
    }

    public Integer getNextVersion() {
        return nextVersion;
    }
}
