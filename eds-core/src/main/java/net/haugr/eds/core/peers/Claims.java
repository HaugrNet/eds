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
package net.haugr.eds.core.peers;

import java.util.concurrent.atomic.AtomicReference;

/**
 * <p>What only one stone of a database does at a time (PLAN.md, Several stones
 * on one database): the rotation of the secret of a Circle, and the sanity
 * job. A stone claims it before it starts, and holds the claim until it has
 * done; a stone which fails to get it leaves the work to the stone which has
 * it. A claim of a stone which dies is gone with it, so another stone may take
 * the work up.</p>
 *
 * <p>A claim keeps two stones from doing the same work; it is not what keeps
 * the data right. A rotation locks the Circle's row where it matters and
 * re-encrypts each object under that object's row lock, so two jobs would only
 * do the work twice.</p>
 *
 * <p>Without a source (a stone on H2, and the tests), every claim is given:
 * the stone is alone.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class Claims {

    /** The kind of the claim of a Circle's rotation. */
    public static final int ROTATION = 1;
    /** The kind of the claim of the sanity job. */
    public static final int SANITY = 2;

    /** The job which replaces the MasterKey: one stone of the database runs it. */
    public static final int MASTERKEY = 3;

    /**
     * The highest kind of a claim. The top byte of a key is the kind, and the
     * keys of the locks which a transaction takes for the schema and the setup
     * ({@code 0x45...}) have 0x45 there: a kind below 0x40 can never be equal to
     * one of them.
     */
    public static final int MAX_KIND = 0x3F;

    /** The number of bits of the id in a key; the kind is above them. */
    private static final int ID_BITS = 56;
    private static final long ID_LIMIT = 1L << ID_BITS;

    private static final AtomicReference<Source> SOURCE = new AtomicReference<>();
    private static final Claim ALONE = () -> { };

    private Claims() {
        // Utility class.
    }

    /**
     * The key of a claim: one 64 bit number, the kind in the top byte and the
     * id in the 56 bits below, so two claims have the same key only if they
     * have the same kind and the same id; no hash, no collision. It is what
     * the database locks (PLAN.md, Several stones on one database). The ids are
     * sequences which count up from one, so 2^56 is out of reach.
     *
     * @param kind The kind of work, 1 to {@value #MAX_KIND}
     * @param id   Which one of the kind, from 0 to 2^56 - 1
     * @return The key
     * @throws IllegalArgumentException if the kind or the id is out of its range
     */
    public static long key(final int kind, final long id) {
        if ((kind < 1) || (kind > MAX_KIND)) {
            throw new IllegalArgumentException("The kind of a claim is 1 to " + MAX_KIND + ", not " + kind);
        }
        if ((id < 0) || (id >= ID_LIMIT)) {
            throw new IllegalArgumentException("The id of a claim is 0 to 2^56 - 1, not " + id);
        }

        return ((long) kind << ID_BITS) | id;
    }

    /** A claim, held until it is closed. */
    @FunctionalInterface
    public interface Claim extends AutoCloseable {
        /** Lets the work go to another stone. */
        @Override
        void close();
    }

    /** Where the claims are made: the database, which every stone of it asks. */
    @FunctionalInterface
    public interface Source {
        /**
         * Claims the work, if no other stone has it.
         *
         * @param kind The kind of work
         * @param id   Which one of the kind
         * @return The claim, or null if another stone has the work
         */
        Claim tryClaim(int kind, long id);
    }

    /**
     * Installs where the claims are made; null removes it.
     *
     * @param source Makes the claims
     */
    public static void install(final Source source) {
        SOURCE.set(source);
    }

    /**
     * Claims a work for this stone.
     *
     * @param kind The kind of work
     * @param id   Which one of the kind
     * @return The claim, or null if another stone has the work
     * @throws IllegalArgumentException if the kind or the id is out of its range (see {@link #key})
     */
    public static Claim tryClaim(final int kind, final long id) {
        key(kind, id);
        final Source source = SOURCE.get();

        return (source == null) ? ALONE : source.tryClaim(kind, id);
    }
}
