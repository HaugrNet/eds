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

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import net.haugr.eds.core.services.BodyCounter;

/**
 * <p>What the bodies which the stone receives may hold at once (see
 * {@link BodyLimit}): the bodies of a class, arrived or not, at most the bytes
 * of the {@link BodyPool} of the class ({@link #budget(BodyPool)}), and a
 * source at most its share of each pool ({@link #share(BodyPool)}). A body
 * takes its bytes as they arrive, not as its length announces, so holding
 * memory costs the client the same bandwidth, and a body of one byte holds one
 * byte: the stone keeps no count of the bodies of a source, so a client can
 * keep a source out of its share only by really sending it. A body takes its
 * bytes from one pool, which it gives them back to. A request without a source
 * (the tests' own) only counts towards the pool.</p>
 *
 * <p>The share of a source is a quarter of a pool of the requests before the
 * authentication or of the JSON requests, and half of the pool of the large
 * bodies, but never less than two bodies of the largest class of the pool
 * (and never more than the pool), so a group behind one proxy, which the stone
 * sees as one source, can hold two inline uploads of the full size at once (a third body of the
 * large class of any size is then refused until one is given back).</p>
 *
 * <p>What a source holds is kept for the sources which hold bytes only, so
 * there are never more entries than bodies with bytes.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class BodyGate {

    /** What a take of bytes comes to. */
    enum Fit {
        /** The bytes are taken. */
        TAKEN,
        /** The pool has not so many left: nothing is taken. */
        POOL_FULL,
        /** The source would hold more than its share of the pool: nothing is taken. */
        SOURCE_FULL
    }

    /** The share of the budget of the pool of the requests before the authentication, a sixteenth. */
    private static final long PRE_AUTH_SHARE = 16;
    /** The share of the budget of the pool of the JSON requests, a quarter. */
    private static final long JSON_SHARE = 4;
    /** The part of a pool of the small kind which one source may hold, a quarter. */
    private static final long SMALL_FRACTION = 4;
    /** The part of the pool of the large bodies which one source may hold, a half. */
    private static final long LARGE_FRACTION = 2;
    /** At least this many bodies of the largest class of the pool are the share of a source. */
    private static final long FLOOR_BODIES = 2;

    private final Object lock = new Object();
    // What each source holds, by pool; only for the sources which hold bytes.
    private final Map<String, long[]> sources = new HashMap<>();
    private final long[] budgets = new long[BodyPool.values().length];
    private final long[] shares = new long[BodyPool.values().length];
    private final long[] held = new long[BodyPool.values().length];
    // The largest body of the pool of the large bodies the budget and the share were made for; raised when the limit is.
    private long largeLimit;

    /**
     * A gate whose largest bodies are those of the classes of the table of {@link BodyClass} at the smallest
     * large limit.
     *
     * @param preAuth Bytes of the bodies of the requests before the authentication in memory at once
     * @param json    Bytes of the bodies of the JSON requests
     * @param large   Bytes of the large bodies
     */
    BodyGate(final long preAuth, final long json, final long large) {
        this(preAuth, json, large, BodyClass.PRE_AUTH.limit(null), largestOfJson(), BodyCounter.MIN_LIMIT);
    }

    /**
     * @param preAuth      Bytes of the bodies of the requests before the authentication in memory at once
     * @param json         Bytes of the bodies of the JSON requests
     * @param large        Bytes of the large bodies
     * @param preAuthLimit The largest body of the pool of the requests before the authentication
     * @param jsonLimit    The largest body of the pool of the JSON requests
     * @param largeLimit   The largest body of the pool of the large bodies
     */
    BodyGate(final long preAuth, final long json, final long large, final long preAuthLimit, final long jsonLimit, final long largeLimit) {
        budgets[BodyPool.PRE_AUTH.ordinal()] = preAuth;
        budgets[BodyPool.JSON.ordinal()] = json;
        budgets[BodyPool.LARGE.ordinal()] = large;
        shares[BodyPool.PRE_AUTH.ordinal()] = shareOf(preAuth, SMALL_FRACTION, preAuthLimit);
        shares[BodyPool.JSON.ordinal()] = shareOf(json, SMALL_FRACTION, jsonLimit);
        shares[BodyPool.LARGE.ordinal()] = shareOf(large, LARGE_FRACTION, largeLimit);
        this.largeLimit = largeLimit;
    }

    /**
     * Makes the pool of the large bodies and the share of a source fit a larger limit of a body, which the operator
     * raised while the stone runs: the pool holds at least two bodies of it, and a source its share of that. A limit
     * which is not larger than the one the gate is made for changes nothing, so a lowered limit keeps the larger
     * pool, which is safe.
     *
     * @param limit The largest large body, in bytes
     */
    void raiseLargeLimit(final long limit) {
        synchronized (lock) {
            if (limit > largeLimit) {
                final int index = BodyPool.LARGE.ordinal();
                budgets[index] = Math.max(budgets[index], FLOOR_BODIES * limit);
                shares[index] = shareOf(budgets[index], LARGE_FRACTION, limit);
                largeLimit = limit;
            }
        }
    }

    // The fixed classes only: the limit of a class which is not fixed needs the settings, which the gate has none of.
    private static long largestOfJson() {
        return Math.max(BodyClass.JSON.limit(null), BodyClass.THUMBNAIL.limit(null));
    }

    private static long shareOf(final long pool, final long fraction, final long largestBody) {
        // The floor is cut to the pool, so that min <= max also for a pool smaller than two bodies.
        return Math.clamp(pool / fraction, Math.min(FLOOR_BODIES * largestBody, pool), pool);
    }

    /**
     * The gate for a heap: the budget, an eighth of the heap and at least two bodies of the smallest large limit,
     * is shared by the pools, a sixteenth for the requests before the authentication and a quarter for the
     * other JSON requests; the large bodies have the rest, and at least two bodies of their limit, so on a heap
     * so small that the rest is less, the pools together are more than the budget.
     *
     * @param maxMemory  The heap, in bytes
     * @param largeLimit The largest large body, in bytes
     * @return The gate
     */
    static BodyGate forHeap(final long maxMemory, final long largeLimit) {
        final long budget = budget(maxMemory);
        final long preAuth = budget / PRE_AUTH_SHARE;
        final long json = budget / JSON_SHARE;
        return new BodyGate(preAuth, json, Math.max(budget - preAuth - json, 2 * largeLimit),
                BodyClass.PRE_AUTH.limit(null), largestOfJson(), largeLimit);
    }

    /**
     * The bytes all bodies may hold at once: an eighth of the heap, and at least two bodies of the smallest
     * large limit. Not more, as a body costs more than its bytes while it is parsed: up to seven times for one long
     * text, with the body itself (measured).
     *
     * @param maxMemory The heap, in bytes
     * @return Bytes
     */
    static long budget(final long maxMemory) {
        return Math.max(maxMemory / 8, 2 * BodyCounter.MIN_LIMIT);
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

    /** The bytes of the pool which one source may hold. */
    long share(final BodyPool pool) {
        return shares[pool.ordinal()];
    }

    /**
     * Takes bytes of a pool for a part of a body which arrived.
     *
     * @param source The source of the body, or null for none
     * @param pool   The pool of the body
     * @param bytes  The bytes
     * @return {@link Fit#TAKEN}, or why they do not fit, in which case nothing is taken
     */
    Fit take(final String source, final BodyPool pool, final long bytes) {
        synchronized (lock) {
            final int index = pool.ordinal();
            if ((held[index] + bytes) > budgets[index]) {
                return Fit.POOL_FULL;
            }
            if ((source != null) && (bytes > 0)) {
                final long[] mine = sources.get(source);
                if (((mine == null) ? 0 : mine[index]) + bytes > shares[index]) {
                    return Fit.SOURCE_FULL;
                }
                sources.computeIfAbsent(source, _ -> new long[budgets.length])[index] += bytes;
            }
            held[index] += bytes;
            return Fit.TAKEN;
        }
    }

    /**
     * Gives bytes back to the pool, once the body they were taken for is no longer held. More than the pool
     * or the source holds can only be a body which gives back twice or to another pool: it is refused, not hidden.
     *
     * @param source The source the bytes were taken for, or null for none
     * @param pool   The pool the bytes were taken from
     * @param bytes  The bytes taken
     * @throws IllegalStateException if the pool or the source holds fewer bytes than are given back
     */
    void give(final String source, final BodyPool pool, final long bytes) {
        synchronized (lock) {
            final int index = pool.ordinal();
            if (bytes > held[index]) {
                throw new IllegalStateException("Gave back " + bytes + " bytes to the pool " + pool + ", which holds " + held[index] + '.');
            }
            if (source != null) {
                final long[] mine = sources.get(source);
                final long has = (mine == null) ? 0 : mine[index];
                if (bytes > has) {
                    throw new IllegalStateException("Gave back " + bytes + " bytes of the pool " + pool + " for a source which holds " + has + '.');
                }
                if (mine != null) {
                    mine[index] -= bytes;
                    if (Arrays.stream(mine).allMatch(bytesHeld -> bytesHeld == 0)) {
                        sources.remove(source);
                    }
                }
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

    /** Bytes held now for the source, in all pools. */
    long heldBy(final String source) {
        synchronized (lock) {
            final long[] mine = sources.get(source);
            return (mine == null) ? 0 : Arrays.stream(mine).sum();
        }
    }

    /** Sources which hold bytes now. */
    int sources() {
        synchronized (lock) {
            return sources.size();
        }
    }
}
