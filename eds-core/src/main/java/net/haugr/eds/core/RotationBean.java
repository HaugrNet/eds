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
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import net.haugr.eds.core.exceptions.CryptoException;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.exceptions.RecordIntegrityException;
import net.haugr.eds.core.features.FeatureEvent;
import net.haugr.eds.core.managers.RotationManager;
import net.haugr.eds.core.model.ConnectionSource;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.rotation.CircleRotations;
import net.haugr.eds.core.socket.RotationChange;
import net.haugr.eds.core.stream.ContentCopier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>Rotates the Circle Secret of a Circle (RUNTIME.md, "Rotating a Circle Secret"), with the
 * secrets a Trustee's request handed over: the new secret in one short
 * transaction, then every Data Object re-encrypted in a transaction of its
 * own, {@code eds.circle.secret.rotation.threads} at a time, and the end in
 * one more. The runtime runs it in the background (eds-quarkus installs it
 * as the runner of {@link CircleRotations}).</p>
 *
 * <p>The first step of each job is the removal of the entries of Members who left, of the kinds which declare
 * {@code leave: remove}. The rotation doesn't end before it went through, and a sweep which failed
 * is tried again in the next round.</p>
 *
 * <p>An object which can't be re-encrypted, as its content failed its check,
 * is marked for the sanity check; the rotation then can't end, and keeps
 * the retiring secret, until it is deleted, replaced or read sound again
 * (the fetch of a small object takes the mark back). An interrupted copy
 * is not a failed check: the job ends and the next one continues. A job
 * which ends early leaves everything in a state the next one continues
 * from.</p>
 *
 * <p>Without a UserTransaction (the unit tests, with a resource-local
 * transaction), the steps run in the caller's transaction, one object after
 * the other.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class RotationBean {

    private static final Logger LOGGER = LoggerFactory.getLogger(RotationBean.class);
    private static final int BATCH = 100;
    private static final int MAX_ROUNDS = 5;
    /**
     * How long the retiring secret is kept at least, after the rotation
     * started: a request which read the Trustee row just before may still
     * write with it. What it writes is then re-encrypted before the end.
     */
    private static final long GRACE_MILLIS = 5_000;

    private final EntityManager entityManager;
    private final UserTransaction userTransaction;
    private final ConnectionSource readers;
    private final Settings settings;
    private final Event<RotationChange> changes;
    private final Event<FeatureEvent> featureChanges;

    public RotationBean() {
        this(null, null, null, Settings.getInstance(), null);
    }

    @Inject
    public RotationBean(final EntityManager entityManager, final UserTransaction userTransaction, final ConnectionSource readers, final Event<RotationChange> changes,
                        final Event<FeatureEvent> featureChanges) {
        this(entityManager, userTransaction, readers, Settings.getInstance(), changes, featureChanges);
    }

    public RotationBean(final EntityManager entityManager, final UserTransaction userTransaction, final ConnectionSource readers, final Event<RotationChange> changes) {
        this(entityManager, userTransaction, readers, Settings.getInstance(), changes, null);
    }

    public RotationBean(final EntityManager entityManager, final Settings settings, final ConnectionSource readers) {
        this(entityManager, null, readers, settings, null);
    }

    public RotationBean(final EntityManager entityManager, final UserTransaction userTransaction, final ConnectionSource readers,
                        final Settings settings, final Event<RotationChange> changes) {
        this(entityManager, userTransaction, readers, settings, changes, null);
    }

    public RotationBean(final EntityManager entityManager, final UserTransaction userTransaction, final ConnectionSource readers,
                        final Settings settings, final Event<RotationChange> changes, final Event<FeatureEvent> featureChanges) {
        this.entityManager = entityManager;
        this.userTransaction = userTransaction;
        this.readers = readers;
        this.settings = settings;
        this.changes = changes;
        this.featureChanges = featureChanges;
    }

    /**
     * Runs the rotation of a Circle with the secrets handed over, until it
     * has ended or can't go on; then the Circle is free for the next offer.
     *
     * @param handoff The secrets a Trustee's request unwrapped
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public void rotate(final CircleRotations.Handoff handoff) {
        LOGGER.info("The rotation of the Circle Secret of the Circle {} is run by this stone.", handoff.externalId());
        try {
            CircleRotations.Handoff next = handoff;
            while (next != null) {
                next = rotateOnce(next);
            }
            CircleRotations.succeeded(handoff.circleId());
        } catch (Interrupted _) {
            // The stone stops: nothing is wrong. What was done is stored, and the
            // next job continues from it (CircleRotations).
            LOGGER.warn("The rotation of the Circle Secret of the Circle {} was interrupted, as the stone stops. It continues from what is stored.", handoff.externalId());
        } catch (RecordIntegrityException _) {
            // The listener counted it. One line and no stack, and the Circle is held back for an hour
            // (as for a rotation which can't end): the next request of a Trustee would offer the secrets
            // again and start a job which fails the same way.
            LOGGER.error("The rotation of the Circle Secret of the Circle {} stops: a row of eds_keys "
                    + "or eds_trustees failed its seal. It is tried again in an hour.", handoff.externalId());
            CircleRotations.retryLater(handoff.circleId());
        } catch (RuntimeException e) {
            // Held back as well, for a short while which doubles for each failure in a row: the next request of a
            // Trustee would offer the secrets again, and start a job which fails again.
            final Duration wait = CircleRotations.failed(handoff.circleId());
            LOGGER.error("The rotation of the Circle Secret of the Circle {} stopped: {}. It is tried again in {} seconds, at the earliest.",
                    handoff.externalId(), e.getMessage(), wait.toSeconds(), e);
        } finally {
            CircleRotations.finished(handoff);
        }
    }

    private CircleRotations.Handoff rotateOnce(final CircleRotations.Handoff handoff) {
        final RotationManager.Rotation rotation = step(manager -> manager.begin(handoff));
        if (rotation == null) {
            return null;
        }
        announce(rotation.externalId(), false);

        final long started = System.currentTimeMillis();
        final RotationManager.Outcome outcome = rounds(rotation, started);
        if (outcome == RotationManager.Outcome.MORE) {
            LOGGER.warn("The rotation of the Circle Secret of the Circle {} can't end yet: Data Objects are left on the retiring secret, "
                    + "of which those which failed their check stay until they are deleted, replaced or read sound again, or a write on it is still running, or the entries of Members who left "
                    + "could not be removed. It is tried again in an hour.", rotation.externalId());
            CircleRotations.retryLater(rotation.circleId());
            return null;
        }
        announce(rotation.externalId(), true);

        return (outcome == RotationManager.Outcome.AGAIN)
                ? new CircleRotations.Handoff(rotation.circleId(), rotation.externalId(), rotation.keyId(), rotation.current(), null, null)
                : null;
    }

    /** The rounds of the job: the sweep, the Data Objects, the entries sealed anew, and the end; see {@link #rotateOnce}. */
    RotationManager.Outcome rounds(final RotationManager.Rotation rotation, final long started) {
        RotationManager.Outcome outcome = RotationManager.Outcome.MORE;
        boolean sweepDone = false;
        for (int round = 0; (round < MAX_ROUNDS) && (outcome == RotationManager.Outcome.MORE); round++) {
            // The entries of Members who left go first, and are tried again in the next round if this fails. The
            // rotation doesn't end before they went, as the end would set the next one due a period from now.
            sweepDone = sweepDone || removeLeft(rotation, round == 0);
            long failed = reencryptAll(rotation);
            if (graceUntil(started + GRACE_MILLIS)) {
                failed += reencryptAll(rotation);
            }
            resealEntries(rotation);
            outcome = sweepDone ? endStep(rotation, round == (MAX_ROUNDS - 1)) : RotationManager.Outcome.MORE;
            if ((outcome == RotationManager.Outcome.MORE) && ((failed > 0) || (sweepDone && step(manager -> manager.isOnlyFailedLeft(rotation))))) {
                // What failed its check stays on the retiring secret, so another round can't end the rotation either.
                break;
            }
            if (waitsBeforeAnotherRound(outcome, round)) {
                pauseBeforeAnotherRound();
            }
        }

        return outcome;
    }

    /**
     * Whether the job waits before another round: the end couldn't come, which may be because a write which
     * is still running holds the retiring secret, and a round is left.
     *
     * @param outcome What the round found
     * @param round   The round, from 0
     * @return True if the job waits
     */
    static boolean waitsBeforeAnotherRound(final RotationManager.Outcome outcome, final int round) {
        return (outcome == RotationManager.Outcome.MORE) && (round < (MAX_ROUNDS - 1));
    }

    /** The wait between two rounds, if the rotation runs in the background; the tests count it. */
    void pauseBeforeAnotherRound() {
        graceUntil(System.currentTimeMillis() + GRACE_MILLIS);
    }

    /**
     * Waits until the time, if the rotation runs in the background.
     *
     * @return True if it waited
     */
    private boolean graceUntil(final long until) {
        final long wait = until - System.currentTimeMillis();
        if ((userTransaction == null) || (wait <= 0)) {
            return false;
        }
        try {
            Thread.sleep(wait);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Interrupted(e);
        }
        return true;
    }

    /**
     * Tries to end the rotation.
     *
     * @param rotation The rotation
     * @param last     Whether no round is left: the cause is then why the rotation is put off, and logged as a warning
     * @return What was found, MORE if the end failed
     */
    private RotationManager.Outcome endStep(final RotationManager.Rotation rotation, final boolean last) {
        try {
            return step(manager -> manager.end(rotation));
        } catch (RecordIntegrityException e) {
            // Not an object written meanwhile: a row which failed its seal is told by the job, once.
            throw e;
        } catch (RuntimeException e) {
            // An object written with the retiring secret while the end ran;
            // it is re-encrypted in the next round.
            if (last) {
                LOGGER.warn("The end of the rotation of the Circle {} failed in the last round: {}", rotation.externalId(), e.getMessage(), e);
            } else {
                LOGGER.debug("The rotation of the Circle {} couldn't end yet.", rotation.externalId(), e);
            }
            return RotationManager.Outcome.MORE;
        }
    }

    /**
     * Re-encrypts the objects on the retiring secret, batch by batch.
     *
     * @return How many failed their check and were marked
     */
    private long reencryptAll(final RotationManager.Rotation rotation) {
        final AtomicLong failed = new AtomicLong();
        final List<Long> skipped = new ArrayList<>();
        List<Long> ids = step(manager -> manager.next(rotation, BATCH));
        while (!ids.isEmpty()) {
            final List<Long> batch = ids.stream().filter(id -> !skipped.contains(id)).toList();
            if (batch.isEmpty()) {
                break;
            }
            skipped.addAll(reencrypt(rotation, batch, failed));
            final int seen = skipped.size();
            ids = step(manager -> manager.next(rotation, BATCH + seen));
        }
        return failed.get();
    }

    /**
     * Removes the entries of Members who left, batch by batch, and tells the sockets which features lost some: at once,
     * as what was removed is committed, however this or the rest of the job ends.
     *
     * @param rotation The rotation
     * @param trace    Whether a failure is logged with its stack trace; the rounds after the first log one line
     * @return False if it failed, to be tried again; the stone stopping is not a failure but is passed on
     */
    private boolean removeLeft(final RotationManager.Rotation rotation, final boolean trace) {
        final Set<String> swept = new TreeSet<>();
        try {
            long last = 0;
            while (last >= 0) {
                final long after = last;
                final RotationManager.Swept done = step(manager -> manager.removeLeft(rotation, after, BATCH));
                swept.addAll(done.features());
                last = done.last();
            }
            return true;
        } catch (Interrupted | RecordIntegrityException e) {
            throw e;
        } catch (RuntimeException e) {
            if (trace) {
                LOGGER.warn("The entries of Members who left the Circle {} could not be removed yet; it is tried again: {}", rotation.externalId(), e.getMessage(), e);
            } else {
                LOGGER.warn("The entries of Members who left the Circle {} could not be removed yet; it is tried again: {}", rotation.externalId(), e.getMessage());
            }
            return false;
        } finally {
            announceFeatures(rotation.externalId(), swept);
        }
    }

    /** Seals the authors and owner tags of all entries anew, batch by batch. */
    private void resealEntries(final RotationManager.Rotation rotation) {
        long last = step(manager -> manager.resealEntries(rotation, 0, BATCH));
        while (last >= 0) {
            final long after = last;
            last = step(manager -> manager.resealEntries(rotation, after, BATCH));
        }
    }

    /** Re-encrypts a batch, several at a time; returns those which could not be, and counts those which were marked as damaged. */
    private List<Long> reencrypt(final RotationManager.Rotation rotation, final List<Long> batch, final AtomicLong failed) {
        final List<Long> failures = Collections.synchronizedList(new ArrayList<>());
        final ConcurrentLinkedQueue<Long> queue = new ConcurrentLinkedQueue<>(batch);
        final Runnable worker = () -> {
            Long id = queue.poll();
            while (id != null) {
                reencryptOne(rotation, id, failures, failed);
                id = queue.poll();
            }
        };

        final int threads = (userTransaction == null) ? 1 : Math.min(settings.getCircleSecretRotationThreads(), batch.size());
        if (threads <= 1) {
            worker.run();
        } else {
            try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
                final List<Future<?>> running = new ArrayList<>(threads);
                for (int i = 0; i < threads; i++) {
                    running.add(pool.submit(worker));
                }
                for (final Future<?> future : running) {
                    waitFor(future);
                }
            }
        }
        return failures;
    }

    private void reencryptOne(final RotationManager.Rotation rotation, final long id, final List<Long> failures, final AtomicLong failed) {
        final RotationManager worker = manager();
        try {
            StreamTransaction.run(userTransaction, settings.getStreamTransactionTimeout(), () -> worker.reencrypt(rotation, id));
        } catch (RuntimeException e) {
            if (stopping(e)) {
                // The stone stops: not damage, and not for later in this round.
                // The job ends, and the next one continues from what is stored.
                throw new Interrupted(e);
            } else {
                failures.add(id);
                if (damaged(e)) {
                    LOGGER.error("The Data Object with the content row {} failed its check, and couldn't be re-encrypted for the rotation of the Circle {}: {}",
                            id, rotation.externalId(), e.getMessage());
                    // Counted when the mark has committed, so the health check of the sanity checks does not wait for the next run.
                    final boolean marked = step(manager -> manager.markFailed(rotation, id, worker.checksum()));
                    if (marked) {
                        failed.incrementAndGet();
                        SanityReport.contentFailed();
                    } else {
                        // What is in the row now is not what failed, so it doesn't keep the rotation from its next round.
                        LOGGER.info("The Data Object with the content row {} was replaced, deleted or marked meanwhile, and is not marked by the rotation of the Circle {}.",
                                id, rotation.externalId());
                    }
                } else {
                    // E.g. a deadlock with a request which changed the object
                    // meanwhile: it is tried again in the next round.
                    LOGGER.info("The Data Object with the content row {} is re-encrypted later for the rotation of the Circle {}: {}",
                            id, rotation.externalId(), e.getMessage());
                }
            }
        }
    }

    /** Whether the thread is stopping, as the stone does: its flag is set, or the failure is the interrupt of the copy. */
    static boolean stopping(final RuntimeException e) {
        return Thread.currentThread().isInterrupted() || ContentCopier.isInterrupt(e);
    }

    /** Whether the content itself failed, not the database, nor its reader, nor the stop. */
    private static boolean damaged(final RuntimeException e) {
        return (e instanceof CryptoException) || ((e instanceof EDSException failure) && ContentCopier.isDamage(failure));
    }

    private static void waitFor(final Future<?> future) {
        try {
            future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Interrupted(e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof Interrupted interrupted) {
                // The stop met the copy of the worker first: it is the same stop.
                throw interrupted;
            }
            throw new IllegalStateException("A worker of the rotation failed.", e);
        }
    }

    private <T> T step(final Function<RotationManager, T> work) {
        return StreamTransaction.run(userTransaction, settings.getStreamTransactionTimeout(),
                () -> work.apply(manager()));
    }

    private RotationManager manager() {
        return new RotationManager(settings, entityManager, readers);
    }

    private void announce(final String circleId, final boolean ended) {
        if (changes != null) {
            changes.fire(new RotationChange(circleId, ended));
        }
    }

    private void announceFeatures(final String circleId, final Set<String> features) {
        if (featureChanges != null) {
            for (final String feature : features) {
                featureChanges.fire(new FeatureEvent(FeatureEvent.Change.FEATURE, circleId, feature, null));
            }
        }
    }

    /** The thread of the rotation was interrupted, which is what stopping the stone does. */
    private static final class Interrupted extends IllegalStateException {
        private static final long serialVersionUID = 1L;

        Interrupted(final Throwable cause) {
            super("The rotation was interrupted.", cause);
        }
    }
}
