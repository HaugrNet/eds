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
package net.haugr.eds.core.model;

import java.util.Base64;
import java.util.regex.Pattern;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.core.enums.HashAlgorithm;

/**
 * <p>The stored form of the checksum of a Data Object's encrypted content
 * (the column eds_data.checksum): {@code <JCA name>:<Base64 digest>}, e.g.
 * {@code SHA-512:} and 88 characters. The algorithm is stored with the
 * digest, so a change of the hash algorithm setting applies to content
 * written from then on, and stored content keeps verifying with the
 * algorithm it names (DATA.md, "The checksum"). The tag and the digest are one
 * value, written by one statement.</p>
 *
 * <p>The allowed tags are the members of {@link HashAlgorithm}, spelled
 * exactly; a tag is never handed to the JCA unless it was found there. A
 * value which is not of this form, or names another algorithm, is not a
 * checksum this stone wrote, and the content fails verification; it is never
 * checked with the algorithm of the setting. This is no security control:
 * the checksum is unkeyed and a writer of the database can compute it, the
 * GCM tags decide. The form is bounded, not authenticated.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class Checksum {

    private static final char SEPARATOR = ':';
    private static final Pattern BASE64 = Pattern.compile("[A-Za-z0-9+/]+={0,2}");

    private Checksum() {
        // Utility class.
    }

    /**
     * The stored form of a digest.
     *
     * @param algorithm The algorithm the digest was made with
     * @param digest    The digest
     * @return The tag, a colon and the Base64 encoded digest
     */
    public static String format(final HashAlgorithm algorithm, final byte[] digest) {
        return algorithm.getAlgorithm() + SEPARATOR + Base64.getEncoder().encodeToString(digest);
    }

    /**
     * The algorithm a stored checksum names, which is the part before the
     * first colon, found exactly. The rest of the value is not looked at,
     * see {@link #isWellFormed(String)}.
     *
     * @param stored The stored checksum, may be null
     * @return The algorithm, or null if there is none, or the name is unknown
     */
    public static HashAlgorithm algorithmOf(final String stored) {
        if (stored == null) {
            return null;
        }
        final int separator = stored.indexOf(SEPARATOR);

        return (separator < 0) ? null : HashAlgorithm.find(stored.substring(0, separator));
    }

    /**
     * Checks that a stored value is a checksum of this stone: it names an
     * allowed algorithm, and the rest is the canonical Base64 text (with
     * padding, the standard alphabet, no blanks) of a digest of that
     * algorithm's length.
     *
     * @param stored The stored value, may be null
     * @return True if it is of the form {@link #format(HashAlgorithm, byte[])} makes
     */
    public static boolean isWellFormed(final String stored) {
        final HashAlgorithm algorithm = algorithmOf(stored);
        if ((algorithm == null) || (stored.length() > Constants.MAX_STRING_LENGTH)) {
            return false;
        }
        final String encoded = stored.substring(stored.indexOf(SEPARATOR) + 1);
        // The strict form only: the standard alphabet with its padding, which the decoder of the JDK accepts as the one text of the digest.
        if ((encoded.length() != 4 * ((algorithm.getDigestLength() + 2) / 3)) || !BASE64.matcher(encoded).matches()) {
            return false;
        }
        final byte[] digest = Base64.getDecoder().decode(encoded);

        return (digest.length == algorithm.getDigestLength()) && Base64.getEncoder().encodeToString(digest).equals(encoded);
    }
}
