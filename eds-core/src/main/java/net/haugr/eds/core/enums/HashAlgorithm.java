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
package net.haugr.eds.core.enums;

/**
 * <p>The EDS Hash algorithms. The algorithm of the setting is the one new
 * checksums of content are made with, and this enum is also the list of
 * what a stored checksum may name (see {@code Checksum}): adding a member
 * is a decision about the stored format, as a stone without it fails the
 * content which names it.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
public enum HashAlgorithm {

    SHA_384("SHA-384", 48),
    SHA_512("SHA-512", 64);

    // =========================================================================
    // Internal Functionality
    // =========================================================================

    private final String algorithm;
    private final int digestLength;

    HashAlgorithm(final String algorithm, final int digestLength) {
        this.algorithm = algorithm;
        this.digestLength = digestLength;
    }

    /**
     * The name of the algorithm for the JCA, which is also the tag of a stored checksum.
     *
     * @return The JCA name, e.g. SHA-512
     */
    public String getAlgorithm() {
        return algorithm;
    }

    /**
     * The length of a digest of the algorithm.
     *
     * @return Bytes of the digest
     */
    public int getDigestLength() {
        return digestLength;
    }

    /**
     * Finds the algorithm of a JCA name, exactly as {@link #getAlgorithm()}
     * spells it (the JCA itself is case-insensitive, a stored tag is not).
     *
     * @param jcaName The name, may be null
     * @return The algorithm, or null if the name is none of them
     */
    public static HashAlgorithm find(final String jcaName) {
        for (final HashAlgorithm candidate : values()) {
            if (candidate.algorithm.equals(jcaName)) {
                return candidate;
            }
        }

        return null;
    }
}
