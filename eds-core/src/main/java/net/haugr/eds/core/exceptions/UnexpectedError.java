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

import java.security.SecureRandom;
import java.util.HexFormat;

/**
 * <p>What a client is told when something unexpected failed: a fixed text and
 * a reference, never the message of the exception, which may hold an SQL
 * statement, a name of the implementation or a value of the request. The
 * log of the stone has the details under the same reference.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class UnexpectedError {

    // Four random bytes: eight hexadecimal characters.
    private static final int REFERENCE_BYTES = 4;
    private static final SecureRandom RANDOM = new SecureRandom();

    private UnexpectedError() {
        // Utility class.
    }

    /**
     * A new reference, to log with the details and to tell the client.
     *
     * @return A short random text
     */
    public static String newReference() {
        final byte[] bytes = new byte[REFERENCE_BYTES];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    /**
     * The text for a client.
     *
     * @param reference The reference, see {@link #newReference()}
     * @return The message, which tells nothing of the cause
     */
    public static String message(final String reference) {
        return "An unexpected error occurred; the log of the stone has the details under the reference " + reference + '.';
    }
}
