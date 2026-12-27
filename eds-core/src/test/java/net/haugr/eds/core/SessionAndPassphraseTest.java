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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.MemberRole;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.requests.Authentication;
import net.haugr.eds.api.requests.FetchCircleRequest;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.requests.ProcessTrusteeRequest;
import net.haugr.eds.api.requests.SettingRequest;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.api.responses.SettingResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.managers.AbstractManager;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.InvitationEntity;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.model.entities.SettingEntity;
import net.haugr.eds.core.model.entities.TrusteeEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>A Session can be stolen, so the acts which give lasting access to
 * somebody else, or take an account or a Circle away, need the passphrase of
 * the Member in the same request: creating an account, inviting,
 * changing the role of an account, changing the settings, deleting a Circle,
 * deleting another account, adding a Trustee and changing the access of a
 * Trustee. A request which carries a Session is answered 406, nothing is
 * written, a wrong passphrase is answered as a wrong login is, and everything
 * else works as before.</p>
 *
 * <p>In the test data, the Stone Administrator is {@code admin}, member1
 * administers circle1 and circle2, member2 writes in circle1, member3 reads
 * in circle1, member5 is in none of the first two. The second administrator
 * ({@code second admin}) is in none of the Circles.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class SessionAndPassphraseTest extends DatabaseSetup {

    private static final String WRONG = "a wrong passphrase";
    private static final String ONLY_THE_STONE_ADMINISTRATOR = "Cannot complete this request, as it is only allowed for the Stone Administrator.";
    private static final String MADE_BY_SESSION = "made by session";
    private static final String INVITED_BY_SESSION = "invited by session";
    private static final String NOT_INVITED = "not invited";
    private static final String MADE_BY_NOBODY = "made by nobody";
    private static final String ONLY_A_CIRCLE_ADMINISTRATOR = "Only a Circle Administrator may perform this action.";

    /** How a request proves who it is: the passphrase, a Session, or a passphrase which is wrong. */
    private enum How { PASSPHRASE, SESSION, WRONG }

    /** An act which needs the passphrase: what it says in the refusal, and how it is done by the account which may do it. */
    private record Act(String what, Function<How, EDSResponse> run) { }

    private ManagementBean bean;
    private String other;

    @BeforeEach
    void prepare() {
        final Settings mySettings = newSettings();
        // The delay is what other tests are about; here a wrong passphrase must not slow the tests.
        mySettings.set(StandardSetting.AUTH_DELAY_BASE_MILLIS, "0");
        bean = prepareManagementBean(mySettings);
        other = createAdministrator(bean);
    }

    // =========================================================================
    // The acts which need the passphrase: a Session is refused, nothing is done
    // =========================================================================

    @Test
    void testCreatingAnAccountNeedsThePassphrase() {
        final String refused = refusal("create an account");

        // Every account, also by the Stone Administrator, and also an administrator.
        assertRefused(refused, bean.processMember(as(How.SESSION, create(Constants.ADMIN_ACCOUNT, MADE_BY_SESSION, MemberRole.STANDARD))));
        assertRefused(refused, bean.processMember(as(How.SESSION, create(Constants.ADMIN_ACCOUNT, MADE_BY_SESSION, MemberRole.ADMIN))));
        assertRefused(refused, bean.processMember(as(How.SESSION, create(other, MADE_BY_SESSION, MemberRole.STANDARD))));
        assertNull(dao.findMemberByName(MADE_BY_SESSION));

        final ProcessMemberResponse made = bean.processMember(create(Constants.ADMIN_ACCOUNT, "made by passphrase", MemberRole.STANDARD));
        assertTrue(made.isOk(), made.getReturnMessage());
        assertNotNull(dao.findMemberByName("made by passphrase"));
        final ProcessMemberResponse madeByOther = bean.processMember(create(other, "made by the other", MemberRole.STANDARD));
        assertTrue(madeByOther.isOk(), madeByOther.getReturnMessage());
    }

    @Test
    void testInvitingNeedsThePassphrase() {
        final String refused = refusal("invite");

        // A new name into a Circle, a name which has an account (added at once), and a new name without a Circle.
        assertRefused(refused, bean.processMember(as(How.SESSION, invite(MEMBER_1, INVITED_BY_SESSION, CIRCLE_1_ID))));
        assertRefused(refused, bean.processMember(as(How.SESSION, invite(MEMBER_1, MEMBER_5, CIRCLE_1_ID))));
        assertRefused(refused, bean.processMember(as(How.SESSION, invite(Constants.ADMIN_ACCOUNT, INVITED_BY_SESSION, null))));
        assertNull(dao.findMemberByName(INVITED_BY_SESSION));
        assertEquals(0, invitations());
        assertNull(trusteeOf(MEMBER_5, CIRCLE_1_ID));

        final ProcessMemberResponse invited = bean.processMember(invite(MEMBER_1, "invited by passphrase", CIRCLE_1_ID));
        assertTrue(invited.isOk(), invited.getReturnMessage());
        assertNotNull(invited.getInvitation());
        final ProcessMemberResponse added = bean.processMember(invite(MEMBER_1, MEMBER_5, CIRCLE_1_ID));
        assertTrue(added.isOk(), added.getReturnMessage());
        assertNotNull(trusteeOf(MEMBER_5, CIRCLE_1_ID));
        final ProcessMemberResponse withoutCircle = bean.processMember(invite(Constants.ADMIN_ACCOUNT, "invited without circle", null));
        assertTrue(withoutCircle.isOk(), withoutCircle.getReturnMessage());
    }

    @Test
    void testChangingTheRoleNeedsThePassphrase() {
        assertEquals(MemberRole.STANDARD, roleOf(MEMBER_3));

        assertRefused(refusal("change the role of an account"), bean.processMember(as(How.SESSION, alter(Constants.ADMIN_ACCOUNT, MEMBER_3_ID))));
        assertEquals(MemberRole.STANDARD, roleOf(MEMBER_3));

        final ProcessMemberResponse altered = bean.processMember(alter(Constants.ADMIN_ACCOUNT, MEMBER_3_ID));
        assertTrue(altered.isOk(), altered.getReturnMessage());
        assertEquals(MemberRole.ADMIN, roleOf(MEMBER_3));
    }

    @Test
    void testChangingTheSettingsNeedsThePassphrase() {
        final String key = StandardSetting.EDS_LOCALE.getKey();

        // Any entry is a change, also one which equals the stored value.
        for (final String value : new String[] { "DA", "EN" }) {
            assertRefused(refusal("change the settings"), bean.settings(as(How.SESSION, setting(Constants.ADMIN_ACCOUNT, key, value))));
        }
        assertEquals("EN", bean.settings(prepareRequest(SettingRequest.class, Constants.ADMIN_ACCOUNT)).getSettings().get(key));

        // Reading is not a change: the Session reads.
        final SettingResponse read = bean.settings(as(How.SESSION, prepareRequest(SettingRequest.class, Constants.ADMIN_ACCOUNT)));
        assertTrue(read.isOk(), read.getReturnMessage());
        assertEquals("EN", read.getSettings().get(key));

        final SettingResponse changed = bean.settings(setting(Constants.ADMIN_ACCOUNT, key, "DA"));
        assertTrue(changed.isOk(), changed.getReturnMessage());
        assertEquals("DA", changed.getSettings().get(key));
    }

    @Test
    void testASessionDoesNotSwitchThePassphraseForReplacingAFeature() {
        final String key = StandardSetting.AUTH_ACTS_NEED_PASSPHRASE.getKey();
        assertEquals("false", bean.settings(prepareRequest(SettingRequest.class, Constants.ADMIN_ACCOUNT)).getSettings().get(key));

        final SettingResponse on = bean.settings(setting(Constants.ADMIN_ACCOUNT, key, "true"));
        assertTrue(on.isOk(), on.getReturnMessage());
        assertRefused(refusal("change the settings"), bean.settings(as(How.SESSION, setting(Constants.ADMIN_ACCOUNT, key, "false"))));
        assertEquals("true", bean.settings(prepareRequest(SettingRequest.class, Constants.ADMIN_ACCOUNT)).getSettings().get(key));

        final SettingResponse off = bean.settings(setting(Constants.ADMIN_ACCOUNT, key, "false"));
        assertEquals("false", off.getSettings().get(key), off.getReturnMessage());
    }

    @Test
    void testDeletingACircleNeedsThePassphrase() {
        final String refused = refusal("delete a Circle");

        // By its administrator, and by the Stone Administrator.
        assertRefused(refused, bean.processCircle(as(How.SESSION, circle(MEMBER_1, Action.DELETE, CIRCLE_1_ID))));
        assertRefused(refused, bean.processCircle(as(How.SESSION, circle(Constants.ADMIN_ACCOUNT, Action.DELETE, CIRCLE_2_ID))));
        assertTrue(circleExists(CIRCLE_1_ID));
        assertTrue(circleExists(CIRCLE_2_ID));

        assertTrue(bean.processCircle(circle(MEMBER_1, Action.DELETE, CIRCLE_1_ID)).isOk());
        assertTrue(bean.processCircle(circle(Constants.ADMIN_ACCOUNT, Action.DELETE, CIRCLE_2_ID)).isOk());
        assertFalse(circleExists(CIRCLE_1_ID));
        assertFalse(circleExists(CIRCLE_2_ID));
    }

    @Test
    void testDeletingAnotherAccountNeedsThePassphrase() {
        assertRefused(refusal("delete another account"), bean.processMember(as(How.SESSION, delete(Constants.ADMIN_ACCOUNT, MEMBER_5_ID))));
        assertNotNull(dao.findMemberByName(MEMBER_5));

        final ProcessMemberResponse deleted = bean.processMember(delete(Constants.ADMIN_ACCOUNT, MEMBER_5_ID));
        assertTrue(deleted.isOk(), deleted.getReturnMessage());
        assertNull(dao.findMemberByName(MEMBER_5));
    }

    @Test
    void testAddingATrusteeAndChangingItsAccessNeedThePassphrase() {
        assertRefused(refusal("add a Trustee"), bean.processTrustee(as(How.SESSION, trustee(MEMBER_1, Action.ADD, CIRCLE_1_ID, MEMBER_5_ID, TrustLevel.WRITE))));
        assertNull(trusteeOf(MEMBER_5, CIRCLE_1_ID));
        assertRefused(refusal("change the access of a Trustee"), bean.processTrustee(as(How.SESSION, trustee(MEMBER_1, Action.ALTER, CIRCLE_1_ID, MEMBER_2_ID, TrustLevel.READ))));
        assertEquals(TrustLevel.WRITE, trusteeOf(MEMBER_2, CIRCLE_1_ID).getTrustLevel());

        assertTrue(bean.processTrustee(trustee(MEMBER_1, Action.ADD, CIRCLE_1_ID, MEMBER_5_ID, TrustLevel.WRITE)).isOk());
        assertEquals(TrustLevel.WRITE, trusteeOf(MEMBER_5, CIRCLE_1_ID).getTrustLevel());
        assertTrue(bean.processTrustee(trustee(MEMBER_1, Action.ALTER, CIRCLE_1_ID, MEMBER_2_ID, TrustLevel.READ)).isOk());
        assertEquals(TrustLevel.READ, trusteeOf(MEMBER_2, CIRCLE_1_ID).getTrustLevel());
    }

    @Test
    void testALevelWithASecretIsAChangeOfAccessAndNeedsThePassphrase() {
        // The guard follows the level: a secret beside it does not make the request a secret alone.
        final ProcessTrusteeRequest request = trustee(MEMBER_1, Action.ALTER, CIRCLE_1_ID, MEMBER_2_ID, TrustLevel.READ);
        request.setSecret("wrapped-with-a-level");
        assertRefused(refusal("change the access of a Trustee"), bean.processTrustee(as(How.SESSION, request)));
        assertEquals(TrustLevel.WRITE, trusteeOf(MEMBER_2, CIRCLE_1_ID).getTrustLevel());
    }

    @Test
    void testASessionTypeOrAnInvitationTypeDoesNotStandInForThePassphrase() {
        // A Session request which carries the passphrase text is no Session: it is answered as a wrong one, and does nothing.
        final ProcessCircleRequest withText = circle(MEMBER_1, Action.DELETE, CIRCLE_1_ID);
        withText.setCredentialType(CredentialType.SESSION);
        final EDSResponse notASession = bean.processCircle(withText);
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), notASession.getReturnCode(), notASession.getReturnMessage());
        assertTrue(circleExists(CIRCLE_1_ID));

        // The right passphrase under the type INVITATION is no passphrase: the act is refused, not done.
        final ProcessCircleRequest invitation = circle(MEMBER_1, Action.DELETE, CIRCLE_1_ID);
        invitation.setCredentialType(CredentialType.INVITATION);
        final EDSResponse refused = bean.processCircle(invitation);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        final ProcessMemberRequest create = create(Constants.ADMIN_ACCOUNT, MADE_BY_SESSION, MemberRole.STANDARD);
        create.setCredentialType(CredentialType.INVITATION);
        // The same for creating an account: the type INVITATION is not the passphrase, so the guard refuses it.
        final EDSResponse notCreated = bean.processMember(create);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), notCreated.getReturnCode(), notCreated.getReturnMessage());
        assertTrue(circleExists(CIRCLE_1_ID));
        assertNull(dao.findMemberByName(MADE_BY_SESSION));
    }

    @Test
    void testASecretAloneIsStillSetWithASession() {
        // The secret of a Trustee, without a level, is not a change of access: the Session does it.
        final ProcessTrusteeRequest request = trustee(MEMBER_2, Action.ALTER, CIRCLE_1_ID, MEMBER_2_ID, null);
        request.setSecret("wrapped-to-my-own-key");
        final EDSResponse response = bean.processTrustee(as(How.SESSION, request));
        assertTrue(response.isOk(), response.getReturnMessage());
    }

    // =========================================================================
    // A wrong passphrase, and the counting
    // =========================================================================

    @Test
    void testAWrongPassphraseIsAnsweredAsAWrongLoginAndDoesNothing() {
        final String before = stoneState();

        for (final Act act : acts()) {
            final EDSResponse response = act.run().apply(How.WRONG);
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode(), act.what());
            assertEquals(AbstractManager.WRONG_CREDENTIALS, response.getReturnMessage(), act.what());
        }

        assertEquals(before, stoneState());
    }

    @Test
    void testWrongPassphrasesOnAnActLockTheAccountAsWrongLoginsDo() {
        final Settings mySettings = newSettings();
        mySettings.set(StandardSetting.AUTH_DELAY_BASE_MILLIS, "0");
        mySettings.set(StandardSetting.AUTH_MAX_FAILED_ATTEMPTS.getKey(), "3");
        mySettings.set(StandardSetting.AUTH_FAILED_WINDOW_MINUTES.getKey(), "15");
        mySettings.set(StandardSetting.AUTH_LOCKOUT_MINUTES.getKey(), "15");
        final ManagementBean locking = prepareManagementBean(mySettings);

        for (int i = 0; i < 3; i++) {
            final ProcessCircleRequest request = circle(MEMBER_1, Action.DELETE, CIRCLE_1_ID);
            request.setCredential(credentialOf(WRONG));
            final EDSResponse response = locking.processCircle(request);
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode());
            assertEquals(AbstractManager.WRONG_CREDENTIALS, response.getReturnMessage());
        }

        // Locked: the right passphrase is answered as a wrong one, for the act and for a login.
        final EDSResponse right = locking.processCircle(circle(MEMBER_1, Action.DELETE, CIRCLE_1_ID));
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), right.getReturnCode());
        assertEquals(AbstractManager.WRONG_CREDENTIALS, right.getReturnMessage());
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), locking.processMember(login(MEMBER_1)).getReturnCode());
        assertTrue(circleExists(CIRCLE_1_ID));
        // Others are not touched.
        assertTrue(locking.processMember(login(MEMBER_4)).isOk());
    }

    @Test
    void testWrongPassphrasesOnAnActAreDelayedAsWrongLoginsAre() {
        final long baseMillis = 200;
        final Settings mySettings = newSettings();
        mySettings.set(StandardSetting.AUTH_DELAY_FREE_ATTEMPTS, "2");
        mySettings.set(StandardSetting.AUTH_DELAY_BASE_MILLIS, Long.toString(baseMillis));
        mySettings.set(StandardSetting.AUTH_DELAY_MAX_MILLIS, "400");
        final ManagementBean delaying = prepareManagementBean(mySettings);

        final ProcessMemberRequest first = create(Constants.ADMIN_ACCOUNT, MADE_BY_NOBODY, MemberRole.STANDARD);
        first.setCredential(credentialOf(WRONG + " 1"));
        delaying.processMember(first);
        final ProcessMemberRequest again = create(Constants.ADMIN_ACCOUNT, MADE_BY_NOBODY, MemberRole.STANDARD);
        again.setCredential(credentialOf(WRONG + " 2"));
        delaying.processMember(again);
        // The third waits for the turn of the second: the two before it are free.
        final ProcessMemberRequest third = create(Constants.ADMIN_ACCOUNT, MADE_BY_NOBODY, MemberRole.STANDARD);
        third.setCredential(credentialOf(WRONG + " 3"));
        final long started = System.nanoTime();
        final EDSResponse response = delaying.processMember(third);
        final long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode());
        // The wait is counted from the failure of the second attempt, so the third has waited a part of it; an
        // attempt which is not delayed takes a few milliseconds.
        assertTrue(elapsed >= (baseMillis / 2), "The third attempt waited " + elapsed + " ms");
        assertNull(dao.findMemberByName(MADE_BY_NOBODY));
    }

    // =========================================================================
    // A refused Session writes nothing; the order of the answers
    // =========================================================================

    @Test
    void testARefusedSessionWritesNothing() {
        final String before = stoneState();

        for (final Act act : acts()) {
            assertRefused(refusal(act.what()), act.run().apply(How.SESSION));
        }

        assertEquals(before, stoneState());
    }

    @Test
    void testWhoMayNotDoTheActIsToldSoAndNotAskedForThePassphrase() {
        // Members are not permitted to create accounts, whatever they prove.
        assertSameAnswerWhateverItProves(bean.processMember(as(How.SESSION, create(MEMBER_1, "not made", MemberRole.STANDARD))),
                bean.processMember(create(MEMBER_1, "not made", MemberRole.STANDARD)));
        // Only the Stone Administrator makes an administrator: a second administrator asking for the role is told so first.
        assertSameAnswerWhateverItProves(bean.processMember(as(How.SESSION, create(other, "not made", MemberRole.ADMIN))),
                bean.processMember(create(other, "not made", MemberRole.ADMIN)));
        // Only the Stone Administrator changes a role; a second administrator does not.
        assertSameAnswerWhateverItProves(bean.processMember(as(How.SESSION, alter(MEMBER_1, MEMBER_3_ID))),
                bean.processMember(alter(MEMBER_1, MEMBER_3_ID)));
        assertSameAnswerWhateverItProves(bean.processMember(as(How.SESSION, alter(other, MEMBER_3_ID))),
                bean.processMember(alter(other, MEMBER_3_ID)));
        // Only the Stone Administrator changes the settings, and deletes another account.
        final String key = StandardSetting.EDS_LOCALE.getKey();
        final SettingResponse settingsRefused = bean.settings(as(How.SESSION, setting(other, key, "DA")));
        assertEquals(ONLY_THE_STONE_ADMINISTRATOR, settingsRefused.getReturnMessage());
        assertSameAnswerWhateverItProves(settingsRefused, bean.settings(setting(other, key, "DA")));
        final ProcessMemberResponse deleteRefused = bean.processMember(as(How.SESSION, delete(other, MEMBER_5_ID)));
        assertEquals(ONLY_THE_STONE_ADMINISTRATOR, deleteRefused.getReturnMessage());
        assertSameAnswerWhateverItProves(deleteRefused, bean.processMember(delete(other, MEMBER_5_ID)));
        // Only an administrator of the Circle deletes it, adds Trustees to it, and changes their access.
        for (final String account : new String[] { MEMBER_2, other }) {
            final ProcessCircleResponse deleteCircle = bean.processCircle(as(How.SESSION, circle(account, Action.DELETE, CIRCLE_1_ID)));
            assertEquals(ONLY_A_CIRCLE_ADMINISTRATOR, deleteCircle.getReturnMessage(), account);
            assertSameAnswerWhateverItProves(deleteCircle, bean.processCircle(circle(account, Action.DELETE, CIRCLE_1_ID)));
            assertSameAnswerWhateverItProves(bean.processTrustee(as(How.SESSION, trustee(account, Action.ADD, CIRCLE_1_ID, MEMBER_5_ID, TrustLevel.WRITE))),
                    bean.processTrustee(trustee(account, Action.ADD, CIRCLE_1_ID, MEMBER_5_ID, TrustLevel.WRITE)));
            assertSameAnswerWhateverItProves(bean.processTrustee(as(How.SESSION, trustee(account, Action.ALTER, CIRCLE_1_ID, MEMBER_3_ID, TrustLevel.ADMIN))),
                    bean.processTrustee(trustee(account, Action.ALTER, CIRCLE_1_ID, MEMBER_3_ID, TrustLevel.ADMIN)));
        }

        // The one oddity: an invitation asks first, as its authorization reads the Trustee rows.
        assertRefused(refusal("invite"), bean.processMember(as(How.SESSION, invite(MEMBER_2, NOT_INVITED, CIRCLE_1_ID))));
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), bean.processMember(invite(MEMBER_2, NOT_INVITED, CIRCLE_1_ID)).getReturnCode());
        assertNull(dao.findMemberByName(NOT_INVITED));
    }

    // =========================================================================
    // What needs no passphrase, as before
    // =========================================================================

    @Test
    void testWhatIsNotGuardedWorksWithASessionAndWithThePassphrase() {
        for (final How how : new How[] { How.SESSION, How.PASSPHRASE }) {
            final String name = how.name().toLowerCase();

            // Own avatar, the name and the avatar of a Circle, its rotation, a new Circle.
            final ProcessMemberRequest avatar = prepareRequest(ProcessMemberRequest.class, MEMBER_1);
            avatar.setAction(Action.UPDATE);
            avatar.setAvatar("raven");
            assertOk(bean.processMember(as(how, avatar)), "avatar " + name);
            final ProcessCircleRequest rename = circle(MEMBER_1, Action.UPDATE, CIRCLE_1_ID);
            rename.setCircleName("Renamed by " + name);
            assertOk(bean.processCircle(as(how, rename)), "rename " + name);
            assertOk(bean.processCircle(as(how, circle(MEMBER_1, Action.ROTATE, CIRCLE_1_ID))), "rotate " + name);
            final ProcessCircleRequest created = circle(MEMBER_1, Action.CREATE, null);
            created.setCircleName("Made by " + name);
            assertOk(bean.processCircle(as(how, created)), "create circle " + name);

            // The secret of a Trustee alone, the removal of a Trustee, the reading of the settings.
            final ProcessTrusteeRequest secret = trustee(MEMBER_2, Action.ALTER, CIRCLE_1_ID, MEMBER_2_ID, null);
            secret.setSecret("wrapped-" + name);
            assertOk(bean.processTrustee(as(how, secret)), "secret " + name);
            final String removed = (how == How.SESSION) ? MEMBER_3_ID : MEMBER_2_ID;
            assertOk(bean.processTrustee(as(how, trustee(MEMBER_1, Action.REMOVE, CIRCLE_1_ID, removed, null))), "remove " + name);
            assertOk(bean.settings(as(how, prepareRequest(SettingRequest.class, Constants.ADMIN_ACCOUNT))), "read settings " + name);
        }
    }

    /** The account name beside a Session is not used, but it is bounded as any other. */
    @Test
    void testAnAccountNameBesideASessionIsNotUsedButBounded() {
        assertOk(bean.fetchCircles(sessionWithName(null)), "no name");
        assertOk(bean.fetchCircles(sessionWithName("x".repeat(Constants.MAX_NAME_LENGTH))), "the longest name");
        assertRefused("""
                Request Object contained errors:
                Key: accountName, Error: AccountName is missing, null or invalid.""",
                bean.fetchCircles(sessionWithName("x".repeat(Constants.MAX_NAME_LENGTH + 1))));
    }

    // =========================================================================
    // Internal Helper Methods
    // =========================================================================

    /** Every act which needs the passphrase, by an account which may do it, as it is done in each of the three ways. */
    private List<Act> acts() {
        final String key = StandardSetting.EDS_LOCALE.getKey();
        final List<Act> acts = new ArrayList<>();
        acts.add(new Act("create an account", how -> bean.processMember(as(how, create(Constants.ADMIN_ACCOUNT, "made", MemberRole.STANDARD)))));
        acts.add(new Act("create an account", how -> bean.processMember(as(how, create(other, "made", MemberRole.STANDARD)))));
        acts.add(new Act("invite", how -> bean.processMember(as(how, invite(MEMBER_1, "invited", CIRCLE_1_ID)))));
        acts.add(new Act("invite", how -> bean.processMember(as(how, invite(MEMBER_1, MEMBER_5, CIRCLE_1_ID)))));
        acts.add(new Act("invite", how -> bean.processMember(as(how, invite(Constants.ADMIN_ACCOUNT, "invited", null)))));
        acts.add(new Act("change the role of an account", how -> bean.processMember(as(how, alter(Constants.ADMIN_ACCOUNT, MEMBER_3_ID)))));
        acts.add(new Act("change the settings", how -> bean.settings(as(how, setting(Constants.ADMIN_ACCOUNT, key, "DA")))));
        acts.add(new Act("delete a Circle", how -> bean.processCircle(as(how, circle(MEMBER_1, Action.DELETE, CIRCLE_1_ID)))));
        acts.add(new Act("delete a Circle", how -> bean.processCircle(as(how, circle(Constants.ADMIN_ACCOUNT, Action.DELETE, CIRCLE_2_ID)))));
        acts.add(new Act("delete another account", how -> bean.processMember(as(how, delete(Constants.ADMIN_ACCOUNT, MEMBER_5_ID)))));
        acts.add(new Act("add a Trustee", how -> bean.processTrustee(as(how, trustee(MEMBER_1, Action.ADD, CIRCLE_1_ID, MEMBER_5_ID, TrustLevel.WRITE)))));
        acts.add(new Act("change the access of a Trustee", how -> bean.processTrustee(as(how, trustee(MEMBER_1, Action.ALTER, CIRCLE_1_ID, MEMBER_2_ID, TrustLevel.READ)))));
        return acts;
    }

    /** The request as it is made with the way: a Session of the account (logged in now), or a passphrase which is wrong. */
    private <T extends Authentication> T as(final How how, final T request) {
        if (how == How.SESSION) {
            final byte[] session = session(request.getAccountName());
            request.setAccountName(null);
            request.setCredential(session);
            request.setCredentialType(CredentialType.SESSION);
        } else if (how == How.WRONG) {
            request.setCredential(credentialOf(WRONG));
        }
        return request;
    }

    /** A request with a valid Session of its own, and the name beside it: the token of a request is wiped when it was used. */
    private FetchCircleRequest sessionWithName(final String accountName) {
        final FetchCircleRequest request = as(How.SESSION, prepareRequest(FetchCircleRequest.class, MEMBER_1));
        request.setAccountName(accountName);

        return request;
    }

    private byte[] session(final String account) {
        final ProcessMemberResponse response = bean.processMember(login(account));
        assertTrue(response.isOk(), response.getReturnMessage());
        return response.getSession();
    }

    private static ProcessMemberRequest login(final String account) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.LOGIN);
        return request;
    }

    private static String refusal(final String what) {
        return "It is only permitted to " + what + " when authenticating with Passphrase.";
    }

    private static void assertRefused(final String message, final EDSResponse response) {
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), response.getReturnCode(), response.getReturnMessage());
        assertEquals(message, response.getReturnMessage());
    }

    private static void assertOk(final EDSResponse response, final String what) {
        assertTrue(response.isOk(), what + ": " + response.getReturnMessage());
    }

    /** An account which may not do the act is told so, with the Session as with the passphrase, and is not asked for one. */
    private static void assertSameAnswerWhateverItProves(final EDSResponse session, final EDSResponse passphrase) {
        assertNotEquals(ReturnCode.SUCCESS.getCode(), passphrase.getReturnCode(), passphrase.getReturnMessage());
        assertNotEquals(ReturnCode.VERIFICATION_WARNING.getCode(), session.getReturnCode(), session.getReturnMessage());
        assertEquals(passphrase.getReturnCode(), session.getReturnCode());
        assertEquals(passphrase.getReturnMessage(), session.getReturnMessage());
    }

    private static ProcessMemberRequest create(final String account, final String name, final MemberRole role) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.CREATE);
        request.setNewAccountName(name);
        request.setNewCredential(credentialOf(name));
        request.setMemberRole(role);
        return request;
    }

    private static ProcessMemberRequest invite(final String account, final String name, final String circleId) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.INVITE);
        request.setNewAccountName(name);
        request.setCircleId(circleId);
        return request;
    }

    private static ProcessMemberRequest alter(final String account, final String memberId) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.ALTER);
        request.setMemberId(memberId);
        request.setMemberRole(MemberRole.ADMIN);
        return request;
    }

    private static ProcessMemberRequest delete(final String account, final String memberId) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, account);
        request.setAction(Action.DELETE);
        request.setMemberId(memberId);
        return request;
    }

    private static SettingRequest setting(final String account, final String key, final String value) {
        final SettingRequest request = prepareRequest(SettingRequest.class, account);
        final Map<String, String> map = new HashMap<>();
        map.put(key, value);
        request.setSettings(map);
        return request;
    }

    private static ProcessCircleRequest circle(final String account, final Action action, final String circleId) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, account);
        request.setAction(action);
        request.setCircleId(circleId);
        return request;
    }

    private static ProcessTrusteeRequest trustee(final String account, final Action action, final String circleId, final String memberId, final TrustLevel level) {
        final ProcessTrusteeRequest request = prepareRequest(ProcessTrusteeRequest.class, account);
        request.setAction(action);
        request.setCircleId(circleId);
        request.setMemberId(memberId);
        request.setTrustLevel(level);
        return request;
    }

    private MemberRole roleOf(final String account) {
        entityManager.flush();
        entityManager.clear();
        return dao.findMemberByName(account).getMemberRole();
    }

    private boolean circleExists(final String circleId) {
        entityManager.flush();
        entityManager.clear();
        return dao.find(CircleEntity.class, circleId) != null;
    }

    private TrusteeEntity trusteeOf(final String account, final String circleId) {
        entityManager.flush();
        entityManager.clear();
        final List<TrusteeEntity> found = entityManager.createQuery("select t from TrusteeEntity t where t.member.name = :name and t.circle.externalId = :circle", TrusteeEntity.class)
                .setParameter("name", account).setParameter("circle", circleId).getResultList();
        return found.isEmpty() ? null : found.getFirst();
    }

    private long invitations() {
        return entityManager.createQuery("select count(i) from InvitationEntity i", Long.class).getSingleResult();
    }

    /** The accounts with their roles, the Circles, the Trustees with their levels, the invitations and the settings. */
    private String stoneState() {
        entityManager.flush();
        entityManager.clear();
        final StringBuilder state = new StringBuilder();
        for (final MemberEntity member : entityManager.createQuery("select m from MemberEntity m order by m.id", MemberEntity.class).getResultList()) {
            state.append(member.getName()).append(':').append(member.getMemberRole()).append(';');
        }
        for (final CircleEntity circle : entityManager.createQuery("select c from CircleEntity c order by c.id", CircleEntity.class).getResultList()) {
            state.append(circle.getName()).append(';');
        }
        for (final TrusteeEntity trustee : entityManager.createQuery("select t from TrusteeEntity t order by t.id", TrusteeEntity.class).getResultList()) {
            state.append(trustee.getMember().getName()).append('@').append(trustee.getCircle().getName()).append(':').append(trustee.getTrustLevel()).append(';');
        }
        state.append(entityManager.createQuery("select i from InvitationEntity i", InvitationEntity.class).getResultList().size()).append(';');
        for (final SettingEntity setting : entityManager.createQuery("select s from SettingEntity s order by s.name", SettingEntity.class).getResultList()) {
            state.append(setting.getName()).append('=').append(setting.getSetting()).append(';');
        }
        return state.toString();
    }
}
