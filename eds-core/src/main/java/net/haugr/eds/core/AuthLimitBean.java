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
package net.haugr.eds.core;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import net.haugr.eds.core.managers.AuthAttempts;
import net.haugr.eds.core.managers.LoginDelay;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.LockTimeout;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.source.RequestSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>Keeps the count of the attempts at the passphrase of an account, which
 * locks it once too many are made within a window (#68), see
 * {@link AuthAttempts}. The Beans give it to their managers, which call it
 * where the passphrase is checked ({@code AbstractManager.checkPassphrase}).</p>
 *
 * <p>The count of an attempt and of a success each run in a transaction of
 * their own ({@link Transactional.TxType#REQUIRES_NEW}), committed before the
 * passphrase is checked, and right after it was accepted. So does the read of
 * the account before the passphrase is checked. So a request which
 * fails, and is rolled back, doesn't take its attempt or its success with
 * it, and attempts at the same moment see each other's count. The request
 * has written nothing to the row of its account at that point, so this
 * transaction never waits for the request's. It may wait for the row which
 * another request holds, though: a write which holds an account shared while
 * it waits for a Circle. It gives up on that after the lock timeout
 * ({@link LockTimeout}), and the request is answered as busy.</p>
 *
 * <p>The lock is time-based and heals itself, so no account, the Stone
 * Administrator included, can be locked out for good; a new passphrase, as
 * when an invitation is accepted, clears it at once. The lock is off when
 * {@code eds.auth.max.failed.attempts} is 0 (the default).</p>
 *
 * <p>It also keeps the progressive delay of the attempts at an account name
 * from the source of the request, see {@link LoginDelay}, which is on by
 * default and in memory only, and so is shared by every request of the
 * stone: the Beans of the stone get this one Bean.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class AuthLimitBean implements AuthAttempts {

    private static final Logger LOGGER = LoggerFactory.getLogger(AuthLimitBean.class);

    private final EntityManager entityManager;
    private final Settings settings;
    private final LoginDelay delay;

    /**
     * Default Constructor, required by the CDI Container.
     */
    public AuthLimitBean() {
        this(null, Settings.getInstance());
    }

    /**
     * CDI Constructor.
     *
     * @param entityManager Entity Manager
     */
    @Inject
    public AuthLimitBean(final EntityManager entityManager) {
        this(entityManager, Settings.getInstance());
    }

    /**
     * Constructor for testing, with explicit Settings.
     *
     * @param entityManager Entity Manager
     * @param settings      EDS Settings
     */
    public AuthLimitBean(final EntityManager entityManager, final Settings settings) {
        this(entityManager, settings, new LoginDelay());
    }

    /**
     * Constructor for testing, with a delay which has a clock and a way to wait of its own.
     *
     * @param entityManager Entity Manager
     * @param settings      EDS Settings
     * @param delay         The delay of the attempts
     */
    public AuthLimitBean(final EntityManager entityManager, final Settings settings, final LoginDelay delay) {
        this.entityManager = entityManager;
        this.settings = settings;
        this.delay = delay;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public boolean begin(final long memberId) {
        final CommonDao dao = new CommonDao(entityManager);
        if (settings.getAuthMaxFailedAttempts() <= 0) {
            // The lock is off: nothing is written, so there is no row to wait for.
            return AuthAttempts.begin(dao, settings, memberId);
        }
        // The update of the account's row waits for a row which a write holds
        // (a shared hold of the account, which changes of a Circle take). It
        // gives up on it after the lock timeout, and the request is answered
        // busy, as the writes are.
        final long previous = dao.limitLockWait(LockTimeout.millis());
        try {
            return AuthAttempts.begin(dao, settings, memberId);
        } finally {
            putBack(dao, previous);
        }
    }

    /** Puts the limit back where the database keeps it for the connection; the failure of it must not hide what failed. */
    private static void putBack(final CommonDao dao, final long previous) {
        try {
            dao.restoreLockWait(previous);
        } catch (RuntimeException e) {
            LOGGER.debug("The limit on the wait for a lock could not be put back.", e);
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public long failed(final String account) {
        return delay.failed(account, RequestSource.current(), settings);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void pause(final long nanos) {
        delay.await(nanos, RequestSource.current(), settings);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void accepted(final String account) {
        delay.accepted(account, RequestSource.current());
    }

    /**
     * {@inheritDoc}
     */
    @Override
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public void succeeded(final long memberId) {
        if (settings.getAuthMaxFailedAttempts() <= 0) {
            // The lock is off: no attempt was counted, so there is nothing to clear.
            return;
        }
        final CommonDao dao = new CommonDao(entityManager);
        final long previous = dao.limitLockWait(LockTimeout.millis());
        try {
            dao.clearFailedLogins(memberId);
        } finally {
            putBack(dao, previous);
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public Account findAccount(final String name, final String circleId) {
        return AuthAttempts.findAccount(new CommonDao(entityManager), name, circleId);
    }
}
