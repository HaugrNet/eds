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
import net.haugr.eds.core.services.BodyCounter;

/**
 * <p>What the bodies which the stone receives may hold at once (see
 * {@link BodyLimit}): a source has at most {@link #perSource()} bodies which
 * have not arrived yet, and the bodies of a class, arrived or not, at most
 * the bytes of the {@link BodyPool} of the class ({@link #budget(BodyPool)}),
 * which a body takes as its bytes arrive, not as its length announces, so
 * holding memory costs the client the same bandwidth. A body takes its bytes
 * from one pool, which it gives them back to. A request without a source (the
 * tests' own) only counts towards the bytes.</p>
 *
 * <p>The counts of the sources are kept for the sources with a body under
 * way only, so there are never more of them than bodies.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class BodyGate {

    /** The share of the budget of the pool of the requests before the authentication, a sixteenth. */
    private static final long PRE_AUTH_SHARE = 16;
    /** The share of the budget of the pool of the JSON requests, a quarter. */
    private static final long JSON_SHARE = 4;

    private final Object lock = new Object();
    private final Map<String, Integer> unfinished = new HashMap<>();
    private final int perSource;
    private final long[] budgets = new long[BodyPool.values().length];
    private final long[] held = new long[BodyPool.values().length];

    /**
     * @param perSource Bodies under way of one source at once
     * @param preAuth   Bytes of the bodies of the requests before the authentication in memory at once
     * @param json      Bytes of the bodies of the JSON requests
     * @param large     Bytes of the large bodies
     */
    BodyGate(final int perSource, final long preAuth, final long json, final long large) {
        this.perSource = perSource;
        budgets[BodyPool.PRE_AUTH.ordinal()] = preAuth;
        budgets[BodyPool.JSON.ordinal()] = json;
        budgets[BodyPool.LARGE.ordinal()] = large;
    }

    /**
     * The gate for a heap: the budget, a quarter of the heap and at least two bodies of the smallest large limit,
     * is shared by the pools, a sixteenth for the requests before the authentication and a quarter for the
     * other JSON requests; the large bodies have the rest, and at least two bodies of their limit, so on a heap
     * so small that the rest is less, the pools together are more than the budget.
     *
     * @param perSource  Bodies under way of one source at once
     * @param maxMemory  The heap, in bytes
     * @param largeLimit The largest large body, in bytes
     * @return The gate
     */
    static BodyGate forHeap(final int perSource, final long maxMemory, final long largeLimit) {
        final long budget = budget(maxMemory);
        final long preAuth = budget / PRE_AUTH_SHARE;
        final long json = budget / JSON_SHARE;
        return new BodyGate(perSource, preAuth, json, Math.max(budget - preAuth - json, 2 * largeLimit));
    }

    /**
     * The bytes all bodies may hold at once: a quarter of the heap, and at least two bodies of the smallest
     * large limit.
     *
     * @param maxMemory The heap, in bytes
     * @return Bytes
     */
    static long budget(final long maxMemory) {
        return Math.max(maxMemory / 4, 2 * BodyCounter.MIN_LIMIT);
    }

    int perSource() {
        return perSource;
    }

    /** The bytes of all pools. */
    long budget() {
        long total = 0;
        for (final long bytes : budgets) {
            total += bytes;
        }
        return total;
    }

    /** The bytes of the pool. */
    long budget(final BodyPool pool) {
        return budgets[pool.ordinal()];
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
     * Takes bytes of a pool for a part of a body which arrived.
     *
     * @param pool  The pool of the body
     * @param bytes The bytes
     * @return Whether they fit; if not, nothing is taken
     */
    boolean take(final BodyPool pool, final long bytes) {
        synchronized (lock) {
            final int index = pool.ordinal();
            if ((held[index] + bytes) > budgets[index]) {
                return false;
            }
            held[index] += bytes;
            return true;
        }
    }

    /**
     * Gives bytes back to the pool, once the body they were taken for is no longer held. More than the pool
     * holds can only be a body which gives back twice or to another pool: it is refused, not hidden.
     *
     * @param pool  The pool the bytes were taken from
     * @param bytes The bytes taken
     * @throws IllegalStateException if the pool holds fewer bytes than are given back
     */
    void give(final BodyPool pool, final long bytes) {
        synchronized (lock) {
            final int index = pool.ordinal();
            if (bytes > held[index]) {
                throw new IllegalStateException("Gave back " + bytes + " bytes to the pool " + pool + ", which holds " + held[index] + '.');
            }
            held[index] -= bytes;
        }
    }

    /** Bytes held now, in all pools. */
    long held() {
        synchronized (lock) {
            long total = 0;
            for (final long bytes : held) {
                total += bytes;
            }
            return total;
        }
    }

    /** Bytes held now by the pool. */
    long held(final BodyPool pool) {
        synchronized (lock) {
            return held[pool.ordinal()];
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
