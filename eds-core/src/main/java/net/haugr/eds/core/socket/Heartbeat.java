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

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * <p>The times of the heartbeat of the socket, the monotonic clock they are read from, and what the stone counts to
 * tell a proxy which swallows its pings (see {@link SocketHub#heartbeat()}). The clock is {@link System#nanoTime()},
 * never the wall clock of the hub: a step of the wall clock must not close a connection. Nanoseconds are compared by
 * their difference only, as the origin of the clock is not defined.</p>
 *
 * <p>The quiet time and the deadline are constants, not settings: an operator has no use for them, and a setting is a
 * way to switch the heartbeat off. They can be set by two system properties, which are read once when the stone
 * starts, only so that a test of the whole stone does not have to wait 90 seconds; nothing documents them for
 * an operator.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class Heartbeat {

    /** System property which sets the quiet time (and the interval of the step), in milliseconds; for the tests. */
    static final String QUIET_PROPERTY = "eds.socket.heartbeat.quiet.millis";
    /** System property which sets the deadline of an answer to a ping, in milliseconds; for the tests. */
    static final String DEADLINE_PROPERTY = "eds.socket.heartbeat.deadline.millis";
    /** A connection which has been quiet this long is sent a ping; the step of the heartbeat is half of it. */
    static final long QUIET_MILLIS = 30_000;
    /** A connection which has said nothing this long after a ping was sent is closed. */
    static final long DEADLINE_MILLIS = 60_000;
    /** When no frame has come on any connection this long after the first ping, a warning is logged. */
    static final long WARN_AFTER_MILLIS = TimeUnit.MINUTES.toMillis(5);
    /**
     * A connection which has sent no frame at all for this long is closed, whether or not it could be pinged or its
     * pending ping is overdue: one which does not read (its channel holds more than it takes, so it is not pinged) or which
     * is being sent frames which it does not take would otherwise live until its Session expires.
     */
    static final long STUCK_MILLIS = TimeUnit.MINUTES.toMillis(10);
    /** The warning needs this many pings sent and none answered: one dead client is not a proxy. */
    static final long WARN_AFTER_PINGS = 3;
    /** The warning is repeated at the most this often. */
    static final long WARN_EVERY_MILLIS = TimeUnit.HOURS.toMillis(1);

    private final LongSupplier nanos;
    private final long quietMillis;
    private final long quietNanos;
    private final long deadlineNanos;
    private final AtomicLong sent = new AtomicLong(0);
    private final AtomicLong answered = new AtomicLong(0);
    private final AtomicBoolean pinged = new AtomicBoolean(false);
    private final AtomicBoolean warned = new AtomicBoolean(false);
    private volatile long first = 0;
    private volatile long lastStep;
    private volatile long lastWarned = 0;

    Heartbeat(final LongSupplier nanos, final long quietMillis, final long deadlineMillis) {
        this.nanos = nanos;
        this.quietMillis = quietMillis;
        this.quietNanos = TimeUnit.MILLISECONDS.toNanos(quietMillis);
        this.deadlineNanos = TimeUnit.MILLISECONDS.toNanos(deadlineMillis);
        this.lastStep = nanos.getAsLong();
    }

    /** The times of the stone: the constants, or the properties which a test sets. */
    static Heartbeat standard() {
        return new Heartbeat(System::nanoTime, Math.max(1, Long.getLong(QUIET_PROPERTY, QUIET_MILLIS)),
                Math.max(1, Long.getLong(DEADLINE_PROPERTY, DEADLINE_MILLIS)));
    }

    long now() {
        return nanos.getAsLong();
    }

    /**
     * The interval of the step: half the quiet time. A step as long as the quiet time would find a connection which
     * answered the last ping a few milliseconds short of it, and ping it only at the step after, so the gap between pings
     * would be twice the quiet time. With half, a quiet connection is pinged at the longest 1.5 quiet times after its last frame.
     */
    long stepMillis() {
        return Math.max(1, quietMillis / 2);
    }

    /** The whole minutes from the first ping to the moment, for the warning. */
    long minutesSinceFirst(final long now) {
        return TimeUnit.NANOSECONDS.toMinutes(now - first);
    }

    /**
     * Whether this step comes later than the deadline after the one before it: the stone was stopped (a pause of the
     * machine, a very long collection of garbage), and the answers to the pings which were sent before may be waiting
     * to be read. No connection is closed at such a step, and the next one, which comes a step later, judges them. Called
     * by the step only, which is one thread.
     */
    boolean late(final long now) {
        final boolean late = (now - lastStep) > deadlineNanos;
        lastStep = now;
        return late;
    }

    /** A stamp which is never 0, as 0 means that no ping was sent. */
    static long stamp(final long now) {
        return (now == 0) ? 1 : now;
    }

    /** Whether nothing has been heard since the quiet time before the moment. */
    boolean quiet(final long now, final long heard) {
        return (now - heard) >= quietNanos;
    }

    /** Whether nothing at all has been heard since the stuck time before the moment. */
    static boolean stuck(final long now, final long heard) {
        return (now - heard) >= TimeUnit.MILLISECONDS.toNanos(STUCK_MILLIS);
    }

    /** Whether the ping which was sent has waited for its answer as long as the deadline. */
    boolean overdue(final long now, final long pingSent) {
        return (now - pingSent) >= deadlineNanos;
    }

    /** A ping was sent. */
    void pinged(final long now) {
        sent.incrementAndGet();
        if (pinged.compareAndSet(false, true)) {
            first = now;
        }
    }

    /** A connection which was sent a ping has said something since; counted once for each connection. The warning of a proxy needs one. */
    void answered() {
        answered.incrementAndGet();
    }

    long sent() {
        return sent.get();
    }

    long answers() {
        return answered.get();
    }

    /**
     * Whether the warning is due: pings were sent, and not one connection has said anything after one for
     * the warning time since the first, and the warning was not given in the last hour.
     */
    boolean warnNow(final long now) {
        if ((sent.get() < WARN_AFTER_PINGS) || (answered.get() > 0) || ((now - first) < TimeUnit.MILLISECONDS.toNanos(WARN_AFTER_MILLIS))) {
            return false;
        }
        if (warned.get() && ((now - lastWarned) < TimeUnit.MILLISECONDS.toNanos(WARN_EVERY_MILLIS))) {
            return false;
        }
        warned.set(true);
        lastWarned = now;
        return true;
    }
}
