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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.Function;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.Authentication;
import net.haugr.eds.api.requests.FetchCircleRequest;
import net.haugr.eds.api.requests.FetchDataRequest;
import net.haugr.eds.api.requests.FetchMemberRequest;
import net.haugr.eds.api.requests.FetchTrusteeRequest;
import net.haugr.eds.api.requests.MasterKeyRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.SanityRequest;
import net.haugr.eds.api.requests.SettingRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.MasterKeyResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.managers.ClaimCode;
import net.haugr.eds.core.managers.LoginDelay;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The one-time claim code of a fresh stone ({@link ClaimCode}): a stone
 * without accounts is claimed only by the request which has the code, at every
 * way into the stone, and the answer without it is the answer to an unknown
 * account.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ClaimCodeTest extends DatabaseSetup {

    private static final String CODE = "operator-chosen-claim-code-for-the-tests";
    private static final String CLAIMER = "claimer";
    private static final String WAITED = "waited: ";

    @AfterEach
    void closeTheGate() {
        // The next test opens it again, as every test does (DatabaseSetup).
        System.clearProperty(ClaimCode.PROPERTY);
        ClaimCode.getInstance().reset();
    }

    // =========================================================================
    // Before the start of the stone has set the gate
    // =========================================================================

    @Test
    void testBeforeTheStartHasSetTheGateALoginClaimsNothing() {
        freshStone();
        // Where no stone was started: not spent and not armed, as a request finds it which is earlier than the start.
        ClaimCode.getInstance().reset();

        for (final String code : new String[] { null, "", CODE }) {
            final EDSResponse response = fetchMembers(CLAIMER, code);

            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
        }
        assertEquals(0L, dao.countMembers());
    }

    @Test
    void testBeforeTheStartHasSetTheGateAMasterKeyRequestClaimsNothing() {
        freshStone();
        deleteMasterKeyRecords();
        MasterKey.getInstance().lock();
        ClaimCode.getInstance().reset();
        final ManagementBean bean = prepareManagementBean();

        // The request which took a stone over: a name, a passphrase and a secret of its own, and no code.
        final EDSResponse refused = bean.masterKey(masterKeyRequest(null));

        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), refused.getReturnCode());
        assertEquals("Invalid credentials.", refused.getReturnMessage());
        assertFalse(MasterKey.getInstance().isUnlocked());
        assertNull(dao.findCurrentMasterKey());
        assertEquals(0L, dao.countMembers());
    }

    // =========================================================================
    // The claim
    // =========================================================================

    @Test
    void testWithoutTheCodeNobodyClaimsTheStone() {
        freshStone();
        armed();

        final EDSResponse response = fetchMembers(CLAIMER, null);

        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals(0L, dao.countMembers());
        assertTrue(ClaimCode.getInstance().permits(CODE));
    }

    @Test
    void testWithAWrongCodeNobodyClaimsTheStone() {
        freshStone();
        armed();

        for (final String wrong : new String[] { "", " ", CODE + "x", CODE.substring(1), CODE.toUpperCase(java.util.Locale.ROOT), "x".repeat(Constants.MAX_CLAIM_CODE_LENGTH) }) {
            final EDSResponse response = fetchMembers(CLAIMER, wrong);

            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
        }
        assertEquals(0L, dao.countMembers());
        assertTrue(ClaimCode.getInstance().permits(CODE), "Wrong codes don't spend the code");
    }

    @Test
    void testTheRightCodeClaimsTheStoneAndIsSpent() {
        freshStone();
        armed();

        final EDSResponse response = fetchMembers(CLAIMER, CODE);

        assertTrue(response.isOk(), response.getReturnMessage());
        assertEquals(1L, dao.countMembers());
        assertEquals(MemberRole.ADMIN, dao.findMemberByName(CLAIMER).getMemberRole());
        // The claim marks the account as the Stone Administrator in its sealed row.
        assertTrue(dao.findMemberByName(CLAIMER).isStoneAdministrator());
        assertEquals(CLAIMER, dao.findStoneAdministrator().getName());
        assertTrue(fetchMembers(CLAIMER, null).isOk());
        assertFalse(ClaimCode.getInstance().permits(CODE), "The code is spent once the claim is seen");
        assertTrue(ClaimCode.getInstance().isRequired());
    }

    /**
     * A refused claim waits for no delay: the wait would be done in the request's transaction, which has read the accounts
     * and, after the first account's lock, holds that lock, so those who claim would wait for each other. A stone without
     * accounts has no name which is one, and the code is a random secret. Also a claim which is refused after the lock
     * (the stone has Circles, so it has had accounts).
     */
    @Test
    void testARefusedClaimDoesNotWaitWithTheTransactionOpen() {
        final List<Long> slept = new ArrayList<>();
        final ManagementBean bean = delayedBean(slept);
        freshStone();
        armed();

        for (int i = 0; i < 4; i++) {
            final EDSResponse wrong = bean.processMember(login(CLAIMER, "wrong code " + i));
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), wrong.getReturnCode(), wrong.getReturnMessage());
            final EDSResponse none = bean.processMember(login(CLAIMER, null));
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), none.getReturnCode(), none.getReturnMessage());
        }
        assertTrue(slept.isEmpty(), WAITED + slept);
    }

    @Test
    void testAClaimRefusedAfterTheLockDoesNotWaitWithTheLockHeld() {
        final List<Long> slept = new ArrayList<>();
        final ManagementBean bean = delayedBean(slept);
        // No account, but Circles: the accounts were taken out of the database; the right code is refused after the lock.
        for (final MemberEntity member : dao.findAllAscending(MemberEntity.class, "id")) {
            dao.delete(member);
        }
        entityManager.flush();
        assertEquals(0L, dao.countMembers());
        assertNotEquals(0L, dao.countCircles());
        armed();

        for (int i = 0; i < 4; i++) {
            final EDSResponse response = bean.processMember(login(CLAIMER, CODE));
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
        }
        assertTrue(slept.isEmpty(), WAITED + slept);
    }

    /** A request which may not claim (it is no login) is refused on a stone without accounts, at once and uncounted. */
    @Test
    void testARequestWhichMayNotClaimDoesNotWait() {
        final List<Long> slept = new ArrayList<>();
        final ManagementBean bean = delayedBean(slept);
        freshStone();
        armed();

        for (int i = 0; i < 4; i++) {
            final EDSResponse wrong = bean.fetchMembers(with(FetchMemberRequest.class, CLAIMER, "wrong code " + i));
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), wrong.getReturnCode(), wrong.getReturnMessage());
            final EDSResponse right = bean.fetchMembers(with(FetchMemberRequest.class, CLAIMER, CODE));
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), right.getReturnCode(), right.getReturnMessage());
        }
        assertTrue(slept.isEmpty(), WAITED + slept);
        assertEquals(0L, dao.countMembers());
        assertTrue(ClaimCode.getInstance().permits(CODE));
    }

    /** Every wrong request waits the whole delay (no free attempts, a fixed clock), so a wait which is noted is a count. */
    private ManagementBean delayedBean(final List<Long> slept) {
        final Settings mySettings = newSettings();
        mySettings.set(StandardSetting.AUTH_DELAY_FREE_ATTEMPTS, "0");
        mySettings.set(StandardSetting.AUTH_DELAY_BASE_MILLIS, "1000");
        mySettings.set(StandardSetting.AUTH_DELAY_MAX_MILLIS, "1500");
        return new ManagementBean(entityManager, schemaManager, mySettings, null, null,
                new AuthLimitBean(entityManager, mySettings, new LoginDelay(() -> 1_000_000_000L, slept::add)));
    }

    @Test
    void testTheFirstAccountFollowsTheRuleOfAccountNames() {
        freshStone();
        armed();

        final EDSResponse response = fetchMembers("clai\u00A0mer", CODE);

        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals(0L, dao.countMembers());
        assertTrue(ClaimCode.getInstance().permits(CODE), "A refused name doesn't spend the code");
    }

    @Test
    void testTheRightCodeStillNeedsAStrongPassphraseAndIsKept() {
        freshStone();
        armed();
        final ProcessMemberRequest request = login(CLAIMER, CODE);
        request.setCredential("weak".getBytes(StandardCharsets.UTF_8));

        final EDSResponse response = prepareManagementBean().processMember(request);

        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals(0L, dao.countMembers());
        assertTrue(ClaimCode.getInstance().permits(CODE), "A claim which fails leaves the code");
    }

    @Test
    void testTheCodeIsTrimmedAndTheGeneratedCodeIsForgivingToType() {
        freshStone();
        ClaimCode.getInstance().start(false, false, "  " + CODE + "  ");
        assertTrue(ClaimCode.getInstance().permits(CODE));

        try (LogCapture log = LogCapture.of(ClaimCode.class)) {
            ClaimCode.getInstance().start(false, false, null);
            final String banner = log.warnings().getFirst();
            final String code = codeOf(banner);

            assertTrue(ClaimCode.getInstance().permits(code));
            assertTrue(ClaimCode.getInstance().permits(code.toLowerCase(java.util.Locale.ROOT)));
            assertTrue(ClaimCode.getInstance().permits(code.replace("-", " ")));
            assertFalse(ClaimCode.getInstance().permits(code.substring(0, code.length() - 1) + (code.endsWith("A") ? "B" : "A")));
        }
    }

    @Test
    void testASecondAccountNeedsNoCode() {
        freshStone();
        armed();
        assertTrue(fetchMembers(CLAIMER, CODE).isOk());

        final ManagementBean bean = prepareManagementBean();
        final ProcessMemberRequest create = prepareRequest(ProcessMemberRequest.class, CLAIMER);
        create.setAction(Action.CREATE);
        create.setNewAccountName("second");
        create.setNewCredential(credentialOf("second"));
        assertTrue(bean.processMember(create).isOk());

        // And the account which was made logs in, with no code (its passphrase is to be changed first, which is no refusal of the login).
        assertEquals(ReturnCode.PASSPHRASE_CHANGE_REQUIRED.getCode(), bean.fetchMembers(with(FetchMemberRequest.class, "second", null)).getReturnCode());
        assertTrue(fetchMembers(CLAIMER, null).isOk());
        assertEquals(2L, dao.countMembers());
        // Only the claim marks an account: the second, made by the Stone Administrator, isn't it.
        assertFalse(dao.findMemberByName("second").isStoneAdministrator());
        assertEquals(CLAIMER, dao.findStoneAdministrator().getName());
    }

    @Test
    void testAnUnknownNameOfAStoneWithAccountsIsRefusedWhateverTheCode() {
        // The stone has accounts: the code is of no use.
        armed();

        final EDSResponse response = fetchMembers("a stranger", CODE);

        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode());
        assertNull(dao.findMemberByName("a stranger"));
    }

    @Test
    void testATestStoneKeepsTheOpenClaim() {
        freshStone();
        ClaimCode.getInstance().start(true, false, CODE);

        assertFalse(ClaimCode.getInstance().isRequired());
        assertTrue(fetchMembers(CLAIMER, null).isOk());
        assertEquals(MemberRole.ADMIN, dao.findMemberByName(CLAIMER).getMemberRole());
        assertFalse(ClaimCode.getInstance().isRequired(), "A claim doesn't close the open claim of a test stone");
    }

    @Test
    void testAStoneWhichIsClaimedAtStartupTakesNoClaim() {
        ClaimCode.getInstance().start(false, true, CODE);

        assertFalse(ClaimCode.getInstance().permits(CODE));
        assertFalse(ClaimCode.getInstance().permits(null));
    }

    // =========================================================================
    // The answer is the answer to an unknown account
    // =========================================================================

    @Test
    void testTheRefusalIsTheRefusalOfAnUnknownAccount() {
        // The answer of a stone which has accounts, to a name it doesn't know.
        final EDSResponse unknown = fetchMembers("someone unknown", null);
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), unknown.getReturnCode());

        freshStone();
        armed();
        for (final String code : new String[] { null, "", "wrong", CODE + "!" }) {
            final EDSResponse refused = fetchMembers("someone unknown", code);

            assertEquals(unknown.getReturnCode(), refused.getReturnCode());
            assertEquals(unknown.getReturnMessage(), refused.getReturnMessage());
            assertEquals(unknown.getClass(), refused.getClass());
        }
    }

    @Test
    void testTheCodeOfTheRequestIsNeverAnswered() {
        freshStone();
        armed();

        final EDSResponse response = fetchMembers(CLAIMER, CODE);

        assertFalse(response.toString().contains(CODE));
        assertFalse(dao.findMemberByName(CLAIMER).toString().contains(CODE));
    }

    // =========================================================================
    // Every way into the stone
    // =========================================================================

    /**
     * Only the login claims a stone (and the MasterKey request, below): the claim chooses the first passphrase, so its answer
     * carries the account recovery code of the Stone Administrator, which no other answer has. Every other request with
     * credentials is refused as an unknown account, with the right code too, and leaves the code.
     */
    @Test
    void testOnlyTheLoginClaimsTheStoneAndItsAnswerCarriesTheRecoveryCode() {
        final List<BiFunction<String, String, EDSResponse>> entries = List.of(
                (name, code) -> prepareManagementBean().fetchMembers(with(FetchMemberRequest.class, name, code)),
                (name, code) -> prepareManagementBean().fetchCircles(with(FetchCircleRequest.class, name, code)),
                (name, code) -> prepareManagementBean().fetchTrustees(with(FetchTrusteeRequest.class, name, code)),
                (name, code) -> prepareManagementBean().processMember(createMember(name, code)),
                (name, code) -> prepareManagementBean().processCircle(createCircle(name, code)),
                (name, code) -> prepareManagementBean().settings(with(SettingRequest.class, name, code)),
                (name, code) -> prepareManagementBean().sanity(with(SanityRequest.class, name, code)),
                (name, code) -> prepareShareBean().fetchData(fetchData(name, code)));

        for (final BiFunction<String, String, EDSResponse> entry : entries) {
            freshStone();
            armed();

            final EDSResponse refused = entry.apply(CLAIMER, null);
            final EDSResponse right = entry.apply(CLAIMER, CODE);
            assertEquals(0L, dao.countMembers());
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), refused.getReturnCode(), refused.getReturnMessage());
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), right.getReturnCode(), right.getReturnMessage());
            assertEquals(refused.getReturnMessage(), right.getReturnMessage());
            assertTrue(ClaimCode.getInstance().permits(CODE), "A request which may not claim leaves the code");

            final ProcessMemberResponse claimed = prepareManagementBean().processMember(login(CLAIMER, CODE));
            assertTrue(claimed.isOk(), claimed.getReturnMessage());
            assertEquals(MemberRole.ADMIN, dao.findMemberByName(CLAIMER).getMemberRole());
            assertNotNull(claimed.getRecoveryKey(), "The claim gives the Stone Administrator the account recovery code");
            fetchMembers(CLAIMER, null);
            assertFalse(ClaimCode.getInstance().permits(CODE));

            entityManager.getTransaction().rollback();
            entityManager.getTransaction().begin();
        }
    }

    @Test
    void testTheMasterKeyOfAFreshLockedStoneNeedsTheCode() {
        freshStone();
        deleteMasterKeyRecords();
        MasterKey.getInstance().lock();
        armed();
        final ManagementBean bean = prepareManagementBean();

        // Nothing is read from the source, no MasterKey is stored, nothing is claimed.
        final MasterKeyRequest none = masterKeyRequest(null);
        none.setUrl("file:///does/not/exist/at/all");
        none.setSecret(null);
        final EDSResponse refused = bean.masterKey(none);
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), refused.getReturnCode());
        assertEquals("Invalid credentials.", refused.getReturnMessage());

        final EDSResponse wrong = bean.masterKey(masterKeyRequest("wrong code"));
        assertEquals("Invalid credentials.", wrong.getReturnMessage());
        assertFalse(MasterKey.getInstance().isUnlocked());
        assertNull(dao.findCurrentMasterKey());
        assertEquals(0L, dao.countMembers());

        // The same answer as an account which isn't the Stone Administrator gets, after the claim.
        final EDSResponse right = bean.masterKey(masterKeyRequest(CODE));
        assertTrue(right.isOk(), right.getReturnMessage());
        assertTrue(MasterKey.getInstance().isUnlocked());
        assertNotNull(dao.findCurrentMasterKey());
        assertEquals(1L, dao.countMembers());
        assertTrue(fetchMembers(CLAIMER, null).isOk());
        assertFalse(ClaimCode.getInstance().permits(CODE));
        // The claim answers with the account recovery code of the new Stone Administrator (MasterKeyManager, the locked path).
        assertNotNull(((MasterKeyResponse) right).getRecoveryKey(), "The claim gives the Stone Administrator the account recovery code");
    }

    @Test
    void testTheClaimOfAnUnlockedStoneWithoutAccountsGivesTheRecoveryCode() {
        freshStone();
        armed();

        // The unlocked path of MasterKeyManager: the account is made by the claim, and its recovery code is in the answer.
        final MasterKeyRequest request = masterKeyRequest(CODE);
        request.setSecret(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
        final EDSResponse right = prepareManagementBean().masterKey(request);

        assertTrue(right.isOk(), right.getReturnMessage());
        assertEquals(1L, dao.countMembers());
        assertNotNull(((MasterKeyResponse) right).getRecoveryKey(), "The claim gives the Stone Administrator the account recovery code");
    }

    @Test
    void testTheMasterKeyOfAnUnlockedStoneWithoutAccountsNeedsTheCode() {
        freshStone();
        armed();
        final ManagementBean bean = prepareManagementBean();

        final EDSResponse refused = bean.masterKey(masterKeyRequest(null));

        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), refused.getReturnCode());
        assertEquals("Invalid credentials.", refused.getReturnMessage());
        assertEquals(0L, dao.countMembers());
    }

    // =========================================================================
    // The claim of one among several
    // =========================================================================

    @Test
    void testEightClaimsAtOnceWithTheRightCodeGiveOneWinner() throws Exception {
        final LockDatabase own = LockDatabase.h2("claim-race");
        inOwnTransaction(own, em -> {
            for (final MemberEntity member : new CommonDao(em).findAllAscending(MemberEntity.class, "id")) {
                new CommonDao(em).delete(member);
            }
            deleteCircles(em);
            return null;
        });
        armed();

        final int claimers = 8;
        final CyclicBarrier together = new CyclicBarrier(claimers);
        final List<EDSResponse> answers = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(claimers)) {
            final List<Future<EDSResponse>> futures = new ArrayList<>();
            for (int i = 0; i < claimers; i++) {
                final String name = "claimer" + i;
                futures.add(executor.submit(() -> {
                    together.await(30, TimeUnit.SECONDS);
                    return inOwnTransaction(own, em -> prepareManagementBean(em, settings).processMember(login(name, CODE)));
                }));
            }
            for (final Future<EDSResponse> future : futures) {
                answers.add(future.get(120, TimeUnit.SECONDS));
            }
        }

        assertEquals(1, answers.stream().filter(EDSResponse::isOk).count(), answers.toString());
        for (final EDSResponse loser : answers.stream().filter(answer -> !answer.isOk()).toList()) {
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), loser.getReturnCode(), loser.getReturnMessage());
        }
        assertEquals(1L, inOwnTransaction(own, em -> new Counted(new CommonDao(em).countMembers())).count());
        inOwnTransaction(own, em -> prepareManagementBean(em, settings).processMember(login("nobody", null)));
        assertFalse(ClaimCode.getInstance().permits(CODE));
    }

    /**
     * Another stone of the database claimed it meanwhile: this stone's code
     * is useless, and what it answers is that of an unknown account. The
     * gate is read under the lock of the claim, per stone; none is shared.
     */
    @Test
    void testTheCodeOfAStoneWhoseDatabaseWasClaimedByAnotherStoneIsOfNoUse() {
        armed();

        final EDSResponse response = fetchMembers("late claimer", CODE);

        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode());
        assertNull(dao.findMemberByName("late claimer"));
        assertFalse(ClaimCode.getInstance().permits(CODE), "This stone has seen the accounts of the other: its code ends");
    }

    /**
     * A claim whose transaction is rolled back (a later step failed) leaves the
     * code, and the next claim with it works; a committed claim ends it.
     */
    @Test
    void testAClaimWhichIsRolledBackLeavesTheCodeAndACommittedOneEndsIt() {
        final LockDatabase own = LockDatabase.h2("claim-rollback");
        inOwnTransaction(own, em -> {
            for (final MemberEntity member : new CommonDao(em).findAllAscending(MemberEntity.class, "id")) {
                new CommonDao(em).delete(member);
            }
            deleteCircles(em);
            return null;
        });
        armed();

        try (EntityManager em = own.factory().createEntityManager()) {
            em.getTransaction().begin();
            assertTrue(prepareManagementBean(em, settings).processMember(login("first try", CODE)).isOk());
            em.getTransaction().rollback();
        }
        assertEquals(0L, inOwnTransaction(own, em -> new Counted(new CommonDao(em).countMembers())).count());
        assertTrue(ClaimCode.getInstance().permits(CODE), "The code is still there after the rollback");

        final EDSResponse second = inOwnTransaction(own, em -> prepareManagementBean(em, settings).processMember(login("second try", CODE)));
        assertTrue(second.isOk(), second.getReturnMessage());
        assertEquals(1L, inOwnTransaction(own, em -> new Counted(new CommonDao(em).countMembers())).count());

        // Committed: the next request sees the account, and the code ends.
        final EDSResponse again = inOwnTransaction(own, em -> prepareManagementBean(em, settings).processMember(login("third try", CODE)));
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), again.getReturnCode());
        assertFalse(ClaimCode.getInstance().permits(CODE));
    }

    // =========================================================================
    // The start of the stone
    // =========================================================================

    @Test
    void testTheStartArmsAFreshStoneAndPrintsTheCodeOnce() {
        freshStone();
        try (LogCapture log = LogCapture.of(ClaimCode.class)) {
            prepareStartup().armClaim(false);

            assertTrue(ClaimCode.getInstance().isRequired());
            assertEquals(1, log.warnings().size());
            final String code = codeOf(log.warnings().getFirst());
            assertEquals(26 + 6, code.length(), "128 bits as base32 in groups of four");
            assertTrue(code.matches("([A-Z2-7]{4}-){6}[A-Z2-7]{2}"), code);

            assertTrue(fetchMembers(CLAIMER, code).isOk());
            // Never logged again, not at the claim either.
            assertEquals(1, log.warnings().size());
        }
    }

    @Test
    void testTheStartCodesDiffer() {
        final List<String> codes = new ArrayList<>();
        try (LogCapture log = LogCapture.of(ClaimCode.class)) {
            for (int i = 0; i < 5; i++) {
                ClaimCode.getInstance().start(false, false, null);
                codes.add(codeOf(log.warnings().getLast()));
            }
        }
        assertEquals(5, codes.stream().distinct().count());
    }

    @Test
    void testTheStartWithTheOperatorsCodeDoesNotPrintIt() {
        freshStone();
        System.setProperty(ClaimCode.PROPERTY, CODE);
        try (LogCapture log = LogCapture.of(ClaimCode.class)) {
            prepareStartup().armClaim(false);

            assertEquals(1, log.warnings().size());
            assertFalse(log.warnings().getFirst().contains(CODE));
            assertTrue(log.warnings().getFirst().contains(ClaimCode.ENV));
        }
        assertTrue(fetchMembers(CLAIMER, CODE).isOk());
    }

    @Test
    void testTheStartOfAStoneWithAccountsPrintsNothingAndTakesNoClaim() {
        try (LogCapture log = LogCapture.of(ClaimCode.class)) {
            prepareStartup().armClaim(false);

            assertTrue(log.warnings().isEmpty());
        }
        assertTrue(ClaimCode.getInstance().isRequired());
        assertFalse(ClaimCode.getInstance().permits(CODE));
    }

    @Test
    void testTheStartOfATestStoneLeavesTheClaimOpen() {
        freshStone();
        System.setProperty(ClaimCode.PROPERTY, "short");

        prepareStartup().armClaim(true);

        assertFalse(ClaimCode.getInstance().isRequired());
        assertTrue(ClaimCode.getInstance().permits(null));
    }

    @Test
    void testACodeWhichIsTooShortStopsTheStone() {
        freshStone();
        final StartupBean startup = prepareStartup();
        System.setProperty(ClaimCode.PROPERTY, "fifteen-chars-!");

        final IllegalStateException refused = assertThrows(IllegalStateException.class, () -> startup.armClaim(false));

        assertTrue(refused.getMessage().contains(ClaimCode.ENV), refused.getMessage());
        assertTrue(refused.getMessage().contains("16"), refused.getMessage());
        assertThrows(IllegalStateException.class, () -> ClaimCode.validate("          x          "));
        ClaimCode.validate("sixteen-chars-ok");
        ClaimCode.validate(null);
    }

    @Test
    void testTheCodeIsNotTheTestFlag() {
        System.setProperty(ClaimCode.TEST_PROPERTY, " TRUE ");
        try {
            assertTrue(ClaimCode.isTestStone());
            System.setProperty(ClaimCode.TEST_PROPERTY, "yes");
            assertFalse(ClaimCode.isTestStone());
        } finally {
            System.clearProperty(ClaimCode.TEST_PROPERTY);
        }
    }

    // =========================================================================
    // Internal helper methods
    // =========================================================================

    private StartupBean prepareStartup() {
        return new StartupBean(entityManager, prepareSanitizerBean(), settings);
    }

    private static void armed() {
        ClaimCode.getInstance().start(false, false, CODE);
    }

    /** The stone without accounts, which a new database is. */
    private void freshStone() {
        for (final MemberEntity member : dao.findAllAscending(MemberEntity.class, "id")) {
            dao.delete(member);
        }
        deleteCircles(entityManager);
        assertEquals(0L, dao.countMembers());
    }

    private void deleteMasterKeyRecords() {
        entityManager.createQuery("delete from MasterKeyEntity").executeUpdate();
        // A database without a MasterKey has no settings stored either: those of the test data are sealed with the key of
        // the test, and a first setup checks the rows which are there with its own key before it sets the memory from them.
        entityManager.createQuery("delete from SettingEntity").executeUpdate();
    }

    /** The login, which claims a stone without accounts with the right code. */
    private EDSResponse fetchMembers(final String name, final String code) {
        return prepareManagementBean().processMember(login(name, code));
    }

    private static ProcessMemberRequest login(final String name, final String code) {
        final ProcessMemberRequest request = with(ProcessMemberRequest.class, name, code);
        request.setAction(Action.LOGIN);
        return request;
    }

    private static <T extends Authentication> T with(final Class<T> type, final String name, final String code) {
        final T request = prepareRequest(type, name);
        request.setClaimCode(code);
        return request;
    }

    private static FetchDataRequest fetchData(final String name, final String code) {
        final FetchDataRequest request = with(FetchDataRequest.class, name, code);
        request.setCircleId(CIRCLE_1_ID);
        return request;
    }

    private static ProcessMemberRequest createMember(final String name, final String code) {
        final ProcessMemberRequest request = with(ProcessMemberRequest.class, name, code);
        request.setAction(Action.CREATE);
        request.setNewAccountName("someone new");
        request.setNewCredential(credentialOf("someone new"));
        return request;
    }

    private static ProcessCircleRequest createCircle(final String name, final String code) {
        final ProcessCircleRequest request = with(ProcessCircleRequest.class, name, code);
        request.setAction(Action.CREATE);
        request.setCircleName("a circle");
        return request;
    }

    private static MasterKeyRequest masterKeyRequest(final String code) {
        final MasterKeyRequest request = with(MasterKeyRequest.class, CLAIMER, code);
        request.setSecret(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    private static String codeOf(final String banner) {
        for (final String line : banner.split("\n")) {
            if (line.trim().matches("([A-Z2-7]{4}-){6}[A-Z2-7]{2}")) {
                return line.trim();
            }
        }
        throw new AssertionError("No claim code in: " + banner);
    }

    private record Counted(long count) {
    }

    private static <T> T inOwnTransaction(final LockDatabase database, final Function<EntityManager, T> work) {
        try (EntityManager em = database.factory().createEntityManager()) {
            em.getTransaction().begin();
            try {
                final T result = work.apply(em);
                final boolean rollBack = (result instanceof EDSResponse response) && !response.isOk();
                if (!rollBack && !em.getTransaction().getRollbackOnly()) {
                    em.getTransaction().commit();
                }
                return result;
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }
}
