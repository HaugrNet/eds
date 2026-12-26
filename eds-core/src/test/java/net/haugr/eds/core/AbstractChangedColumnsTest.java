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
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.persistence.EntityManager;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.FeatureState;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.requests.EntryRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.jce.RowSeal;
import net.haugr.eds.core.managers.MasterKeyRotationManager.Table;
import net.haugr.eds.core.model.CommonDao;
import net.haugr.eds.core.model.entities.EDSEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.model.entities.Sealed;
import org.junit.jupiter.api.Test;

/**
 * <p>An update of a Member or a Data Object writes the changed columns only,
 * and the seal is made from the whole entity. So after every kind of change
 * the row must load with its seal, as another request reads it: it doesn't if
 * the entity held an old value of a column which another request changed
 * meanwhile.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
abstract class AbstractChangedColumnsTest extends AbstractCommittedRequestsTest {

    private static final String NOTES = """
            {"feature": "notes", "version": 1, "kinds": {"note": {"add": "WRITE", "change": ["author"], "size": 100}}}""";

    /** Sends a change of the Member, and loads its row. */
    private ProcessMemberResponse change(final long id, final String what, final ProcessMemberRequest request) {
        final ProcessMemberResponse response = ok(send(request));
        assertLoads(what, MemberEntity.class, id);

        return response;
    }

    /** The job seals the row with the next MasterKey, and back with the current one, so the other tests can read it. */
    private <E extends EDSEntity & Sealed> void sealAnew(final Table table, final Class<E> entity, final long id) {
        addTheNextMasterKey();
        for (final int version : new int[] {NEXT, 1}) {
            assertEquals(1, inTransaction(em -> sweep(em, table, id, version)).intValue());
            assertEquals(version, RowSeal.versionOf(assertLoads("the job", entity, id)));
        }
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
        final ProcessMemberRequest invite = invitation(name);
        final long id = idOf(MemberEntity.class, ok(send(invite)).getMemberId());
        assertLoads("the invitation", MemberEntity.class, id);

        inTransaction(em -> {
            em.find(MemberEntity.class, id).setInvitationExpire(Utilities.newDate().minusHours(1));
            return id;
        });
        final byte[] token = change(id, "the renewal", invitation(name)).getInvitation();
        change(id, "the acceptance", member(name, Action.UPDATE, request -> {
            request.setCredentialType(CredentialType.INVITATION);
            request.setCredential(token);
            request.setNewCredential(credentialOf(name));
        }));
        assertTrue(send(member(name, Action.LOGIN, request -> { })).isOk());
    }

    private static ProcessMemberRequest invitation(final String name) {
        return member(MEMBER_1, Action.INVITE, request -> {
            request.setNewAccountName(name);
            request.setCircleId(CIRCLE_1_ID);
            request.setTrustLevel(TrustLevel.READ);
        });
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

    @Test
    void testAnEntryLoadsAfterItsRename() {
        final byte[] administrator = session(Constants.ADMIN_ACCOUNT);
        final byte[] token = session(MEMBER_1);
        ok(inTransaction(em -> new FeatureBean(em, settings).putFeature(administrator, "notes", NOTES)));
        ok(inTransaction(em -> new FeatureBean(em, settings).setCircleFeature(token, CIRCLE_1_ID, "notes", FeatureState.ON)));
        final EntryRequest note = new EntryRequest();
        note.setKind("note");
        note.setName("a note");
        note.setContent("bm90ZQ==");
        final String entryId = ok(inTransaction(em -> new FeatureBean(em, settings).addEntry(token, CIRCLE_1_ID, "notes", note))).getEntries().getFirst().getEntryId();
        note.setName("a renamed note");
        ok(inTransaction(em -> new FeatureBean(em, settings).changeEntry(token, CIRCLE_1_ID, "notes", entryId, note)));

        final Object[] row = inTransaction(em -> (Object[]) em.createNativeQuery("SELECT id, name FROM eds_metadata WHERE name IN ('a note', 'a renamed note')").getSingleResult());
        assertEquals("a renamed note", row[1]);
        assertLoads("the rename of the entry", MetadataEntity.class, ((Number) row[0]).longValue());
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

        try (ExecutorService executor = Executors.newSingleThreadExecutor(); EntityManager em = database().factory().createEntityManager()) {
            em.getTransaction().begin();
            try {
                ok(send(em, other));
                em.flush();
                final Future<ProcessMemberResponse> saved = executor.submit(() -> send(avatar));
                BlockedSessions.awaitStrict(database(), 1, saved);
                em.getTransaction().commit();
                ok(saved.get(WAIT_SECONDS, TimeUnit.SECONDS));
            } finally {
                rollbackIfActive(em);
            }
        }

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
}
