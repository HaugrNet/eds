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
 * few attempts in a row, each further attempt on the same account name is
 * only tried a growing time after the one before it, up to a ceiling; an
 * accepted passphrase ends it. So guessing at one account is slowed to one
 * guess per ceiling (5 seconds by default), however many requests come at the
 * same moment, while the owner who knows the passphrase waits no longer than
 * the ceiling, and is never locked out (the lock of
 * {@code eds.auth.max.failed.attempts} is the other, which is off unless set).</p>
 *
 * <p>The delay is kept by the account name as it was given, case folded, and
 * not by the account it names, so an unknown name is delayed exactly as a
 * known one: the answer and its time tell nothing about which names exist.
 * Every attempt takes the next free time of its name when it comes, before
 * its passphrase is checked and before it holds a place of the passphrase
 * limit, so a request which waits costs no derivation (PBKDF2) meanwhile.
 * It waits on its own thread, and no more than {@code eds.auth.delay.max.waiting}
 * requests wait at once; an attempt which would have to wait longer than the
 * ceiling, or which finds the waiting full, is refused at once, with the answer
 * of a wrong passphrase, and is not counted. Whoever fills the waiting by
 * guessing at many names delays only the attempts at names which are being
 * guessed at; an account nobody guesses at never waits.</p>
 *
 * <p>The state is memory only, and bounded: it is lost at a restart, which
 * restarts the guessing at the same slow pace, and the names which were not
 * attempted for the window of {@code eds.auth.failed.window.minutes} are
 * forgotten, the oldest first when {@value #MAX_NAMES} are kept.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class LoginDelay {

    /** The most account names kept at once. */
    static final int MAX_NAMES = 10_000;
    // 2^30 times the longest base is still a long; beyond it the ceiling is reached anyway.
    private static final int MAX_DOUBLINGS = 30;

    /** How the thread waits: for the tests to see the time without spending it. */
    @FunctionalInterface
    interface Sleeper {
        void sleep(long nanos) throws InterruptedException;
    }

    /** What is known of one account name. */
    private static final class Name {
        private int attempts;
        private long nextFree;
        private long touched;

        Name(final long now) {
            this.nextFree = now;
            this.touched = now;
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
     * Takes the next free time of the name for an attempt, and waits for it.
     *
     * @param account  The name the attempt was made for, as given
     * @param settings The settings of the delay
     * @return True if the passphrase may now be checked; false if the attempt
     * is refused, which is answered as a wrong passphrase
     */
    public boolean admit(final String account, final Settings settings) {
        final long baseMillis = settings.getAuthDelayBaseMillis();
        if (baseMillis <= 0) {
            return true;
        }
        final long capNanos = TimeUnit.MILLISECONDS.toNanos(settings.getAuthDelayMaxMillis());
        final long wait;
        synchronized (lock) {
            final long now = clock.getAsLong();
            final String key = CaseFolding.of((account != null) ? account.trim() : "");
            final Name name = nameOf(key, now, TimeUnit.MINUTES.toNanos(settings.getAuthFailedWindowMinutes()));
            final long slot = name.slotAt(now);
            wait = slot - now;
            if ((wait > capNanos) || ((wait > 0) && (waiting >= settings.getAuthDelayMaxWaiting()))) {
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
            }
        }

        return (wait <= 0) || sleep(wait);
    }

    /**
     * Ends the delay of the name, as its passphrase was accepted.
     *
     * @param account The name, as given
     */
    public void accepted(final String account) {
        synchronized (lock) {
            names.remove(CaseFolding.of((account != null) ? account.trim() : ""));
        }
    }

    private boolean sleep(final long nanos) {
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
            }
        }
    }

    /** The state of the name, a new one if it is not known or was forgotten; to call within the lock. */
    private Name nameOf(final String key, final long now, final long forgetNanos) {
        Name name = names.get(key);
        if ((name != null) && (now - name.touched() > forgetNanos)) {
            names.remove(key);
            name = null;
        }
        if (name == null) {
            makeRoom(now, forgetNanos);
            name = new Name(now);
            names.put(key, name);
        }

        return name;
    }

    private void makeRoom(final long now, final long forgetNanos) {
        if (names.size() < MAX_NAMES) {
            return;
        }
        final Iterator<Name> oldest = names.values().iterator();
        while (oldest.hasNext() && (now - oldest.next().touched() > forgetNanos)) {
            oldest.remove();
        }
        if (names.size() >= MAX_NAMES) {
            final Iterator<String> eldest = names.keySet().iterator();
            eldest.next();
            eldest.remove();
        }
    }

    int size() {
        synchronized (lock) {
            return names.size();
        }
    }
}
