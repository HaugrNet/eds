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
package net.haugr.eds.core.model.entities;

import java.text.Normalizer;

/**
 * <p>The form of a name which is compared when two names must not differ by
 * case only: the name in lower case. It is stored with the name (columns
 * {@code name_lower}), with a unique constraint on it, so the database, and
 * not the order of two requests, decides whether a name is taken. A column of
 * the same form, written by the application, works on every supported database
 * where an index on {@code lower(name)} does not.</p>
 *
 * <p>The form is made in Java, one character at a time, and so the same on
 * every database and every locale. The name is put in Unicode normal form C first, so a name written
 * with combining characters is the same name as the precomposed one. A character is never turned into more than
 * one, so the form is as long as the (normalised) name, and fits the column of the name.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class CaseFolding {

    private CaseFolding() {
        // Utility class, no instances.
    }

    /**
     * The name in lower case, character by character.
     *
     * @param name The name, or null
     * @return The lower case form, null for null
     */
    public static String of(final String name) {
        if (name == null) {
            return null;
        }

        final String composed = Normalizer.normalize(name, Normalizer.Form.NFC);
        final StringBuilder lower = new StringBuilder(composed.length());
        composed.codePoints().forEach(codePoint -> lower.appendCodePoint(Character.toLowerCase(codePoint)));

        return lower.toString();
    }
}
