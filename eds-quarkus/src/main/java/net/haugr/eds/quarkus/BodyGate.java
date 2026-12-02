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
package net.haugr.eds.quarkus;

import java.util.HashMap;
import java.util.Map;

/**
 * <p>What the bodies which the stone receives may hold at once (see
 * {@link BodyLimit}): a source has at most {@link #perSource()} bodies which
 * have not arrived yet, and all bodies together, arrived or not, at most
 * {@link #budget()} bytes in memory, which a body takes as its bytes arrive,
 * not as its length announces, so holding memory costs the client the same
 * bandwidth. A request without a source (the tests' own) only counts towards
 * the bytes.</p>
 *
 * <p>The counts of the sources are kept for the sources with a body under
 * way only, so there are never more of them than bodies.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class BodyGate {

    private final Object lock = new Object();
    private final Map<String, Integer> unfinished = new HashMap<>();
    private final int perSource;
    private final long budget;
    private long held = 0;

    /**
     * @param perSource Bodies under way of one source at once
     * @param budget    Bytes of all bodies in memory at once
     */
    BodyGate(final int perSource, final long budget) {
        this.perSource = perSource;
        this.budget = budget;
    }

    int perSource() {
        return perSource;
    }

    long budget() {
        return budget;
    }

    /**
     * Lets a body of the source start, if the source has fewer than its share under way.
     *
     * @param source The source, or null for none
     * @return Whether it may start; if so, {@link #arrived(String)} must follow once
     */
    boolean start(final String source) {
        if (source == null) {
            return true;
        }
        synchronized (lock) {
            final int count = unfinished.getOrDefault(source, 0);
            if (count >= perSource) {
                return false;
            }
            unfinished.put(source, count + 1);
            return true;
        }
    }

    /**
     * A body of the source is no longer under way: it arrived, or was given up.
     *
     * @param source The source, or null for none
     */
    void arrived(final String source) {
        if (source == null) {
            return;
        }
        synchronized (lock) {
            final Integer count = unfinished.get(source);
            if ((count == null) || (count <= 1)) {
                unfinished.remove(source);
            } else {
                unfinished.put(source, count - 1);
            }
        }
    }

    /**
     * Takes bytes of the budget for a part of a body which arrived.
     *
     * @param bytes The bytes
     * @return Whether they fit; if not, nothing is taken
     */
    boolean take(final long bytes) {
        synchronized (lock) {
            if ((held + bytes) > budget) {
                return false;
            }
            held += bytes;
            return true;
        }
    }

    /**
     * Gives bytes back, once the body they were taken for is no longer held.
     *
     * @param bytes The bytes taken
     */
    void give(final long bytes) {
        synchronized (lock) {
            held = Math.max(0, held - bytes);
        }
    }

    /** Bytes held now. */
    long held() {
        synchronized (lock) {
            return held;
        }
    }

    /** Bodies of the source under way now. */
    int underWay(final String source) {
        synchronized (lock) {
            return unfinished.getOrDefault(source, 0);
        }
    }

    /** Sources with a body under way now. */
    int sources() {
        synchronized (lock) {
            return unfinished.size();
        }
    }
}
