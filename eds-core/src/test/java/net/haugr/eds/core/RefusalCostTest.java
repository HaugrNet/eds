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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.requests.Authentication;
import net.haugr.eds.api.requests.MasterKeyRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.AuthenticateResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.managers.AbstractManager;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.setup.DatabaseSetup;
import net.haugr.eds.core.setup.Seals;
import org.junit.jupiter.api.Test;

/**
 * <p>A refused passphrase takes the same PBKDF2 work whatever the name is: the highest count in use. The tests
 * assert the sum of the iterations the thread derived with, not a time. An account keeps the count it was made with,
 * so a population with several counts is made by changing the passphrase of an account under a raised setting.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class RefusalCostTest extends DatabaseSetup {

    private static final String WRONG = "not the passphrase of anyone";

    private Settings settingOf(final int iterations) {
        final Settings mySettings = newSettings();
        mySettings.set(StandardSetting.PBE_ITERATIONS.getKey(), Integer.toString(iterations));
        mySettings.set(StandardSetting.AUTH_DELAY_BASE_MILLIS, "0");
        return mySettings;
    }

    private int stored() {
        return dao.findMemberByName(MEMBER_1).getPbeIterations();
    }

    /** The account gets a new passphrase under the given setting, so it keeps that count. */
    private void changeUnder(final int iterations, final String account) {
        final ProcessMemberRequest update = prepareRequest(ProcessMemberRequest.class, account);
        update.setAction(Action.UPDATE);
        update.setNewCredential(Crypto.stringToBytes("a fresh and long enough passphrase " + UUID.randomUUID()));
        assertTrue(prepareManagementBean(settingOf(iterations)).processMember(update).isOk());
        assertEquals(iterations, dao.findMemberByName(account).getPbeIterations());
    }

    private long refused(final ManagementBean bean, final String name, final boolean right) {
        final Authentication request = prepareRequest(Authentication.class, name);
        if (!right) {
            request.setCredential(credentialOf(WRONG));
        }
        Crypto.takePasswordIterationsOfThisThread();
        final AuthenticateResponse response = bean.authenticated(request);
        final long sum = Crypto.takePasswordIterationsOfThisThread();
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals(AbstractManager.WRONG_CREDENTIALS, response.getReturnMessage());
        assertFalse(entityManager.getTransaction().getRollbackOnly(), "A refusal must not doom the transaction.");
        return sum;
    }

    private long refused(final ManagementBean bean, final String name) {
        return refused(bean, name, false);
    }

    private static String nobody() {
        return "nobody " + UUID.randomUUID();
    }

    private long masterKeyRefused(final ManagementBean bean, final String name) {
        final MasterKeyRequest request = prepareRequest(MasterKeyRequest.class, name);
        request.setCredential(Crypto.stringToBytes(WRONG));
        request.setSecret(Crypto.stringToBytes(NEW_MASTERKEY_SECRET));
        Crypto.takePasswordIterationsOfThisThread();
        assertFalse(bean.masterKey(request).isOk());
        return Crypto.takePasswordIterationsOfThisThread();
    }

    private void tamper(final String statement, final Object... parameters) {
        final jakarta.persistence.Query query = entityManager.createNativeQuery(statement);
        for (int i = 0; i < parameters.length; i++) {
            query.setParameter(i + 1, parameters[i]);
        }
        assertTrue(query.executeUpdate() > 0, statement);
        entityManager.clear();
    }

    private ProcessMemberRequest invite(final String name) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        request.setAction(Action.INVITE);
        request.setNewAccountName(name);
        request.setCircleId(CIRCLE_1_ID);
        request.setTrustLevel(TrustLevel.READ);
        return request;
    }

    // 1: red on the base
    @Test
    void testAWrongPassphraseOfTheAccountBelowTheHighestCountSumsToTheHighest() {
        final int low = stored();
        changeUnder(low * 8, MEMBER_2);

        assertEquals(low * 8L, refused(prepareManagementBean(), MEMBER_1));
    }

    // 2: guard, passes on the base
    @Test
    void testAnUnknownNameSumsToTheHighestCount() {
        final int low = stored();
        changeUnder(low * 8, MEMBER_2);

        assertEquals(low * 8L, refused(prepareManagementBean(), nobody()));
    }

    // 3: red on the base
    @Test
    void testALockedAccountBelowTheHighestCountIsRefusedAtTheHighestCount() {
        final int low = stored();
        changeUnder(low * 8, MEMBER_2);
        final Settings locking = settingOf(low);
        locking.set(StandardSetting.AUTH_MAX_FAILED_ATTEMPTS.getKey(), "3");
        locking.set(StandardSetting.AUTH_FAILED_WINDOW_MINUTES.getKey(), "15");
        locking.set(StandardSetting.AUTH_LOCKOUT_MINUTES.getKey(), "15");
        final ManagementBean bean = prepareManagementBean(locking);
        for (int i = 0; i < 3; i++) {
            refused(bean, MEMBER_1);
        }

        assertEquals(low * 8L, refused(bean, MEMBER_1, true), "The right passphrase of the locked account.");
    }

    // 4: red on the base
    @Test
    void testAPendingInvitationCountsForTheHighestCount() {
        final int c0 = stored();
        final int c1 = c0 * 8;
        final ProcessMemberResponse invited = prepareManagementBean(settingOf(c1)).processMember(invite("pending guest"));
        assertTrue(invited.isOk(), invited.getReturnMessage());
        assertEquals(c1, dao.findMemberByName("pending guest").getPbeIterations());
        final ManagementBean bean = prepareManagementBean(settingOf(c1));

        assertEquals(c1, refused(bean, "pending guest"));
        assertEquals(c1, refused(bean, nobody()));
        assertEquals(c1, refused(bean, MEMBER_1));
    }

    // 4b: red on the base
    @Test
    void testALoweredSettingLeavesTheHighestCountAtThePendingInvitationUntilItIsSwept() {
        final int c0 = stored();
        final int c1 = c0 * 8;
        assertTrue(prepareManagementBean(settingOf(c1)).processMember(invite("pending guest")).isOk());
        final ManagementBean lowered = prepareManagementBean(settingOf(c0));

        assertEquals(c1, refused(lowered, "pending guest"));
        assertEquals(c1, refused(lowered, nobody()));
        assertEquals(c1, refused(lowered, MEMBER_1));

        // Expired, not yet swept: the row still counts.
        entityManager.createQuery("update MemberEntity m set m.invitationExpire = :expired where m.name = 'pending guest'")
                .setParameter("expired", Utilities.newDate().minusMinutes(1)).executeUpdate();
        Seals.resealAll(entityManager);
        assertEquals(c1, refused(lowered, nobody()));
        assertEquals(c1, refused(lowered, MEMBER_1));

        // The sweep which SanityManager.clearExpiredInvitations makes.
        assertEquals(1, entityManager.createNamedQuery("member.removeExpiredInvitations")
                .setParameter("now", Utilities.newDate()).executeUpdate());
        entityManager.clear();
        assertEquals(c0, refused(lowered, nobody()));
        assertEquals(c0, refused(lowered, MEMBER_1));
        assertEquals(c0, refused(lowered, "pending guest"));
    }

    // 5: red on the base (the Stone Administrator's name); the other name is a guard
    @Test
    void testTheMasterKeyRequestOfTheStoneAdministratorBelowTheHighestCountSumsToTheHighest() {
        final int low = stored();
        changeUnder(low * 8, MEMBER_2);
        final ManagementBean bean = prepareManagementBean();

        assertEquals(low * 8L, masterKeyRefused(bean, Constants.ADMIN_ACCOUNT));
        assertEquals(low * 8L, masterKeyRefused(bean, MEMBER_1));
    }

    // 6: red on the base for the two lower accounts
    @Test
    void testThreeCountsEveryRefusalSumsToTheHighest() {
        final int c1 = stored();
        final int c2 = c1 * 2;
        final int c3 = c1 * 4;
        changeUnder(c2, MEMBER_2);
        changeUnder(c3, MEMBER_3);
        final ManagementBean bean = prepareManagementBean();

        assertEquals(c3, refused(bean, MEMBER_1));
        assertEquals(c3, refused(bean, MEMBER_2));
        assertEquals(c3, refused(bean, MEMBER_3));
        assertEquals(c3, refused(bean, nobody()));
        // For the account at c1 two derivations: its own count and the rest.
        final long before = Crypto.passwordKeyDerivations();
        refused(bean, MEMBER_1);
        assertEquals(2L, Crypto.passwordKeyDerivations() - before);
    }

    // 7: guards, pass on the base
    @Test
    void testARightLoginBelowTheHighestCountIsNotPadded() {
        final int low = stored();
        changeUnder(low * 8, MEMBER_2);
        final ManagementBean bean = prepareManagementBean();

        Crypto.takePasswordIterationsOfThisThread();
        assertTrue(bean.authenticated(prepareRequest(Authentication.class, MEMBER_1)).isOk());
        assertEquals(low, Crypto.takePasswordIterationsOfThisThread());
    }

    // 7: guard, passes on the base
    @Test
    void testWithOneCountARefusalOfAKnownAndOfAnUnknownNameIsOneDerivation() {
        final int low = stored();
        final ManagementBean bean = prepareManagementBean();

        final long before = Crypto.passwordKeyDerivations();
        assertEquals(low, refused(bean, MEMBER_1));
        assertEquals(1L, Crypto.passwordKeyDerivations() - before);
        assertEquals(low, refused(bean, nobody()));
        assertEquals(2L, Crypto.passwordKeyDerivations() - before);
    }

    // 8: red on the base
    @Test
    void testATamperedRowIsNoSourceOfTheHighestCountOnThePadPathToo() {
        final int c1 = stored();
        changeUnder(c1 * 2, MEMBER_3);
        changeUnder(c1 * 8, MEMBER_2);
        // The costliest account has its count raised with SQL: it fails its seal.
        tamper("UPDATE eds_members SET pbe_iterations = 50000 WHERE name_lower = ?", MEMBER_2);
        final ManagementBean bean = prepareManagementBean();

        assertEquals(c1 * 2L, refused(bean, MEMBER_1));
        assertEquals(c1 * 2L, refused(bean, nobody()));
    }

    // 8: guard, passes on the base (no verified row: the pad is skipped)
    @Test
    void testWithNoVerifiedRowTheRefusalOfAKnownNameIsAnsweredWithoutAPad() {
        tamper("UPDATE eds_members SET pbe_iterations = 50000");
        final ManagementBean bean = prepareManagementBean(settingOf(2048));

        assertEquals(2048L, refused(bean, MEMBER_1));
        assertEquals(2048L, refused(bean, nobody()));
    }
}
