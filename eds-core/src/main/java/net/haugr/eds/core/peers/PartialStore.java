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
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>The pieces of the messages of the stones which are not yet complete.
 * Anybody who can connect to the database can send pieces; {@link Peers}
 * keeps only those whose own seal holds, but the message itself is checked
 * only when it is complete, so what is kept is bounded in every way: how many messages are
 * incomplete in all and for one sender, how many characters they hold in all
 * and for one sender, and for how long. Every operation takes the same time
 * however much is kept: the messages are found by their key, and ordered by the
 * time they were begun, so what has expired is taken from the front.</p>
 *
 * <p>When the store is full, a new message takes the place of the oldest
 * message of a sender which has not been heard before ({@code known} is
 * false: none of its messages was opened), and is itself dropped if only
 * messages of known senders are kept. So a flood of invented senders, which
 * costs nothing, pushes out only what other invented senders sent, and not
 * what the stones say to each other.</p>
 *
 * <p>What is dropped isn't logged one by one, as the sender decides how many
 * there are: the first is logged as WARN, then at most one WARN a minute with
 * how many were dropped since and why.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PartialStore {

    private static final Logger LOGGER = LoggerFactory.getLogger(PartialStore.class);
    private static final long SUMMARY_MILLIS = 60_000;

    /**
     * The bounds.
     *
     * @param messages        Incomplete messages in all
     * @param perSender       Incomplete messages of one sender
     * @param characters      Characters held in all
     * @param perSenderChars  Characters held for one sender
     * @param ageMillis       How long a message may be incomplete
     */
    record Limits(int messages, int perSender, long characters, long perSenderChars, long ageMillis) {
    }

    /** What is held of one message. */
    private static final class Partial {
        private final String sender;
        private final boolean known;
        private final String[] pieces;
        private final long created;
        private final AtomicInteger filled = new AtomicInteger(0);
        private final AtomicLong characters = new AtomicLong(0);

        Partial(final String sender, final boolean known, final int count, final long created) {
            this.sender = sender;
            this.known = known;
            this.pieces = new String[count];
            this.created = created;
        }
    }

    /** What is held of one sender. */
    private static final class Held {
        private final AtomicInteger messages = new AtomicInteger(0);
        private final AtomicLong characters = new AtomicLong(0);
    }

    private final Limits limits;
    private final LongSupplier clock;
    private final Object lock = new Object();
    // In the order the messages were begun, the oldest first.
    private final Map<String, Partial> partials = new LinkedHashMap<>();
    private final Map<String, Held> senders = new HashMap<>();
    private long characters = 0;
    private long dropped = 0;
    private long droppedTotal = 0;
    private long lastSummary = 0;

    PartialStore(final Limits limits, final LongSupplier clock) {
        this.limits = limits;
        this.clock = clock;
    }

    /**
     * Keeps a piece of a message, and gives the message when it is complete.
     *
     * @param key    What names the message: the sender and its number
     * @param sender The sender
     * @param known  Whether the sender has been heard from
     * @param count  How many pieces the message has
     * @param index  Which piece this is
     * @param data   The piece
     * @return The pieces joined, if this was the last, else null: also when the piece was dropped
     */
    String add(final String key, final String sender, final boolean known, final int count, final int index, final String data) {
        synchronized (lock) {
            final long now = clock.getAsLong();
            expire(now);
            Partial partial = partials.get(key);
            if (partial == null) {
                partial = begin(key, sender, known, count, now);
                if (partial == null) {
                    return null;
                }
            } else if (partial.pieces.length != count) {
                remove(key, partial);
                drop("a message whose pieces disagree about their count");
                return null;
            }
            final Held held = senders.get(sender);
            if ((characters + data.length() > limits.characters()) || (held.characters.get() + data.length() > limits.perSenderChars())) {
                remove(key, partial);
                drop("the characters kept were over the limit");
                return null;
            }
            final String before = partial.pieces[index];
            if (before != null) {
                // The same piece again: it replaces the one it repeats.
                partial.characters.addAndGet(-before.length());
                held.characters.addAndGet(-before.length());
                characters -= before.length();
            } else {
                partial.filled.incrementAndGet();
            }
            partial.pieces[index] = data;
            partial.characters.addAndGet(data.length());
            held.characters.addAndGet(data.length());
            characters += data.length();
            if (partial.filled.get() < count) {
                return null;
            }
            remove(key, partial);

            return String.join("", partial.pieces);
        }
    }

    // Called within the lock: a message which is not kept yet; null if there is no room for it.
    private Partial begin(final String key, final String sender, final boolean known, final int count, final long now) {
        final Held held = senders.get(sender);
        if ((held != null) && (held.messages.get() >= limits.perSender())) {
            drop("a sender had too many incomplete messages");
            return null;
        }
        if ((partials.size() >= limits.messages()) && !evictOne()) {
            drop("the incomplete messages were too many");
            return null;
        }
        final Partial partial = new Partial(sender, known, count, now);
        partials.put(key, partial);
        senders.computeIfAbsent(sender, _ -> new Held()).messages.incrementAndGet();

        return partial;
    }

    // Called within the lock: takes the place of the oldest message of an unknown sender; the messages of known senders are not pushed out.
    private boolean evictOne() {
        final Iterator<Map.Entry<String, Partial>> oldest = partials.entrySet().iterator();
        while (oldest.hasNext()) {
            final Map.Entry<String, Partial> entry = oldest.next();
            if (!entry.getValue().known) {
                oldest.remove();
                forget(entry.getValue());
                drop("an incomplete message made room for a newer");
                return true;
            }
        }

        return false;
    }

    // Called within the lock.
    private void expire(final long now) {
        final Iterator<Map.Entry<String, Partial>> oldest = partials.entrySet().iterator();
        while (oldest.hasNext()) {
            final Map.Entry<String, Partial> entry = oldest.next();
            if (now - entry.getValue().created <= limits.ageMillis()) {
                return;
            }
            oldest.remove();
            forget(entry.getValue());
        }
    }

    /** Takes away what has been incomplete for too long; to call now and then, as the pieces which are sent are not all that come. */
    void expire() {
        synchronized (lock) {
            expire(clock.getAsLong());
        }
    }

    // Called within the lock.
    private void remove(final String key, final Partial partial) {
        partials.remove(key);
        forget(partial);
    }

    // Called within the lock: the message is no longer in the order.
    private void forget(final Partial partial) {
        characters -= partial.characters.get();
        final Held held = senders.get(partial.sender);
        if (held != null) {
            held.characters.addAndGet(-partial.characters.get());
            if (held.messages.decrementAndGet() <= 0) {
                senders.remove(partial.sender);
            }
        }
    }

    // Called within the lock.
    private void drop(final String reason) {
        dropped++;
        droppedTotal++;
        final long now = clock.getAsLong();
        if (now - lastSummary >= SUMMARY_MILLIS) {
            LOGGER.warn("{} piece(s) of messages of other stones were dropped since the last such message, the last because {}: "
                    + "the pieces which are kept are limited, and someone who can write to the database may have sent many.", dropped, reason);
            dropped = 0;
            lastSummary = now;
        }
    }

    /** Forgets everything which is kept. */
    void clear() {
        synchronized (lock) {
            partials.clear();
            senders.clear();
            characters = 0;
        }
    }

    /**
     * How many messages are incomplete.
     *
     * @return Messages
     */
    int size() {
        synchronized (lock) {
            return partials.size();
        }
    }

    /**
     * How many characters are held.
     *
     * @return Characters
     */
    long characters() {
        synchronized (lock) {
            return characters;
        }
    }

    /**
     * How many pieces or messages were dropped since the start.
     *
     * @return The count
     */
    long dropped() {
        synchronized (lock) {
            return droppedTotal;
        }
    }
}
