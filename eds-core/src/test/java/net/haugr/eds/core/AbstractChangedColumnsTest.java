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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.exceptions.RecordIntegrityException;
import net.haugr.eds.core.managers.MasterKeyRotationManager.Table;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * <p>An update of a Member or a Data Object writes the changed columns only,
 * and the seal is made from the whole entity. So after every kind of change
 * the row must load with its seal, as another request reads it: it doesn't if
 * the entity held an old value of a column which another request changed
 * meanwhile. And a row which was waited for is read, and its seal checked,
 * after its lock.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class AbstractChangedColumnsTest extends AbstractCommittedRequestsTest {

    /** Sends a change of the Member, and loads its row. */
    private ProcessMemberResponse change(final long id, final String what, final ProcessMemberRequest request) {
        final ProcessMemberResponse response = ok(send(request));
        assertLoads(what, MemberEntity.class, id);

        return response;
    }

    @Test
    void testAMemberLoadsAfterEveryChange() {
        final String name = "changed " + UUID.randomUUID();
        final String renamed = "renamed " + UUID.randomUUID();
        final ProcessMemberResponse made = ok(send(member(Constants.ADMIN_ACCOUNT, Action.CREATE, request -> {
            request.setNewAccountName(name);
            request.setNewCredential(credentialOf(name));
        })));
        final long id = idOf(MemberEntity.class, made.getMemberId());
        assertLoads("making the account", MemberEntity.class, id);

        for (final MemberRole role : new MemberRole[] {MemberRole.ADMIN, MemberRole.STANDARD}) {
            change(id, "the role", member(Constants.ADMIN_ACCOUNT, Action.ALTER, request -> {
                request.setMemberId(made.getMemberId());
                request.setMemberRole(role);
            }));
        }
        change(id, "the first passphrase", member(name, Action.UPDATE, request -> request.setNewCredential(credentialOf(renamed))));
        change(id, "the avatar", with(renamed, member(name, Action.UPDATE, request -> request.setAvatar("raven"))));
        change(id, "the name", with(renamed, member(name, Action.UPDATE, request -> request.setNewAccountName(renamed))));
        change(id, "the passphrase", member(renamed, Action.UPDATE, request -> request.setNewCredential(credentialOf(name))));
        change(id, "new keys", with(name, member(renamed, Action.REKEY, request -> request.setNewCredential(credentialOf(renamed)))));
        final byte[] code = change(id, "a recovery code", member(renamed, Action.RECOVER, request -> { })).getRecoveryKey();
        change(id, "the recovery", member(renamed, Action.UPDATE, request -> {
            request.setCredentialType(CredentialType.RECOVERY);
            request.setCredential(code);
            request.setNewCredential(credentialOf(name));
        }));
        sealAnew(Table.MEMBERS, MemberEntity.class, id);
        change(id, "the invalidation", with(name, member(renamed, Action.INVALIDATE, request -> { })));
    }

    @Test
    void testAnInvitedMemberLoadsAfterEveryChange() {
        final String name = "invited " + UUID.randomUUID();
        final ProcessMemberRequest invite = invitation(MEMBER_1, name, CIRCLE_1_ID);
        final long id = idOf(MemberEntity.class, ok(send(invite)).getMemberId());
        assertLoads("the invitation", MemberEntity.class, id);

        inTransaction(em -> {
            em.find(MemberEntity.class, id).setInvitationExpire(Utilities.newDate().minusHours(1));
            return id;
        });
        final byte[] token = change(id, "the renewal", invitation(MEMBER_1, name, CIRCLE_1_ID)).getInvitation();
        change(id, "the acceptance", member(name, Action.UPDATE, request -> {
            request.setCredentialType(CredentialType.INVITATION);
            request.setCredential(token);
            request.setNewCredential(credentialOf(name));
        }));
        assertTrue(send(member(name, Action.LOGIN, request -> { })).isOk());
    }

    /** The request with the passphrase which the tests give the other name. */
    private static ProcessMemberRequest with(final String passphraseOf, final ProcessMemberRequest request) {
        request.setCredential(credentialOf(passphraseOf));

        return request;
    }

    @Test
    void testADataObjectLoadsAfterEveryChange() {
        final String folderId = newFolder("the folder");
        final String dataId = ok(send(prepareAddDataRequest(MEMBER_1, CIRCLE_1_ID, "the object", 10))).getDataId();
        final long id = idOf(MetadataEntity.class, dataId);
        assertLoads("making it", MetadataEntity.class, id);

        ok(send(data(Action.UPDATE, dataId, request -> request.setDataName("the renamed object"))));
        assertLoads("the rename", MetadataEntity.class, id);
        ok(send(data(Action.UPDATE, dataId, request -> request.setFolderId(folderId))));
        assertLoads("the move", MetadataEntity.class, id);
        ok(send(data(Action.UPDATE, dataId, request -> request.setMediaType("image/png"))));
        assertLoads("the media type", MetadataEntity.class, id);
        final byte[] token = session(MEMBER_1);
        final String thumbnail = ok(inTransaction(em -> prepareShareBean(em, settings).storeThumbnail(token, dataId, "image/png", new byte[] {1, 2, 3}))).getDataId();
        assertLoads("its thumbnail", MetadataEntity.class, id);
        assertLoads("the thumbnail", MetadataEntity.class, idOf(MetadataEntity.class, thumbnail));
        sealAnew(Table.METADATA, MetadataEntity.class, id);
        for (final Action action : new Action[] {Action.COPY, Action.MOVE}) {
            final String made = ok(send(data(action, dataId, request -> {
                request.setTargetCircleId(CIRCLE_2_ID);
                request.setDataName("the object after " + action);
            }))).getDataId();
            assertLoads(action.name(), MetadataEntity.class, idOf(MetadataEntity.class, made));
        }
    }

    /**
     * The avatar of the Member is saved by a request which waited while the other change committed; its Session was
     * read before. The avatar is written, the other change is kept, and the seal is one of both.
     */
    private MemberEntity avatarAfter(final String name, final ProcessMemberRequest other) throws Exception {
        final byte[] token = session(name);
        final ProcessMemberRequest avatar = prepareSessionRequest(ProcessMemberRequest.class, token);
        avatar.setAction(Action.UPDATE);
        avatar.setAvatar("raven");

        ok(beside(em -> ok(send(em, other)), true, () -> send(avatar)));
        final MemberEntity account = inTransaction(em -> new CommonDao(em).findMemberByName(name));
        assertEquals("raven", account.getAvatar());

        return account;
    }

    @Test
    void testAnAvatarIsSavedWhileNewKeysOfTheMemberCommit() throws Exception {
        final String name = "new keys meanwhile";
        final String id = newMember(name);
        final String before = inTransaction(em -> new CommonDao(em).find(MemberEntity.class, id).getPublicKey());

        final MemberEntity account = avatarAfter(name, member(name, Action.REKEY, request -> { }));

        assertNotEquals(before, account.getPublicKey());
        assertTrue(send(member(name, Action.LOGIN, request -> { })).isOk());
    }

    @Test
    void testAnAvatarIsSavedWhileTheRoleOfTheMemberIsChanged() throws Exception {
        final String name = "role meanwhile";
        final String id = newMember(name);

        final MemberEntity account = avatarAfter(name, member(Constants.ADMIN_ACCOUNT, Action.ALTER, request -> {
            request.setMemberId(id);
            request.setMemberRole(MemberRole.ADMIN);
        }));

        assertEquals(MemberRole.ADMIN, account.getMemberRole());
    }

    /** The level of a Trustee as the request sees it which waited for the row while the other transaction changed it; nothing if the row is gone. */
    private static String levelAfter(final boolean hold, final long id, final Consumer<EntityManager> change) throws Exception {
        return beside(change, true, () -> inTransaction(em -> {
            final CommonDao dao = new CommonDao(em);
            final TrusteeEntity trustee = em.find(TrusteeEntity.class, id);
            assertEquals(TrustLevel.WRITE, trustee.getTrustLevel());
            final boolean there = hold ? dao.holdTrusteeIfThere(trustee) : dao.lockTrusteeIfThere(trustee);

            return there ? trustee.getTrustLevel().name() : "";
        }));
    }

    /** The change is one of the level, as on PostgreSQL a hold waits for a change of a key column only. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void testATrusteeIsReadAfterItsLockWasWaitedFor(final boolean hold) throws Exception {
        final long id = newScene("read after the lock " + hold).trustee();

        assertEquals("READ", levelAfter(hold, id, em -> em.find(TrusteeEntity.class, id).setTrustLevel(TrustLevel.READ)));
    }

    /**
     * What came between the first read and the lock is checked as every load is: here a level which was changed with SQL,
     * without its seal. A {@code refresh} of a Trustee with a lock takes it unchecked.
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void testTheSealOfATrusteeIsCheckedAfterItsLockWasWaitedFor(final boolean hold) {
        final long id = newScene("sealed after the lock " + hold).trustee();

        final ExecutionException failure = assertThrows(ExecutionException.class, () -> levelAfter(hold, id, em -> setLevel(em, id, TrustLevel.READ)));
        assertInstanceOf(RecordIntegrityException.class, failure.getCause());
        // With the level which was sealed the row loads again.
        inTransaction(em -> setLevel(em, id, TrustLevel.WRITE));
        assertLoads("the level put back", TrusteeEntity.class, id);
    }

    private static int setLevel(final EntityManager em, final long id, final TrustLevel level) {
        return em.createNativeQuery("UPDATE eds_trustees SET trust_level = ? WHERE id = ?").setParameter(1, level.name()).setParameter(2, id).executeUpdate();
    }
}
