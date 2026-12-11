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
package net.haugr.eds.core.jce;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.exceptions.EDSException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>How many passphrases are checked at once. A check derives
 * the passphrase's key with PBKDF2, about a fifth of a CPU-second, and it is
 * made whenever the named account exists, whether the passphrase is right or
 * not, and also for a locked account. So whoever knows one account's name
 * could keep every processor busy with requests which cost them nothing.
 * Only so many are checked at once ({@code eds.auth.concurrent.passphrases},
 * half the processors by default); a request waits for a place at most
 * {@code eds.auth.passphrase.wait.millis}, and is then answered as busy
 * ({@link ReturnCode#SERVICE_BUSY}, 503), so the rest of the stone keeps its
 * share of the processors.</p>
 *
 * <p>A request takes its place before it looks the account up, and keeps it
 * until its passphrase is checked ({@link #take(int, long)}), so it waits for
 * a place before it holds a connection of the database, and before an attempt
 * is counted for the lock of the account (#68): a busy answer is no attempt.
 * The derivation within takes no second place.</p>
 *
 * <p>The places are shared fairly between the sources of the requests
 * ({@link net.haugr.eds.core.source.RequestSource}: the address of the
 * connection, or the client a trusted proxy names). A source holds at most its
 * share of the places at once ({@code eds.auth.source.share.percent}, a
 * quarter by default, at least one), so a single source which sends wrong
 * passphrases without end cannot take them all, and the requests of the others
 * still find a place. A request which finds no place waits in a queue, served
 * first come first served; a source has at most as many waiting as it may hold,
 * and the queue is bounded, so a request beyond them is answered as busy at
 * once and holds nothing meanwhile. A request which carries no source (the
 * tests, and what the stone does itself) is limited by the places only.
 * Many sources at once, a botnet, still can take all the places: that is for a
 * proxy in front of the stone.</p>
 *
 * <p>The busy answers aren't logged one by one, as the sender decides how
 * many there are: the first is logged as WARN, and then at most one WARN a
 * minute, with how many were answered so since the one before.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class PassphraseLimit {

    private static final Logger LOGGER = LoggerFactory.getLogger(PassphraseLimit.class);
    static final String BUSY = "The stone is busy checking other passphrases, try again shortly.";
    static final long SUMMARY_MILLIS = 60_000;
    /** The queue holds this many requests for each place at most. */
    static final int QUEUE_PER_PLACE = 4;
    /** A source has this many waiting for each place it may hold, at most. */
    static final int WAITING_PER_SHARE = 2;

    /** The limit of the stone, which every derivation of a passphrase takes. */
    static final PassphraseLimit SHARED = new PassphraseLimit();

    /**
     * A place held by a thread; closing it gives it back once the outermost
     * holder closes it.
     */
    public interface Place extends AutoCloseable {
        @Override
        void close();
    }

    /** The place a thread holds: of which limit, for which source, and how many takes hold it. */
    private static final class Holding {
        private final PassphraseLimit limit;
        private final String source;
        private final AtomicInteger takes = new AtomicInteger(1);

        Holding(final PassphraseLimit limit, final String source) {
            this.limit = limit;
            this.source = source;
        }
    }

    /** A request which waits for a place; it is granted one by the request which gives one back. */
    private static final class Waiter {
        private final String source;
        private final int places;
        private final int share;
        private final Condition condition;
        private boolean granted = false;

        Waiter(final String source, final int places, final int share, final Condition condition) {
            this.source = source;
            this.places = places;
            this.share = share;
            this.condition = condition;
        }
    }

    // The outermost take acquires the place, the takes within count only.
    private static final ThreadLocal<Holding> HELD = new ThreadLocal<>();

    private final ReentrantLock lock = new ReentrantLock();
    private final Deque<Waiter> queue = new ArrayDeque<>();
    private final Map<String, Integer> heldBySource = new HashMap<>();
    private final Map<String, Integer> waiting = new HashMap<>();
    private int running = 0;
    private long refused = 0;
    private long refusedForSource = 0;
    private long lastSummary = 0;

    PassphraseLimit() {
        // The stone has one (SHARED); the tests make their own.
    }

    /**
     * Takes a place to check a passphrase, waiting for one if all are taken.
     * The request has no source, so only the places limit it.
     *
     * @param places     How many passphrases are checked at once
     * @param waitMillis How long to wait for a place at most
     * @throws EDSException with SERVICE_BUSY, if no place came free in time
     */
    void acquire(final int places, final long waitMillis) {
        acquire(places, waitMillis, null, places);
    }

    /**
     * Takes a place to check a passphrase for a source, waiting for one if
     * all are taken, or the source holds its share already.
     *
     * @param places     How many passphrases are checked at once
     * @param waitMillis How long to wait for a place at most
     * @param source     The source of the request, or null if it has none
     * @param share      How many places a source holds at most
     * @throws EDSException with SERVICE_BUSY, if no place came free in time, or the queue has no room for the request
     */
    void acquire(final int places, final long waitMillis, final String source, final int share) {
        lock.lock();
        try {
            if (free(places, source, share)) {
                take(source);
                return;
            }
            if ((waitMillis <= 0) || (queue.size() >= (long) places * QUEUE_PER_PLACE)
                    || ((source != null) && (waiting.getOrDefault(source, 0) >= WAITING_PER_SHARE * share))) {
                throw busy(places, overShare(source, share));
            }
            await(new Waiter(source, places, share, lock.newCondition()), waitMillis);
        } finally {
            lock.unlock();
        }
    }

    // Called with the lock held; returns with the place taken for the request, or throws.
    private void await(final Waiter waiter, final long waitMillis) {
        queue.addLast(waiter);
        if (waiter.source != null) {
            waiting.merge(waiter.source, 1, Integer::sum);
        }
        long left = TimeUnit.MILLISECONDS.toNanos(waitMillis);
        try {
            while (!waiter.granted) {
                if (left <= 0) {
                    throw busy(waiter.places, overShare(waiter.source, waiter.share));
                }
                left = waiter.condition.awaitNanos(left);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (!waiter.granted) {
                throw new EDSException(ReturnCode.SERVICE_BUSY, BUSY, e);
            }
            // The place was given just as the thread was interrupted: it is used, and the flag stays.
        } finally {
            if (!waiter.granted) {
                queue.remove(waiter);
                forgetWaiting(waiter.source);
            }
        }
    }

    // Called with the lock held.
    private boolean free(final int places, final String source, final int share) {
        return (running < places) && !overShare(source, share);
    }

    // Called with the lock held.
    private boolean overShare(final String source, final int share) {
        return (source != null) && (heldBySource.getOrDefault(source, 0) >= share);
    }

    // Called with the lock held.
    private void take(final String source) {
        running++;
        if (source != null) {
            heldBySource.merge(source, 1, Integer::sum);
        }
    }

    // Called with the lock held.
    private void forgetWaiting(final String source) {
        if (source != null) {
            waiting.computeIfPresent(source, (_, count) -> (count > 1) ? (count - 1) : null);
        }
    }

    /**
     * Takes a place for the calling thread, unless it holds one already, as
     * {@link #acquire(int, long)} does. The request has no source.
     *
     * @param places     How many passphrases are checked at once
     * @param waitMillis How long to wait for a place at most
     * @return The place, to close when the passphrase is checked
     * @throws EDSException with SERVICE_BUSY, if no place came free in time
     */
    public Place take(final int places, final long waitMillis) {
        return take(places, waitMillis, null, places);
    }

    /**
     * Takes a place for the calling thread, unless it holds one already, as
     * {@link #acquire(int, long, String, int)} does.
     *
     * @param places     How many passphrases are checked at once
     * @param waitMillis How long to wait for a place at most
     * @param source     The source of the request, or null if it has none
     * @param share      How many places a source holds at most
     * @return The place, to close when the passphrase is checked
     * @throws EDSException with SERVICE_BUSY, if no place came free in time, or the source holds its share
     */
    public Place take(final int places, final long waitMillis, final String source, final int share) {
        final Holding holding = HELD.get();
        if ((holding != null) && (holding.limit == this)) {
            holding.takes.incrementAndGet();
            return this::leave;
        }
        acquire(places, waitMillis, source, share);
        if (holding != null) {
            // A place of another limit (only in the tests): this one is given
            // back on its own.
            return () -> release(source);
        }
        HELD.set(new Holding(this, source));

        return this::leave;
    }

    private void leave() {
        final Holding holding = HELD.get();
        if (holding.takes.decrementAndGet() == 0) {
            HELD.remove();
            release(holding.source);
        }
    }

    /**
     * Gives a place back, for the next request which waits.
     */
    void release() {
        release(null);
    }

    /**
     * Gives a place of a source back, and hands it to the request which has
     * waited longest and may have it.
     *
     * @param source The source of the request, or null
     */
    void release(final String source) {
        lock.lock();
        try {
            running--;
            if (source != null) {
                heldBySource.computeIfPresent(source, (_, count) -> (count > 1) ? (count - 1) : null);
            }
            grant();
        } finally {
            lock.unlock();
        }
    }

    // Called with the lock held: the place which came free goes to the first of the queue which may have it.
    private void grant() {
        final Iterator<Waiter> next = queue.iterator();
        while (next.hasNext()) {
            final Waiter waiter = next.next();
            if (free(waiter.places, waiter.source, waiter.share)) {
                next.remove();
                forgetWaiting(waiter.source);
                take(waiter.source);
                waiter.granted = true;
                waiter.condition.signalAll();
                return;
            }
        }
    }

    /**
     * How many passphrases are being checked now.
     *
     * @return Places taken
     */
    int running() {
        lock.lock();
        try {
            return running;
        } finally {
            lock.unlock();
        }
    }

    /**
     * How many requests wait for a place now.
     *
     * @return Requests in the queue
     */
    int queued() {
        lock.lock();
        try {
            return queue.size();
        } finally {
            lock.unlock();
        }
    }

    // Called with the lock held.
    private EDSException busy(final int places, final boolean overSource) {
        refused++;
        if (overSource) {
            refusedForSource++;
        }
        final long now = System.currentTimeMillis();
        if ((now - lastSummary) >= SUMMARY_MILLIS) {
            LOGGER.warn("{} request(s) with a passphrase were answered as busy since the last such message ({} of them because their source held its share "
                    + "of the places, eds.auth.source.share.percent); {} passphrase(s) are checked at once (eds.auth.concurrent.passphrases).",
                    refused, refusedForSource, places);
            refused = 0;
            refusedForSource = 0;
            lastSummary = now;
        }

        return new EDSException(ReturnCode.SERVICE_BUSY, BUSY);
    }
}
