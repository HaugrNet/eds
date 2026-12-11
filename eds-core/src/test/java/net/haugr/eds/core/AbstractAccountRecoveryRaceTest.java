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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.RecoveryKeys;
import net.haugr.eds.core.managers.AbstractManager;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;

/**
 * <p>The account recovery code against the moments which come at the same
 * time (SECURITY.md, "The account recovery code"): a recovery and a login of
 * the passphrase it replaces, two recoveries with one code, a recovery and a
 * new code, and many guesses at once. Each request has its own transaction
 * and connection, as the stone's have, and the tests commit to a database of
 * their own; the account is the same through a test, each round starting with
 * what the one before left.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class AbstractAccountRecoveryRaceTest extends DatabaseSetup {

    private static final int ROUNDS = 40;
    private static final int GUESSES = 1000;
    private static final int GUESSERS = 15;
    private static final int WAIT_SECONDS = 60;

    private static EntityManagerFactory own;

    /**
     * Opens the database the tests run on.
     *
     * @param lockDatabase The database
     */
    protected static void use(final LockDatabase lockDatabase) {
        own = lockDatabase.factory();
    }

    /** The account of a test: its name, the passphrase it has now, and its code. */
    private static final class Account {
        private final String name;
        private String passphrase;
        private byte[] code;

        private Account(final String name, final String passphrase, final byte[] code) {
            this.name = name;
            this.passphrase = passphrase;
            this.code = code;
        }
    }

    // =========================================================================
    // A recovery and a login
    // =========================================================================

    @Test
    void testALoginWhichRacesARecoveryLeavesNoSessionWhichOpens() throws Exception {
        final Account account = newAccount();

        for (int round = 0; round < ROUNDS; round++) {
            final String newPassphrase = passphraseOf("after round " + round + ' ' + UUID.randomUUID());
            final byte[] code = account.code.clone();
            final CyclicBarrier together = new CyclicBarrier(2);

            final ProcessMemberResponse[] answers;
            try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
                final Future<ProcessMemberResponse> login = executor.submit(() -> atTheSameTime(together, em -> login(em, account.name, account.passphrase)));
                final Future<ProcessMemberResponse> recovery = executor.submit(() -> atTheSameTime(together, em -> recover(em, account.name, code, newPassphrase)));
                answers = new ProcessMemberResponse[] { login.get(WAIT_SECONDS, TimeUnit.SECONDS), recovery.get(WAIT_SECONDS, TimeUnit.SECONDS) };
            }

            // The recovery always wins in the end: no login of the old passphrase can stop it.
            assertTrue(answers[1].isOk(), "round " + round + ": " + answers[1].getReturnMessage());
            if (answers[0].isOk()) {
                // Either the Session was ended by the recovery, or it was made against the salt before, and opens nothing.
                assertFalse(works(answers[0].getSession()), "round " + round + ": a Session of the old passphrase works after the recovery");
            } else {
                assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), answers[0].getReturnCode(), answers[0].getReturnMessage());
            }
            account.passphrase = newPassphrase;
            account.code = answers[1].getRecoveryKey();
            assertTrue(login(account).isOk());
        }
        // The last state is the one of the last recovery: the old passphrases are gone, whatever order they came in.
        assertFalse(loginWith(account.name, passphraseOf("never the passphrase")).isOk());
    }

    @Test
    void testTwoRecoveriesWithOneCodeLeaveExactlyOne() throws Exception {
        final Account account = newAccount();

        for (int round = 0; round < ROUNDS; round++) {
            final String first = passphraseOf("first of round " + round + ' ' + UUID.randomUUID());
            final String second = passphraseOf("second of round " + round + ' ' + UUID.randomUUID());
            final byte[] code = account.code.clone();
            final byte[] codeToo = account.code.clone();
            final CyclicBarrier together = new CyclicBarrier(2);

            final ProcessMemberResponse one;
            final ProcessMemberResponse two;
            try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
                final Future<ProcessMemberResponse> a = executor.submit(() -> atTheSameTime(together, em -> recover(em, account.name, code, first)));
                final Future<ProcessMemberResponse> b = executor.submit(() -> atTheSameTime(together, em -> recover(em, account.name, codeToo, second)));
                one = a.get(WAIT_SECONDS, TimeUnit.SECONDS);
                two = b.get(WAIT_SECONDS, TimeUnit.SECONDS);
            }

            final ProcessMemberResponse winner = one.isOk() ? one : two;
            final ProcessMemberResponse loser = one.isOk() ? two : one;
            assertNotEquals(one.isOk(), two.isOk(), "round " + round + ": " + one.getReturnMessage() + " | " + two.getReturnMessage());
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), loser.getReturnCode(), loser.getReturnMessage());
            assertEquals(AbstractManager.INVALID_RECOVERY, loser.getReturnMessage());
            assertNotNull(winner.getRecoveryKey());
            account.passphrase = one.isOk() ? first : second;
            account.code = winner.getRecoveryKey();
            assertTrue(login(account).isOk());
        }
    }

    @Test
    void testARecoveryAndANewCodeAtTheSameTimeLeaveOneOfThem() throws Exception {
        final Account account = newAccount();

        for (int round = 0; round < ROUNDS; round++) {
            final String newPassphrase = passphraseOf("after round " + round + ' ' + UUID.randomUUID());
            final byte[] code = account.code.clone();
            final String passphrase = account.passphrase;
            final CyclicBarrier together = new CyclicBarrier(2);

            final ProcessMemberResponse recovery;
            final ProcessMemberResponse regeneration;
            try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
                final Future<ProcessMemberResponse> a = executor.submit(() -> atTheSameTime(together, em -> recover(em, account.name, code, newPassphrase)));
                final Future<ProcessMemberResponse> b = executor.submit(() -> atTheSameTime(together, em -> regenerate(em, account.name, passphrase)));
                recovery = a.get(WAIT_SECONDS, TimeUnit.SECONDS);
                regeneration = b.get(WAIT_SECONDS, TimeUnit.SECONDS);
            }

            assertNotEquals(recovery.isOk(), regeneration.isOk(), "round " + round + ": " + recovery.getReturnMessage() + " | " + regeneration.getReturnMessage());
            if (recovery.isOk()) {
                account.passphrase = newPassphrase;
                account.code = recovery.getRecoveryKey();
            } else {
                assertEquals(AbstractManager.INVALID_RECOVERY, recovery.getReturnMessage());
                account.code = regeneration.getRecoveryKey();
            }
            // Whichever won, its code is the only one, and the passphrase is the one of the winner.
            assertTrue(login(account).isOk());
        }
        final byte[] last = account.code.clone();
        assertTrue(inOwnTransaction(em -> recover(em, account.name, last, passphraseOf("the very last one"))).isOk());
    }

    // =========================================================================
    // Many guesses at once
    // =========================================================================

    @Test
    void testManyGuessesAtOnceTakeNoPlaceOfThePassphraseLimitAndAreAnsweredAlike() throws Exception {
        final Account account = newAccount();
        final long derivations = Crypto.passwordKeyDerivations();
        final Set<String> answers = ConcurrentHashMap.newKeySet();
        final CyclicBarrier together = new CyclicBarrier(GUESSERS);
        final List<Future<Integer>> workers = new ArrayList<>();

        try (ExecutorService executor = Executors.newFixedThreadPool(GUESSERS)) {
            for (int worker = 0; worker < GUESSERS; worker++) {
                workers.add(executor.submit(() -> {
                    together.await(WAIT_SECONDS, TimeUnit.SECONDS);
                    int refused = 0;
                    for (int i = 0; i < (GUESSES / GUESSERS) + 1; i++) {
                        final String name = ((i % 2) == 0) ? account.name : "nobody-" + i;
                        final ProcessMemberResponse response = inOwnTransaction(em -> recover(em, name, RecoveryKeys.newCode(), passphraseOf("guessed")));
                        answers.add(response.getReturnCode() + "|" + response.getReturnMessage());
                        refused++;
                    }
                    return refused;
                }));
            }
            int total = 0;
            for (final Future<Integer> worker : workers) {
                total += worker.get(WAIT_SECONDS * 5L, TimeUnit.SECONDS);
            }
            assertTrue(total >= GUESSES);
        }

        assertEquals(Set.of(ReturnCode.AUTHENTICATION_WARNING.getCode() + "|" + AbstractManager.INVALID_RECOVERY), new HashSet<>(answers));
        // Not one passphrase was derived for all of them.
        assertEquals(derivations, Crypto.passwordKeyDerivations());
        // The account was not touched, and its passphrase and its code work.
        assertTrue(login(account).isOk());
        assertTrue(inOwnTransaction(em -> recover(em, account.name, account.code, passphraseOf("after the guesses"))).isOk());
    }

    // =========================================================================
    // Internal Helper Methods
    // =========================================================================

    /** A new account which has chosen its own passphrase, and so has its code. */
    private Account newAccount() {
        final String name = "racer-" + UUID.randomUUID();
        final ProcessMemberResponse created = inOwnTransaction(em -> {
            final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
            request.setAction(Action.CREATE);
            request.setNewAccountName(name);
            request.setNewCredential(credentialOf(name));
            return prepareManagementBean(em, settings).processMember(request);
        });
        assertTrue(created.isOk(), created.getReturnMessage());
        final String chosen = passphraseOf("chosen by " + name);
        final ProcessMemberResponse choice = inOwnTransaction(em -> {
            final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, name);
            request.setAction(Action.UPDATE);
            request.setNewCredential(chosen.getBytes(StandardCharsets.UTF_8));
            return prepareManagementBean(em, settings).processMember(request);
        });
        assertTrue(choice.isOk(), choice.getReturnMessage());
        assertNotNull(choice.getRecoveryKey());

        return new Account(name, chosen, choice.getRecoveryKey());
    }

    private ProcessMemberResponse login(final EntityManager em, final String name, final String passphrase) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, name);
        request.setCredential(passphrase.getBytes(StandardCharsets.UTF_8));
        request.setAction(Action.LOGIN);

        return prepareManagementBean(em, settings).processMember(request);
    }

    private ProcessMemberResponse login(final Account account) {
        return loginWith(account.name, account.passphrase);
    }

    private ProcessMemberResponse loginWith(final String name, final String passphrase) {
        return inOwnTransaction(em -> login(em, name, passphrase));
    }

    private ProcessMemberResponse recover(final EntityManager em, final String name, final byte[] code, final String newPassphrase) {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAction(Action.UPDATE);
        request.setCredentialType(CredentialType.RECOVERY);
        request.setAccountName(name);
        request.setCredential(code);
        request.setNewCredential(newPassphrase.getBytes(StandardCharsets.UTF_8));

        return prepareManagementBean(em, settings).processMember(request);
    }

    private ProcessMemberResponse regenerate(final EntityManager em, final String name, final String passphrase) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, name);
        request.setCredential(passphrase.getBytes(StandardCharsets.UTF_8));
        request.setAction(Action.RECOVER);

        return prepareManagementBean(em, settings).processMember(request);
    }

    /** Whether the Session opens anything of the Member's. The Member of the test belongs to no Circle, so what is asked is the own account. */
    private boolean works(final byte[] session) {
        final ProcessDataResponse response = inOwnTransaction(em -> {
            final ProcessDataRequest request = prepareSessionRequest(ProcessDataRequest.class, session);
            request.setAction(Action.ADD);
            request.setCircleId(CIRCLE_1_ID);
            request.setDataName("race " + UUID.randomUUID());
            request.setTypeName(Constants.DATA_TYPENAME);
            request.setData(generateData(8));
            return prepareShareBean(em, settings).processData(request);
        });

        // The Member belongs to no Circle, so a Session which opens is told as no access to the Circle (not as an unknown Session).
        return response.getReturnCode() != ReturnCode.AUTHENTICATION_WARNING.getCode();
    }

    private static <T extends EDSResponse> T atTheSameTime(final CyclicBarrier together, final Function<EntityManager, T> work) throws Exception {
        together.await(WAIT_SECONDS, TimeUnit.SECONDS);

        return inOwnTransaction(work);
    }

    /** A request which fails has nothing to commit, as the stone's own transaction rolls it back. */
    private static <T extends EDSResponse> T inOwnTransaction(final Function<EntityManager, T> work) {
        try (EntityManager em = own.createEntityManager()) {
            em.getTransaction().begin();
            try {
                final T response = work.apply(em);
                if (response.isOk() && !em.getTransaction().getRollbackOnly()) {
                    em.getTransaction().commit();
                }
                return response;
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }
}
