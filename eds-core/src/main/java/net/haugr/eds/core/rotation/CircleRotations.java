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
package net.haugr.eds.core.rotation;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import java.util.function.Supplier;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.core.jce.SecretEDSKey;
import net.haugr.eds.core.peers.Claims;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>Where a request hands an unwrapped Circle Secret to the rotation of
 * the Circle's secret (RUNTIME.md, "Rotating a Circle Secret"). The stone alone
 * can't read a Circle Secret; only a Trustee's request unwraps it. So when a
 * request unwraps the secret of a Circle whose rotation is due, or which is
 * being rotated, it offers the secret here, and the runtime starts the rotation
 * in the background (eds-quarkus installs the runner). The rotation does not
 * hold the request up. The Circle is kept for the job from the offer on, in the
 * memory of this stone; the claim of the rotation in the database is taken by
 * the job as it starts ({@link #claim}), on its own thread, so a request which
 * streams for long holds no claim and no connection for it. While another
 * stone has the claim, or no place for a claim is free, the Circle is left for
 * 30 seconds: on PostgreSQL a claim is one connection and two short
 * statements, milliseconds, and the wait for it is bounded (20 seconds) where
 * the database does not answer; on H2 there is no wait.</p>
 *
 * <p>A Circle is rotated by one job of this stone at a time; an offer for a
 * Circle with a job is ignored. Without a runner (a test which runs the
 * rotation itself), offers are kept until they are taken, and no claim is
 * taken for them unless the caller asks for it ({@link #claim}).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class CircleRotations {

    private static final Logger LOGGER = LoggerFactory.getLogger(CircleRotations.class);
    private static final Map<Long, Handoff> RUNNING = new ConcurrentHashMap<>();
    /** Circles whose rotation couldn't end, and when the next try may start. */
    private static final Map<Long, LocalDateTime> WAITING = new ConcurrentHashMap<>();
    /** Circles whose rotation another stone has, and when this stone may ask again. */
    private static final Map<Long, LocalDateTime> ELSEWHERE = new ConcurrentHashMap<>();
    /** The claims of the rotations this stone runs: the Circle's rotation belongs to this stone until the job ends. */
    private static final Map<Long, Claims.Claim> CLAIMS = new ConcurrentHashMap<>();
    /** How long a Circle whose rotation couldn't end waits for the next try. */
    private static final long WAIT_HOURS = 1;
    /** Failures in a row of the rotation of a Circle which ended in an exception, in this stone's process. */
    private static final Map<Long, Integer> FAILURES = new ConcurrentHashMap<>();
    /** The wait after the first such failure; it doubles for each failure after it. */
    private static final long FAILURE_WAIT_SECONDS = 30;
    /** The longest wait after a failure which ended in an exception. */
    private static final long FAILURE_WAIT_MAX_SECONDS = 300;
    /** How long this stone leaves a Circle's rotation to the stone which has it before it asks again. */
    private static final long ELSEWHERE_SECONDS = 30;
    private static final AtomicReference<Consumer<Handoff>> RUNNER = new AtomicReference<>();
    private static final AtomicReference<LongConsumer> RETRY_TELLER = new AtomicReference<>();
    private static final AtomicReference<LongConsumer> STOP_TELLER = new AtomicReference<>();

    private CircleRotations() {
        // Utility class.
    }

    /**
     * What a rotation needs from a request: the Circle, and its secrets,
     * unwrapped. The previous secret is there while a rotation is under way,
     * and is needed to read the objects which aren't re-encrypted yet.
     *
     * @param circleId       Internal ID of the Circle
     * @param externalId     External ID of the Circle
     * @param keyId          Key row of the current secret
     * @param current        The current Circle Secret
     * @param previousKeyId  Key row of the retiring secret, or null
     * @param previous       The retiring Circle Secret, or null
     */
    public record Handoff(long circleId, String externalId, long keyId, SecretEDSKey current, Long previousKeyId, SecretEDSKey previous) {
    }

    /**
     * Installs the runner, which starts a rotation in the background; null
     * removes it.
     *
     * @param starter Starts the rotation of a Handoff
     */
    public static void install(final Consumer<Handoff> starter) {
        RUNNER.set(starter);
    }

    /**
     * Installs what tells the other stones of the database that the wait of a
     * Circle began, or ended (RUNTIME.md, "The channel"); null
     * removes it.
     *
     * @param retry Told the Circle whose rotation couldn't end, and waits
     * @param stop  Told the Circle which no longer waits, as it is deleted
     */
    public static void installTellers(final LongConsumer retry, final LongConsumer stop) {
        RETRY_TELLER.set(retry);
        STOP_TELLER.set(stop);
    }

    /**
     * Offers the Circle Secret which a request has unwrapped. Nothing
     * happens unless the Circle's rotation is due or under way, and no job
     * of this stone has the Circle already.
     *
     * @param trustee  The Trustee row the secret was unwrapped from
     * @param current  The current Circle Secret
     * @param previous Unwraps the retiring secret, if there is one
     */
    public static void offer(final TrusteeEntity trustee, final SecretEDSKey current, final Supplier<SecretEDSKey> previous) {
        final CircleEntity circle = trustee.getCircle();
        final LocalDateTime now = Utilities.newDate();
        if (isHeldBack(circle.getId(), now)) {
            return;
        }
        final boolean underWay = trustee.getPreviousKey() != null;
        if ((underWay || circle.isRotationDue(now)) && !RUNNING.containsKey(circle.getId())) {
            final Handoff handoff = new Handoff(circle.getId(), circle.getExternalId(), trustee.getKey().getId(), current,
                    underWay ? trustee.getPreviousKey().getId() : null, underWay ? previous.get() : null);
            // The Circle is kept for the job; the claim of the database is the job's first step, not the request's.
            if (RUNNING.putIfAbsent(circle.getId(), handoff) == null) {
                final Consumer<Handoff> start = RUNNER.get();
                if (start != null) {
                    startJob(start, handoff);
                }
            }
        }
    }

    /**
     * Starts the job. If the runner fails, the offer is undone (the Circle
     * has no job; no claim was taken yet), as no job will end it. The
     * failure is logged, and isn't passed on: the request which offered the
     * secret has what it needs, and the next request offers it again.
     */
    private static void startJob(final Consumer<Handoff> start, final Handoff handoff) {
        try {
            start.accept(handoff);
        } catch (RuntimeException e) {
            LOGGER.error("The rotation of the Circle Secret of the Circle {} isn't started: {}", handoff.externalId(), e.getMessage(), e);
            finished(handoff);
        }
    }

    /**
     * Claims the rotation of a Circle in the database for the job which starts
     * now, with the offer it was given. The job calls it as its first step, on
     * its own thread, when the request which offered the secret has ended: a
     * claim holds a connection, and one of the few places a stone has for
     * claims, which a request must not hold while it streams.
     *
     * @param handoff The offer the job has
     * @return False if another stone has the rotation or no place for a claim
     *         is free (the Circle then has no job, and is left for a while),
     *         or if the offer is no longer the one this stone keeps for the Circle
     */
    public static boolean claim(final Handoff handoff) {
        return handoff.equals(RUNNING.get(handoff.circleId())) && claimed(handoff.circleId(), handoff, Utilities.newDate());
    }

    /**
     * Claims the rotation in the database, for this stone. Another stone of
     * the database may have it: then it is left to it, for a while.
     */
    private static boolean claimed(final Long circleId, final Handoff handoff, final LocalDateTime now) {
        if (!hold(circleId, Claims.tryClaim(Claims.ROTATION, circleId))) {
            RUNNING.remove(circleId, handoff);
            ELSEWHERE.put(circleId, now.plusSeconds(ELSEWHERE_SECONDS));
            return false;
        }

        return true;
    }

    /** Keeps the claim, which release() closes when the rotation ends, from another thread; false if there is none (another stone has the rotation). */
    private static boolean hold(final Long circleId, final Claims.Claim claim) {
        if (claim == null) {
            return false;
        }
        CLAIMS.put(circleId, claim);

        return true;
    }

    /** Whether the Circle waits for its next try, or its rotation is left to another stone for a while. */
    private static boolean isHeldBack(final Long circleId, final LocalDateTime now) {
        final LocalDateTime waiting = WAITING.get(circleId);
        if ((waiting != null) && waiting.isAfter(now)) {
            return true;
        }
        final LocalDateTime elsewhere = ELSEWHERE.get(circleId);
        return (elsewhere != null) && elsewhere.isAfter(now);
    }

    /**
     * Takes the offer kept for a Circle, for a caller which runs the
     * rotation itself (the tests). The Circle counts as having a job until
     * {@link #finished} is called.
     *
     * @param circleId Internal ID of the Circle
     * @return The offer, or null
     */
    public static Handoff pending(final long circleId) {
        return RUNNING.get(circleId);
    }

    /**
     * The job of a Circle has ended, successfully or not; the next offer
     * starts another.
     *
     * @param handoff The offer the job had
     */
    public static void finished(final Handoff handoff) {
        if (RUNNING.remove(handoff.circleId(), handoff)) {
            release(handoff.circleId());
        }
    }

    /** Lets the rotation of the Circle go to another stone, if this stone had it. */
    private static void release(final long circleId) {
        // This is where the claim of claimed() is closed.
        letGo(CLAIMS.remove(circleId));
    }

    private static void letGo(final Claims.Claim claim) {
        if (claim != null) {
            claim.close();
        }
    }

    /**
     * The rotation of a Circle couldn't end, as an object failed its check or
     * the entries of Members who left couldn't be removed:
     * the next try waits an hour, instead of every request starting one
     * which fails again.
     *
     * @param circleId Internal ID of the Circle
     */
    public static void retryLater(final long circleId) {
        waitHere(circleId);
        final LongConsumer teller = RETRY_TELLER.get();
        if (teller != null) {
            teller.accept(circleId);
        }
    }

    /**
     * The rotation of a Circle ended in an exception which isn't one of those with a wait of their own: the next
     * try waits 30 seconds, and each failure in a row doubles the wait, up to 5 minutes, so the requests of the
     * Trustees don't start a job which fails again at once. The count is held by this stone's process, and
     * {@link #succeeded} starts it over.
     *
     * @param circleId Internal ID of the Circle
     * @return How long the Circle waits
     */
    public static Duration failed(final long circleId) {
        final int failures = FAILURES.merge(circleId, 1, (known, one) -> Math.min(known + one, Byte.SIZE));
        final long seconds = Math.min(FAILURE_WAIT_SECONDS << (failures - 1), FAILURE_WAIT_MAX_SECONDS);
        WAITING.put(circleId, Utilities.newDate().plusSeconds(seconds));

        return Duration.ofSeconds(seconds);
    }

    /**
     * A job of the Circle ended without an exception: the next failure waits the shortest time again.
     *
     * @param circleId Internal ID of the Circle
     */
    public static void succeeded(final long circleId) {
        FAILURES.remove(circleId);
    }

    /**
     * The Circle waits for its next try, as another stone told that its
     * rotation couldn't end.
     *
     * @param circleId Internal ID of the Circle
     */
    public static void waitHere(final long circleId) {
        WAITING.put(circleId, Utilities.newDate().plusHours(WAIT_HOURS));
    }

    /**
     * Whether a job of this stone has the Circle, or the Circle is kept for
     * one which has not started yet: from the offer of the secret until the
     * job has ended, or its claim was refused.
     *
     * @param circleId Internal ID of the Circle
     * @return True while the Circle is kept for a job, started or not
     */
    public static boolean isRunning(final long circleId) {
        return RUNNING.containsKey(circleId);
    }

    /**
     * The rotation of a Circle no longer waits for a next try, as the Circle
     * is deleted.
     *
     * @param circleId Internal ID of the Circle
     */
    public static void stopWaiting(final long circleId) {
        stopWaitingHere(circleId);
        final LongConsumer teller = STOP_TELLER.get();
        if (teller != null) {
            teller.accept(circleId);
        }
    }

    /**
     * The Circle no longer waits, as another stone told that it is deleted.
     *
     * @param circleId Internal ID of the Circle
     */
    public static void stopWaitingHere(final long circleId) {
        WAITING.remove(circleId);
        FAILURES.remove(circleId);
        ELSEWHERE.remove(circleId);
    }

    /**
     * Whether the rotation of a Circle waits for its next try.
     *
     * @param circleId Internal ID of the Circle
     * @return True while it waits
     */
    public static boolean isWaiting(final long circleId) {
        return WAITING.containsKey(circleId);
    }

    /**
     * How many Circles wait for a next try of their rotation now, in this stone: those whose rotation couldn't
     * end, or ended in an exception. A wait which is over isn't counted.
     *
     * @return The number of Circles
     */
    public static long waiting() {
        final LocalDateTime now = Utilities.newDate();

        return WAITING.values().stream().filter(until -> until.isAfter(now)).count();
    }

    /**
     * Forgets the offer of a Circle, and that it waits: as a stone which
     * stops forgets them.
     *
     * @param circleId Internal ID of the Circle
     */
    public static void forget(final long circleId) {
        RUNNING.remove(circleId);
        release(circleId);
        WAITING.remove(circleId);
        FAILURES.remove(circleId);
        ELSEWHERE.remove(circleId);
    }
}
