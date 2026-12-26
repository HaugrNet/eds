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

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * <p>What all connections of the stone hold unsent together: a
 * budget of characters, and a share of it for each Member, which counts
 * everything of the Member which is still held, also the frame which the
 * transport of a closed connection holds until it is sent or shut. A frame is
 * taken before it is queued and given back once, when it has been sent, or
 * has failed, or is discarded. Nothing is kept for a Member which holds
 * nothing.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class UnsentBudget {

    /** What became of a frame which was to be taken. */
    enum Take {
        /** It is counted. */
        TAKEN,
        /** The Member would pass its share: nothing is counted. */
        MEMBER_FULL,
        /** The stone would pass its budget: nothing is counted. */
        STONE_FULL
    }

    private final long budget;
    private final long share;
    private final AtomicLong held = new AtomicLong(0);
    private final Map<String, Long> members = new ConcurrentHashMap<>();
    private final AtomicBoolean underflow = new AtomicBoolean(false);

    /**
     * @param budget The most characters all connections may hold unsent
     * @param share  The most which the connections of one Member may hold
     */
    UnsentBudget(final long budget, final long share) {
        this.budget = budget;
        this.share = share;
    }

    /**
     * The budget of a stone with the given heap: an eighth of it, but at least a quarter of the heap up to four
     * times what one connection may hold (128 Mi characters), so that a small stone has a budget of some pages, and
     * a bigger heap never has a smaller one. A Member has a quarter of the budget, but at least two connections'
     * worth (64 Mi characters), which is about two of the largest honest pages.
     *
     * @param heapBytes The most memory the stone may use
     * @return The budget
     */
    static UnsentBudget forHeap(final long heapBytes) {
        // Not Math.clamp: with a heap over 1 GiB the eighth is above the cap, and clamp refuses min above max.
        final long ceiling = Math.min(heapBytes / 4, 4 * SocketHub.MAX_PENDING_SENT);
        final long budget = Math.max(heapBytes / 8, ceiling);
        return new UnsentBudget(budget, Math.max(budget / 4, 2 * SocketHub.MAX_PENDING_SENT));
    }

    /** The most characters all connections may hold. */
    long budget() {
        return budget;
    }

    /** The most characters the connections of one Member may hold. */
    long share() {
        return share;
    }

    /**
     * What one connection may hold unsent: the limit of a connection, lowered to half the budget where the budget
     * is below twice that limit.
     */
    long connectionLimit() {
        return Math.min(SocketHub.MAX_PENDING_SENT, budget / 2);
    }

    /**
     * Takes the characters of a frame for the Member, if both its share and the budget have room; nothing is
     * counted otherwise.
     *
     * @param memberId The Member whose connection is to send the frame
     * @param length   The characters of the frame
     * @return What became of it
     */
    Take take(final String memberId, final long length) {
        return take(memberId, length, 0);
    }

    /**
     * The same, while transports are being shut: what they hold comes free in a moment, so the budget may be passed
     * by as much, but never by more than a quarter of it, however many are being shut. The share stays as it is.
     *
     * @param memberId The Member whose connection is to send the frame
     * @param length   The characters of the frame
     * @param ending   The characters which the transports which are being shut hold
     * @return What became of it
     */
    Take take(final String memberId, final long length, final long ending) {
        final long most = budget + Math.min(ending, budget / 4);
        final boolean[] fits = {false};
        members.compute(memberId, (id, now) -> {
            final long total = ((now == null) ? 0 : now) + length;
            if (total > share) {
                return now;
            }
            fits[0] = true;
            return total;
        });
        if (!fits[0]) {
            return Take.MEMBER_FULL;
        }
        for (;;) {
            final long now = held.get();
            if (now + length > most) {
                giveMember(memberId, length);
                return Take.STONE_FULL;
            }
            if (held.compareAndSet(now, now + length)) {
                return Take.TAKEN;
            }
        }
    }

    /**
     * Counts the characters of a frame which must go whatever is left, such as the ERROR frame which tells a
     * connection why it is closed.
     *
     * @param memberId The Member
     * @param length   The characters
     */
    void force(final String memberId, final long length) {
        members.merge(memberId, length, Long::sum);
        held.addAndGet(length);
    }

    /**
     * Gives characters back, once for each which was taken.
     *
     * @param memberId The Member
     * @param length   The characters
     */
    void give(final String memberId, final long length) {
        if (held.addAndGet(-length) < 0) {
            underflow.set(true);
        }
        giveMember(memberId, length);
    }

    private void giveMember(final String memberId, final long length) {
        members.compute(memberId, (id, now) -> {
            final long left = ((now == null) ? 0 : now) - length;
            if (left < 0) {
                underflow.set(true);
            }
            return (left <= 0) ? null : left;
        });
    }

    /** What all connections hold. */
    long held() {
        return held.get();
    }

    /** What the connections of the Member hold. */
    long heldBy(final String memberId) {
        return members.getOrDefault(memberId, 0L);
    }

    /** The Members which hold something. */
    int members() {
        return members.size();
    }

    /** Whether a count went below zero at any moment. */
    boolean underflowed() {
        return underflow.get();
    }
}
