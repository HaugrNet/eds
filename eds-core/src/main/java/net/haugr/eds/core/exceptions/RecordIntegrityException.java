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
 * <p>A stored record which grants authority failed the check of its seal:
 * someone changed it in the database without the MasterKey. The message is
 * fixed and says nothing of the record.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class RecordIntegrityException extends EDSException {

    /** The answer, which names neither table nor record. */
    public static final String MESSAGE = "The request can't be completed: a stored record failed its integrity check.";

    /** {@link Constants#SERIAL_VERSION_UID}. */
    @Serial
    private static final long serialVersionUID = Constants.SERIAL_VERSION_UID;

    public RecordIntegrityException() {
        super(ReturnCode.INTEGRITY_ERROR, MESSAGE);
    }
}
