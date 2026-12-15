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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.NotificationOptions;
import jakarta.enterprise.util.TypeLiteral;
import java.lang.annotation.Annotation;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicInteger;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.requests.MasterKeyRotationRequest;
import net.haugr.eds.api.responses.MasterKeyRotationResponse;
import net.haugr.eds.core.enums.MasterKeyState;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.rotation.MasterKeyRotations;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.socket.AccessChange;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The bean which runs the job which replaces the MasterKey: what it does when the stone is locked, when the job ends, when it is
 * interrupted in its wait and when a step fails, and what it tells when the new MasterKey takes over.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeyRotationBeanTest extends DatabaseSetup {

    @AfterEach
    void forgetTheNextSource() {
        MasterKey.getInstance().setNextSecret(null);
        MasterKeyRotations.install(null);
        MasterKeyRotations.installTeller(null);
        Thread.interrupted();
    }

    private void start() {
        MasterKey.getInstance().setNextSecret(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
        final MasterKeyRotationRequest request = prepareRequest(MasterKeyRotationRequest.class, Constants.ADMIN_ACCOUNT);
        final MasterKeyRotationResponse response = prepareManagementBean().masterKeyRotation(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        entityManager.flush();
        entityManager.clear();
    }

    private MasterKeyState stateOf(final int version) {
        return dao.findAllMasterKeys().stream().filter(row -> row.getVersion() == version).findFirst().orElseThrow().getState();
    }

    private MasterKeyRotationBean bean(final Event<AccessChange> accessChanges, final long graceMillis) {
        return new MasterKeyRotationBean(entityManager, null, settings, accessChanges, graceMillis);
    }

    @Test
    void testTheRetireWaitIsNotShorterThanTheFirstWait() {
        assertTrue(MasterKeyRotationBean.RETIRE_GRACE_MILLIS >= MasterKeyRotationBean.GRACE_MILLIS,
                "the old MasterKey is not let go of sooner than the new one is first used");
    }

    @Test
    void testALockedStoneDoesNotRunTheJobAndTheRunIsOver() {
        start();
        MasterKeyRotations.install(() -> { });
        assertTrue(MasterKeyRotations.start());
        assertTrue(MasterKeyRotations.running());
        MasterKey.getInstance().lock();

        bean(null, 0).run();

        assertFalse(MasterKeyRotations.running());
        assertEquals(MasterKeyState.NEXT, dao.findNextMasterKey().getState());
    }

    @Test
    void testTheJobEndsWithTheNewMasterKeyCurrentAndTheOldOneRetiredAndTheOthersAreTold() {
        start();
        final List<AccessChange> announced = new ArrayList<>();
        final AtomicInteger told = new AtomicInteger();
        MasterKeyRotations.installTeller(told::incrementAndGet);

        bean(announcer(announced), 1).run();

        entityManager.clear();
        assertEquals(2, dao.findCurrentMasterKey().getVersion());
        assertNull(dao.findNextMasterKey());
        assertEquals(MasterKeyState.RETIRED, stateOf(1));
        assertEquals(2, MasterKey.getInstance().getVersion());
        assertEquals(List.of(2), MasterKey.getInstance().loadedVersions());
        // The take-over and the retirement are each told to the other stones; the connections are checked once.
        assertEquals(2, told.get());
        assertEquals(List.of(AccessChange.EVERYONE), announced);
        assertEquals(-1L, MasterKeyRotations.remaining());
        assertFalse(MasterKeyRotations.running());
    }

    @Test
    void testAnInterruptedWaitBeforeTheSealingStopsTheRunAndTheNextRunGoesOn() {
        start();
        // The wait before the first value is sealed anew is interrupted: nothing is sealed, nothing takes over.
        Thread.currentThread().interrupt();
        bean(null, 1).run();

        assertTrue(Thread.interrupted(), "The interruption stays for the thread");
        entityManager.clear();
        assertEquals(1, dao.findCurrentMasterKey().getVersion());
        assertEquals(MasterKeyState.NEXT, stateOf(2));
        assertEquals(1, MasterKey.getInstance().getVersion());
        assertFalse(MasterKeyRotations.running());

        bean(null, 0).run();

        entityManager.clear();
        assertEquals(2, dao.findCurrentMasterKey().getVersion());
        assertEquals(MasterKeyState.RETIRED, stateOf(1));
        assertEquals(List.of(2), MasterKey.getInstance().loadedVersions());
    }

    @Test
    void testAStepWhichFailsStopsTheRunWithoutThrowing() {
        start();
        final MasterKeyRotationBean broken = new MasterKeyRotationBean(null, null, settings, null, 0);
        try (LogCapture log = LogCapture.of(MasterKeyRotationBean.class)) {
            broken.run();

            assertEquals(1, log.errors().size());
            assertTrue(log.errors().get(0).contains("stopped"), log.errors().get(0));
        }
        assertFalse(MasterKeyRotations.running());
    }

    /** An Event which keeps what is fired. */
    private static Event<AccessChange> announcer(final List<AccessChange> announced) {
        return new Event<>() {
            @Override
            public void fire(final AccessChange event) {
                announced.add(event);
            }

            @Override
            public <U extends AccessChange> CompletionStage<U> fireAsync(final U event) {
                throw new UnsupportedOperationException();
            }

            @Override
            public <U extends AccessChange> CompletionStage<U> fireAsync(final U event, final NotificationOptions options) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Event<AccessChange> select(final Annotation... qualifiers) {
                throw new UnsupportedOperationException();
            }

            @Override
            public <U extends AccessChange> Event<U> select(final Class<U> subtype, final Annotation... qualifiers) {
                throw new UnsupportedOperationException();
            }

            @Override
            public <U extends AccessChange> Event<U> select(final TypeLiteral<U> subtype, final Annotation... qualifiers) {
                throw new UnsupportedOperationException();
            }
        };
    }
}
