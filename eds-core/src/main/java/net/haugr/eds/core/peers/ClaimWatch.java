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

import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * <p>Watches the claims which are refused: a claim which another session
 * of the database holds is refused at once, and the work is left to it, as it
 * should be while another stone does it. But whoever can connect to the
 * database can hold the lock of a claim, and so keep every stone from the
 * work (the rotation which a removed Member needs, the sanity check) without
 * anybody seeing why. So a claim which is refused each time it is asked for,
 * for longer than {@link #OVERDUE_MILLIS}, is overdue: it is counted (the status
 * tells how many are), and it is told once in a while, with who holds the lock,
 * so the owner can decide if that is a stone doing a long job or somebody who
 * doesn't belong there.</p>
 *
 * <p>A claim which is given ends it, and so does one which isn't asked for any more
 * for {@link #FORGET_MILLIS}, as the work is done. Not more than {@link #MAX_WATCHED}
 * claims are watched.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ClaimWatch {

    /** How long a claim may be refused each time it is asked for, before it is overdue: longer than a long rotation. */
    static final long OVERDUE_MILLIS = 2L * 60 * 60 * 1000;
    /** The most claims which are watched; a refused claim of a Circle is asked for again only for as many Circles as there are. */
    static final int MAX_WATCHED = 1000;
    /** A claim which is not asked for for this long is no longer waited for: the work was done or is not wanted. */
    static final long FORGET_MILLIS = 3L * 60 * 60 * 1000;
    /** How often an overdue claim is told again. */
    static final long TELL_MILLIS = 60L * 60 * 1000;

    /**
     * What is known of a claim which is refused.
     *
     * @param since When the refusals began
     * @param last  When it was refused last
     * @param told  When it was told last, {@link Long#MIN_VALUE} if it was not
     */
    private record Refused(long since, long last, long told) {
    }

    private final LongSupplier clock;
    private final Object lock = new Object();
    private final Map<Long, Refused> refused = new HashMap<>();

    ClaimWatch(final LongSupplier clock) {
        this.clock = clock;
    }

    /**
     * A claim was given, or the work is done.
     *
     * @param kind The kind of work
     * @param id   Which one of the kind
     */
    void given(final int kind, final long id) {
        synchronized (lock) {
            refused.remove(Claims.key(kind, id));
        }
    }

    /**
     * A claim was refused.
     *
     * @param kind The kind of work
     * @param id   Which one of the kind
     * @return True if the claim is overdue and it is time to tell it (once in {@link #TELL_MILLIS}), else false
     */
    boolean refused(final int kind, final long id) {
        synchronized (lock) {
            final long now = clock.getAsLong();
            final long key = Claims.key(kind, id);
            Refused found = refused.get(key);
            if (found == null) {
                if (refused.size() >= MAX_WATCHED) {
                    // Only a full watch looks for the claims which are not asked for any more.
                    refused.values().removeIf(stale -> now - stale.last() > FORGET_MILLIS);
                }
                if (refused.size() >= MAX_WATCHED) {
                    return false;
                }
                found = new Refused(now, now, Long.MIN_VALUE);
            } else if (now - found.last() > FORGET_MILLIS) {
                // It was not asked for meanwhile: the refusals before are of another time.
                found = new Refused(now, now, Long.MIN_VALUE);
            }
            final boolean tell = (now - found.since() >= OVERDUE_MILLIS) && ((found.told() == Long.MIN_VALUE) || (now - found.told() >= TELL_MILLIS));
            refused.put(key, new Refused(found.since(), now, tell ? now : found.told()));

            return tell;
        }
    }

    /**
     * How many claims are overdue.
     *
     * @return The count, for the status
     */
    int overdue() {
        synchronized (lock) {
            final long now = clock.getAsLong();
            int count = 0;
            for (final Refused found : refused.values()) {
                count += ((now - found.since() >= OVERDUE_MILLIS) && (now - found.last() <= FORGET_MILLIS)) ? 1 : 0;
            }

            return count;
        }
    }
}
