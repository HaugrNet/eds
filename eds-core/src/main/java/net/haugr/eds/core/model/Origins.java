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

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * <p>The origins of {@code eds.cors.value}, the pages of other addresses
 * which may call the stone from a browser: separated by commas or blanks,
 * each an origin of HTTPS (a host name, an IPv4 or a bracketed IPv6 address,
 * and an optional port), or of plain HTTP on the loopback, for a Rune in
 * development ({@code http://localhost:5173}). Nothing more: no path, no
 * {@code *}, which would let every page read the answers, and no
 * {@code null}, the origin of the pages without one of their own (sandboxed
 * frames, {@code data:} and {@code file:} pages).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class Origins {

    /** The origins of the setting are separated by commas or blanks. */
    public static final Pattern SEPARATORS = Pattern.compile("[,\\s]+");

    private static final String LABEL = "[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?";
    private static final String PORT = "(?::([0-9]{1,5}))?";
    private static final Pattern ORIGIN = Pattern.compile("(?:https://(?:" + LABEL + "(?:\\." + LABEL + ")*|\\[[0-9a-f:.]{2,45}])" + PORT
            + "|http://(?:localhost|127\\.0\\.0\\.1|\\[::1])" + PORT + ')', Pattern.CASE_INSENSITIVE);
    private static final int MAX_LENGTH = 270;
    private static final int MAX_PORT = 65_535;

    private Origins() {
        // Utility class.
    }

    /**
     * Whether the entry is an origin the setting may hold.
     *
     * @param entry One entry of the setting
     * @return True if it is one
     */
    public static boolean isOrigin(final String entry) {
        if ((entry == null) || (entry.length() > MAX_LENGTH)) {
            return false;
        }
        final Matcher matcher = ORIGIN.matcher(entry);
        if (!matcher.matches()) {
            return false;
        }
        final String port = (matcher.group(1) != null) ? matcher.group(1) : matcher.group(2);
        if (port == null) {
            return true;
        }
        final int number = Integer.parseInt(port);
        return (number >= 1) && (number <= MAX_PORT);
    }

    /**
     * The first entry of a value of the setting which is no origin.
     *
     * @param setting The value, origins separated by commas or blanks; null for none
     * @return The entry which is no origin, or null if all are
     */
    public static String notAnOrigin(final String setting) {
        if (setting == null) {
            return null;
        }
        for (final String entry : SEPARATORS.split(setting.trim())) {
            if (!entry.isEmpty() && !isOrigin(entry)) {
                return entry;
            }
        }
        return null;
    }
}
