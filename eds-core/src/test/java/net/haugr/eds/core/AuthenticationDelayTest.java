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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.Authentication;
import net.haugr.eds.api.requests.FetchDataTypeRequest;
import net.haugr.eds.api.requests.FetchTrusteeRequest;
import net.haugr.eds.api.responses.AuthenticateResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.managers.AbstractManager;
import net.haugr.eds.core.managers.LoginDelay;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.source.RequestSource;
import org.junit.jupiter.api.Test;

/**
 * The progressive delay of the attempts at an account, on by default: through
 * the Bean, with small times. It never locks an account, and an unknown name
 * is delayed as a known one, so the answer and its time tell nothing of which
 * names exist. The arithmetic of the delay is in the LoginDelayTest.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class AuthenticationDelayTest extends DatabaseSetup {

    private static final long BASE_MILLIS = 40;
    private static final long CAP_MILLIS = 80;

    private static Settings delaySettings(final Settings mySettings) {
        mySettings.set(StandardSetting.AUTH_DELAY_FREE_ATTEMPTS, "2");
        mySettings.set(StandardSetting.AUTH_DELAY_BASE_MILLIS, Long.toString(BASE_MILLIS));
        mySettings.set(StandardSetting.AUTH_DELAY_MAX_MILLIS, Long.toString(CAP_MILLIS));
        return mySettings;
    }

    private static AuthenticateResponse authenticate(final ManagementBean bean, final String account, final String passphrase) {
        final Authentication request = prepareRequest(Authentication.class, account);
        if (passphrase != null) {
            request.setCredential(credentialOf(passphrase));
        }
        return bean.authenticated(request);
    }

    @Test
    void testTheDelayIsOnByDefault() {
        final Settings defaults = Settings.independent();
        assertEquals(3, defaults.getAuthDelayFreeAttempts());
        assertEquals(100, defaults.getAuthDelayBaseMillis());
        assertEquals(5000, defaults.getAuthDelayMaxMillis());
        assertEquals(64, defaults.getAuthDelayMaxWaiting());
        // The lock, which is the other guard, stays off: nobody can be locked out by default.
        assertEquals(0, defaults.getAuthMaxFailedAttempts());
    }

    @Test
    void testWrongPassphrasesAreAnsweredAfterADelayAndNeverLock() {
        final ManagementBean bean = prepareManagementBean(delaySettings(newSettings()));

        authenticate(bean, MEMBER_1, "wrong 1");
        final long second = System.nanoTime();
        authenticate(bean, MEMBER_1, "wrong 2");
        // The third waits for the turn of the second.
        final AuthenticateResponse third = authenticate(bean, MEMBER_1, "wrong 3");
        final long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - second);

        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), third.getReturnCode());
        assertEquals(AbstractManager.WRONG_CREDENTIALS, third.getReturnMessage());
        assertTrue(elapsed >= BASE_MILLIS, "The third attempt waited " + elapsed + " ms");
    }

    @Test
    void testAnUnknownNameIsDelayedAndAnsweredAsAKnownOne() {
        final ManagementBean bean = prepareManagementBean(delaySettings(newSettings()));

        authenticate(bean, "nobody-has-this-name", "wrong 1");
        final long second = System.nanoTime();
        authenticate(bean, "nobody-has-this-name", "wrong 2");
        final AuthenticateResponse third = authenticate(bean, "nobody-has-this-name", "wrong 3");
        final long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - second);

        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), third.getReturnCode());
        assertEquals(AbstractManager.WRONG_CREDENTIALS, third.getReturnMessage());
        assertTrue(elapsed >= BASE_MILLIS, "The third attempt waited " + elapsed + " ms");
    }

    @Test
    void testTheOwnerWaitsNoLongerThanTheCeilingAndIsLetIn() {
        final ManagementBean bean = prepareManagementBean(delaySettings(newSettings()));
        for (int i = 0; i < 12; i++) {
            authenticate(bean, MEMBER_1, "wrong " + i);
        }

        final long start = System.nanoTime();
        final AuthenticateResponse owner = authenticate(bean, MEMBER_1, null);
        final long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertTrue(owner.isOk());
        // The ceiling and the check of the passphrase; far from the seconds a lock or an endless backoff would take.
        assertTrue(elapsed < CAP_MILLIS + 1500, "The owner waited " + elapsed + " ms");
    }

    @Test
    void testAnAcceptedPassphraseEndsTheDelayAndOthersAreNotDelayed() {
        final ManagementBean bean = prepareManagementBean(delaySettings(newSettings()));
        for (int i = 0; i < 6; i++) {
            authenticate(bean, MEMBER_1, "wrong " + i);
        }
        assertTrue(authenticate(bean, MEMBER_1, null).isOk());

        // The count is gone: the next two attempts are free again, and both are answered at once.
        final long start = System.nanoTime();
        authenticate(bean, MEMBER_1, "wrong again 1");
        authenticate(bean, MEMBER_1, "wrong again 2");
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 1500);
        assertTrue(authenticate(bean, MEMBER_2, null).isOk());
    }

    // The ceiling is a little more than the base: with no free attempts, the second wrong guess of a source waits the ceiling
    // and the one after it would wait more than that.
    private static Settings ceilingSettings(final Settings mySettings) {
        mySettings.set(StandardSetting.AUTH_DELAY_FREE_ATTEMPTS, "0");
        mySettings.set(StandardSetting.AUTH_DELAY_BASE_MILLIS, "1000");
        mySettings.set(StandardSetting.AUTH_DELAY_MAX_MILLIS, "1500");
        return mySettings;
    }

    private static boolean placeIsFreeForAnotherThread(final Settings mySettings) {
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            return pool.submit(() -> {
                try (var _ = new Crypto(mySettings).passphrasePlace()) {
                    return true;
                } catch (EDSException _) {
                    return false;
                }
            }).get(10, TimeUnit.SECONDS);
        } catch (InterruptedException | java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * AVAIL-2: the passphrase is checked first, and the delay is only for the wrong ones. Two guesses of one name from one
     * source are outstanding at the ceiling (one of them waiting), and the right passphrase from the same source, which
     * may be the owner behind the same proxy, is accepted: nothing before the check refuses it. Fails without the change,
     * as the right passphrase was refused as busy while the guessing went on.
     */
    @Test
    void testTheRightPassphraseIsAcceptedWhileGuessesOfTheSameSourceWaitAtTheCeiling() throws Exception {
        final Settings mySettings = ceilingSettings(newSettings());
        final CountDownLatch sleeping = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final LoginDelay delay = new LoginDelay(() -> 1_000_000_000L, nanos -> {
            sleeping.countDown();
            assertTrue(release.await(10, TimeUnit.SECONDS));
        });
        final ManagementBean bean = new ManagementBean(entityManager, schemaManager, mySettings, null, null, new AuthLimitBean(entityManager, mySettings, delay));

        try (var _ = RequestSource.with("203.0.113.7")) {
            // The first wrong guess is free and sets the next turn at the ceiling.
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), authenticate(bean, MEMBER_1, "guess 1").getReturnCode());
        }
        final AuthenticateResponse owner;
        final AuthenticateResponse second;
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            final Future<AuthenticateResponse> waiting = pool.submit(() -> {
                try (var _ = RequestSource.with("203.0.113.7")) {
                    return authenticate(bean, MEMBER_1, "guess 2");
                }
            });
            assertTrue(sleeping.await(10, TimeUnit.SECONDS), "the second guess waits for its turn");
            try (var _ = RequestSource.with("203.0.113.7")) {
                owner = authenticate(bean, MEMBER_1, null);
            } finally {
                release.countDown();
            }
            second = waiting.get(10, TimeUnit.SECONDS);
        }

        assertTrue(owner.isOk(), owner.getReturnMessage());
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), second.getReturnCode());
    }

    /**
     * A wrong passphrase which would wait longer than the ceiling is answered as a wrong passphrase at once: never as busy,
     * never refused before it is checked (so it is derived, as any other), and not waited for. Fails without the change.
     */
    @Test
    void testAWrongPassphraseOverTheCeilingIsAnsweredAsWrongAtOnceAndNotAsBusy() {
        final Settings mySettings = ceilingSettings(newSettings());
        final List<Long> slept = new ArrayList<>();
        final ManagementBean bean = new ManagementBean(entityManager, schemaManager, mySettings, null, null,
                new AuthLimitBean(entityManager, mySettings, new LoginDelay(() -> 1_000_000_000L, slept::add)));
        final long derivations = Crypto.passwordKeyDerivations();

        // The clock stands still: the third guess of a name is more than the ceiling ahead, known or unknown alike.
        for (final String account : new String[] { MEMBER_1, "nobody-has-this-name" }) {
            for (int i = 0; i < 4; i++) {
                final AuthenticateResponse response = authenticate(bean, account, "guess " + i);
                assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode(), account + " " + i + " " + response.getReturnMessage());
                assertEquals(AbstractManager.WRONG_CREDENTIALS, response.getReturnMessage());
            }
        }
        // Every guess was checked; only the second of each name waited, for the ceiling.
        assertEquals(derivations + 8, Crypto.passwordKeyDerivations());
        assertEquals(List.of(TimeUnit.MILLISECONDS.toNanos(1500), TimeUnit.MILLISECONDS.toNanos(1500)), slept);
    }

    /**
     * When the waiting is full, a wrong passphrase which would wait is answered as a wrong one at once, not as busy.
     * Fails without the change.
     */
    @Test
    void testAWrongPassphraseWhichFindsTheWaitingFullIsAnsweredAsWrongAtOnce() throws Exception {
        final Settings mySettings = newSettings();
        mySettings.set(StandardSetting.AUTH_DELAY_FREE_ATTEMPTS, "0");
        mySettings.set(StandardSetting.AUTH_DELAY_BASE_MILLIS, "100");
        mySettings.set(StandardSetting.AUTH_DELAY_MAX_MILLIS, "5000");
        mySettings.set(StandardSetting.AUTH_DELAY_MAX_WAITING, "1");
        final CountDownLatch sleeping = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger slept = new AtomicInteger();
        final LoginDelay delay = new LoginDelay(() -> 1_000_000_000L, nanos -> {
            slept.incrementAndGet();
            sleeping.countDown();
            assertTrue(release.await(10, TimeUnit.SECONDS));
        });
        final ManagementBean bean = new ManagementBean(entityManager, schemaManager, mySettings, null, null, new AuthLimitBean(entityManager, mySettings, delay));

        authenticate(bean, MEMBER_1, "guess 1");
        final AuthenticateResponse third;
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            final Future<AuthenticateResponse> waiting = pool.submit(() -> authenticate(bean, MEMBER_1, "guess 2"));
            assertTrue(sleeping.await(10, TimeUnit.SECONDS));
            try {
                // The one place of the waiting is taken, and this guess would wait for the turn after it.
                third = authenticate(bean, MEMBER_1, "guess 3");
            } finally {
                release.countDown();
            }
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), waiting.get(10, TimeUnit.SECONDS).getReturnCode());
        }

        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), third.getReturnCode(), third.getReturnMessage());
        assertEquals(1, slept.get());
    }

    /**
     * A right passphrase which is refused for what the account may do (here: it is no Trustee of the Circle the request
     * names) is no failure: it doesn't count in the delay, which its accepted passphrase has just ended. A guard, not red on
     * the version before the change (there the accepted passphrase forgot the name, and nothing waited): it turns red if
     * a refusal after the check is ever counted as a wrong passphrase.
     */
    @Test
    void testARightPassphraseWhichIsRefusedAfterwardsIsNoFailureAndNeverWaits() {
        final Settings mySettings = ceilingSettings(newSettings());
        final List<Long> slept = new ArrayList<>();
        final ManagementBean bean = new ManagementBean(entityManager, schemaManager, mySettings, null, null,
                new AuthLimitBean(entityManager, mySettings, new LoginDelay(() -> 1_000_000_000L, slept::add)));

        for (int i = 0; i < 4; i++) {
            final FetchTrusteeRequest request = prepareRequest(FetchTrusteeRequest.class, MEMBER_1);
            request.setCircleId(CIRCLE_3_ID);
            assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), bean.fetchTrustees(request).getReturnCode());
        }
        assertTrue(slept.isEmpty(), "nothing waited: " + slept);
        // Nor did they count: the first wrong guess afterwards is free, and the next waits for the ceiling.
        authenticate(bean, MEMBER_1, "guess 1");
        assertTrue(slept.isEmpty(), "nothing waited: " + slept);
    }

    /** A wrong passphrase waits for its turn with no place to check passphrases held: the waiting costs no derivation meanwhile. */
    @Test
    void testNoPlaceIsHeldWhileAWrongPassphraseWaits() {
        final Settings mySettings = ceilingSettings(newSettings());
        mySettings.set(StandardSetting.AUTH_CONCURRENT_PASSPHRASES, "1");
        mySettings.set(StandardSetting.AUTH_PASSPHRASE_WAIT_MILLIS, "0");
        final List<Boolean> free = new ArrayList<>();
        final ManagementBean bean = new ManagementBean(entityManager, schemaManager, mySettings, null, null,
                new AuthLimitBean(entityManager, mySettings, new LoginDelay(() -> 1_000_000_000L, nanos -> free.add(placeIsFreeForAnotherThread(mySettings)))));

        for (int i = 0; i < 3; i++) {
            authenticate(bean, MEMBER_1, "guess " + i);
        }
        assertEquals(List.of(true), free);
    }

    /**
     * A request which finds no place to check its passphrase is answered as busy by the places, as before, and was not
     * checked, so it is no wrong passphrase: it doesn't count in the delay.
     */
    @Test
    void testARequestWhichFindsNoPlaceIsAnsweredAsBusyAndDoesNotCountInTheDelay() throws Exception {
        final Settings mySettings = newSettings();
        mySettings.set(StandardSetting.AUTH_CONCURRENT_PASSPHRASES, "1");
        mySettings.set(StandardSetting.AUTH_PASSPHRASE_WAIT_MILLIS, "50");
        final List<String> counted = new CopyOnWriteArrayList<>();
        final AuthLimitBean counting = new AuthLimitBean(entityManager, mySettings) {
            @Override
            public long failed(final String account) {
                counted.add(account);
                return super.failed(account);
            }
        };
        final ManagementBean bean = new ManagementBean(entityManager, schemaManager, mySettings, null, null, counting);
        final CountDownLatch held = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);

        final AuthenticateResponse busy;
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            // Another request holds the one place to check a passphrase.
            final Future<Boolean> holder = pool.submit(() -> {
                try (var _ = new Crypto(mySettings).passphrasePlace()) {
                    held.countDown();
                    return release.await(10, TimeUnit.SECONDS);
                }
            });
            assertTrue(held.await(10, TimeUnit.SECONDS));
            try {
                busy = authenticate(bean, "a name refused as busy", "any passphrase");
            } finally {
                release.countDown();
            }
            assertTrue(holder.get());
        }

        assertEquals(ReturnCode.SERVICE_BUSY.getCode(), busy.getReturnCode(), busy.getReturnMessage());
        assertTrue(counted.isEmpty(), "counted: " + counted);
    }

    /**
     * AUTH-8: whatever the reason the answer is a wrong passphrase, it is delayed on one schedule: a known name, an unknown
     * one, a locked account (whose right passphrase is refused as a wrong one), an account which is no Trustee of the Circle
     * (with a wrong passphrase) and an account whose row fails its seal. The time tells nothing of which it is.
     */
    @Test
    void testEveryReasonForAWrongPassphraseIsDelayedOnTheSameSchedule() {
        final Settings mySettings = ceilingSettings(newSettings());
        mySettings.set(StandardSetting.AUTH_MAX_FAILED_ATTEMPTS, "1");
        mySettings.set(StandardSetting.AUTH_LOCKOUT_MINUTES, "15");
        final List<Long> slept = new ArrayList<>();
        final ManagementBean bean = new ManagementBean(entityManager, schemaManager, mySettings, null, null,
                new AuthLimitBean(entityManager, mySettings, new LoginDelay(() -> 1_000_000_000L, slept::add)));
        // The second wait of a name is the ceiling, and the ones after it would wait more: answered at once.
        final List<Long> schedule = List.of(TimeUnit.MILLISECONDS.toNanos(1500));

        // A known name; and an unknown one.
        for (final String account : new String[] { MEMBER_1, "nobody-has-this-name" }) {
            slept.clear();
            for (int i = 0; i < 5; i++) {
                assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), authenticate(bean, account, "guess " + i).getReturnCode(), account);
            }
            assertEquals(schedule, slept, account);
        }

        // A locked account: the first wrong one locks it (one is allowed), then its right passphrase is refused as wrong.
        slept.clear();
        authenticate(bean, MEMBER_2, "guess");
        for (int i = 0; i < 4; i++) {
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), authenticate(bean, MEMBER_2, null).getReturnCode(), "locked " + i);
        }
        assertEquals(schedule, slept, "locked");

        // No Trustee of the Circle, with a wrong passphrase.
        slept.clear();
        for (int i = 0; i < 5; i++) {
            final FetchTrusteeRequest request = prepareRequest(FetchTrusteeRequest.class, MEMBER_4);
            request.setCredential(credentialOf("wrong " + i));
            request.setCircleId(CIRCLE_1_ID);
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), bean.fetchTrustees(request).getReturnCode(), "no trustee " + i);
        }
        assertEquals(schedule, slept, "no trustee");

        // A row which fails its seal.
        entityManager.createNativeQuery("UPDATE eds_members SET member_role = 'ADMIN' WHERE name_lower = ?").setParameter(1, MEMBER_3).executeUpdate();
        entityManager.clear();
        slept.clear();
        for (int i = 0; i < 5; i++) {
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), authenticate(bean, MEMBER_3, null).getReturnCode(), "sealed " + i);
        }
        assertEquals(schedule, slept, "sealed");
    }

    /**
     * The Beans which don't go through the ManagementBean (the ShareBean calls its managers by its own paths) delay the
     * wrong passphrase too, with no place held, and the right one is never delayed.
     */
    @Test
    void testTheShareBeanDelaysAWrongPassphraseWithNoPlaceHeld() {
        final Settings mySettings = ceilingSettings(newSettings());
        mySettings.set(StandardSetting.AUTH_CONCURRENT_PASSPHRASES, "1");
        mySettings.set(StandardSetting.AUTH_PASSPHRASE_WAIT_MILLIS, "0");
        final List<Boolean> free = new ArrayList<>();
        final ShareBean share = new ShareBean(entityManager, mySettings, null, null, null, new AuthLimitBean(entityManager, mySettings,
                new LoginDelay(() -> 1_000_000_000L, nanos -> free.add(placeIsFreeForAnotherThread(mySettings)))));

        for (int i = 0; i < 3; i++) {
            final FetchDataTypeRequest wrong = prepareRequest(FetchDataTypeRequest.class, MEMBER_1);
            wrong.setCredential(credentialOf("wrong " + i));
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), share.fetchDataTypes(wrong).getReturnCode());
        }
        assertEquals(List.of(true), free);
        assertTrue(share.fetchDataTypes(prepareRequest(FetchDataTypeRequest.class, MEMBER_1)).isOk());
        assertEquals(List.of(true), free);
    }

    @Test
    void testGuessingFromOneSourceNeitherDelaysNorRefusesTheOwnerFromAnother() {
        final Settings mySettings = newSettings();
        mySettings.set(StandardSetting.AUTH_DELAY_FREE_ATTEMPTS, "2");
        mySettings.set(StandardSetting.AUTH_DELAY_BASE_MILLIS, "600");
        mySettings.set(StandardSetting.AUTH_DELAY_MAX_MILLIS, "3000");
        final ManagementBean bean = prepareManagementBean(mySettings);

        try (var _ = RequestSource.with("203.0.113.7")) {
            // Two free guesses and one after 600 ms: the next turn of this source is 1.2 s ahead.
            for (int i = 0; i < 3; i++) {
                assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), authenticate(bean, Constants.ADMIN_ACCOUNT, "guess " + i).getReturnCode());
            }
        }
        final long start = System.nanoTime();
        try (var _ = RequestSource.with("198.51.100.1")) {
            // The Stone Administrator, from another source, at once.
            assertTrue(authenticate(bean, Constants.ADMIN_ACCOUNT, null).isOk());
        }
        final long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        assertTrue(elapsed < 1000, "The owner waited " + elapsed + " ms for the guesser's turns");
    }

    @Test
    void testTheDelayCanBeSwitchedOff() {
        final Settings mySettings = delaySettings(newSettings());
        mySettings.set(StandardSetting.AUTH_DELAY_BASE_MILLIS, "0");
        final ManagementBean bean = prepareManagementBean(mySettings);

        for (int i = 0; i < 8; i++) {
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), authenticate(bean, MEMBER_1, "wrong " + i).getReturnCode());
        }
        assertTrue(authenticate(bean, MEMBER_1, null).isOk());
    }
}
