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
import net.haugr.eds.api.responses.AuthenticateResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.managers.AbstractManager;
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

    @Test
    void testARefusedAttemptIsAnsweredAsBusyWithoutBeingTried() {
        final Settings mySettings = newSettings();
        final AtomicInteger refused = new AtomicInteger();
        final AuthLimitBean refusing = new AuthLimitBean(entityManager, mySettings) {
            @Override
            public boolean admit(final String account) {
                refused.incrementAndGet();
                return false;
            }
        };
        final ManagementBean bean = new ManagementBean(entityManager, schemaManager, mySettings, null, null, refusing);
        final long derivations = Crypto.passwordKeyDerivations();

        // Even the right passphrase, and a name nobody has: the same answer, and nothing is derived.
        for (final String account : new String[] { MEMBER_1, "nobody-has-this-name" }) {
            final AuthenticateResponse response = authenticate(bean, account, null);
            assertEquals(ReturnCode.SERVICE_BUSY.getCode(), response.getReturnCode());
            assertEquals(AbstractManager.TOO_MANY_ATTEMPTS, response.getReturnMessage());
        }
        assertEquals(2, refused.get());
        assertEquals(derivations, Crypto.passwordKeyDerivations());
    }

    @Test
    void testAnAttemptRefusedForWantOfAPlaceToCheckItIsGivenBackToTheDelay() throws Exception {
        final Settings mySettings = newSettings();
        mySettings.set(StandardSetting.AUTH_CONCURRENT_PASSPHRASES, "1");
        mySettings.set(StandardSetting.AUTH_PASSPHRASE_WAIT_MILLIS, "50");
        final List<String> withdrawn = new CopyOnWriteArrayList<>();
        final AuthLimitBean counting = new AuthLimitBean(entityManager, mySettings) {
            @Override
            public void withdraw(final String account) {
                withdrawn.add(account);
                super.withdraw(account);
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
        assertEquals(List.of("a name refused as busy"), withdrawn);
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
