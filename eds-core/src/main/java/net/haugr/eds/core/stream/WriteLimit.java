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
package net.haugr.eds.core.stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Status;
import jakarta.transaction.Synchronization;
import jakarta.transaction.TransactionSynchronizationRegistry;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.LockTimeout;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.Transaction;
import org.hibernate.resource.transaction.spi.TransactionStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>How many writes are in the write path at once. A write which waits for
 * a row which a long upload holds stands in line with a connection of the
 * database and a thread for as long as it waits. A Member who sends enough of
 * them would leave nothing for everybody else, so only {@value #PER_MEMBER}
 * writes of a Member are in at once, and the stone takes a write while the
 * writes in the path and the downloads and uploads which hold a place
 * ({@link StreamLimit#running()}, each holds a connection while it runs) are
 * fewer than the budget of the pool ({@link PoolSize#budget(int)}: the pool
 * less a reserve of a fifth, at least 4, for logins and reads; 24 of 30). The
 * next write is answered busy ({@link ReturnCode#SERVICE_BUSY}, 503) before it
 * has locked a row (it has checked the Session and the passphrase by then),
 * with a text which says that nothing was done and that it can be repeated
 * after a second. The budget follows the pool, which is set in one place
 * ({@link PoolSize}), so it can't drift from it. The Member's number is fixed:
 * not a setting, never 0, never unlimited. A download or an upload is never
 * refused or cut because of the writes, and neither is a login, a logout or
 * a read counted. A few Members who keep four each in the path fill the room
 * of the stone, and every other write is refused while they do (logins,
 * reads and downloads go on). The streams are counted when a write comes,
 * not the other way: a pile-up of writes plus streams which arrive after
 * it can for a short time hold more connections than the pool has (see
 * SECURITY.md); each wave ends within the lock timeout, but for up to four
 * writes of the Stone Administrator, who may wait up to 45 seconds for a Member
 * ({@link LockTimeout#turnMillis()}).</p>
 *
 * <p>The count of the streams is read inside the guard of this class; the
 * streams never call it, so the order of the two locks is one way only.</p>
 *
 * <p>A write is counted by an explicit call at the entry of its action, after
 * the Member is known and before the first lock ({@link #enter}); the action
 * which is no write, or which is the holder of the rows (an upload), calls
 * nothing, or {@link #exempt}. Counted requests are also told how long they
 * wait for a lock of the database ({@link LockTimeout}), so a write which
 * is in waits a short time for each lock, and is rolled back and answered busy.</p>
 *
 * <p><b>The slot belongs to the transaction.</b> It is taken once for a
 * transaction (a second call in the same transaction finds it) and given back
 * when the transaction ends however it ends: a commit, a rollback, a timeout
 * which the reaper of the transaction manager enforces on a thread of its own,
 * or a commit which failed. The transaction is the one of the container
 * ({@link TransactionSynchronizationRegistry}), or, where there is none (the
 * unit tests, which run in the transaction of the Hibernate session), the
 * one of the session. Nothing is kept on the thread. A slot is given back at
 * most once. A transaction which can't take the slot's synchronization
 * (it is rolled back already) goes on uncounted: it will be rolled back.
 * As a last resort, a slot which is older than its limit
 * ({@value #BACKSTOP_MILLIS} ms, and for a long copy or move the transaction
 * timeout of the streams) is dropped at the next entry, so a slot which was
 * somehow never given back costs a minute of capacity and no more.</p>
 *
 * <p><b>The check where a lock is taken.</b> The lock helpers of the DAOs ask
 * {@link #requireCounted} first: a transaction which locks a row without
 * having been counted, and was not left out on purpose, is a mistake in the
 * stone. In the tests it fails; in a stone it is logged as an error, once
 * for each lock helper, and goes on, as a missed count must not become an
 * outage.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class WriteLimit {

    /** The writes of one Member in the write path at once. */
    public static final int PER_MEMBER = 4;
    /** How long a slot is kept at most, in milliseconds, unless it asks for longer: the default time of a request's transaction. */
    public static final long BACKSTOP_MILLIS = 60_000L;
    /** The longest a slot can be extended to: a day, the most a stream transaction timeout can be. */
    public static final long MAX_EXTENDED_MILLIS = 86_400_000L;

    /** The answer to a Member who has as many writes in as are allowed. */
    public static final String MEMBER_BUSY = "You have as many changes under way as are allowed at once; nothing was done, repeat the request after a second.";
    /** The answer when the stone has as many writes in as it allows. */
    public static final String STONE_BUSY = "The stone has as many changes under way as it allows at once; nothing was done, repeat the request after a second.";

    private static final Logger LOGGER = LoggerFactory.getLogger(WriteLimit.class);
    private static final int HUGE = 1_000_000;
    /** Set in the transaction of a request which is left out of the count on purpose. */
    private static final Object UNCOUNTED = new Object();

    private final TransactionSynchronizationRegistry registry;
    private final int perMember;
    private final int budget;
    private final IntSupplier streams;
    private final LongSupplier clock;
    private final boolean strict;

    private final Object guard = new Object();
    private final Map<Long, Integer> byMember = new HashMap<>();
    private final Set<Token> live = new LinkedHashSet<>();
    private int total = 0;

    /** The key of the resource of a transaction of the container: the count of this instance only. */
    private final Object resourceKey = new Object();
    /** Without a registry, the token (or the mark) of the transaction of a session; removed when the transaction ends. */
    private final Map<UUID, Object> ofSessions = new ConcurrentHashMap<>();
    /** Which lock helpers were reported already: the log says it once for each. */
    private final Map<String, AtomicInteger> reported = new ConcurrentHashMap<>();

    /**
     * Default Constructor, required by the CDI Container: without the
     * transactions of the container, as a stone which is not started has none.
     */
    public WriteLimit() {
        this(null, PER_MEMBER, PoolSize.budget(PoolSize.size()), StreamLimit.SHARED::running, System::currentTimeMillis, false);
    }

    /**
     * CDI Constructor: the limit of the stone.
     *
     * @param registry The registry of the transaction of the container
     */
    @Inject
    public WriteLimit(final TransactionSynchronizationRegistry registry) {
        this(registry, PER_MEMBER, PoolSize.budget(PoolSize.size()), StreamLimit.SHARED::running, System::currentTimeMillis, false);
    }

    private WriteLimit(final TransactionSynchronizationRegistry registry, final int perMember, final int budget, final IntSupplier streams, final LongSupplier clock, final boolean strict) {
        this.registry = registry;
        this.perMember = perMember;
        this.budget = budget;
        this.streams = streams;
        this.clock = clock;
        this.strict = strict;
    }

    /**
     * A limit with the numbers and the clock given, and which fails a lock which
     * was not counted instead of logging it: for the tests.
     *
     * @param registry  The registry of the transactions of the container, or null for the transaction of the session
     * @param perMember Writes of one Member at once
     * @param perStone  The budget of the stone: writes at once, no stream counted
     * @param clock     The time, in milliseconds
     * @param strict    Whether a lock which was not counted fails
     * @return The limit
     */
    public static WriteLimit of(final TransactionSynchronizationRegistry registry, final int perMember, final int perStone, final LongSupplier clock, final boolean strict) {
        return new WriteLimit(registry, perMember, perStone, () -> 0, clock, strict);
    }

    /**
     * A limit as {@link #of(TransactionSynchronizationRegistry, int, int, LongSupplier, boolean)}
     * which counts the streams in use against the budget: for the tests.
     *
     * @param registry  The registry of the transactions of the container, or null for the transaction of the session
     * @param perMember Writes of one Member at once
     * @param budget    Writes and streams in use, together: a write is taken while they are fewer
     * @param streams   The streams in use now
     * @param clock     The time, in milliseconds
     * @param strict    Whether a lock which was not counted fails
     * @return The limit
     */
    public static WriteLimit of(final TransactionSynchronizationRegistry registry, final int perMember, final int budget, final IntSupplier streams, final LongSupplier clock, final boolean strict) {
        return new WriteLimit(registry, perMember, budget, streams, clock, strict);
    }

    /**
     * The budget of the stone: the writes and the streams in use, together.
     *
     * @return The budget, which follows the pool
     */
    public int budget() {
        return budget;
    }

    /**
     * A limit which refuses nothing, but checks that every lock was counted
     * and limits the wait for a lock: what the Beans have when they are made
     * without the limit of a stone, as in the tests.
     *
     * @param registry The registry of the transactions of the container, or null for the transaction of the session
     * @return The limit
     */
    public static WriteLimit permissive(final TransactionSynchronizationRegistry registry) {
        return new WriteLimit(registry, HUGE, HUGE, () -> 0, System::currentTimeMillis, true);
    }

    /**
     * A slot of a transaction: one, or two for a large copy which reads with a
     * second connection.
     */
    public static final class Token {
        private final WriteLimit owner;
        private final long member;
        private final long taken;
        private int slots = 1;
        private long limit = BACKSTOP_MILLIS;
        private boolean released = false;

        private Token(final WriteLimit owner, final long member, final long taken) {
            this.owner = owner;
            this.member = member;
            this.taken = taken;
        }

        private void addOne() {
            slots++;
        }

        private void atLeast(final long millis) {
            final long capped = Math.min(millis, MAX_EXTENDED_MILLIS);
            if (capped > limit) {
                limit = capped;
            }
        }

        private void markReleased() {
            released = true;
        }

        /**
         * Takes a second slot, for the second connection of a large copy.
         *
         * @throws EDSException with SERVICE_BUSY if there is no room for it; the first slot stays
         */
        public void addSecond() {
            owner.addSlot(this);
        }

        /**
         * Makes the slot last as long as the request may, for an operation
         * which is long by design (a large copy or move, which has the time of
         * the streams), so the backstop doesn't drop it.
         *
         * @param millis How long the slot may be kept, in milliseconds; more than {@link #MAX_EXTENDED_MILLIS} counts as that
         */
        public void extend(final long millis) {
            owner.extend(this, millis);
        }
    }

    // =========================================================================
    // Entering
    // =========================================================================

    /**
     * Counts the write of the transaction of the request, unless it is
     * counted already, and limits how long it waits for a lock.
     *
     * @param member The internal Id of the Member (for a request which has no session: of the account)
     * @param dao    The DAO of the request, for its transaction
     * @return The slot, or null if no transaction is active or it is rolled back already, and so nothing is counted
     * @throws EDSException with SERVICE_BUSY if the Member or the stone has as many writes in as are allowed
     */
    public Token enter(final long member, final CommonDao dao) {
        final Scope scope = scopeOf(dao.entityManager());
        if (scope.doomed()) {
            LOGGER.debug("The transaction is rolled back already: the write goes on uncounted.");
            return null;
        }
        if (!scope.active()) {
            return null;
        }
        final Object known = scope.get();
        if (known instanceof Token token) {
            return token;
        }
        if (known != null) {
            return null;
        }
        final Token token = take(member);
        final Ending ending = new Ending(scope, token, dao);
        try {
            // Registered first: what is put is then always ended, and a registration which fails leaves nothing.
            scope.register(ending);
            scope.put(token);
        } catch (RuntimeException e) {
            // The transaction is doomed (the registry says so with an
            // IllegalStateException or a rollback exception of its own): it
            // will be rolled back, so the request goes on without the count.
            giveBack(token);
            LOGGER.debug("The transaction can't take the slot of the write: it goes on uncounted.", e);
            leaveUncounted(scope);
            return null;
        }
        ending.setPrevious(dao.limitLockWait(LockTimeout.millis()));

        return token;
    }

    /**
     * Marks the transaction as left out of the count on purpose, for the
     * action which is the holder of rows for long (an upload): it takes no
     * slot, so the writes which wait for it are what is counted, and it needs
     * none to be let in. It is told how long it waits for a lock, as a
     * counted request is.
     *
     * @param dao The DAO of the request, for its transaction
     */
    public void exempt(final CommonDao dao) {
        final Scope scope = scopeOf(dao.entityManager());
        if (scope.doomed() || !scope.active() || (scope.get() != null)) {
            return;
        }
        final Ending ending = new Ending(scope, null, dao);
        try {
            scope.register(ending);
            scope.put(UNCOUNTED);
        } catch (RuntimeException e) {
            LOGGER.debug("The transaction can't take the mark of the exempt write: it goes on.", e);
            leaveUncounted(scope);
            return;
        }
        ending.setPrevious(dao.limitLockWait(LockTimeout.millis()));
    }

    /**
     * What a lock helper asks before it locks a row: that the request was
     * counted, or was left out on purpose, or has no transaction to count,
     * or is rolled back already.
     *
     * @param em   The Entity Manager of the request
     * @param what The name of the lock helper
     * @throws IllegalStateException if the limit is strict (a test) and the lock was not counted
     */
    public void requireCounted(final EntityManager em, final String what) {
        final Scope scope = scopeOf(em);
        if (scope.doomed() || !scope.active() || (scope.get() != null)) {
            return;
        }
        final String message = "A lock was taken without the write being counted: " + what + ", see WriteLimit.";
        if (strict) {
            throw new IllegalStateException(message);
        }
        if (reported.computeIfAbsent(what, key -> new AtomicInteger()).incrementAndGet() == 1) {
            LOGGER.error(message, new IllegalStateException(message));
        }
    }

    /**
     * The lock helpers which were found not counted and logged, by name; for the tests.
     *
     * @return The names
     */
    public Set<String> reportedLocks() {
        return Set.copyOf(reported.keySet());
    }

    /**
     * The slots which are taken.
     *
     * @return All together
     */
    public int inUse() {
        synchronized (guard) {
            return total;
        }
    }

    /** The token (or the mark) of the transaction of a session, where there is no registry; null for none. */
    Object tokenOfSession(final UUID session) {
        return ofSessions.get(session);
    }

    void rememberSession(final UUID session, final Object value) {
        ofSessions.put(session, value);
    }

    void forgetSession(final UUID session) {
        ofSessions.remove(session);
    }

    /** The slots a Member holds now; the caller holds the guard. */
    private int slotsOf(final long member) {
        final Integer held = byMember.get(member);

        return (held == null) ? 0 : held;
    }

    /**
     * The slots of a Member which are taken.
     *
     * @param member The internal Id of the Member
     * @return The slots
     */
    public int inUse(final long member) {
        synchronized (guard) {
            return slotsOf(member);
        }
    }

    // =========================================================================
    // The count
    // =========================================================================

    private Token take(final long member) {
        synchronized (guard) {
            final long now = clock.getAsLong();
            final int dropped = sweep(now);
            if (slotsOf(member) >= perMember) {
                refused(dropped);
                throw new EDSException(ReturnCode.SERVICE_BUSY, MEMBER_BUSY);
            }
            if ((total + streams.getAsInt()) >= budget) {
                refused(dropped);
                throw new EDSException(ReturnCode.SERVICE_BUSY, STONE_BUSY);
            }
            final Token token = new Token(this, member, now);
            byMember.merge(member, 1, Integer::sum);
            total++;
            live.add(token);

            return token;
        }
    }

    private void addSlot(final Token token) {
        synchronized (guard) {
            if (token.released) {
                return;
            }
            if (slotsOf(token.member) >= perMember) {
                throw new EDSException(ReturnCode.SERVICE_BUSY, MEMBER_BUSY);
            }
            if ((total + streams.getAsInt()) >= budget) {
                throw new EDSException(ReturnCode.SERVICE_BUSY, STONE_BUSY);
            }
            byMember.merge(token.member, 1, Integer::sum);
            total++;
            token.addOne();
        }
    }

    private void extend(final Token token, final long millis) {
        synchronized (guard) {
            token.atLeast(millis);
        }
    }

    /** Drops the slots which are older than their limit; called with the guard held. */
    private int sweep(final long now) {
        int dropped = 0;
        for (final Iterator<Token> iterator = live.iterator(); iterator.hasNext();) {
            final Token token = iterator.next();
            if ((now - token.taken) > token.limit) {
                iterator.remove();
                free(token);
                dropped++;
            }
        }

        return dropped;
    }

    private static void refused(final int dropped) {
        if (dropped > 0) {
            LOGGER.info("{} write slot(s) which were older than their limit were dropped.", dropped);
        }
    }

    private void giveBack(final Token token) {
        synchronized (guard) {
            if (live.remove(token)) {
                free(token);
            }
        }
    }

    /** Gives the slots of a token back, once; called with the guard held. */
    private void free(final Token token) {
        if (!token.released) {
            token.markReleased();
            total -= token.slots;
            final int left = slotsOf(token.member) - token.slots;
            if (left > 0) {
                byMember.put(token.member, left);
            } else {
                byMember.remove(token.member);
            }
        }
    }

    // =========================================================================
    // The transaction
    // =========================================================================

    private Scope scopeOf(final EntityManager em) {
        return (registry != null) ? new Container() : new Local(em.unwrap(SharedSessionContractImplementor.class));
    }

    private static void leaveUncounted(final Scope scope) {
        try {
            scope.markUncounted();
        } catch (RuntimeException e) {
            LOGGER.debug("The transaction is gone: nothing to mark.", e);
        }
    }

    /** What the count needs of a transaction. */
    private interface Scope {
        /** Whether it is active. */
        boolean active();

        /** Whether it is there, and rolled back or marked for rollback only. */
        boolean doomed();

        /** What this transaction holds for the count: a token, the mark of an exempt request, or null. */
        Object get();

        void put(Object value);

        /**
         * Marks a transaction which can't be counted, so the check of a lock stays quiet. Only where the
         * transaction has resources of its own: a session's transaction is reused, and is not marked.
         */
        void markUncounted();

        void register(Synchronization synchronization);

        /** Forgets what the transaction held, after it ended. */
        void forget();
    }

    /** The transaction of the container, as its registry sees it. */
    private final class Container implements Scope {

        @Override
        public boolean active() {
            return registry.getTransactionStatus() == Status.STATUS_ACTIVE;
        }

        @Override
        public boolean doomed() {
            final int status = registry.getTransactionStatus();

            return (status == Status.STATUS_MARKED_ROLLBACK) || (status == Status.STATUS_ROLLING_BACK) || (status == Status.STATUS_ROLLEDBACK);
        }

        @Override
        public Object get() {
            return registry.getResource(resourceKey);
        }

        @Override
        public void put(final Object value) {
            registry.putResource(resourceKey, value);
        }

        @Override
        public void markUncounted() {
            registry.putResource(resourceKey, UNCOUNTED);
        }

        @Override
        public void register(final Synchronization synchronization) {
            registry.registerInterposedSynchronization(synchronization);
        }

        @Override
        public void forget() {
            // The resources go with the transaction.
        }
    }

    /** The transaction of the Hibernate session, where there is no registry (the unit tests). */
    private final class Local implements Scope {

        private final Transaction transaction;
        /** The session, by its own identifier: a session has one transaction object for all its transactions. */
        private final UUID session;

        private Local(final SharedSessionContractImplementor session) {
            this.transaction = session.getTransaction();
            this.session = session.getSessionIdentifier();
        }

        @Override
        public boolean active() {
            return transaction.getStatus() == TransactionStatus.ACTIVE;
        }

        @Override
        public boolean doomed() {
            final TransactionStatus status = transaction.getStatus();

            return (status == TransactionStatus.MARKED_ROLLBACK) || (status == TransactionStatus.ROLLING_BACK) || (status == TransactionStatus.ROLLED_BACK);
        }

        @Override
        public Object get() {
            return tokenOfSession(session);
        }

        @Override
        public void put(final Object value) {
            rememberSession(session, value);
        }

        @Override
        public void markUncounted() {
            // The transaction object of a session is the same for every transaction of it, and a doomed one is quiet anyway.
        }

        @Override
        public void register(final Synchronization synchronization) {
            transaction.registerSynchronization(synchronization);
        }

        @Override
        public void forget() {
            forgetSession(session);
        }
    }

    /**
     * What happens when the transaction ends: before a commit, the limit on
     * the wait for a lock which H2 keeps for the connection is put back (a
     * rollback leaves no time for a statement, so on the test stone the
     * connection keeps the limit then); after it, however it ended, the slot
     * goes back, once.
     */
    private final class Ending implements Synchronization {

        private final Scope scope;
        private final Token token;
        private final CommonDao dao;
        private long previous = LockTimeout.NOTHING_TO_RESTORE;

        private Ending(final Scope scope, final Token token, final CommonDao dao) {
            this.scope = scope;
            this.token = token;
            this.dao = dao;
        }

        private void setPrevious(final long previous) {
            this.previous = previous;
        }

        @Override
        public void beforeCompletion() {
            if (previous >= 0) {
                try {
                    dao.restoreLockWait(previous);
                } catch (RuntimeException e) {
                    // The commit must not fail for it: a test stone keeps a limit a little longer.
                    LOGGER.debug("The limit on the wait for a lock could not be put back.", e);
                }
            }
        }

        @Override
        public void afterCompletion(final int status) {
            if (token != null) {
                giveBack(token);
            }
            scope.forget();
        }
    }
}
