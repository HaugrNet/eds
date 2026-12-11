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
package net.haugr.eds.core.socket;

import java.util.function.Consumer;
import java.util.function.LongConsumer;
import net.haugr.eds.core.peers.Peers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>Reads the bodies of the messages of the other stones (PLAN.md, Several
 * stones on one database). A stone of another version, or a message which was
 * damaged, may have a body of another shape than this stone expects; such a
 * message is ignored, with one short line in the log, and no stack trace. The
 * line names the type of the message and the stone, never the body.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class PeerBodies {

    private static final Logger LOGGER = LoggerFactory.getLogger(PeerBodies.class);

    private PeerBodies() {
        // Utility class.
    }

    /**
     * Splits the body at its line feeds into exactly the given number of
     * fields; the last one keeps any line feeds of its own.
     *
     * @param message The message
     * @param count   How many fields the body must have, at least 1
     * @return The fields, or an empty array (and logged) if the body has fewer
     */
    public static String[] fields(final Peers.Message message, final int count) {
        final String[] parts = message.body().split("\n", count);
        if (parts.length < count) {
            ignored(message);
            return new String[0];
        }

        return parts;
    }

    /**
     * Hands the fields of the body to the action, if it has them; else the
     * message is ignored (and logged).
     *
     * @param message The message
     * @param count   How many fields the body must have, at least 1
     * @param action  What is done with the fields
     */
    public static void withFields(final Peers.Message message, final int count, final Consumer<String[]> action) {
        final String[] parts = fields(message, count);
        if (parts.length > 0) {
            action.accept(parts);
        }
    }

    /**
     * Hands the body, read as one number (an internal ID), to the action; if
     * it isn't one, the message is ignored (and logged).
     *
     * @param message The message
     * @param action  What is done with the number
     */
    public static void withId(final Peers.Message message, final LongConsumer action) {
        final long id;
        try {
            id = Long.parseLong(message.body());
        } catch (NumberFormatException _) {
            ignored(message);
            return;
        }
        action.accept(id);
    }

    /**
     * Logs that a message is ignored as its body isn't what this stone
     * expects: its type and the stone which sent it, not the body.
     *
     * @param message The message
     */
    public static void ignored(final Peers.Message message) {
        LOGGER.warn("A '{}' message of the stone {} was ignored: its body isn't what this stone expects, is it of another version?", message.type(), message.stone());
    }
}
