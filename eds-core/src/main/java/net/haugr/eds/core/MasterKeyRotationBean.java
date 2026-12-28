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
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.transaction.UserTransaction;
import java.util.List;
import java.util.function.Function;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.managers.MasterKeyRotationManager;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.rotation.MasterKeyRotationJob;
import net.haugr.eds.core.rotation.MasterKeyRotations;
import net.haugr.eds.core.socket.AccessChange;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>Runs the job which replaces the MasterKey (RUNTIME.md, "Replacing the
 * MasterKey") on the thread of the runtime, a batch at a time, each in a
 * transaction of its own, so a long job holds no transaction and no connection
 * between its batches.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class MasterKeyRotationBean {

    private static final Logger LOGGER = LoggerFactory.getLogger(MasterKeyRotationBean.class);
    /**
     * How long the job waits before it seals with the new MasterKey, for the other stones to load it: a minute and a half, longer than
     * the minute after which every stone has looked at the database, also one which missed the message.
     */
    static final long GRACE_MILLIS = MasterKey.DEFAULT_NEWER_DELAY_MILLIS;
    /**
     * How long the job waits after the new MasterKey took over before it lets go of the old one, for a stone which
     * didn't know yet and wrote with the old one: longer than the minute after which every stone has looked at the
     * database (MasterKeyRotationRunner), also one which missed the message of the take-over.
     */
    static final long RETIRE_GRACE_MILLIS = 90_000;

    private final EntityManager entityManager;
    private final UserTransaction userTransaction;
    private final Settings settings;
    private final Event<AccessChange> accessChanges;
    private final long graceMillis;
    private final long retireGraceMillis;

    public MasterKeyRotationBean() {
        this(null, null, Settings.getInstance(), null);
    }

    @Inject
    public MasterKeyRotationBean(final EntityManager entityManager, final UserTransaction userTransaction, final Event<AccessChange> accessChanges) {
        this(entityManager, userTransaction, Settings.getInstance(), accessChanges);
    }

    public MasterKeyRotationBean(final EntityManager entityManager, final UserTransaction userTransaction, final Settings settings,
                                 final Event<AccessChange> accessChanges) {
        this(entityManager, userTransaction, settings, accessChanges, GRACE_MILLIS, RETIRE_GRACE_MILLIS);
    }

    MasterKeyRotationBean(final EntityManager entityManager, final UserTransaction userTransaction, final Settings settings,
                          final Event<AccessChange> accessChanges, final long graceMillis) {
        this(entityManager, userTransaction, settings, accessChanges, graceMillis, graceMillis);
    }

    private MasterKeyRotationBean(final EntityManager entityManager, final UserTransaction userTransaction, final Settings settings,
                                  final Event<AccessChange> accessChanges, final long graceMillis, final long retireGraceMillis) {
        this.graceMillis = graceMillis;
        this.retireGraceMillis = retireGraceMillis;
        this.entityManager = entityManager;
        this.userTransaction = userTransaction;
        this.settings = settings;
        this.accessChanges = accessChanges;
    }

    /**
     * Runs the job, which finds out for itself whether there is anything to do. The runtime calls it on a thread of its own.
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public void run() {
        try {
            if (!MasterKey.getInstance().isUnlocked()) {
                return;
            }
            final MasterKeyRotationJob.Result result = new MasterKeyRotationJob(this::step, new Told(), batches -> { }, graceMillis, retireGraceMillis,
                    BeanWait::sleep).run();
            if (result == MasterKeyRotationJob.Result.MORE) {
                LOGGER.warn("The replacement of the MasterKey is not complete, it is taken up again.");
            }
        } catch (RuntimeException e) {
            // What was sealed anew is stored: the next run goes on from it.
            LOGGER.error("The replacement of the MasterKey stopped, it is taken up again: {}", e.getMessage(), e);
        } finally {
            MasterKeyRotations.finished();
        }
    }

    private <T> T step(final Function<MasterKeyRotationManager, T> work) {
        return StreamTransaction.run(userTransaction, settings.getStreamTransactionTimeout(),
                () -> work.apply(new MasterKeyRotationManager(settings, entityManager)));
    }

    /** What the job tells: this stone and the others. */
    private final class Told implements MasterKeyRotationJob.Events {

        @Override
        public void flipped(final int version) {
            MasterKey.getInstance().switchTo(version);
            if (accessChanges != null) {
                // The Sessions are gone: the connections which hold one are checked again.
                accessChanges.fire(AccessChange.EVERYONE);
            }
            MasterKeyRotations.tell();
            LOGGER.info("This stone uses the MasterKey version {} now.", version);
        }

        @Override
        public void retired(final List<Integer> versions) {
            versions.forEach(MasterKey.getInstance()::retire);
            MasterKeyRotations.tell();
        }
    }

    /** Waits on the thread of the job. */
    private static final class BeanWait {

        private BeanWait() {
            // Utility class.
        }

        static void sleep(final long millis) {
            try {
                Thread.sleep(millis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("The replacement of the MasterKey was interrupted.", e);
            }
        }
    }
}
