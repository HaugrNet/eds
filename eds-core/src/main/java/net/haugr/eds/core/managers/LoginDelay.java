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
package net.haugr.eds.core.managers;

import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.CaseFolding;

/**
 * <p>The progressive delay of the attempts at the passphrase of an account:
 * the stone's guard against guessing which doesn't lock anybody out. After a
 * few attempts in a row, each further attempt at the same account name from
 * the same source is only tried a growing time after the one before it, up to
 * a ceiling; an accepted passphrase ends it for that source. So guessing at
 * one account from one source is slowed to one guess per ceiling (5 seconds
 * by default), however many requests come at the same moment, while the
 * owner, who comes from another source, is never kept out by the guessing:
 * the turns of each source are its own (the lock of
 * {@code eds.auth.max.failed.attempts} is the other guard, which is off
 * unless set).</p>
 *
 * <p>The source is where the request comes from
 * ({@link net.haugr.eds.core.source.RequestSource}: the address of the
 * connection, or the client a trusted proxy names). Kept by the name alone,
 * whoever guesses fast enough would take every turn of the name, and the
 * owner's right passphrase would be refused with the guesses. Kept by the
 * name and the source, guessing delays only the guesser. What that gives
 * away: guessing from many sources at once is slowed per source only; it is
 * bounded by the places to check passphrases
 * ({@link net.haugr.eds.core.jce.PassphraseLimit}, a few derivations at once
 * for the whole stone), and a passphrase of the stone's minimum strength
 * can't be guessed at that rate.</p>
 *
 * <p>The delay is kept by the account name as it was given, case folded, and
 * not by the account it names, so an unknown name is delayed exactly as a
 * known one: the answer and its time tell nothing about which names exist.
 * Every attempt takes the next free time of its name and source when it
 * comes, before its passphrase is checked and before it holds a place of the
 * passphrase limit, so a request which waits costs no derivation (PBKDF2)
 * meanwhile. It waits on its own thread; no more than
 * {@code eds.auth.delay.max.waiting} requests wait at once, and of one source
 * no more than its share of them ({@code eds.auth.source.share.percent}). An
 * attempt which would have to wait longer than the ceiling, or which finds
 * the waiting full, is refused at once, as busy, and is not counted.</p>
 *
 * <p>The state is memory only, and bounded: it is lost at a restart, which
 * restarts the guessing at the same slow pace, and the names which were not
 * attempted for the window of {@code eds.auth.failed.window.minutes} are
 * forgotten. The bound must not be a way to forget a delay: whoever guesses
 * at a name would otherwise fill the table with other names until the delay
 * of the one guessed at is pushed out. So an attempt which is refused before
 * its passphrase is tried (no place to check it was free) is given back
 * ({@link #withdraw}), and leaves no name behind; a source keeps at most
 * {@value #MAX_NAMES_PER_SOURCE} names; and when the table, or the names of
 * a source, are full, those which delay nothing yet (fewer attempts than the
 * free ones) go first: of the table the least recently attempted, of a
 * source its oldest. A source whose
 * names all delay is refused a new one, as busy, and only that source; the
 * whole table full of names which delay ({@value #MAX_NAMES}, from at least
 * {@value #SOURCES_TO_FILL} sources, each attempt of them a check of a
 * passphrase) gives up the least recently attempted one.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class LoginDelay {

    /** The most account names, each of a source, kept at once. */
    static final int MAX_NAMES = 10_000;
    /** How many sources it takes to fill the table. */
    static final int SOURCES_TO_FILL = 10;
    /** The most account names one source keeps at once. */
    static final int MAX_NAMES_PER_SOURCE = MAX_NAMES / SOURCES_TO_FILL;
    // 2^30 times the longest base is still a long; beyond it the ceiling is reached anyway.
    private static final int MAX_DOUBLINGS = 30;
    // Between the name and the source in the key; neither has it.
    private static final char SEPARATOR = '\u0000';
    private static final String NO_SOURCE = "";

    /** How the thread waits: for the tests to see the time without spending it. */
    @FunctionalInterface
    interface Sleeper {
        void sleep(long nanos) throws InterruptedException;
    }

    /** What is known of one account name from one source. */
    private static final class Name {
        private final String source;
        private int attempts;
        private long nextFree;
        private long touched;

        Name(final String source, final long now) {
            this.source = source;
            this.nextFree = now;
            this.touched = now;
        }

        String source() {
            return source;
        }

        /** Gives an attempt back, which was not tried; the delay it set stays. */
        void withdrawn() {
            attempts = Math.max(attempts - 1, 0);
        }

        /** Whether the next attempt is delayed, or the attempts before it were more than the free ones. */
        boolean delays(final int free) {
            return attempts >= free;
        }

        /** The time this attempt is tried at: the next free one, or now if that has passed. */
        long slotAt(final long now) {
            return (nextFree - now > 0) ? nextFree : now;
        }

        int attempts() {
            return attempts;
        }

        void delayNextUntil(final long time) {
            nextFree = time;
        }

        void attempted(final long now) {
            attempts = Math.min(attempts + 1, Integer.MAX_VALUE - 1);
            touched = now;
        }

        long touched() {
            return touched;
        }
    }

    private final LongSupplier clock;
    private final Sleeper sleeper;
    private final Object lock = new Object();
    // In order of use: the oldest first.
    private final Map<String, Name> names = new LinkedHashMap<>(256, 0.75F, true);
    private final Map<String, Integer> waitingBySource = new HashMap<>();
    // The names of each source by their keys, the oldest first; a source with none isn't in it.
    private final Map<String, Map<String, Name>> bySource = new HashMap<>();
    private int waiting = 0;

    /**
     * The delay of the stone.
     */
    public LoginDelay() {
        this(System::nanoTime, TimeUnit.NANOSECONDS::sleep);
    }

    LoginDelay(final LongSupplier clock, final Sleeper sleeper) {
        this.clock = clock;
        this.sleeper = sleeper;
    }

    /**
     * Takes the next free time of the name for an attempt which has no source
     * (what the stone does itself, the tests), and waits for it.
     *
     * @param account  The name the attempt was made for, as given
     * @param settings The settings of the delay
     * @return True if the passphrase may now be checked; false if the attempt is refused
     */
    public boolean admit(final String account, final Settings settings) {
        return admit(account, null, settings);
    }

    /**
     * Takes the next free time of the name and the source for an attempt, and
     * waits for it.
     *
     * @param account  The name the attempt was made for, as given
     * @param source   The source of the request, or null if it has none
     * @param settings The settings of the delay
     * @return True if the passphrase may now be checked; false if the attempt
     * is refused, which is answered as busy
     */
    public boolean admit(final String account, final String source, final Settings settings) {
        final long baseMillis = settings.getAuthDelayBaseMillis();
        if (baseMillis <= 0) {
            return true;
        }
        final long capNanos = TimeUnit.MILLISECONDS.toNanos(settings.getAuthDelayMaxMillis());
        final String from = (source != null) ? source : NO_SOURCE;
        final long wait;
        synchronized (lock) {
            final long now = clock.getAsLong();
            final Name name = nameOf(key(account, from), from, now, settings);
            if (name == null) {
                // Every name the source keeps delays: it gets no new one.
                return false;
            }
            final long slot = name.slotAt(now);
            wait = slot - now;
            if ((wait > capNanos) || ((wait > 0) && waitingFull(source, settings))) {
                return false;
            }

            // The attempt after the free ones waits for the one before it for
            // the base time, which doubles with each, up to the ceiling.
            final int doublings = name.attempts() + 1 - settings.getAuthDelayFreeAttempts();
            if (doublings >= 0) {
                name.delayNextUntil(slot + Math.min(capNanos, TimeUnit.MILLISECONDS.toNanos(baseMillis) << Math.min(doublings, MAX_DOUBLINGS)));
            }
            name.attempted(now);
            if (wait > 0) {
                waiting++;
                waitingBySource.merge(from, 1, Integer::sum);
            }
        }

        return (wait <= 0) || sleep(wait, from);
    }

    /**
     * Ends the delay of the name for an attempt which has no source, as its
     * passphrase was accepted.
     *
     * @param account The name, as given
     */
    public void accepted(final String account) {
        accepted(account, null);
    }

    /**
     * Ends the delay of the name for the source, as its passphrase was
     * accepted from there. The turns of the other sources stay: whoever
     * guesses elsewhere is not let go by the owner's login.
     *
     * @param account The name, as given
     * @param source  The source of the request, or null if it has none
     */
    public void accepted(final String account, final String source) {
        synchronized (lock) {
            forget(key(account, (source != null) ? source : NO_SOURCE));
        }
    }

    /**
     * Gives an attempt at the name which has no source back, as it was
     * refused before its passphrase was tried.
     *
     * @param account The name, as given
     */
    public void withdraw(final String account) {
        withdraw(account, null);
    }

    /**
     * Gives an attempt at the name from the source back, as it was refused
     * before its passphrase was tried: no place to check it was free. It
     * doesn't count, and a name which has no other attempt is forgotten, so
     * attempts which are refused as busy fill nothing. The delay which the
     * attempt set for the next one stays.
     *
     * @param account The name, as given
     * @param source  The source of the request, or null if it has none
     */
    public void withdraw(final String account, final String source) {
        synchronized (lock) {
            final String key = key(account, (source != null) ? source : NO_SOURCE);
            final Name name = names.get(key);
            if (name != null) {
                name.withdrawn();
                if (name.attempts() == 0) {
                    forget(key);
                }
            }
        }
    }

    // Called with the lock held: whether the waiting of the stone, or of the source, is full.
    private boolean waitingFull(final String source, final Settings settings) {
        return (waiting >= settings.getAuthDelayMaxWaiting())
                || ((source != null) && (waitingBySource.getOrDefault(source, 0) >= settings.getAuthDelaySourceWaiting()));
    }

    private static String key(final String account, final String source) {
        return CaseFolding.of((account != null) ? account.trim() : "") + SEPARATOR + source;
    }

    private boolean sleep(final long nanos, final String source) {
        try {
            sleeper.sleep(nanos);
            return true;
        } catch (InterruptedException _) {
            // The stone stops: the attempt is not tried.
            Thread.currentThread().interrupt();
            return false;
        } finally {
            synchronized (lock) {
                waiting--;
                waitingBySource.computeIfPresent(source, (_, count) -> (count > 1) ? (count - 1) : null);
            }
        }
    }

    /**
     * The state of the name, a new one if it is not known or was forgotten;
     * null if the source keeps as many names as it may, and all of them delay.
     * To call within the lock.
     */
    private Name nameOf(final String key, final String source, final long now, final Settings settings) {
        final long forgetNanos = TimeUnit.MINUTES.toNanos(settings.getAuthFailedWindowMinutes());
        Name name = names.get(key);
        if ((name != null) && (now - name.touched() > forgetNanos)) {
            forget(key);
            name = null;
        }
        if (name == null) {
            forgetExpired(now, forgetNanos);
            final int free = settings.getAuthDelayFreeAttempts();
            final Map<String, Name> ofSource = bySource.get(source);
            if ((ofSource != null) && (ofSource.size() >= MAX_NAMES_PER_SOURCE) && !forgetOneWhichDelaysNothing(ofSource, free)) {
                return null;
            }
            if ((names.size() >= MAX_NAMES) && !forgetOneWhichDelaysNothing(names, free)) {
                // Full of names which delay, from many sources: the least recently attempted one goes.
                forget(names.keySet().iterator().next());
            }
            name = new Name(source, now);
            names.put(key, name);
            bySource.computeIfAbsent(source, _ -> new LinkedHashMap<>()).put(key, name);
        }

        return name;
    }

    /** Forgets the names which were not attempted for the window, the oldest first; to call within the lock. */
    private void forgetExpired(final long now, final long forgetNanos) {
        final Iterator<Map.Entry<String, Name>> oldest = names.entrySet().iterator();
        while (oldest.hasNext()) {
            final Map.Entry<String, Name> entry = oldest.next();
            if (now - entry.getValue().touched() <= forgetNanos) {
                return;
            }
            oldest.remove();
            lessOf(entry.getValue().source(), entry.getKey());
        }
    }

    /**
     * Forgets the first of the names which delays nothing yet: of a source
     * (the oldest first), or of all (the least recently attempted first); to
     * call within the lock. The names are looked through without being
     * touched, so their order stays.
     *
     * @param among The names to look through, in their order
     * @param free  The free attempts
     * @return Whether one was forgotten
     */
    private boolean forgetOneWhichDelaysNothing(final Map<String, Name> among, final int free) {
        for (final Map.Entry<String, Name> entry : among.entrySet()) {
            if (!entry.getValue().delays(free)) {
                forget(entry.getKey());
                return true;
            }
        }

        return false;
    }

    /** Forgets the name; to call within the lock. */
    private void forget(final String key) {
        final Name name = names.remove(key);
        if (name != null) {
            lessOf(name.source(), key);
        }
    }

    private void lessOf(final String source, final String key) {
        final Map<String, Name> ofSource = bySource.get(source);
        if (ofSource != null) {
            ofSource.remove(key);
            if (ofSource.isEmpty()) {
                bySource.remove(source);
            }
        }
    }

    int size() {
        synchronized (lock) {
            return names.size();
        }
    }

    int sizeOf(final String source) {
        synchronized (lock) {
            final Map<String, Name> ofSource = bySource.get((source != null) ? source : NO_SOURCE);
            return (ofSource != null) ? ofSource.size() : 0;
        }
    }
}
