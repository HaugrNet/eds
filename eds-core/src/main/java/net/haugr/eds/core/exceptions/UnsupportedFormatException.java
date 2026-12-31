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

import java.io.Serial;
import net.haugr.eds.api.common.Constants;

/**
 * Stored content names a version of the format which this stone does not know. It can't be read, but that alone does
 * not make it damaged: a newer stone may have written it.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class UnsupportedFormatException extends CryptoException {

    @Serial
    private static final long serialVersionUID = Constants.SERIAL_VERSION_UID;

    /**
     * @param version The version which the header names
     */
    public UnsupportedFormatException(final byte version) {
        super("Unsupported data format version " + version + '.');
    }
}
