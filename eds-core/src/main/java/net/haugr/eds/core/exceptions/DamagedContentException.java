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
 * A malformed header or impossible length found before the content could be read.
 * Identifies the version of the row to mark after the failed request rolls back.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class DamagedContentException extends EDSException {

    @Serial
    private static final long serialVersionUID = Constants.SERIAL_VERSION_UID;

    private final long dataId;
    private final String objectId;
    private final String checksum;

    public DamagedContentException(final long dataId, final String objectId, final String checksum, final EDSException cause) {
        super(cause.getReturnCode(), cause.getMessage(), cause);
        this.dataId = dataId;
        this.objectId = objectId;
        this.checksum = checksum;
    }

    public long dataId() {
        return dataId;
    }

    public String objectId() {
        return objectId;
    }

    public String checksum() {
        return checksum;
    }
}
