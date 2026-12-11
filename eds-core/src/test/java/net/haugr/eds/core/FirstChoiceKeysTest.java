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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.Savepoint;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.MemberKeyPair;
import net.haugr.eds.core.jce.RecoveryKeys;
import net.haugr.eds.core.jce.SecretEDSKey;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.hibernate.Session;
import org.junit.jupiter.api.Test;

/**
 * <p>The first passphrase of an account an administrator made is one the
 * administrator knew, and the operator may have a copy of the database from
 * before the Member chose their own. The key pair of the account is therefore
 * made again at the first choice (SECURITY.md, "A change of the passphrase
 * keeps the keys"), and what the Member joins afterwards is wrapped to keys
 * which nothing of before opens. The tests do what the operator does: they
 * take the stored keys of the account before the choice, open them with the
 * first passphrase, and try them on what is wrapped later.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class FirstChoiceKeysTest extends DatabaseSetup {

    private static final String NEW_MEMBER = "made by an administrator";
    private static final String OWN_PASSPHRASE = "the Member's own choice of a passphrase";
    private static final String ROW_OF_MEMBER = "select t from TrusteeEntity t where t.member.externalId = :member and t.circle.externalId = :circle";

    /** What a copy of the database holds of an account: the keys, as stored. */
    private record Stored(String externalId, KeyAlgorithm algorithm, KeyAlgorithm pbeAlgorithm, int iterations, String salt, String publicKey, String privateKey) {
        // A holder of the stored strings.
    }

    @Test
    void testTheCopyFromBeforeTheFirstChoiceOpensNothingTheMemberGetsAfterIt() {
        final ManagementBean bean = prepareManagementBean();
        final String memberId = createMember(bean);
        final Stored copy = copyOf(dao.findMemberByName(NEW_MEMBER));

        choose(bean, NEW_MEMBER, credentialOf(NEW_MEMBER), OWN_PASSPHRASE);
        final MemberEntity chosen = dao.findMemberByName(NEW_MEMBER);
        assertNotEquals(copy.publicKey(), chosen.getPublicKey());
        assertNotEquals(copy.privateKey(), chosen.getPrivateKey());

        // MEMBER_1, who administers the Circle, adds the Member after the choice.
        addTrustee(bean, memberId);
        final TrusteeEntity row = rowOf(memberId);
        final MemberKeyPair operators = keysOf(copy, passphraseOf(NEW_MEMBER));
        assertThrows(EDSException.class, () -> unwrap(row, operators));

        // The Member, with the passphrase of their own choice, reads the Circle.
        final SecretEDSKey secret = unwrap(row, keysOf(copyOf(chosen), OWN_PASSPHRASE));
        assertArrayEquals(unwrap(rowOf(MEMBER_1_ID), keysOf(copyOf(dao.findMemberByName(MEMBER_1)), passphraseOf(MEMBER_1))).getEncoded(), secret.getEncoded());
    }

    @Test
    void testTheCodeOfTheFirstChoiceOpensTheNewKeys() {
        settings.set(StandardSetting.RECOVERY_ENABLED, "true");
        final ManagementBean bean = prepareManagementBean();
        createMember(bean);
        final Stored copy = copyOf(dao.findMemberByName(NEW_MEMBER));

        final ProcessMemberResponse chosen = choose(bean, NEW_MEMBER, credentialOf(NEW_MEMBER), OWN_PASSPHRASE);
        assertNotNull(chosen.getRecoveryKey());
        final MemberEntity account = dao.findMemberByName(NEW_MEMBER);
        final MemberKeyPair opened = new RecoveryKeys(crypto).open(chosen.getRecoveryKey(), account.getExternalId(), account.getKeyAlgorithm(), account.getPublicKey(), account.getRecoveryKey());
        assertEquals(account.getPublicKey(), opened.getPublic().armored());
        assertNotEquals(copy.publicKey(), opened.getPublic().armored());
    }

    @Test
    void testARoomOfAnEarlierBuildIsWrappedToTheNewKeysAndStillReads() {
        // As an account of an earlier build: it has rows, and the flag is still set.
        final MemberEntity account = dao.findMemberByName(MEMBER_2);
        account.setMustChangePassphrase(true);
        save(account);
        final Stored copy = copyOf(account);
        final TrusteeEntity before = rowOf(MEMBER_2_ID);
        final byte[] secretBefore = unwrap(before, keysOf(copy, passphraseOf(MEMBER_2))).getEncoded();

        final ManagementBean bean = prepareManagementBean();
        final ProcessMemberRequest choose = request(MEMBER_2, credentialOf(MEMBER_2), OWN_PASSPHRASE);
        assertTrue(bean.processMember(choose).isOk());

        final TrusteeEntity row = rowOf(MEMBER_2_ID);
        final MemberKeyPair old = keysOf(copy, passphraseOf(MEMBER_2));
        assertThrows(EDSException.class, () -> unwrap(row, old));
        assertArrayEquals(secretBefore, unwrap(row, keysOf(copyOf(dao.findMemberByName(MEMBER_2)), OWN_PASSPHRASE)).getEncoded());
    }

    /**
     * A Circle whose Circle Secret is being rotated has a Trustee row with a previous key too (the retiring secret, wrapped to the
     * Member's keys): the first choice wraps it anew with the current one, or the Member can't read what the earlier secret sealed.
     * The choice also ends every Session of the account: the copy of the keys in a Session is bound to the first salt.
     */
    @Test
    void testARowWithAPreviousKeyIsWrappedAnewAndTheSessionsEnd() {
        final ManagementBean bean = prepareManagementBean();
        final ProcessMemberRequest login = prepareRequest(ProcessMemberRequest.class, MEMBER_2);
        login.setAction(Action.LOGIN);
        final ProcessMemberResponse session = bean.processMember(login);
        assertTrue(session.isOk(), session.getReturnMessage());
        assertEquals(1, sessionsOf(MEMBER_2));

        // As an account of an earlier build, with the flag still set, and a rotation under way: the previous columns
        // hold the retiring secret wrapped to the same keys (here the same secret and version, so the binding is the same).
        final MemberEntity account = dao.findMemberByName(MEMBER_2);
        account.setMustChangePassphrase(true);
        save(account);
        final TrusteeEntity before = rowOf(MEMBER_2_ID);
        before.setPreviousKey(before.getKey());
        before.setPreviousCircleKey(before.getCircleKey());
        save(before);
        entityManager.flush();
        final Stored copy = copyOf(account);
        final String wrappedBefore = before.getPreviousCircleKey();
        final byte[] secretBefore = unwrapPrevious(before, keysOf(copy, passphraseOf(MEMBER_2))).getEncoded();

        assertTrue(bean.processMember(request(MEMBER_2, credentialOf(MEMBER_2), OWN_PASSPHRASE)).isOk());

        final TrusteeEntity row = rowOf(MEMBER_2_ID);
        assertNotEquals(wrappedBefore, row.getPreviousCircleKey());
        final MemberKeyPair old = keysOf(copy, passphraseOf(MEMBER_2));
        assertThrows(EDSException.class, () -> unwrapPrevious(row, old));
        final MemberKeyPair own = keysOf(copyOf(dao.findMemberByName(MEMBER_2)), OWN_PASSPHRASE);
        assertArrayEquals(secretBefore, unwrapPrevious(row, own).getEncoded());
        assertArrayEquals(secretBefore, unwrap(row, own).getEncoded());
        assertEquals(0, sessionsOf(MEMBER_2));
    }

    @Test
    void testAFailureInTheMiddleLeavesTheOldKeysAndTheFlag() {
        final MemberEntity account = dao.findMemberByName(MEMBER_2);
        account.setMustChangePassphrase(true);
        save(account);
        // A row which does not open: the choice fails after the new keys were made.
        final TrusteeEntity broken = rowOf(MEMBER_2_ID);
        broken.setCircleKey("a wrapped secret which does not open");
        save(broken);
        entityManager.flush();
        final Stored copy = copyOf(account);
        final Savepoint start = entityManager.unwrap(Session.class).doReturningWork(Connection::setSavepoint);

        final ProcessMemberRequest choose = request(MEMBER_2, credentialOf(MEMBER_2), OWN_PASSPHRASE);
        assertFalse(prepareManagementBean().processMember(choose).isOk());

        // What the stone's transaction does with a failed request.
        entityManager.unwrap(Session.class).doWork(connection -> connection.rollback(start));
        entityManager.clear();
        final MemberEntity kept = dao.findMemberByName(MEMBER_2);
        assertEquals(copy.publicKey(), kept.getPublicKey());
        assertEquals(copy.privateKey(), kept.getPrivateKey());
        assertEquals(copy.salt(), kept.getSalt());
        assertTrue(kept.isMustChangePassphrase());
    }

    // =========================================================================
    // Internal Helper Methods
    // =========================================================================

    private String createMember(final ManagementBean bean) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, Constants.ADMIN_ACCOUNT);
        request.setAction(Action.CREATE);
        request.setNewAccountName(NEW_MEMBER);
        request.setNewCredential(credentialOf(NEW_MEMBER));
        final ProcessMemberResponse response = bean.processMember(request);
        assertTrue(response.isOk(), response.getReturnMessage());

        return response.getMemberId();
    }

    private static ProcessMemberRequest request(final String account, final byte[] credential, final String newPassphrase) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setCredential(credential);
        request.setAction(Action.UPDATE);
        request.setNewCredential(Crypto.stringToBytes(newPassphrase));

        return request;
    }

    private static ProcessMemberResponse choose(final ManagementBean bean, final String account, final byte[] credential, final String newPassphrase) {
        final ProcessMemberResponse response = bean.processMember(request(account, credential, newPassphrase));
        assertTrue(response.isOk(), response.getReturnMessage());

        return response;
    }

    private void addTrustee(final ManagementBean bean, final String memberId) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, MEMBER_1);
        request.setAction(Action.ADD);
        request.setCircleId(CIRCLE_1_ID);
        request.setMemberId(memberId);
        request.setTrustLevel(TrustLevel.WRITE);
        assertTrue(bean.processTrustee(request).isOk());
    }

    private TrusteeEntity rowOf(final String memberId) {
        return entityManager.createQuery(ROW_OF_MEMBER, TrusteeEntity.class)
                .setParameter("member", memberId)
                .setParameter("circle", CIRCLE_1_ID)
                .getSingleResult();
    }

    private static Stored copyOf(final MemberEntity member) {
        return new Stored(member.getExternalId(), member.getKeyAlgorithm(), member.getPbeAlgorithm(), member.getPbeIterations(), member.getSalt(), member.getPublicKey(), member.getPrivateKey());
    }

    private static String binding(final TrusteeEntity trustee) {
        return trustee.getCircle().getExternalId() + '|' + trustee.getMember().getExternalId() + '|' + trustee.getKey().getId();
    }

    private SecretEDSKey unwrap(final TrusteeEntity trustee, final MemberKeyPair memberKeys) {
        final String binding = binding(trustee);
        final String inner = Crypto.bytesToString(crypto.openWithMasterKey("eds/trustee-outer|" + binding, trustee.getCircleKey()));

        return Crypto.unwrapCircleKey(KeyAlgorithm.AES_GCM_256, memberKeys, Crypto.stringToBytes("eds/trustee|" + binding), inner);
    }

    /** As {@link #unwrap}, for the previous key and the secret wrapped for it. */
    private SecretEDSKey unwrapPrevious(final TrusteeEntity trustee, final MemberKeyPair memberKeys) {
        final String binding = trustee.getCircle().getExternalId() + '|' + trustee.getMember().getExternalId() + '|' + trustee.getPreviousKey().getId();
        final String inner = Crypto.bytesToString(crypto.openWithMasterKey("eds/trustee-outer|" + binding, trustee.getPreviousCircleKey()));

        return Crypto.unwrapCircleKey(KeyAlgorithm.AES_GCM_256, memberKeys, Crypto.stringToBytes("eds/trustee|" + binding), inner);
    }

    private long sessionsOf(final String account) {
        return entityManager.createQuery("select count(s) from SessionEntity s where s.member.name = :name", Long.class)
                .setParameter("name", account).getSingleResult();
    }

    /** The keys the stored strings give with the passphrase, as the operator opens them. */
    private MemberKeyPair keysOf(final Stored stored, final String passphrase) {
        final String id = stored.externalId();
        final byte[] salt = crypto.openWithMasterKey("eds/member/salt|" + id, stored.salt());
        final SecretEDSKey key = crypto.generatePasswordKey(stored.pbeAlgorithm(), Crypto.stringToBytes(passphrase), salt, stored.iterations());
        final MemberKeyPair.Public publicKeys = MemberKeyPair.Public.fromArmored(stored.algorithm(), stored.publicKey());

        return crypto.openPrivateKeys(key, Crypto.stringToBytes("eds/member/key|" + id + '|' + stored.algorithm()),
                "eds/member/key-outer|" + id + '|' + stored.algorithm(), publicKeys, stored.privateKey());
    }
}
