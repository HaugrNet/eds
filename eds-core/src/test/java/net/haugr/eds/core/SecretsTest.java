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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.dtos.Trustee;
import net.haugr.eds.api.dtos.TrusteeSecret;
import net.haugr.eds.api.requests.FetchCircleRequest;
import net.haugr.eds.api.requests.FetchMemberRequest;
import net.haugr.eds.api.requests.FetchTrusteeRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.FetchMemberResponse;
import net.haugr.eds.api.responses.FetchTrusteeResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.responses.ProcessTrusteeResponse;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.model.entities.InvitationEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * <p>The values a stone keeps for clients which encrypt themselves
 * (E2E.md): the secret of a Member in a Circle, and the Member's vault. EDS
 * doesn't look into either; these tests are about who writes and reads
 * them, and when they go.</p>
 *
 * <p>In the test data, member1 administers circle1, member2 may write in
 * it, member3 may read, and member4 and member5 aren't in it.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SecretsTest extends DatabaseSetup {

    private static final String PASSPHRASE = "a fresh passphrase for the guest, 2026 edition!";
    private static final String SECRET_1 = "wrapped-for-member1:AAAA";
    private static final String SECRET_2 = "wrapped-for-member2:BBBB";
    private static final String SECRET_3 = "wrapped-for-member3:CCCC";

    // =========================================================================
    // The secret of a Member in a Circle
    // =========================================================================

    @Test
    void testCreatorGetsTheirSecretWithTheCircle() {
        final ManagementBean bean = prepareManagementBean();
        final ProcessCircleRequest create = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        create.setAction(Action.CREATE);
        create.setCircleName("a chamber");
        create.setChamber(true);
        create.setCircleKey(chamber(1));
        create.setSecret(SECRET_1);
        final ProcessCircleResponse created = bean.processCircle(create);
        assertTrue(created.isOk(), created.getReturnMessage());

        assertEquals(SECRET_1, secretOf(bean, MEMBER_1, created.getCircleId(), MEMBER_1_ID));
    }

    @Test
    void testEveryTrusteeSetsTheirOwnSecretAlsoWithRead() {
        final ManagementBean bean = prepareManagementBean();

        assertTrue(bean.processTrustee(secretRequest(MEMBER_3, CIRCLE_1_ID, MEMBER_3_ID, SECRET_3)).isOk());

        assertEquals(SECRET_3, secretOf(bean, MEMBER_3, CIRCLE_1_ID, MEMBER_3_ID));
        // Their trust level is what it was.
        assertEquals(TrustLevel.READ, trustee(MEMBER_3, CIRCLE_1_ID).getTrustLevel());
    }

    @Test
    void testOnlyAdministratorsSetTheSecretOfAnother() {
        final ManagementBean bean = prepareManagementBean();

        // member2 may write in circle1, which isn't enough.
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), bean.processTrustee(secretRequest(MEMBER_2, CIRCLE_1_ID, MEMBER_3_ID, SECRET_3)).getReturnCode());
        assertNull(trustee(MEMBER_3, CIRCLE_1_ID).getExternalKey());
        // member4 isn't in circle1 at all.
        assertFalse(bean.processTrustee(secretRequest(MEMBER_4, CIRCLE_1_ID, MEMBER_3_ID, SECRET_3)).isOk());
        assertNull(trustee(MEMBER_3, CIRCLE_1_ID).getExternalKey());
        // The Stone Administrator isn't either, and has no key to seal with.
        assertFalse(bean.processTrustee(secretRequest(Constants.ADMIN_ACCOUNT, CIRCLE_1_ID, MEMBER_3_ID, SECRET_3)).isOk());
        assertNull(trustee(MEMBER_3, CIRCLE_1_ID).getExternalKey());

        // member1 administers circle1.
        assertTrue(bean.processTrustee(secretRequest(MEMBER_1, CIRCLE_1_ID, MEMBER_3_ID, SECRET_3)).isOk());
        assertEquals(SECRET_3, secretOf(bean, MEMBER_3, CIRCLE_1_ID, MEMBER_3_ID));
    }

    @Test
    void testSecretIsReadByItsMemberAndTheAdministratorsOnly() {
        final ManagementBean bean = prepareManagementBean();
        assertTrue(bean.processTrustee(secretRequest(MEMBER_1, CIRCLE_1_ID, MEMBER_2_ID, SECRET_2)).isOk());
        assertTrue(bean.processTrustee(secretRequest(MEMBER_1, CIRCLE_1_ID, MEMBER_3_ID, SECRET_3)).isOk());

        // The administrator reads all of the Circle.
        assertEquals(SECRET_2, secretOf(bean, MEMBER_1, CIRCLE_1_ID, MEMBER_2_ID));
        assertEquals(SECRET_3, secretOf(bean, MEMBER_1, CIRCLE_1_ID, MEMBER_3_ID));
        // The others read their own, and not each other's.
        assertEquals(SECRET_2, secretOf(bean, MEMBER_2, CIRCLE_1_ID, MEMBER_2_ID));
        assertNull(secretOf(bean, MEMBER_2, CIRCLE_1_ID, MEMBER_3_ID));
        assertNull(secretOf(bean, MEMBER_3, CIRCLE_1_ID, MEMBER_2_ID));
        // The Stone Administrator sees the Trustees, without their secrets.
        assertNull(secretOf(bean, Constants.ADMIN_ACCOUNT, CIRCLE_1_ID, MEMBER_2_ID));
    }

    /**
     * The own row of the requester decides who sees a secret, never the row which is asked for: also when that is the
     * row of an administrator.
     */
    @Test
    void testTheRowOfAnotherMemberGivesTheSecretToAnAdministratorOfTheCircleOnly() {
        final ManagementBean bean = prepareManagementBean();
        assertTrue(bean.processTrustee(secretsRequest(MEMBER_1, CIRCLE_1_ID,
                new TrusteeSecret(MEMBER_1_ID, SECRET_1), new TrusteeSecret(MEMBER_2_ID, SECRET_2))).isOk());

        assertEquals(SECRET_2, secretOfTheRow(bean, MEMBER_1, CIRCLE_1_ID, MEMBER_2_ID));
        assertNull(secretOfTheRow(bean, MEMBER_2, CIRCLE_1_ID, MEMBER_1_ID));
        assertNull(secretOfTheRow(bean, Constants.ADMIN_ACCOUNT, CIRCLE_1_ID, MEMBER_1_ID));
    }

    @Test
    void testSecretIsSealedInTheDatabase() {
        final ManagementBean bean = prepareManagementBean();
        assertTrue(bean.processTrustee(secretRequest(MEMBER_1, CIRCLE_1_ID, MEMBER_2_ID, SECRET_2)).isOk());

        final byte[] stored = trustee(MEMBER_2, CIRCLE_1_ID).getExternalKey();
        assertNotNull(stored);
        assertFalse(new String(stored, StandardCharsets.ISO_8859_1).contains(SECRET_2));
    }

    @Test
    void testEmptySecretRemovesIt() {
        final ManagementBean bean = prepareManagementBean();
        assertTrue(bean.processTrustee(secretRequest(MEMBER_2, CIRCLE_1_ID, MEMBER_2_ID, SECRET_2)).isOk());

        assertTrue(bean.processTrustee(secretRequest(MEMBER_2, CIRCLE_1_ID, MEMBER_2_ID, "")).isOk());

        assertNull(trustee(MEMBER_2, CIRCLE_1_ID).getExternalKey());
        assertNull(secretOf(bean, MEMBER_2, CIRCLE_1_ID, MEMBER_2_ID));
    }

    @Test
    void testSecretWithTrustLevelAndWithNewTrustee() {
        final ManagementBean bean = prepareManagementBean();

        // Altering the trust level and the secret together.
        final ProcessTrusteeRequest alter = secretRequest(MEMBER_1, CIRCLE_1_ID, MEMBER_3_ID, SECRET_3);
        alter.setTrustLevel(TrustLevel.WRITE);
        assertTrue(bean.processTrustee(alter).isOk());
        assertEquals(TrustLevel.WRITE, trustee(MEMBER_3, CIRCLE_1_ID).getTrustLevel());
        assertEquals(SECRET_3, secretOf(bean, MEMBER_3, CIRCLE_1_ID, MEMBER_3_ID));

        // A new Trustee comes with their secret.
        final ProcessTrusteeRequest add = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        add.setAction(Action.ADD);
        add.setCircleId(CIRCLE_1_ID);
        add.setMemberId(MEMBER_5_ID);
        add.setTrustLevel(TrustLevel.READ);
        add.setSecret("wrapped-for-member5");
        assertTrue(bean.processTrustee(add).isOk());
        assertEquals("wrapped-for-member5", secretOf(bean, MEMBER_5, CIRCLE_1_ID, MEMBER_5_ID));
    }

    @Test
    void testSecretGoesWithTheTrustee() {
        final ManagementBean bean = prepareManagementBean();
        assertTrue(bean.processTrustee(secretRequest(MEMBER_3, CIRCLE_1_ID, MEMBER_3_ID, SECRET_3)).isOk());

        final ProcessTrusteeRequest remove = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        remove.setAction(Action.REMOVE);
        remove.setCircleId(CIRCLE_1_ID);
        remove.setMemberId(MEMBER_3_ID);
        assertTrue(bean.processTrustee(remove).isOk());

        assertTrue(entityManager.createQuery("select t from TrusteeEntity t where t.member.name = :name and t.circle.externalId = :circle", TrusteeEntity.class)
                .setParameter("name", MEMBER_3).setParameter("circle", CIRCLE_1_ID).getResultList().isEmpty());
    }

    // =========================================================================
    // Setting several secrets at once
    // =========================================================================

    @Test
    void testSetSecretsSetsAllAndTheCircleKey() {
        final ManagementBean bean = prepareManagementBean();
        final String id = chamberOfMember1(bean, "all secrets");
        final ProcessTrusteeRequest request = secretsRequest(MEMBER_1, id,
                new TrusteeSecret(MEMBER_1_ID, SECRET_1), new TrusteeSecret(MEMBER_2_ID, SECRET_2), new TrusteeSecret(MEMBER_3_ID, SECRET_3));
        request.setCircleKey(chamber(2));

        final ProcessTrusteeResponse response = bean.processTrustee(request);

        assertTrue(response.isOk(), response.getReturnMessage());
        assertEquals(SECRET_1, secretOf(bean, MEMBER_1, id, MEMBER_1_ID));
        assertEquals(SECRET_2, secretOf(bean, MEMBER_2, id, MEMBER_2_ID));
        assertEquals(SECRET_3, secretOf(bean, MEMBER_3, id, MEMBER_3_ID));
        final FetchCircleRequest fetch = prepareRequest(FetchCircleRequest.class, MEMBER_3);
        fetch.setCircleId(id);
        assertEquals(chamber(2), bean.fetchCircles(fetch).getCircles().getFirst().getCircleKey());
    }

    /**
     * A client which acts on a key version it read long ago (a second
     * administrator's tab) must not set secrets, or change the key, over a
     * newer one. The request names the version it stands on; the stone
     * sets nothing if the chamber is at another.
     */
    @Test
    void testSecretsAreSetOnlyForTheKeyVersionTheRequestStandsOn() {
        final ManagementBean bean = prepareManagementBean();
        // A new chamber is at version 1 from its creation; its first secret follows, standing on it.
        final String id = chamberOfMember1(bean, "versions");
        final ProcessTrusteeRequest first = secretsRequest(MEMBER_1, id, new TrusteeSecret(MEMBER_1_ID, SECRET_1));
        first.setKeyVersion(1);
        final ProcessTrusteeResponse firstResponse = bean.processTrustee(first);
        assertTrue(firstResponse.isOk(), firstResponse.getReturnMessage());

        // Another administrator changed the key to version 2.
        final ProcessTrusteeRequest change = secretsRequest(MEMBER_1, id, new TrusteeSecret(MEMBER_1_ID, SECRET_2));
        change.setCircleKey(chamber(2));
        change.setKeyVersion(1);
        assertTrue(bean.processTrustee(change).isOk());

        // A stale client, still at version 1, repairs a Member with the old key: refused, nothing set.
        final ProcessTrusteeResponse refused = bean.processTrustee(repair(id, 1));
        assertEquals(ReturnCode.PRECONDITION_FAILED.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        assertNull(secretOf(bean, MEMBER_3, id, MEMBER_3_ID));

        // And a stale key change to the version it thinks is next (2 again): refused, version 2 stays what it was.
        final ProcessTrusteeRequest stale = secretsRequest(MEMBER_1, id, new TrusteeSecret(MEMBER_1_ID, "from the stale one"));
        stale.setCircleKey(chamber(2));
        stale.setKeyVersion(1);
        assertEquals(ReturnCode.PRECONDITION_FAILED.getCode(), bean.processTrustee(stale).getReturnCode());
        assertEquals(SECRET_2, secretOf(bean, MEMBER_1, id, MEMBER_1_ID));

        // The same client, which read again, repairs for version 2, and a key never goes down.
        assertTrue(bean.processTrustee(repair(id, 2)).isOk());
        final ProcessTrusteeRequest down = secretsRequest(MEMBER_1, id, new TrusteeSecret(MEMBER_1_ID, SECRET_1));
        down.setCircleKey(chamber(1));
        down.setKeyVersion(2);
        assertEquals(ReturnCode.PRECONDITION_FAILED.getCode(), bean.processTrustee(down).getReturnCode());
    }

    /**
     * The key is changed right after a Trustee was removed, while the Circle
     * Secret is due to be rotated, as Rune does it: the stored key must be
     * read with the Circle as it is then, or the check fails on a key which
     * the rotation encrypted anew.
     */
    @Test
    void testTheKeyVersionIsCheckedWhileTheCircleSecretIsDueToBeRotated() {
        final ManagementBean bean = prepareManagementBean();
        final String id = chamberOfMember1(bean, "due to be rotated");
        final ProcessTrusteeRequest first = secretsRequest(MEMBER_1, id, new TrusteeSecret(MEMBER_1_ID, SECRET_1));
        first.setKeyVersion(1);
        assertTrue(bean.processTrustee(first).isOk());

        final ProcessTrusteeRequest remove = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        remove.setAction(Action.REMOVE);
        remove.setCircleId(id);
        remove.setMemberId(MEMBER_3_ID);
        assertTrue(bean.processTrustee(remove).isOk());

        final ProcessTrusteeRequest change = secretsRequest(MEMBER_1, id, new TrusteeSecret(MEMBER_1_ID, SECRET_2));
        change.setCircleKey(chamber(2));
        change.setKeyVersion(1);
        final ProcessTrusteeResponse response = bean.processTrustee(change);
        assertTrue(response.isOk(), response.getReturnMessage());
        final ProcessTrusteeRequest again = secretsRequest(MEMBER_1, id, new TrusteeSecret(MEMBER_2_ID, SECRET_3));
        again.setKeyVersion(2);
        assertTrue(bean.processTrustee(again).isOk());
    }

    /** Without a version in the request the shared value is checked just the same: the stored version or the next. */
    @Test
    void testSecretsWithoutAKeyVersionAreCheckedAgainstTheStoredKeyToo() {
        final ManagementBean bean = prepareManagementBean();
        final String id = chamberOfMember1(bean, "no version");
        final ProcessTrusteeRequest tooFar = secretsRequest(MEMBER_1, id, new TrusteeSecret(MEMBER_1_ID, SECRET_1));
        tooFar.setCircleKey(chamber(5));
        assertEquals(ReturnCode.PRECONDITION_FAILED.getCode(), bean.processTrustee(tooFar).getReturnCode());
        // A request is used once: its credential is overwritten when it has been used.
        final ProcessTrusteeRequest next = secretsRequest(MEMBER_1, id, new TrusteeSecret(MEMBER_1_ID, SECRET_1));
        next.setCircleKey(chamber(2));
        assertTrue(bean.processTrustee(next).isOk());
        final ProcessTrusteeRequest down = secretsRequest(MEMBER_1, id, new TrusteeSecret(MEMBER_1_ID, SECRET_1));
        down.setCircleKey(chamber(1));
        assertEquals(ReturnCode.PRECONDITION_FAILED.getCode(), bean.processTrustee(down).getReturnCode());
    }

    /**
     * The shared value of a chamber is the convention's JSON; one nested too deeply for the parser (a plain
     * RuntimeException at 1000 levels) is no value of the convention, so it is refused as any text which is not JSON,
     * not read as a 500.
     */
    @Test
    void testAKeyNestedTooDeeplyIsNotOfTheConvention() {
        final ManagementBean bean = prepareManagementBean();
        final String id = chamberOfMember1(bean, "nested too deeply");
        final String deepValue = "{\"\":".repeat(1001);
        final ProcessTrusteeRequest deep = secretsRequest(MEMBER_1, id, new TrusteeSecret(MEMBER_1_ID, SECRET_1));
        deep.setCircleKey(deepValue);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), bean.processTrustee(deep).getReturnCode());

        // Also on a request which names a version, and at the creation.
        final ProcessTrusteeRequest again = secretsRequest(MEMBER_1, id, new TrusteeSecret(MEMBER_1_ID, SECRET_1));
        again.setCircleKey(deepValue);
        again.setKeyVersion(1);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), bean.processTrustee(again).getReturnCode());
        assertNull(secretOf(bean, MEMBER_1, id, MEMBER_1_ID));
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), bean.processCircle(chamberRequest("deep chamber", deepValue)).getReturnCode());
    }

    /** So is one with a number the parser can't take. */
    @Test
    void testAKeyWithANumberOutOfRangeIsNotOfTheConvention() {
        final ManagementBean bean = prepareManagementBean();
        for (final String value : JsonFactoriesTest.numbersOutOfRange()) {
            assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), bean.processCircle(chamberRequest("chamber of numbers", value)).getReturnCode());
        }
    }

    private static ProcessTrusteeRequest repair(final String circleId, final int keyVersion) {
        final ProcessTrusteeRequest repair = secretsRequest(MEMBER_1, circleId, new TrusteeSecret(MEMBER_3_ID, SECRET_3));
        repair.setKeyVersion(keyVersion);
        return repair;
    }

    private static String chamber(final int version) {
        return "{\"e2e\":1,\"version\":" + version + "}";
    }

    @Test
    void testSetSecretsIsAllOrNothing() {
        final ManagementBean bean = prepareManagementBean();
        assertTrue(bean.processTrustee(secretRequest(MEMBER_1, CIRCLE_1_ID, MEMBER_2_ID, "the old secret")).isOk());

        // member4 isn't a Trustee of circle1.
        final ProcessTrusteeRequest request = secretsRequest(MEMBER_1, CIRCLE_1_ID,
                new TrusteeSecret(MEMBER_2_ID, SECRET_2), new TrusteeSecret(MEMBER_4_ID, "for nobody"), new TrusteeSecret(MEMBER_3_ID, SECRET_3));
        request.setCircleKey("never stored");
        final ProcessTrusteeResponse response = bean.processTrustee(request);

        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("the old secret", secretOf(bean, MEMBER_2, CIRCLE_1_ID, MEMBER_2_ID));
        assertNull(secretOf(bean, MEMBER_3, CIRCLE_1_ID, MEMBER_3_ID));
    }

    @Test
    void testSetSecretsNeedsAnAdministrator() {
        final ManagementBean bean = prepareManagementBean();

        final ProcessTrusteeResponse response = bean.processTrustee(secretsRequest(MEMBER_2, CIRCLE_1_ID, new TrusteeSecret(MEMBER_2_ID, SECRET_2)));

        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), response.getReturnCode());
        assertNull(trustee(MEMBER_2, CIRCLE_1_ID).getExternalKey());
    }

    @Test
    void testSetSecretsLeavesTheOthersAndRemovesWithAnEmptyOne() {
        final ManagementBean bean = prepareManagementBean();
        assertTrue(bean.processTrustee(secretsRequest(MEMBER_1, CIRCLE_1_ID, new TrusteeSecret(MEMBER_2_ID, SECRET_2), new TrusteeSecret(MEMBER_3_ID, SECRET_3))).isOk());

        assertTrue(bean.processTrustee(secretsRequest(MEMBER_1, CIRCLE_1_ID, new TrusteeSecret(MEMBER_3_ID, ""))).isOk());

        assertEquals(SECRET_2, secretOf(bean, MEMBER_2, CIRCLE_1_ID, MEMBER_2_ID));
        assertNull(trustee(MEMBER_3, CIRCLE_1_ID).getExternalKey());
    }

    @Test
    void testSetSecretsNeedsSomethingToSet() {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        request.setAction(Action.SECRETS);
        request.setCircleId(CIRCLE_1_ID);

        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), prepareManagementBean().processTrustee(request).getReturnCode());
    }

    // =========================================================================
    // Secrets and invitations
    // =========================================================================

    @Test
    void testSecretWaitsWithTheInvitationAndIsCarriedOver() {
        final ManagementBean bean = prepareManagementBean();
        final ProcessMemberRequest invite = invite(MEMBER_1, "chamber guest", CIRCLE_1_ID);
        invite.setSecret("wrapped-under-the-invite-secret");
        final ProcessMemberResponse invited = bean.processMember(invite);
        assertTrue(invited.isOk(), invited.getReturnMessage());

        // It waits, sealed, with the invitation.
        final List<InvitationEntity> grants = entityManager.createQuery("select i from InvitationEntity i where i.member.name = 'chamber guest'", InvitationEntity.class).getResultList();
        assertEquals(1, grants.size());
        assertNotNull(grants.getFirst().getExternalKey());
        assertFalse(new String(grants.getFirst().getExternalKey(), StandardCharsets.ISO_8859_1).contains("wrapped-under"));

        // Accepting needs nobody else, and brings the vault along.
        final ProcessMemberRequest accept = accept("chamber guest", invited.getInvitation());
        accept.setPublicKey("the-guests-public-key");
        accept.setVault("the guest's wrapped private key");
        assertTrue(bean.processMember(accept).isOk());

        final FetchTrusteeRequest fetch = new FetchTrusteeRequest();
        fetch.setAccountName("chamber guest");
        fetch.setCredential(PASSPHRASE.getBytes(StandardCharsets.UTF_8));
        fetch.setCircleId(CIRCLE_1_ID);
        fetch.setMemberId(invited.getMemberId());
        final FetchTrusteeResponse fetched = bean.fetchTrustees(fetch);
        assertTrue(fetched.isOk(), fetched.getReturnMessage());
        assertEquals("wrapped-under-the-invite-secret", fetched.getTrustees().getFirst().getSecret());
        assertEquals("the-guests-public-key", fetched.getTrustees().getFirst().getPublicKey());
        assertTrue(entityManager.createQuery("select i from InvitationEntity i where i.member.name = 'chamber guest'", InvitationEntity.class).getResultList().isEmpty());

        // The guest then replaces it with one wrapped to their own key.
        final ProcessTrusteeRequest own = new ProcessTrusteeRequest();
        own.setAccountName("chamber guest");
        own.setCredential(PASSPHRASE.getBytes(StandardCharsets.UTF_8));
        own.setAction(Action.ALTER);
        own.setCircleId(CIRCLE_1_ID);
        own.setMemberId(invited.getMemberId());
        own.setSecret("wrapped-to-my-own-key");
        assertTrue(bean.processTrustee(own).isOk());
        assertEquals("wrapped-to-my-own-key", secretOf(bean, MEMBER_1, CIRCLE_1_ID, invited.getMemberId()));

        final FetchMemberRequest self = new FetchMemberRequest();
        self.setAccountName("chamber guest");
        self.setCredential(PASSPHRASE.getBytes(StandardCharsets.UTF_8));
        self.setMemberId(invited.getMemberId());
        assertEquals("the guest's wrapped private key", bean.fetchMembers(self).getMembers().getFirst().getVault());
    }

    @Test
    void testExistingAccountGetsTheSecretAtOnce() {
        final ManagementBean bean = prepareManagementBean();
        // member5 isn't in circle1 yet.
        final ProcessMemberRequest invite = invite(MEMBER_1, MEMBER_5, CIRCLE_1_ID);
        invite.setSecret("wrapped-to-member5");

        assertTrue(bean.processMember(invite).isOk());

        assertEquals("wrapped-to-member5", secretOf(bean, MEMBER_5, CIRCLE_1_ID, MEMBER_5_ID));
    }

    @Test
    void testSecretOfAnInvitationNeedsACircle() {
        final ProcessMemberRequest invite = invite(Constants.ADMIN_ACCOUNT, "no chamber", null);
        invite.setSecret("for no Circle");

        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), prepareManagementBean().processMember(invite).getReturnCode());
    }

    // =========================================================================
    // Secrets outlive passphrases and MasterKeys
    // =========================================================================

    @Test
    void testSecretIsReadAfterANewPassphrase() {
        final ManagementBean bean = prepareManagementBean();
        assertTrue(bean.processTrustee(secretRequest(MEMBER_2, CIRCLE_1_ID, MEMBER_2_ID, SECRET_2)).isOk());

        final ProcessMemberRequest update = prepareRequest(ProcessMemberRequest.class, MEMBER_2);
        update.setAction(Action.UPDATE);
        update.setNewCredential(Crypto.stringToBytes(NEW_PASSPHRASE));
        assertTrue(bean.processMember(update).isOk());

        final FetchTrusteeRequest fetch = new FetchTrusteeRequest();
        fetch.setAccountName(MEMBER_2);
        fetch.setCredential(Crypto.stringToBytes(NEW_PASSPHRASE));
        fetch.setCircleId(CIRCLE_1_ID);
        fetch.setMemberId(MEMBER_2_ID);
        assertEquals(SECRET_2, bean.fetchTrustees(fetch).getTrustees().getFirst().getSecret());
        // And by the administrator, whose passphrase didn't change.
        assertEquals(SECRET_2, secretOf(bean, MEMBER_1, CIRCLE_1_ID, MEMBER_2_ID));
    }

    // =========================================================================
    // The Member's vault
    // =========================================================================

    @Test
    void testVaultIsTheMembersAlone() {
        final ManagementBean bean = prepareManagementBean();
        assertTrue(bean.processMember(vaultRequest(MEMBER_1, "my wrapped private key")).isOk());

        assertEquals("my wrapped private key", vaultOf(bean, MEMBER_1, MEMBER_1_ID));
        // Neither another Member nor the Stone Administrator gets it.
        assertNull(vaultOf(bean, MEMBER_2, MEMBER_1_ID));
        assertNull(vaultOf(bean, Constants.ADMIN_ACCOUNT, MEMBER_1_ID));
        final FetchMemberResponse all = bean.fetchMembers(prepareRequest(FetchMemberRequest.class, Constants.ADMIN_ACCOUNT));
        assertTrue(all.getMembers().stream().allMatch(member -> member.getVault() == null));
    }

    @Test
    void testVaultStaysUntilAnEmptyOneRemovesIt() {
        final ManagementBean bean = prepareManagementBean();
        assertTrue(bean.processMember(vaultRequest(MEMBER_1, "my wrapped private key")).isOk());

        // An update without a vault leaves it.
        final ProcessMemberRequest other = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
        other.setAction(Action.UPDATE);
        other.setPublicKey("a-public-key");
        assertTrue(bean.processMember(other).isOk());
        assertEquals("my wrapped private key", vaultOf(bean, MEMBER_1, MEMBER_1_ID));

        assertTrue(bean.processMember(vaultRequest(MEMBER_1, "")).isOk());
        assertNull(vaultOf(bean, MEMBER_1, MEMBER_1_ID));
    }

    @Test
    void testVaultAndSecretHaveALimit() {
        final ManagementBean bean = prepareManagementBean();
        final String tooLong = "x".repeat(Constants.MAX_VAULT_LENGTH + 1);
        final String justRight = "x".repeat(Constants.MAX_VAULT_LENGTH);

        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), bean.processMember(vaultRequest(MEMBER_1, tooLong)).getReturnCode());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), bean.processTrustee(secretRequest(MEMBER_1, CIRCLE_1_ID, MEMBER_1_ID, tooLong)).getReturnCode());

        assertTrue(bean.processMember(vaultRequest(MEMBER_1, justRight)).isOk());
        assertTrue(bean.processTrustee(secretRequest(MEMBER_1, CIRCLE_1_ID, MEMBER_1_ID, justRight)).isOk());
        assertEquals(justRight, vaultOf(bean, MEMBER_1, MEMBER_1_ID));
        assertEquals(justRight, secretOf(bean, MEMBER_1, CIRCLE_1_ID, MEMBER_1_ID));
    }

    /**
     * The public key of a Member and the key of a Circle are bounded as the
     * secret and the vault are, at 32 KiB, as they are returned with every
     * list of Members and Circles.
     */
    @Test
    void testPublicKeyAndCircleKeyHaveALimit() {
        final ManagementBean bean = prepareManagementBean();
        final String tooLong = "x".repeat(Constants.MAX_PUBLIC_KEY_LENGTH + 1);
        final String justRight = "x".repeat(Constants.MAX_PUBLIC_KEY_LENGTH);
        assertEquals(32768, Constants.MAX_PUBLIC_KEY_LENGTH);
        assertEquals(32768, Constants.MAX_CIRCLE_KEY_LENGTH);

        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), bean.processMember(publicKeyRequest(MEMBER_1, tooLong)).getReturnCode());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), bean.processCircle(circleKeyRequest(MEMBER_1, Action.CREATE, null, tooLong)).getReturnCode());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), bean.processCircle(circleKeyRequest(MEMBER_1, Action.UPDATE, CIRCLE_1_ID, tooLong)).getReturnCode());
        final ProcessTrusteeRequest secrets = secretsRequest(MEMBER_1, CIRCLE_1_ID, new TrusteeSecret(MEMBER_1_ID, SECRET_1));
        secrets.setCircleKey(tooLong);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), bean.processTrustee(secrets).getReturnCode());

        assertTrue(bean.processMember(publicKeyRequest(MEMBER_1, justRight)).isOk());
        // The longest shared value: of the convention (a pad makes up the length), as a chamber has no other.
        final String prefix = "{\"e2e\":1,\"version\":1,\"pad\":\"";
        final String longest = prefix + "x".repeat(Constants.MAX_CIRCLE_KEY_LENGTH - prefix.length() - 2) + "\"}";
        assertEquals(Constants.MAX_CIRCLE_KEY_LENGTH, longest.length());
        final ProcessCircleResponse created = bean.processCircle(chamberRequest("the longest value", longest));
        assertTrue(created.isOk(), created.getReturnMessage());
        final ProcessTrusteeRequest ok = secretsRequest(MEMBER_1, created.getCircleId(), new TrusteeSecret(MEMBER_1_ID, SECRET_1));
        ok.setCircleKey(longest);
        assertTrue(bean.processTrustee(ok).isOk());
    }

    // =========================================================================
    // Internal helper methods
    // =========================================================================

    private static ProcessCircleRequest chamberRequest(final String name, final String sharedValue) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        request.setAction(Action.CREATE);
        request.setCircleName(name);
        request.setChamber(true);
        request.setCircleKey(sharedValue);
        return request;
    }

    /** A chamber of member1 at version 1, in which member2 may write and member3 may read, as in circle1. */
    private String chamberOfMember1(final ManagementBean bean, final String name) {
        final ProcessCircleResponse created = bean.processCircle(chamberRequest(name, chamber(1)));
        assertTrue(created.isOk(), created.getReturnMessage());
        for (final String[] other : new String[][] { { MEMBER_2_ID, "WRITE" }, { MEMBER_3_ID, "READ" } }) {
            final ProcessTrusteeRequest add = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
            add.setAction(Action.ADD);
            add.setCircleId(created.getCircleId());
            add.setMemberId(other[0]);
            add.setTrustLevel(TrustLevel.valueOf(other[1]));
            assertTrue(bean.processTrustee(add).isOk());
        }
        return created.getCircleId();
    }

    private static ProcessMemberRequest publicKeyRequest(final String account, final String publicKey) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.UPDATE);
        request.setPublicKey(publicKey);
        return request;
    }

    private static ProcessCircleRequest circleKeyRequest(final String account, final Action action, final String circleId, final String circleKey) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, account);
        request.setAction(action);
        if (action == Action.CREATE) {
            request.setCircleName("a circle with a key");
        } else {
            request.setCircleId(circleId);
        }
        request.setCircleKey(circleKey);
        return request;
    }

    private static ProcessTrusteeRequest secretRequest(final String account, final String circleId, final String memberId, final String secret) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, account);
        request.setAction(Action.ALTER);
        request.setCircleId(circleId);
        request.setMemberId(memberId);
        request.setSecret(secret);
        return request;
    }

    private static ProcessTrusteeRequest secretsRequest(final String account, final String circleId, final TrusteeSecret... secrets) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, account);
        request.setAction(Action.SECRETS);
        request.setCircleId(circleId);
        request.setSecrets(List.of(secrets));
        return request;
    }

    private static ProcessMemberRequest vaultRequest(final String account, final String vault) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.UPDATE);
        request.setVault(vault);
        return request;
    }

    private static ProcessMemberRequest invite(final String inviter, final String name, final String circleId) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, inviter);
        request.setAction(Action.INVITE);
        request.setNewAccountName(name);
        request.setCircleId(circleId);
        return request;
    }

    private static ProcessMemberRequest accept(final String name, final byte[] token) {
        final ProcessMemberRequest request = new ProcessMemberRequest();
        request.setAccountName(name);
        request.setAction(Action.UPDATE);
        request.setCredentialType(CredentialType.INVITATION);
        request.setCredential(token.clone());
        request.setNewCredential(PASSPHRASE.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    /** The secret of a Trustee, as the given account gets it. */
    private static String secretOf(final ManagementBean bean, final String account, final String circleId, final String memberId) {
        final FetchTrusteeRequest request = prepareRequest(FetchTrusteeRequest.class, account);
        request.setCircleId(circleId);
        final FetchTrusteeResponse response = bean.fetchTrustees(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        // The secret may be null, which a Stream can't carry.
        for (final Trustee trustee : response.getTrustees()) {
            if (memberId.equals(trustee.getMemberId())) {
                return trustee.getSecret();
            }
        }
        return null;
    }

    /** The secret as the fetch of one row, with the Circle and the Member, answers it. */
    private static String secretOfTheRow(final ManagementBean bean, final String account, final String circleId, final String memberId) {
        final FetchTrusteeRequest request = prepareRequest(FetchTrusteeRequest.class, account);
        request.setCircleId(circleId);
        request.setMemberId(memberId);
        final FetchTrusteeResponse response = bean.fetchTrustees(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        assertEquals(1, response.getTrustees().size());
        assertEquals(memberId, response.getTrustees().getFirst().getMemberId());
        return response.getTrustees().getFirst().getSecret();
    }

    private static String vaultOf(final ManagementBean bean, final String account, final String memberId) {
        final FetchMemberRequest request = prepareRequest(FetchMemberRequest.class, account);
        request.setMemberId(memberId);
        final FetchMemberResponse response = bean.fetchMembers(request);
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getMembers().getFirst().getVault();
    }

    private TrusteeEntity trustee(final String account, final String circleId) {
        entityManager.flush();
        entityManager.clear();
        return entityManager.createQuery("select t from TrusteeEntity t where t.member.name = :name and t.circle.externalId = :circle", TrusteeEntity.class)
                .setParameter("name", account).setParameter("circle", circleId).getSingleResult();
    }
}
