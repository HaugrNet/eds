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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.RecoveryAction;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.requests.FetchMemberRequest;
import net.haugr.eds.api.requests.MasterKeyRequest;
import net.haugr.eds.api.requests.ProcessDataRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.SettingRequest;
import net.haugr.eds.api.responses.MasterKeyResponse;
import net.haugr.eds.api.responses.ProcessDataResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.jce.MemberKeyPair;
import net.haugr.eds.core.jce.RecoveryKeys;
import net.haugr.eds.core.managers.AbstractManager;
import net.haugr.eds.core.managers.ProcessMemberManager;
import net.haugr.eds.core.stream.WriteLimit;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.RowSealAlarm;
import net.haugr.eds.core.model.entities.SessionEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.Seals;
import net.haugr.eds.core.status.StatusCollector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The account recovery code (SECURITY.md, "The account recovery code"): a
 * second wrapper of the Member's private keys, which the Member keeps on
 * paper, and with which a forgotten passphrase is replaced. The keys stay, so
 * nothing of the Circles is touched. Each test of the code has its honest
 * case beside the attacker's.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class AccountRecoveryTest extends DatabaseSetup {

    private static final String INVALID = AbstractManager.INVALID_RECOVERY;
    private static final String MADE_BY_ADMIN = "made by the administrator";
    private static final String OWN_CHOICE = "the Member's own choice";
    private static final String FORGOTTEN_NEW = passphraseOf("the passphrase after the recovery");
    private static final String WEAK = "weak";

    @AfterEach
    void settingsAsTheyWere() {
        settings.set(StandardSetting.RECOVERY_ENABLED, "true");
        settings.set(StandardSetting.AUTH_MAX_FAILED_ATTEMPTS, "0");
        settings.set(StandardSetting.SESSION_MAX_PER_MEMBER, "10");
    }

    // =========================================================================
    // Issuing, regenerating, removing
    // =========================================================================

    @Test
    void testTheMemberIssuesACodeWhichIsShownOnceAndIsNeverStoredAsItIs() {
        assertFalse(hasCode(MEMBER_1));

        final ProcessMemberResponse issued = issue(MEMBER_1, null);

        assertTrue(issued.isOk(), issued.getReturnMessage());
        final byte[] code = issued.getRecoveryKey();
        assertNotNull(code);
        assertEquals(Constants.RECOVERY_KEY_BYTES, code.length);
        assertEquals(MEMBER_1_ID, issued.getMemberId());
        assertTrue(hasCode(MEMBER_1));
        final MemberEntity member = dao.findMemberByName(MEMBER_1);
        assertNotNull(member.getRecoveryIssued());
        // The database holds a wrapper which is not the code, in any plain form.
        final String stored = member.getRecoveryKey();
        assertFalse(stored.contains(Base64.getEncoder().encodeToString(code)));
        assertFalse(stored.contains(new String(code, StandardCharsets.ISO_8859_1)));
        // And the account says so, to the Member alone.
        final FetchMemberRequest own = prepareRequest(FetchMemberRequest.class, MEMBER_1);
        own.setMemberId(MEMBER_1_ID);
        final var ownRecord = prepareManagementBean().fetchMembers(own).getMembers().getFirst();
        assertEquals(Boolean.TRUE, ownRecord.getHasRecoveryKey());
        assertNotNull(ownRecord.getRecoveryIssued());
        final FetchMemberRequest other = prepareRequest(FetchMemberRequest.class, MEMBER_2);
        other.setMemberId(MEMBER_1_ID);
        final var otherRecord = prepareManagementBean().fetchMembers(other).getMembers().getFirst();
        assertNull(otherRecord.getHasRecoveryKey());
        assertNull(otherRecord.getRecoveryIssued());
        final FetchMemberRequest all = prepareRequest(FetchMemberRequest.class, MEMBER_2);
        assertTrue(prepareManagementBean().fetchMembers(all).getMembers().stream().allMatch(listed -> listed.getHasRecoveryKey() == null));
        final FetchMemberRequest admin = prepareRequest(FetchMemberRequest.class, Constants.ADMIN_ACCOUNT);
        admin.setMemberId(MEMBER_1_ID);
        assertNull(prepareManagementBean().fetchMembers(admin).getMembers().getFirst().getHasRecoveryKey());
    }

    @Test
    void testASessionCanNotIssueOrRemoveACode() {
        final byte[] session = login(MEMBER_1).getSession();

        for (final RecoveryAction action : new RecoveryAction[] { null, RecoveryAction.ISSUE, RecoveryAction.REMOVE }) {
            final ProcessMemberRequest request = prepareSessionRequest(ProcessMemberRequest.class, session);
            request.setAction(Action.RECOVER);
            request.setRecovery(action);
            final ProcessMemberResponse refused = prepareManagementBean().processMember(request);
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), refused.getReturnCode(), String.valueOf(action));
            assertEquals("It is only permitted to issue or remove the account recovery code when authenticating with Passphrase.", refused.getReturnMessage());
        }
        assertFalse(hasCode(MEMBER_1));
        final ProcessMemberRequest rekey = prepareSessionRequest(ProcessMemberRequest.class, session);
        rekey.setAction(Action.REKEY);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), prepareManagementBean().processMember(rekey).getReturnCode());
    }

    @Test
    void testANewCodeEndsTheOldOneAtOnce() {
        final byte[] first = issue(MEMBER_1, null).getRecoveryKey();
        final byte[] second = issue(MEMBER_1, null).getRecoveryKey();

        assertFalse(Arrays.equals(first, second));
        assertRefused(recoverWith(MEMBER_1, first, FORGOTTEN_NEW));
        // The refusal changed nothing: the old passphrase works, and the new code recovers.
        assertTrue(works(MEMBER_1, passphraseOf(MEMBER_1)));
        assertTrue(recoverWith(MEMBER_1, second, FORGOTTEN_NEW).isOk());
    }

    @Test
    void testRemovingTheCodeLeavesThePassphraseAsTheOnlyWay() {
        final byte[] code = issue(MEMBER_1, null).getRecoveryKey();

        final ProcessMemberResponse removed = issue(MEMBER_1, RecoveryAction.REMOVE);

        assertTrue(removed.isOk(), removed.getReturnMessage());
        assertNull(removed.getRecoveryKey());
        assertFalse(hasCode(MEMBER_1));
        assertNull(dao.findMemberByName(MEMBER_1).getRecoveryKey());
        assertNull(dao.findMemberByName(MEMBER_1).getRecoveryIssued());
        assertRefused(recoverWith(MEMBER_1, code, FORGOTTEN_NEW));
        // Removing what isn't there is no failure.
        assertTrue(issue(MEMBER_1, RecoveryAction.REMOVE).isOk());
    }

    // =========================================================================
    // Recovering
    // =========================================================================

    @Test
    void testTheCodeRecoversTheAccountAndTheKeysStayAsTheyAre() {
        final byte[] code = issue(MEMBER_1, null).getRecoveryKey();
        final MemberEntity before = dao.findMemberByName(MEMBER_1);
        final String publicKey = before.getPublicKey();
        final String salt = before.getSalt();
        final List<String> wrapped = circleKeysOf(MEMBER_1);
        assertFalse(wrapped.isEmpty());
        // A copy for the replay below, as the stone burns the code.
        final byte[] replay = code.clone();

        final ProcessMemberResponse recovered = recoverWith(MEMBER_1, code, FORGOTTEN_NEW);

        assertTrue(recovered.isOk(), recovered.getReturnMessage());
        assertEquals(MEMBER_1_ID, recovered.getMemberId());
        assertNotNull(recovered.getRecoveryKey());
        assertEquals(Constants.RECOVERY_KEY_BYTES, recovered.getRecoveryKey().length);
        assertFalse(Arrays.equals(replay, recovered.getRecoveryKey()), "The code is burned and another one made");
        // The keys are the same: the public key, and every wrapped Circle Secret, byte for byte.
        entityManager.flush();
        entityManager.clear();
        final MemberEntity after = dao.findMemberByName(MEMBER_1);
        assertEquals(publicKey, after.getPublicKey());
        assertNotEquals(salt, after.getSalt());
        assertEquals(wrapped, circleKeysOf(MEMBER_1));
        assertFalse(after.isMustChangePassphrase());
        // The new passphrase opens the Circles, the forgotten one nothing, and the code which was used no longer works.
        assertTrue(works(MEMBER_1, FORGOTTEN_NEW));
        assertFalse(works(MEMBER_1, passphraseOf(MEMBER_1)));
        assertRefused(recoverWith(MEMBER_1, replay, passphraseOf("a third passphrase for the replay")));
        // The new code works, once.
        final ProcessMemberResponse again = recoverWith(MEMBER_1, recovered.getRecoveryKey().clone(), passphraseOf("the passphrase of the second recovery"));
        assertTrue(again.isOk(), again.getReturnMessage());
        assertTrue(works(MEMBER_1, passphraseOf("the passphrase of the second recovery")));
        assertRefused(recoverWith(MEMBER_1, recovered.getRecoveryKey(), FORGOTTEN_NEW));
    }

    @Test
    void testTheNameIsTrimmedAndTheCaseDoesNotMatter() {
        final byte[] code = issue(MEMBER_1, null).getRecoveryKey();

        assertTrue(recoverWith("  " + MEMBER_1.toUpperCase(Locale.ROOT) + ' ', code, FORGOTTEN_NEW).isOk());
        assertTrue(works(MEMBER_1, FORGOTTEN_NEW));
    }

    @Test
    void testARecoveryEndsEverySessionAndTheSocketIsToldWhoseTheyWere() {
        settings.set(StandardSetting.SESSION_MAX_PER_MEMBER, "10");
        final byte[] code = issue(MEMBER_1, null).getRecoveryKey();
        final List<byte[]> sessions = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            sessions.add(login(MEMBER_1).getSession());
        }
        final byte[] other = login(MEMBER_2).getSession();
        for (final byte[] session : sessions) {
            assertTrue(worksBySession(session));
        }

        final ProcessMemberManager manager = new ProcessMemberManager(settings, entityManager);
        manager.limitAttempts(new AuthLimitBean(entityManager, settings));
        manager.limitWrites(WriteLimit.permissive(null));
        final ProcessMemberRequest request = recoveryRequest(MEMBER_1, code, FORGOTTEN_NEW);
        assertTrue(manager.perform(request).isOk());

        assertEquals(MEMBER_1_ID, manager.touchedMemberId());
        for (final byte[] session : sessions) {
            assertFalse(worksBySession(session));
        }
        assertTrue(dao.findSessions(dao.findMemberByName(MEMBER_1)).isEmpty());
        // Nobody else's Session ends.
        assertTrue(worksBySession(other));
    }

    @Test
    void testALockOfTheAccountEndsWithTheRecovery() {
        settings.set(StandardSetting.AUTH_MAX_FAILED_ATTEMPTS, "3");
        final byte[] code = issue(MEMBER_1, null).getRecoveryKey();
        for (int i = 0; i < 3; i++) {
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), loginWith(MEMBER_1, passphraseOf("a wrong passphrase " + i)).getReturnCode());
        }
        // Locked: even the right passphrase is refused.
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), login(MEMBER_1).getReturnCode());

        assertTrue(recoverWith(MEMBER_1, code, FORGOTTEN_NEW).isOk());

        assertTrue(loginWith(MEMBER_1, FORGOTTEN_NEW).isOk());
    }

    @Test
    void testAWeakNewPassphraseIsOnlyToldToTheHolderOfTheCodeAndBurnsNothing() {
        final byte[] code = issue(MEMBER_1, null).getRecoveryKey();
        final String wrapper = dao.findMemberByName(MEMBER_1).getRecoveryKey();

        final ProcessMemberResponse weak = recoverWith(MEMBER_1, code.clone(), WEAK);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), weak.getReturnCode(), weak.getReturnMessage());
        assertTrue(weak.getReturnMessage().contains("too weak"));
        assertNull(weak.getRecoveryKey());
        assertEquals(wrapper, dao.findMemberByName(MEMBER_1).getRecoveryKey());
        assertTrue(works(MEMBER_1, passphraseOf(MEMBER_1)));

        // With a wrong code, the answer is the ordinary refusal: nothing is told about the passphrase.
        final ProcessMemberResponse wrong = recoverWith(MEMBER_1, RecoveryKeys.newCode(), WEAK);
        assertRefused(wrong);
        assertFalse(wrong.getReturnMessage().contains("weak"));
        // The honest recovery still works with the code.
        assertTrue(recoverWith(MEMBER_1, code, FORGOTTEN_NEW).isOk());
    }

    @Test
    void testThePassphraseOfTheRequestIsNotOpenedByTheCodeOrTheOtherWayRound() {
        final byte[] code = issue(MEMBER_1, null).getRecoveryKey();

        // The code as a passphrase, and the passphrase as a code of the right length.
        final ProcessMemberRequest asPassphrase = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        asPassphrase.setAction(Action.RECOVER);
        asPassphrase.setCredential(code);
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), prepareManagementBean().processMember(asPassphrase).getReturnCode());
        final byte[] passphrase = Arrays.copyOf(credentialOf(MEMBER_1), Constants.RECOVERY_KEY_BYTES);
        assertRefused(recoverWith(MEMBER_1, passphrase, FORGOTTEN_NEW));
        // The recovery type on any other request than the update is refused as a bad request.
        final ProcessMemberRequest login = recoveryRequest(MEMBER_1, RecoveryKeys.newCode(), FORGOTTEN_NEW);
        login.setAction(Action.LOGIN);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), prepareManagementBean().processMember(login).getReturnCode());
        final FetchMemberRequest fetch = prepareRequest(FetchMemberRequest.class, MEMBER_1);
        fetch.setCredentialType(CredentialType.RECOVERY);
        fetch.setCredential(RecoveryKeys.newCode());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), prepareManagementBean().fetchMembers(fetch).getReturnCode());
    }

    // =========================================================================
    // Attackers
    // =========================================================================

    @Test
    void testGuessedCodesAreAllRefusedAlikeAndNothingIsCountedAgainstTheAccount() {
        settings.set(StandardSetting.AUTH_MAX_FAILED_ATTEMPTS, "3");
        final byte[] code = issue(MEMBER_1, null).getRecoveryKey();
        final MemberEntity member = dao.findMemberByName(MEMBER_1);
        final String wrapper = member.getRecoveryKey();
        final long refusedBefore = StatusCollector.getInstance().recoveryRefusedTotal();
        // What was derived so far belongs to the issue above.
        Crypto.takePasswordKeyDerivationsOfThisThread();
        final Set<String> answers = new HashSet<>();
        final int guesses = 2500;

        for (int i = 0; i < guesses; i++) {
            // Against the account, and against names which are none.
            final String name = (i % 2 == 0) ? MEMBER_1 : "nobody-" + (i % 7);
            final ProcessMemberResponse refused = recoverWith(name, RecoveryKeys.newCode(), FORGOTTEN_NEW);
            answers.add(refused.getReturnCode() + "|" + refused.getReturnMessage());
        }

        assertEquals(Set.of(ReturnCode.AUTHENTICATION_WARNING.getCode() + "|" + INVALID), answers);
        assertEquals(refusedBefore + guesses, StatusCollector.getInstance().recoveryRefusedTotal());
        // No passphrase was derived for any of them, so none took a place of the limit.
        assertEquals(0L, Crypto.takePasswordKeyDerivationsOfThisThread());
        // The account is not locked, and nothing of it changed; the honest recovery and a login work.
        assertEquals(wrapper, dao.findMemberByName(MEMBER_1).getRecoveryKey());
        assertTrue(works(MEMBER_1, passphraseOf(MEMBER_1)));
        assertTrue(recoverWith(MEMBER_1, code, FORGOTTEN_NEW).isOk());
        // The recovery which succeeded derived exactly the new passphrase's key.
        assertEquals(2L, Crypto.takePasswordKeyDerivationsOfThisThread(), "one for the passphrase which worked above, one for the new passphrase of the recovery");
    }

    @Test
    void testTheCodeOfOneAccountIsRefusedForEveryOtherNameAlike() {
        final byte[] codeOfOne = issue(MEMBER_1, null).getRecoveryKey();
        issue(MEMBER_2, null);
        final String wrapperOne = dao.findMemberByName(MEMBER_1).getRecoveryKey();
        final String wrapperTwo = dao.findMemberByName(MEMBER_2).getRecoveryKey();
        // A pending invitation, which has no keys at all.
        final ProcessMemberRequest invite = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        invite.setAction(Action.INVITE);
        invite.setNewAccountName("pending");
        assertTrue(prepareManagementBean().processMember(invite).isOk());

        final Set<String> answers = new HashSet<>();
        // Another account with a code, one without, one which doesn't exist, and the invitation.
        for (final String name : new String[] { MEMBER_2, MEMBER_3, "nobody", "pending", Constants.ADMIN_ACCOUNT }) {
            final ProcessMemberResponse refused = recoverWith(name, codeOfOne.clone(), FORGOTTEN_NEW);
            answers.add(refused.getReturnCode() + "|" + refused.getReturnMessage());
        }

        assertEquals(Set.of(ReturnCode.AUTHENTICATION_WARNING.getCode() + "|" + INVALID), answers);
        assertEquals(wrapperOne, dao.findMemberByName(MEMBER_1).getRecoveryKey());
        assertEquals(wrapperTwo, dao.findMemberByName(MEMBER_2).getRecoveryKey());
        assertTrue(works(MEMBER_2, passphraseOf(MEMBER_2)));
        assertTrue(login(MEMBER_3).isOk());
        assertEquals("INVITATION", dao.findMemberByName("pending").getPrivateKey());
        // And the code of the account still recovers it.
        assertTrue(recoverWith(MEMBER_1, codeOfOne, FORGOTTEN_NEW).isOk());
    }

    @Test
    void testAnAdministratorCanNotReadAfterARecoveryAndTheCirclesOpenForTheMember() {
        final byte[] code = issue(MEMBER_1, null).getRecoveryKey();
        final String publicKey = dao.findMemberByName(MEMBER_1).getPublicKey();
        final List<String> wrapped = circleKeysOf(MEMBER_1);

        assertTrue(recoverWith(MEMBER_1, code, FORGOTTEN_NEW).isOk());

        // The Stone Administrator is no Trustee of the Circle, with the old or the new state of the account.
        final ProcessDataResponse byAdmin = prepareShareBean().processData(add(Constants.ADMIN_ACCOUNT, passphraseOf(Constants.ADMIN_ACCOUNT), CIRCLE_1_ID));
        assertFalse(byAdmin.isOk());
        // The Member's Circles open with the new passphrase, to the same keys.
        assertTrue(works(MEMBER_1, FORGOTTEN_NEW));
        assertEquals(publicKey, dao.findMemberByName(MEMBER_1).getPublicKey());
        assertEquals(wrapped, circleKeysOf(MEMBER_1));
    }

    @Test
    void testADatabaseWriterCanNotMakeACodeOpenAnotherAccountOrOtherKeys() {
        final byte[] code = issue(MEMBER_1, null).getRecoveryKey();
        final MemberEntity one = dao.findMemberByName(MEMBER_1);
        final MemberEntity two = dao.findMemberByName(MEMBER_2);

        // The wrapper of one account copied to another: the code of the first, the name of the second.
        two.setRecoveryKey(one.getRecoveryKey());
        save(two);
        assertRefused(recoverWith(MEMBER_2, code.clone(), FORGOTTEN_NEW));
        assertTrue(works(MEMBER_2, passphraseOf(MEMBER_2)));

        // A wrapper made, with the right code, for other keys than the account has.
        final MemberKeyPair other = MemberKeyPair.generate(one.getKeyAlgorithm());
        one.setRecoveryKey(new RecoveryKeys(crypto).seal(code, one.getExternalId(), one.getKeyAlgorithm(), other.getPublic().armored(), other));
        save(one);
        assertRefused(recoverWith(MEMBER_1, code.clone(), FORGOTTEN_NEW));

        // A wrapper which is gone is the account without a code: a denial, no more.
        one.setRecoveryKey(null);
        save(one);
        assertRefused(recoverWith(MEMBER_1, code, FORGOTTEN_NEW));
        assertTrue(works(MEMBER_1, passphraseOf(MEMBER_1)));
    }

    @Test
    void testADatabaseWriterWhoChangesTheWrapperWithSqlIsRefusedAndTheHonestCodeStillWorks() {
        final byte[] codeOne = issue(MEMBER_1, null).getRecoveryKey();
        final byte[] codeTwo = issue(MEMBER_2, null).getRecoveryKey();
        final String wrapperOne = storedWrapper(MEMBER_1);
        final String wrapperTwo = storedWrapper(MEMBER_2);
        assertNotEquals(wrapperOne, wrapperTwo);
        final long failures = RowSealAlarm.failures();

        // Another account's wrapper in the row of the first: the seal fails, so the code of either gets the refusal of a wrong code.
        sqlUpdate("UPDATE eds_members SET recovery_key = ? WHERE name_lower = ?", wrapperTwo, MEMBER_1);
        assertRefused(recoverWith(MEMBER_1, codeOne.clone(), FORGOTTEN_NEW));
        assertRefused(recoverWith(MEMBER_1, codeTwo.clone(), FORGOTTEN_NEW));
        assertEquals(failures + 2, RowSealAlarm.failures());
        // The refused requests changed nothing.
        assertEquals(wrapperTwo, storedWrapper(MEMBER_1));
        assertEquals(wrapperTwo, storedWrapper(MEMBER_2));

        // NULL while the issue date says a code was made: the same.
        sqlUpdate("UPDATE eds_members SET recovery_key = ? WHERE name_lower = ?", wrapperOne, MEMBER_1);
        sqlUpdate("UPDATE eds_members SET recovery_key = NULL WHERE name_lower = ?", MEMBER_1);
        assertNotNull(storedIssued(MEMBER_1));
        assertRefused(recoverWith(MEMBER_1, codeOne.clone(), FORGOTTEN_NEW));

        // The honest wrapper back is the row which was sealed: the seal holds again, with no tool of the operator's needed.
        sqlUpdate("UPDATE eds_members SET recovery_key = ? WHERE name_lower = ?", wrapperOne, MEMBER_1);
        assertRefused(recoverWith(MEMBER_2, codeOne.clone(), FORGOTTEN_NEW));
        // The issue date is no part of the seal: the date removed, or made up, leaves the honest code working.
        sqlUpdate("UPDATE eds_members SET recovery_issued = NULL WHERE name_lower = ?", MEMBER_1);

        final ProcessMemberResponse recovered = recoverWith(MEMBER_1, codeOne.clone(), FORGOTTEN_NEW);
        assertTrue(recovered.isOk(), recovered.getReturnMessage());
        assertTrue(works(MEMBER_1, FORGOTTEN_NEW));
        // The account whose row was never touched recovers as well, and a burned code does not work twice.
        assertTrue(recoverWith(MEMBER_2, codeTwo, passphraseOf("the passphrase of the second account")).isOk());
        assertRefused(recoverWith(MEMBER_1, codeOne, FORGOTTEN_NEW));
    }

    @Test
    void testAWrapperReplacedByAnOlderOneIsRefusedAndTheLoginOfTheAccountIsToldTheIntegrityFailure() {
        issue(MEMBER_1, null);
        final String older = storedWrapper(MEMBER_1);
        final byte[] second = issue(MEMBER_1, null).getRecoveryKey();
        assertNotEquals(older, storedWrapper(MEMBER_1));

        sqlUpdate("UPDATE eds_members SET recovery_key = ? WHERE name_lower = ?", older, MEMBER_1);

        assertRefused(recoverWith(MEMBER_1, second, FORGOTTEN_NEW));
        final ProcessMemberRequest session = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        session.setAction(Action.LOGIN);
        assertNotEquals(ReturnCode.SUCCESS.getCode(), prepareManagementBean().processMember(session).getReturnCode());
    }

    @Test
    void testTheSealCoversTheWrapperAndNotTheDayItWasMade() {
        issue(MEMBER_1, null);
        final long id = ((Number) entityManager.createNativeQuery("SELECT id FROM eds_members WHERE name_lower = ?").setParameter(1, MEMBER_1).getSingleResult()).longValue();
        final String seal = Seals.seal(entityManager, MemberEntity.TABLE, id);

        sqlUpdate("UPDATE eds_members SET recovery_issued = ? WHERE name_lower = ?", java.sql.Timestamp.valueOf("2020-01-01 00:00:00"), MEMBER_1);

        assertNotNull(dao.findMemberByName(MEMBER_1));
        assertEquals(seal, Seals.seal(entityManager, MemberEntity.TABLE, id));
    }

    @Test
    void testTheSealFollowsEveryWayTheWrapperIsWritten() {
        final long id = ((Number) entityManager.createNativeQuery("SELECT id FROM eds_members WHERE name_lower = ?").setParameter(1, MEMBER_1).getSingleResult()).longValue();
        final String sealed = Seals.seal(entityManager, MemberEntity.TABLE, id);
        // Issued, replaced, recovered, removed: each is a flush of the entity, and the load which follows checks the seal.
        issue(MEMBER_1, null);
        entityManager.flush();
        final String afterIssue = Seals.seal(entityManager, MemberEntity.TABLE, id);
        assertNotEquals(sealed, afterIssue);
        entityManager.flush();
        entityManager.clear();
        assertNotNull(dao.findMemberByName(MEMBER_1).getRecoveryKey());
        final byte[] code = issue(MEMBER_1, null).getRecoveryKey();
        entityManager.flush();
        assertNotEquals(afterIssue, Seals.seal(entityManager, MemberEntity.TABLE, id));
        assertNotNull(dao.findMemberByName(MEMBER_1).getRecoveryKey());
        assertTrue(issue(MEMBER_1, RecoveryAction.REMOVE).isOk());
        entityManager.flush();
        entityManager.clear();
        assertNull(dao.findMemberByName(MEMBER_1).getRecoveryKey());
        assertTrue(recoverWith(MEMBER_1, issue(MEMBER_1, null).getRecoveryKey(), FORGOTTEN_NEW).isOk());
        entityManager.flush();
        entityManager.clear();
        assertNotNull(dao.findMemberByName(MEMBER_1).getRecoveryKey());
        assertNotNull(code);
    }

    private String storedWrapper(final String account) {
        return (String) entityManager.createNativeQuery("SELECT recovery_key FROM eds_members WHERE name_lower = ?").setParameter(1, account).getSingleResult();
    }

    private Object storedIssued(final String account) {
        return entityManager.createNativeQuery("SELECT recovery_issued FROM eds_members WHERE name_lower = ?").setParameter(1, account).getSingleResult();
    }

    private void sqlUpdate(final String statement, final Object... parameters) {
        entityManager.flush();
        final jakarta.persistence.Query query = entityManager.createNativeQuery(statement);
        for (int i = 0; i < parameters.length; i++) {
            query.setParameter(i + 1, parameters[i]);
        }
        assertEquals(1, query.executeUpdate(), statement);
        entityManager.clear();
    }

    @Test
    void testAnotherMasterKeyOpensNoWrapper() {
        final byte[] code = issue(MEMBER_1, null).getRecoveryKey();
        MasterKey.getInstance().install(deriveTestKey(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8)), 1);

        assertRefused(recoverWith(MEMBER_1, code, FORGOTTEN_NEW));
    }

    @Test
    void testALockedStoneAndAStoneWhichIsNotReadyAnswerAsForEveryOtherRequest() {
        final byte[] code = issue(MEMBER_1, null).getRecoveryKey();

        entityManager.flush();
        MasterKey.getInstance().lock();
        final ProcessMemberResponse locked = recoverWith(MEMBER_1, code.clone(), FORGOTTEN_NEW);
        assertEquals(ReturnCode.CRYPTO_ERROR.getCode(), locked.getReturnCode(), locked.getReturnMessage());
        final ProcessMemberResponse lockedUnknown = recoverWith("nobody", code.clone(), FORGOTTEN_NEW);
        assertEquals(locked.getReturnCode(), lockedUnknown.getReturnCode());
        assertEquals(locked.getReturnMessage(), lockedUnknown.getReturnMessage());
        installTestMasterKey();

        settings.set(StandardSetting.IS_READY, "false");
        final ProcessMemberResponse notReady = recoverWith(MEMBER_1, code.clone(), FORGOTTEN_NEW);
        assertEquals(ReturnCode.DATABASE_ERROR.getCode(), notReady.getReturnCode(), notReady.getReturnMessage());
        settings.set(StandardSetting.IS_READY, "true");

        // Nothing was burned meanwhile.
        assertTrue(recoverWith(MEMBER_1, code, FORGOTTEN_NEW).isOk());
    }

    // =========================================================================
    // When the code is made
    // =========================================================================

    @Test
    void testAnAdministratorNeverSeesTheCodeOfAnAccountHeMadeAndMayNotMakeOne() {
        final ProcessMemberRequest create = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        create.setAction(Action.CREATE);
        create.setNewAccountName(MADE_BY_ADMIN);
        create.setNewCredential(credentialOf(MADE_BY_ADMIN));
        final ProcessMemberResponse created = prepareManagementBean().processMember(create);
        assertTrue(created.isOk(), created.getReturnMessage());
        assertNull(created.getRecoveryKey(), "The administrator who made the account never sees a code");
        assertNull(dao.findMemberByName(MADE_BY_ADMIN).getRecoveryKey());

        // The administrator knows the passphrase and tries to make the code himself, and to recover with a made-up code.
        final ProcessMemberRequest issueByAdministrator = prepareRequest(ProcessMemberRequest.class, MADE_BY_ADMIN);
        issueByAdministrator.setAction(Action.RECOVER);
        assertEquals(ReturnCode.PASSPHRASE_CHANGE_REQUIRED.getCode(), prepareManagementBean().processMember(issueByAdministrator).getReturnCode());
        final ProcessMemberRequest rekey = prepareRequest(ProcessMemberRequest.class, MADE_BY_ADMIN);
        rekey.setAction(Action.REKEY);
        assertEquals(ReturnCode.PASSPHRASE_CHANGE_REQUIRED.getCode(), prepareManagementBean().processMember(rekey).getReturnCode());
        assertRefused(recoverWith(MADE_BY_ADMIN, RecoveryKeys.newCode(), FORGOTTEN_NEW));
        assertNull(dao.findMemberByName(MADE_BY_ADMIN).getRecoveryKey());

        // The Member chooses their own passphrase: only now is the code made, and only the Member gets it.
        final ProcessMemberRequest choose = prepareRequest(ProcessMemberRequest.class, MADE_BY_ADMIN);
        choose.setAction(Action.UPDATE);
        choose.setNewCredential(credentialOf(OWN_CHOICE));
        final ProcessMemberResponse chosen = prepareManagementBean().processMember(choose);
        assertTrue(chosen.isOk(), chosen.getReturnMessage());
        assertNotNull(chosen.getRecoveryKey());
        assertNotNull(dao.findMemberByName(MADE_BY_ADMIN).getRecoveryKey());
        // The administrator's passphrase opens nothing now, and the code recovers the account.
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), loginWith(MADE_BY_ADMIN, passphraseOf(MADE_BY_ADMIN)).getReturnCode());
        assertTrue(recoverWith(MADE_BY_ADMIN, chosen.getRecoveryKey(), FORGOTTEN_NEW).isOk());
        // A later change of the passphrase replaces the code the recovery gave.
        final ProcessMemberRequest change = prepareRequest(ProcessMemberRequest.class, MADE_BY_ADMIN);
        change.setCredential(Crypto.stringToBytes(FORGOTTEN_NEW));
        change.setAction(Action.UPDATE);
        change.setNewCredential(credentialOf("another choice again"));
        final ProcessMemberResponse changed = prepareManagementBean().processMember(change);
        assertTrue(changed.isOk(), changed.getReturnMessage());
        assertEquals(Constants.RECOVERY_KEY_BYTES, changed.getRecoveryKey().length);
    }

    @Test
    void testACodeTakenAtTheFirstChoiceEndsWhenTheMemberChangesThePassphrase() {
        final ProcessMemberRequest create = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        create.setAction(Action.CREATE);
        create.setNewAccountName(MADE_BY_ADMIN);
        create.setNewCredential(credentialOf(MADE_BY_ADMIN));
        assertTrue(prepareManagementBean().processMember(create).isOk());

        // The administrator makes the first choice himself, keeps the code, and hands the passphrase on.
        final ProcessMemberRequest takenOver = prepareRequest(ProcessMemberRequest.class, MADE_BY_ADMIN);
        takenOver.setAction(Action.UPDATE);
        takenOver.setNewCredential(credentialOf("chosen by the administrator"));
        final byte[] kept = prepareManagementBean().processMember(takenOver).getRecoveryKey();
        assertNotNull(kept);

        // The Member changes the passphrase which was handed to them.
        final ProcessMemberRequest change = prepareRequest(ProcessMemberRequest.class, MADE_BY_ADMIN);
        change.setCredential(credentialOf("chosen by the administrator"));
        change.setAction(Action.UPDATE);
        change.setNewCredential(credentialOf(OWN_CHOICE));
        final ProcessMemberResponse changed = prepareManagementBean().processMember(change);
        assertTrue(changed.isOk(), changed.getReturnMessage());
        final byte[] own = changed.getRecoveryKey();
        assertEquals(Constants.RECOVERY_KEY_BYTES, own.length);
        assertFalse(java.util.Arrays.equals(kept, own));

        // The code the administrator kept opens nothing, and the Member's own does.
        assertRefused(recoverWith(MADE_BY_ADMIN, kept, FORGOTTEN_NEW));
        assertTrue(loginWith(MADE_BY_ADMIN, passphraseOf(OWN_CHOICE)).isOk());
        assertTrue(recoverWith(MADE_BY_ADMIN, own, FORGOTTEN_NEW).isOk());
    }

    @Test
    void testAChangeWithTheCodesOffEndsTheCodeAndAnAccountWithoutOneGetsNone() {
        final byte[] code = issue(MEMBER_1, null).getRecoveryKey();
        settings.set(StandardSetting.RECOVERY_ENABLED, "false");
        final ProcessMemberRequest change = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        change.setAction(Action.UPDATE);
        change.setNewCredential(Crypto.stringToBytes(FORGOTTEN_NEW));
        final ProcessMemberResponse changed = prepareManagementBean().processMember(change);
        assertTrue(changed.isOk(), changed.getReturnMessage());
        assertNull(changed.getRecoveryKey());
        // The code before doesn't stay dormant: it works no more when the codes are on again.
        settings.set(StandardSetting.RECOVERY_ENABLED, "true");
        entityManager.flush();
        entityManager.clear();
        assertNull(dao.findMemberByName(MEMBER_1).getRecoveryKey());
        assertRefused(recoverWith(MEMBER_1, code, passphraseOf("after the change")));

        // A Member who removed the code gets none at a change.
        assertTrue(issue(MEMBER_2, RecoveryAction.REMOVE).isOk());
        final ProcessMemberRequest other = prepareRequest(ProcessMemberRequest.class, MEMBER_2);
        other.setAction(Action.UPDATE);
        other.setNewCredential(Crypto.stringToBytes(FORGOTTEN_NEW));
        final ProcessMemberResponse otherChanged = prepareManagementBean().processMember(other);
        assertTrue(otherChanged.isOk(), otherChanged.getReturnMessage());
        assertNull(otherChanged.getRecoveryKey());
        entityManager.flush();
        entityManager.clear();
        assertNull(dao.findMemberByName(MEMBER_2).getRecoveryKey());
    }

    @Test
    void testTheAcceptingMemberGetsTheCodeOfAnInvitationAndTheInviterNone() {
        final ProcessMemberRequest invite = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        invite.setAction(Action.INVITE);
        invite.setNewAccountName("invited");
        final ProcessMemberResponse invited = prepareManagementBean().processMember(invite);
        assertTrue(invited.isOk(), invited.getReturnMessage());
        assertNull(invited.getRecoveryKey());

        final ProcessMemberRequest accept = new ProcessMemberRequest();
        accept.setAction(Action.UPDATE);
        accept.setCredentialType(CredentialType.INVITATION);
        accept.setAccountName("invited");
        accept.setCredential(invited.getInvitation());
        accept.setNewCredential(credentialOf("invited"));
        final ProcessMemberResponse accepted = prepareManagementBean().processMember(accept);

        assertTrue(accepted.isOk(), accepted.getReturnMessage());
        assertEquals(Constants.RECOVERY_KEY_BYTES, accepted.getRecoveryKey().length);
        assertTrue(hasCode("invited"));
        assertTrue(recoverWith("invited", accepted.getRecoveryKey(), FORGOTTEN_NEW).isOk());
    }

    @Test
    void testTheFirstClaimGetsItsCodeAtTheFirstLogin() {
        for (final MemberEntity member : dao.findAllAscending(MemberEntity.class, "id")) {
            dao.delete(member);
        }
        deleteCircles(entityManager);
        assertEquals(0L, dao.countMembers());

        final ProcessMemberResponse claimed = prepareManagementBean().processMember(memberRequest("claimer", Action.LOGIN));

        assertTrue(claimed.isOk(), claimed.getReturnMessage());
        assertEquals(Constants.RECOVERY_KEY_BYTES, claimed.getRecoveryKey().length);
        assertTrue(hasCode("claimer"));
        // The next login makes none.
        assertNull(prepareManagementBean().processMember(memberRequest("claimer", Action.LOGIN)).getRecoveryKey());
        assertTrue(recoverWith("claimer", claimed.getRecoveryKey(), FORGOTTEN_NEW).isOk());
    }

    @Test
    void testAClaimWithTheMasterKeyRequestGetsTheCodeToo() {
        for (final MemberEntity member : dao.findAllAscending(MemberEntity.class, "id")) {
            dao.delete(member);
        }
        deleteCircles(entityManager);
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, "claimer");
        request.setSecret(bytes(TEST_MASTERKEY_SECRET));

        final MasterKeyResponse response = prepareManagementBean().masterKey(request);

        assertTrue(response.isOk(), response.getReturnMessage());
        assertEquals(Constants.RECOVERY_KEY_BYTES, response.getRecoveryKey().length);
        assertTrue(hasCode("claimer"));
    }

    @Test
    void testTheStoneWhichHasTheCodesOffMakesNoneAndAcceptsNone() {
        final byte[] code = issue(MEMBER_1, null).getRecoveryKey();
        settings.set(StandardSetting.RECOVERY_ENABLED, "false");

        // Not for an accepted invitation.
        final ProcessMemberRequest invite = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        invite.setAction(Action.INVITE);
        invite.setNewAccountName("invited");
        final ProcessMemberResponse invited = prepareManagementBean().processMember(invite);
        final ProcessMemberRequest accept = new ProcessMemberRequest();
        accept.setAction(Action.UPDATE);
        accept.setCredentialType(CredentialType.INVITATION);
        accept.setAccountName("invited");
        accept.setCredential(invited.getInvitation());
        accept.setNewCredential(credentialOf("invited"));
        final ProcessMemberResponse accepted = prepareManagementBean().processMember(accept);
        assertTrue(accepted.isOk(), accepted.getReturnMessage());
        assertNull(accepted.getRecoveryKey());
        assertFalse(hasCode("invited"));
        // Not on request, and none which exists is accepted, whether the name is right or not.
        final ProcessMemberResponse refusedIssue = issue(MEMBER_2, null);
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), refusedIssue.getReturnCode(), refusedIssue.getReturnMessage());
        assertRefused(recoverWith(MEMBER_1, code.clone(), FORGOTTEN_NEW));
        // Removing a code is still possible, and a Member who removed it need not wait for the switch.
        assertTrue(issue(MEMBER_2, RecoveryAction.REMOVE).isOk());

        // The code which was made before is dormant: it works again when the stone has the codes on.
        settings.set(StandardSetting.RECOVERY_ENABLED, "true");
        assertTrue(recoverWith(MEMBER_1, code, FORGOTTEN_NEW).isOk());
    }

    @Test
    void testTheSettingTakesTrueOrFalseOnly() {
        for (final String value : new String[] { "yes", "TRUE", "1", "off" }) {
            final SettingRequest request = prepareRequest(SettingRequest.class, Constants.ADMIN_ACCOUNT);
            request.setSettings(Map.of(StandardSetting.RECOVERY_ENABLED.getKey(), value));
            final var response = prepareManagementBean().settings(request);
            assertEquals(ReturnCode.SETTING_WARNING.getCode(), response.getReturnCode(), value);
        }
        final SettingRequest off = prepareRequest(SettingRequest.class, Constants.ADMIN_ACCOUNT);
        off.setSettings(Map.of(StandardSetting.RECOVERY_ENABLED.getKey(), "false"));
        assertTrue(prepareManagementBean().settings(off).isOk());
        assertFalse(settings.hasRecovery());
    }

    // =========================================================================
    // The keys
    // =========================================================================

    @Test
    void testAPassphraseChangeKeepsTheKeysAndTheCircleSecretsAndReplacesTheCode() {
        final byte[] code = issue(MEMBER_1, null).getRecoveryKey();
        final String publicKey = dao.findMemberByName(MEMBER_1).getPublicKey();
        final String wrapper = dao.findMemberByName(MEMBER_1).getRecoveryKey();
        final List<String> wrapped = circleKeysOf(MEMBER_1);

        final ProcessMemberRequest change = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        change.setAction(Action.UPDATE);
        change.setNewCredential(Crypto.stringToBytes(FORGOTTEN_NEW));
        final ProcessMemberResponse changed = prepareManagementBean().processMember(change);

        assertTrue(changed.isOk(), changed.getReturnMessage());
        final byte[] replaced = changed.getRecoveryKey();
        assertEquals(Constants.RECOVERY_KEY_BYTES, replaced.length);
        entityManager.flush();
        entityManager.clear();
        final MemberEntity after = dao.findMemberByName(MEMBER_1);
        assertEquals(publicKey, after.getPublicKey());
        assertNotEquals(wrapper, after.getRecoveryKey());
        assertEquals(wrapped, circleKeysOf(MEMBER_1));
        assertTrue(works(MEMBER_1, FORGOTTEN_NEW));
        assertFalse(works(MEMBER_1, passphraseOf(MEMBER_1)));
        // The code made before the change is ended; the new one recovers the account.
        assertRefused(recoverWith(MEMBER_1, code, passphraseOf("after the change and the recovery")));
        assertTrue(recoverWith(MEMBER_1, replaced, passphraseOf("after the change and the recovery")).isOk());
        assertTrue(works(MEMBER_1, passphraseOf("after the change and the recovery")));
    }

    @Test
    void testASessionMadeAgainstTheOldSaltIsNotOpenedAfterAPassphraseChange() {
        assertOldSaltSessionRefused(false);
    }

    @Test
    void testASessionMadeAgainstTheOldSaltIsNotOpenedWhenAnEarlierSessionOfTheMemberExists() {
        assertOldSaltSessionRefused(true);
    }

    private void assertOldSaltSessionRefused(final boolean withEarlierSession) {
        if (withEarlierSession) {
            // The Member has a Session which expires before the one of the test, as one left by anything else would.
            assertTrue(login(MEMBER_1).isOk());
        }
        final List<Long> before = dao.findSessions(dao.findMemberByName(MEMBER_1)).stream().map(SessionEntity::getId).toList();
        final byte[] session = login(MEMBER_1).getSession();
        // The Session of this login, whatever other Sessions the Member has (the list is ordered by expiry, not by login).
        final SessionEntity old = dao.findSessions(dao.findMemberByName(MEMBER_1)).stream()
                .filter(found -> !before.contains(found.getId())).findFirst().orElseThrow();
        final String checksum = old.getChecksum();
        final String crypto = old.getCrypto();
        final var expire = old.getExpire();
        assertTrue(worksBySession(session));

        final ProcessMemberRequest change = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        change.setAction(Action.UPDATE);
        change.setNewCredential(Crypto.stringToBytes(FORGOTTEN_NEW));
        assertTrue(prepareManagementBean().processMember(change).isOk());
        assertFalse(worksBySession(session));

        // The row of the Session, put back by a login which was overtaken by the change: it exists, and opens nothing.
        final SessionEntity again = new SessionEntity();
        again.setMember(dao.findMemberByName(MEMBER_1));
        again.setChecksum(checksum);
        again.setCrypto(crypto);
        again.setExpire(expire);
        save(again);
        entityManager.flush();
        assertEquals(1, dao.findSessions(dao.findMemberByName(MEMBER_1)).size());
        final ProcessDataResponse refused = prepareShareBean().processData(addBySession(session));
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), refused.getReturnCode());
        assertEquals("Cannot authenticate the Account from the given Session.", refused.getReturnMessage());
    }

    @Test
    void testRotatingTheKeysGivesNewKeysWrapsTheCirclesAnewAndMakesANewCode() {
        final byte[] code = issue(MEMBER_1, null).getRecoveryKey();
        final String publicKey = dao.findMemberByName(MEMBER_1).getPublicKey();
        final List<String> wrapped = circleKeysOf(MEMBER_1);
        final byte[] session = login(MEMBER_1).getSession();

        final ProcessMemberRequest rekey = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        rekey.setAction(Action.REKEY);
        final ProcessMemberResponse rotated = prepareManagementBean().processMember(rekey);

        assertTrue(rotated.isOk(), rotated.getReturnMessage());
        assertEquals(Constants.RECOVERY_KEY_BYTES, rotated.getRecoveryKey().length);
        entityManager.flush();
        entityManager.clear();
        assertNotEquals(publicKey, dao.findMemberByName(MEMBER_1).getPublicKey());
        final List<String> after = circleKeysOf(MEMBER_1);
        assertEquals(wrapped.size(), after.size());
        for (int i = 0; i < after.size(); i++) {
            assertNotEquals(wrapped.get(i), after.get(i));
        }
        // The same passphrase opens the Circles by the new keys; the Sessions ended; the old code is dead, the new one works.
        assertTrue(works(MEMBER_1, passphraseOf(MEMBER_1)));
        assertFalse(worksBySession(session));
        assertRefused(recoverWith(MEMBER_1, code, FORGOTTEN_NEW));
        assertTrue(recoverWith(MEMBER_1, rotated.getRecoveryKey(), FORGOTTEN_NEW).isOk());
        assertTrue(works(MEMBER_1, FORGOTTEN_NEW));
    }

    @Test
    void testRotatingTheKeysWithANewPassphraseAndRefusingAWeakOne() {
        final ProcessMemberRequest weak = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        weak.setAction(Action.REKEY);
        weak.setNewCredential(Crypto.stringToBytes(WEAK));
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), prepareManagementBean().processMember(weak).getReturnCode());
        assertTrue(works(MEMBER_1, passphraseOf(MEMBER_1)));

        final ProcessMemberRequest rekey = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        rekey.setAction(Action.REKEY);
        rekey.setNewCredential(Crypto.stringToBytes(FORGOTTEN_NEW));
        assertTrue(prepareManagementBean().processMember(rekey).isOk());
        assertTrue(works(MEMBER_1, FORGOTTEN_NEW));
        assertFalse(works(MEMBER_1, passphraseOf(MEMBER_1)));
    }

    @Test
    void testInvalidatingTheAccountEndsTheCodeForGood() {
        final byte[] code = issue(MEMBER_1, null).getRecoveryKey();
        // An account which is the last Administrator of a Circle is not invalidated: another one is made first.
        makeAdministratorOf(CIRCLE_1_ID, MEMBER_2_ID);
        final ProcessMemberRequest invalidate = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        invalidate.setAction(Action.INVALIDATE);
        final ProcessMemberResponse invalidated = prepareManagementBean().processMember(invalidate);
        assertTrue(invalidated.isOk(), invalidated.getReturnMessage());

        entityManager.flush();
        entityManager.clear();
        assertNull(dao.findMemberByName(MEMBER_1).getRecoveryKey());
        assertNull(dao.findMemberByName(MEMBER_1).getRecoveryIssued());
        // An invalidated account can't be brought back by a code which survived.
        assertRefused(recoverWith(MEMBER_1, code, FORGOTTEN_NEW));
    }

    @Test
    void testDeletingTheAccountTakesTheCodeWithIt() {
        final byte[] code = issue(MEMBER_5, null).getRecoveryKey();
        final ProcessMemberRequest delete = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        delete.setAction(Action.DELETE);
        delete.setMemberId(MEMBER_5_ID);
        final ProcessMemberResponse deleted = prepareManagementBean().processMember(delete);
        assertTrue(deleted.isOk(), deleted.getReturnMessage());

        assertNull(dao.findMemberByName(MEMBER_5));
        assertRefused(recoverWith(MEMBER_5, code, FORGOTTEN_NEW));
    }

    // =========================================================================
    // The Stone Administrator and the MasterKey request
    // =========================================================================

    @Test
    void testTheStoneAdministratorRecoversWithTheCodeInTheMasterKeyRequestOnAnUnlockedStone() {
        final byte[] code = issue(Constants.ADMIN_ACCOUNT, null).getRecoveryKey();

        final MasterKeyResponse response = masterKeyWithCode(Constants.ADMIN_ACCOUNT, code, FORGOTTEN_NEW);

        assertTrue(response.isOk(), response.getReturnMessage());
        assertEquals(Constants.RECOVERY_KEY_BYTES, response.getRecoveryKey().length);
        assertTrue(MasterKey.getInstance().isUnlocked());
        assertTrue(loginWith(Constants.ADMIN_ACCOUNT, FORGOTTEN_NEW).isOk());
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), loginWith(Constants.ADMIN_ACCOUNT, passphraseOf(Constants.ADMIN_ACCOUNT)).getReturnCode());
        // The code is burned.
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), masterKeyWithCode(Constants.ADMIN_ACCOUNT, code, FORGOTTEN_NEW).getReturnCode());
    }

    @Test
    void testTheStoneAdministratorWhoForgotThePassphraseUnlocksARestartedStoneWithTheCode() {
        final byte[] code = issue(Constants.ADMIN_ACCOUNT, null).getRecoveryKey();
        entityManager.flush();
        MasterKey.getInstance().lock();

        final MasterKeyResponse response = masterKeyWithCode(Constants.ADMIN_ACCOUNT, code, FORGOTTEN_NEW);

        assertTrue(response.isOk(), response.getReturnMessage());
        assertTrue(MasterKey.getInstance().isUnlocked());
        assertNotNull(response.getRecoveryKey());
        assertTrue(loginWith(Constants.ADMIN_ACCOUNT, FORGOTTEN_NEW).isOk());
    }

    @Test
    void testTheMasterKeyRequestRefusesAWrongCodeAnotherNameAndAWeakPassphraseAndStaysLocked() {
        final byte[] code = issue(Constants.ADMIN_ACCOUNT, null).getRecoveryKey();
        issue(MEMBER_1, null);
        entityManager.flush();
        MasterKey.getInstance().lock();

        final Set<String> answers = new HashSet<>();
        final MasterKeyResponse wrong = masterKeyWithCode(Constants.ADMIN_ACCOUNT, RecoveryKeys.newCode(), FORGOTTEN_NEW);
        answers.add(wrong.getReturnCode() + "|" + wrong.getReturnMessage());
        final MasterKeyResponse otherName = masterKeyWithCode(MEMBER_1, code.clone(), FORGOTTEN_NEW);
        answers.add(otherName.getReturnCode() + "|" + otherName.getReturnMessage());
        final MasterKeyResponse unknown = masterKeyWithCode("nobody", code.clone(), FORGOTTEN_NEW);
        answers.add(unknown.getReturnCode() + "|" + unknown.getReturnMessage());
        assertEquals(Set.of(ReturnCode.AUTHENTICATION_WARNING.getCode() + "|" + INVALID), answers);
        assertFalse(MasterKey.getInstance().isUnlocked());

        final MasterKeyResponse weak = masterKeyWithCode(Constants.ADMIN_ACCOUNT, code.clone(), WEAK);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), weak.getReturnCode(), weak.getReturnMessage());
        assertFalse(MasterKey.getInstance().isUnlocked());

        // A secret which is not the MasterKey burns nothing either.
        final MasterKeyRequest otherSecret = masterKeyRequest(Constants.ADMIN_ACCOUNT, code.clone(), FORGOTTEN_NEW);
        otherSecret.setSecret(bytes(NEW_MASTERKEY_SECRET));
        assertFalse(prepareManagementBean().masterKey(otherSecret).isOk());
        assertFalse(MasterKey.getInstance().isUnlocked());

        assertTrue(masterKeyWithCode(Constants.ADMIN_ACCOUNT, code, FORGOTTEN_NEW).isOk());
    }

    @Test
    void testTheMasterKeyRequestWithTheCodeIsRefusedOnAStoneWithoutAccountsAndWithTheCodesOff() {
        final byte[] code = issue(Constants.ADMIN_ACCOUNT, null).getRecoveryKey();
        settings.set(StandardSetting.RECOVERY_ENABLED, "false");
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), masterKeyWithCode(Constants.ADMIN_ACCOUNT, code.clone(), FORGOTTEN_NEW).getReturnCode());
        settings.set(StandardSetting.RECOVERY_ENABLED, "true");

        for (final MemberEntity member : dao.findAllAscending(MemberEntity.class, "id")) {
            dao.delete(member);
        }
        deleteCircles(entityManager);
        final MasterKeyResponse claim = masterKeyWithCode("claimer", code, FORGOTTEN_NEW);
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), claim.getReturnCode(), claim.getReturnMessage());
        assertEquals(0L, dao.countMembers());
    }

    // =========================================================================
    // Internal Helper Methods
    // =========================================================================

    private ProcessMemberResponse issue(final String account, final RecoveryAction action) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.RECOVER);
        request.setRecovery(action);

        return prepareManagementBean().processMember(request);
    }

    private ProcessMemberResponse login(final String account) {
        return loginWith(account, passphraseOf(account));
    }

    private ProcessMemberResponse loginWith(final String account, final String passphrase) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setCredential(Crypto.stringToBytes(passphrase));
        request.setAction(Action.LOGIN);

        return prepareManagementBean().processMember(request);
    }

    private static ProcessMemberRequest memberRequest(final String account, final Action action) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(action);

        return request;
    }

    private static ProcessMemberRequest recoveryRequest(final String account, final byte[] code, final String newPassphrase) {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAction(Action.UPDATE);
        request.setCredentialType(CredentialType.RECOVERY);
        request.setAccountName(account);
        request.setCredential(code);
        request.setNewCredential(Crypto.stringToBytes(newPassphrase));

        return request;
    }

    private ProcessMemberResponse recoverWith(final String account, final byte[] code, final String newPassphrase) {
        return prepareManagementBean().processMember(recoveryRequest(account, code, newPassphrase));
    }

    private MasterKeyRequest masterKeyRequest(final String account, final byte[] code, final String newPassphrase) {
        final MasterKeyRequest request = new MasterKeyRequest();
        request.setAccountName(account);
        request.setCredentialType(CredentialType.RECOVERY);
        request.setCredential(code);
        request.setNewCredential(Crypto.stringToBytes(newPassphrase));
        request.setSecret(bytes(TEST_MASTERKEY_SECRET));

        return request;
    }

    private MasterKeyResponse masterKeyWithCode(final String account, final byte[] code, final String newPassphrase) {
        return prepareManagementBean().masterKey(masterKeyRequest(account, code, newPassphrase));
    }

    private static byte[] bytes(final String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private boolean hasCode(final String account) {
        final FetchMemberRequest request = prepareRequest(FetchMemberRequest.class, account);
        request.setMemberId(dao.findMemberByName(account).getExternalId());

        return Boolean.TRUE.equals(prepareManagementBean().fetchMembers(request).getMembers().getFirst().getHasRecoveryKey());
    }

    /** The Circle Secrets of a Member, as they are stored, in the order of the rows. */
    private List<String> circleKeysOf(final String account) {
        final MemberEntity member = dao.findMemberByName(account);
        final List<String> keys = new ArrayList<>();
        for (final TrusteeEntity trustee : dao.findTrusteesByMember(member, EnumSet.allOf(TrustLevel.class))) {
            keys.add(trustee.getCircleKey());
        }
        keys.sort(String::compareTo);

        return keys;
    }

    private ProcessDataRequest add(final String account, final String passphrase, final String circleId) {
        final ProcessDataRequest request = prepareAddDataRequest(account, circleId, "recovery " + UUID.randomUUID(), 10);
        request.setCredential(Crypto.stringToBytes(passphrase));

        return request;
    }

    private ProcessDataRequest addBySession(final byte[] session) {
        final ProcessDataRequest request = prepareSessionRequest(ProcessDataRequest.class, session);
        request.setAction(Action.ADD);
        request.setCircleId(CIRCLE_1_ID);
        request.setDataName("by session " + UUID.randomUUID());
        request.setTypeName(Constants.DATA_TYPENAME);
        request.setData(generateData(10));

        return request;
    }

    /** Whether the passphrase opens the account to the Circle Secret of a Circle of the Member (adding a Data Object needs it). */
    private boolean works(final String account, final String passphrase) {
        return prepareShareBean().processData(add(account, passphrase, CIRCLE_1_ID)).isOk();
    }

    private boolean worksBySession(final byte[] session) {
        return prepareShareBean().processData(addBySession(session)).isOk();
    }

    private static void assertRefused(final ProcessMemberResponse response) {
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals(INVALID, response.getReturnMessage());
        assertNull(response.getRecoveryKey());
        assertNull(response.getSession());
    }
}
