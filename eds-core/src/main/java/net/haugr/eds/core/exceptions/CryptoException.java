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
package net.haugr.eds.core.exceptions;

import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;

import java.io.Serial;

/**
 * <p>Crypto Exception, thrown if an error occurred from invoking the JCE logic
 * or in the Crypto components.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
public final class CryptoException extends EDSException {

    /** {@link Constants#SERIAL_VERSION_UID}. */
    @Serial
    private static final long serialVersionUID = Constants.SERIAL_VERSION_UID;

    /** Whether the stored content names a version of the format which this stone does not know. */
    private final boolean unknownFormat;

    /**
     * Business Case Constructor, for simple examples where the logic is not
     * permitting a given action.
     *
     * @param message Error description
     */
    public CryptoException(final String message) {
        this(message, false);
    }

    private CryptoException(final String message, final boolean unknownFormat) {
        super(ReturnCode.CRYPTO_ERROR, message);
        this.unknownFormat = unknownFormat;
    }

    /**
     * Stored content names a version of the format which this stone does not know. It can't be read, but that alone does
     * not make it damaged: a newer stone may have written it.
     *
     * @param version The version which the header names
     * @return The failure
     */
    public static CryptoException unknownFormat(final byte version) {
        return new CryptoException("Unsupported data format version " + version + '.', true);
    }

    /**
     * @return True if the content is of a version of the format which this stone does not know
     */
    public boolean isUnknownFormat() {
        return unknownFormat;
    }

    /**
     * To prevent that too much information about the underlying system is
     * exposed via the error text, the Cause must be separate from the message:
     * the message is a fixed text of EDS, never the one of the cause, which
     * reaches the log only.
     *
     * @param message Error description
     * @param cause   Cause of the error
     */
    public CryptoException(final String message, final Throwable cause) {
        super(ReturnCode.CRYPTO_ERROR, message, cause);
        this.unknownFormat = false;
    }

    /**
     * A failure of the JCE, or of another library: its text says how the
     * library works inside, and is no answer for the client, so the message is
     * the fixed {@value #FAILED}; the cause goes to the log.
     *
     * @param cause Cause of the error
     */
    public CryptoException(final Throwable cause) {
        super(ReturnCode.CRYPTO_ERROR, FAILED, cause);
        this.unknownFormat = false;
    }

    /** The answer to a cryptographic operation which failed in the JCE. */
    public static final String FAILED = "A cryptographic operation failed.";
}
