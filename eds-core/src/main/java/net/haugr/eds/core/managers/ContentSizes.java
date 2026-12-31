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
package net.haugr.eds.core.managers;

import net.haugr.eds.core.exceptions.CryptoException;
import net.haugr.eds.core.exceptions.DamagedContentException;
import net.haugr.eds.core.exceptions.UnsupportedFormatException;
import net.haugr.eds.core.jce.DataFormat;
import net.haugr.eds.core.model.EncryptedDataStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>The size of the content in Metadata (RUNTIME.md, "Content in JSON").
 * The size is the plaintext size, computed from the stored length and the chunk
 * size in the header (DATA.md, "Format, version 1"), so the content itself is
 * never read.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ContentSizes {

    private static final Logger LOGGER = LoggerFactory.getLogger(ContentSizes.class);

    private ContentSizes() {
        // Utility class.
    }

    record Checked(DataFormat.Header header, long size) {
    }

    /** Reads for a download, token or fetch must distinguish damaged content from a version this stone cannot read. */
    static Checked check(final EncryptedDataStore.StoredHead stored, final long dataId, final String objectId, final String checksum) {
        final DataFormat.Header header;
        final long size;
        try {
            header = DataFormat.Header.read(stored.head());
            size = DataFormat.plaintextLength(stored.storedLength(), header.chunkSize());
        } catch (UnsupportedFormatException e) {
            throw e;
        } catch (CryptoException e) {
            throw new DamagedContentException(dataId, objectId, checksum, e);
        }

        return new Checked(header, size);
    }

    /**
     * The plaintext size of stored content.
     *
     * @param head Stored length and at least the header
     * @return Size, or null if the header can't be read
     */
    static Long size(final EncryptedDataStore.StoredHead head) {
        try {
            final long size = DataFormat.plaintextLength(head.storedLength(), DataFormat.Header.read(head.head()).chunkSize());
            return (size >= 0) ? size : null;
        } catch (CryptoException e) {
            // Content whose header can't be read is listed without a size.
            LOGGER.debug("The size of stored content is unknown, as its header can't be read.", e);
            return null;
        }
    }
}
