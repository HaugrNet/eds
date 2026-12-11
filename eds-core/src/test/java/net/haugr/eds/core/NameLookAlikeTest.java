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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.haugr.eds.api.common.Action;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.NameForms;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.api.requests.Authentication;
import net.haugr.eds.api.requests.ProcessCircleRequest;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import net.haugr.eds.api.responses.AuthenticateResponse;
import net.haugr.eds.api.responses.ProcessCircleResponse;
import net.haugr.eds.api.responses.ProcessMemberResponse;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.model.entities.CaseFolding;
import net.haugr.eds.core.model.entities.MemberEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;

/**
 * <p>Two accounts, or two Circles, can't have names which look the same: not
 * by another script's letter (a Cyrillic {@code а} for the Latin {@code a}),
 * not by a digit or a bar for a letter, not by the full-width forms, not by
 * signs which only change how a letter is drawn, and no name looks like
 * {@code admin}. The race for such a pair, which the database decides, is in
 * {@code AbstractNameRaceTest}; here are the answers the checks give.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class NameLookAlikeTest extends DatabaseSetup {

    private static final String PASSPHRASE = "A new passphrase, with 1 digit!";
    private static final String LOOKS_LIKE = "An Account with the requested AccountName exists already, or has a name which looks like it.";
    private static final String CIRCLE_LOOKS_LIKE = "A Circle with the requested name exists already, or has a name which looks like it.";
    private static final String ADMIN_KEPT = "The account name admin, and any name which looks like it, is kept for the Stone Administrator.";
    /** The name and a name which looks like it, with a different folded form (so the skeleton is what answers). */
    private static final List<String[]> PAIRS = List.of(
            new String[] {"alice", "аlice"}, new String[] {"scope", "ѕсоре"}, new String[] {"Bob", "Βob"},
            new String[] {"BOB", "ΒΟΒ"}, new String[] {"Hans", "Ηans"}, new String[] {"Maria", "Μaria"},
            new String[] {"Nina", "ΝΙΝΑ"}, new String[] {"Zara", "Ζara"}, new String[] {"alice", "a1ice"},
            new String[] {"alice", "aIice"}, new String[] {"alice", "aǀice"}, new String[] {"alice", "alɪce"},
            new String[] {"alice", "aℓice"}, new String[] {"alice", "ａlice"}, new String[] {"a2b", "a٢b"},
            new String[] {"alice", "ali̇ce"}, new String[] {"alice", "alі̇ce"}, new String[] {"jan", "ј̇an"},
            new String[] {"alice", "aliceͅ"}, new String[] {"a🐦", "a🐦️"},
            new String[] {"á", "á́"}, new String[] {"moe", "m0e"}, new String[] {"ola", "0la"});

    private ProcessMemberResponse create(final String by, final String name) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, by);
        request.setAction(Action.CREATE);
        request.setNewAccountName(name);
        request.setNewCredential(Crypto.stringToBytes(PASSPHRASE));

        return prepareManagementBean().processMember(request);
    }

    private ProcessMemberResponse invite(final String by, final String name) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, by);
        request.setAction(Action.INVITE);
        request.setNewAccountName(name);
        request.setCircleId(Constants.ADMIN_ACCOUNT.equals(by) ? null : CIRCLE_1_ID);
        request.setTrustLevel(TrustLevel.READ);

        return prepareManagementBean().processMember(request);
    }

    private ProcessMemberResponse rename(final String by, final String name) {
        final ProcessMemberRequest request = prepareRequest(ProcessMemberRequest.class, by);
        request.setAction(Action.UPDATE);
        request.setNewAccountName(name);

        return prepareManagementBean().processMember(request);
    }

    private ProcessCircleResponse createCircle(final String name) {
        final ProcessCircleRequest request = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        request.setAction(Action.CREATE);
        request.setCircleName(name);

        return prepareManagementBean().processCircle(request);
    }

    /** A prefix which makes a pair its own: letters which look like no other, so the pairs never meet. */
    private static String own(final int index) {
        return "qvwxyz".charAt(index % 6) + "" + "qvwxyz".charAt(index / 6) + "k ";
    }

    // =========================================================================
    // Accounts
    // =========================================================================

    @Test
    void testAnAccountWhichLooksLikeAnotherIsRefusedByCreateAndInvite() {
        for (int i = 0; i < PAIRS.size(); i++) {
            final String name = own(i) + PAIRS.get(i)[0];
            final String lookAlike = own(i) + PAIRS.get(i)[1];
            assertNotEquals("", NameForms.skeleton(name), name);
            assertEquals(NameForms.skeleton(name), NameForms.skeleton(lookAlike), name);

            final ProcessMemberResponse made = create(Constants.ADMIN_ACCOUNT, name);
            assertTrue(made.isOk(), name + ": " + made.getReturnMessage());

            final ProcessMemberResponse refused = create(Constants.ADMIN_ACCOUNT, lookAlike);
            assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), refused.getReturnCode(), lookAlike + ": " + refused.getReturnMessage());
            assertEquals(LOOKS_LIKE, refused.getReturnMessage(), lookAlike);

            // An invitation, by the Stone Administrator and by the Administrator of a Circle, the same.
            for (final String inviter : List.of(Constants.ADMIN_ACCOUNT, MEMBER_1)) {
                final ProcessMemberResponse invited = invite(inviter, lookAlike);
                assertEquals(ReturnCode.CONSTRAINT_ERROR.getCode(), invited.getReturnCode(), inviter + " " + lookAlike + ": " + invited.getReturnMessage());
                assertEquals(LOOKS_LIKE, invited.getReturnMessage());
            }
            assertNull(dao.findMemberByName(lookAlike), lookAlike);
        }
    }

    @Test
    void testAPendingInvitationHoldsTheNamesWhichLookLikeIt() {
        assertTrue(invite(Constants.ADMIN_ACCOUNT, "wq pending alice").isOk());

        final ProcessMemberResponse invited = invite(Constants.ADMIN_ACCOUNT, "wq pending a1ice");
        assertEquals(ReturnCode.CONSTRAINT_ERROR.getCode(), invited.getReturnCode(), invited.getReturnMessage());
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), create(Constants.ADMIN_ACCOUNT, "wq pending аlice").getReturnCode());
        assertNull(dao.findMemberByName("wq pending a1ice"));
    }

    @Test
    void testAnExpiredInvitationIsReplacedByANameWhichLooksLikeIt() {
        final ProcessMemberResponse first = invite(Constants.ADMIN_ACCOUNT, "wq expired alice");
        assertTrue(first.isOk(), first.getReturnMessage());
        final MemberEntity old = dao.findMemberByName("wq expired alice");
        old.setInvitationExpire(Utilities.newDate().minusMinutes(1));
        dao.save(old);

        final ProcessMemberResponse again = invite(Constants.ADMIN_ACCOUNT, "wq expired a1ice");
        assertTrue(again.isOk(), again.getReturnMessage());
        // The row was renamed: one account, under the new name, and no account under the old.
        assertNull(dao.findMemberByName("wq expired alice"));
        assertNotNull(dao.findMemberByName("wq expired a1ice"));
        assertEquals(first.getMemberId(), again.getMemberId());
    }

    @Test
    void testARenameToANameWhichLooksLikeAnotherAccountIsRefused() {
        assertTrue(create(Constants.ADMIN_ACCOUNT, "wq taken name").isOk());

        for (final String name : List.of("wq t\u0430ken name", "wq taken n\u0430me", "WQ TAKEN NAME", "wq taken name\u0345")) {
            final ProcessMemberResponse refused = rename(MEMBER_3, name);
            assertEquals(ReturnCode.CONSTRAINT_ERROR.getCode(), refused.getReturnCode(), name + ": " + refused.getReturnMessage());
            // The same name in another case is the name, and the answer says so; a look-alike is not the name.
            final boolean sameName = CaseFolding.of(name).equals(CaseFolding.of("wq taken name"));
            assertEquals(sameName ? "The new Account Name already exists." : LOOKS_LIKE, refused.getReturnMessage(), name.codePoints().boxed().toList().toString());
        }
        assertNotNull(dao.findMemberByName(MEMBER_3));
    }

    @Test
    void testAnAccountMayTakeALookAlikeOfItsOwnName() {
        // The account itself is no other account: its own name in another case, or with a look-alike letter.
        assertTrue(rename(MEMBER_3, "Member3").isOk());
        assertNotNull(dao.findMemberByName("member3"));
        assertTrue(rename(MEMBER_3, "mеmber3").isOk());
        assertNotNull(dao.findMemberByName("mеmber3"));
        assertNull(dao.findMemberByName("member3"));
    }

    // =========================================================================
    // admin
    // =========================================================================

    @Test
    void testNoNameWhichLooksLikeAdminIsMadeInvitedOrTaken() {
        final List<String> names = List.of("аdmin", "Αdmin", "аԁmіn", "adm1n", "Adm1n", "ADM1N", "ａｄｍｉｎ", "admln", "admіn",
                "admin\u0345", "admi\u0307n");
        for (final String name : names) {
            assertEquals(NameForms.skeleton("admin"), NameForms.skeleton(name), name);

            final ProcessMemberResponse made = create(Constants.ADMIN_ACCOUNT, name);
            assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), made.getReturnCode(), name + ": " + made.getReturnMessage());
            assertEquals(ADMIN_KEPT, made.getReturnMessage(), name);

            final ProcessMemberResponse invited = invite(Constants.ADMIN_ACCOUNT, name);
            assertEquals(ADMIN_KEPT, invited.getReturnMessage(), name);

            final ProcessMemberResponse renamed = rename(MEMBER_3, name);
            assertEquals(ADMIN_KEPT, renamed.getReturnMessage(), name);
            assertNull(dao.findMemberByName(name), name);
        }
        // The account of the Stone Administrator is untouched, and so is the other account.
        assertNotNull(dao.findMemberByName(Constants.ADMIN_ACCOUNT));
        assertNotNull(dao.findMemberByName(MEMBER_3));
    }

    /** The reservation keeps new accounts from the name; the account which holds it may still be invited into a Circle. */
    @Test
    void testTheStoneAdministratorIsStillAddedToACircleByItsName() {
        final ProcessMemberResponse added = invite(MEMBER_1, Constants.ADMIN_ACCOUNT);
        assertTrue(added.isOk(), added.getReturnMessage());
    }

    @Test
    void testTheStoneAdministratorMayNotRenameToALookAlikeOfAdminButKeepsTheNameItself() {
        // The Stone Administrator may write its own name in any case, as the claim does ...
        assertTrue(rename(Constants.ADMIN_ACCOUNT, "ADMIN").isOk());
        // ... but not a name which merely looks like it.
        final ProcessMemberResponse refused = rename(Constants.ADMIN_ACCOUNT, "adm1n");
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), refused.getReturnCode(), refused.getReturnMessage());
        final ProcessMemberResponse cyrillic = rename(Constants.ADMIN_ACCOUNT, "аdmin");
        assertEquals(ReturnCode.ILLEGAL_ACTION.getCode(), cyrillic.getReturnCode(), cyrillic.getReturnMessage());
    }

    // =========================================================================
    // The fold: one name, whatever the case, and the same fold at login
    // =========================================================================

    @Test
    void testNamesWhichFoldToOneNameAreOneAccountAndTheLoginFindsItWhicheverWay() {
        assertTrue(create(Constants.ADMIN_ACCOUNT, "wq Straße owner").isOk());

        for (final String name : List.of("WQ STRASSE OWNER", "wq straẞe owner", "wq strasse owner", "WQ STRAßE OWNER")) {
            assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), create(Constants.ADMIN_ACCOUNT, name).getReturnCode(), name);
            assertNotNull(dao.findMemberByName(name), name);

            final Authentication login = prepareRequest(Authentication.class, name);
            login.setCredential(Crypto.stringToBytes(PASSPHRASE));
            final AuthenticateResponse answer = prepareManagementBean().authenticated(login);
            // The account an administrator made has to choose its own passphrase first: so the name was found.
            assertEquals(ReturnCode.PASSPHRASE_CHANGE_REQUIRED.getCode(), answer.getReturnCode(), name + ": " + answer.getReturnMessage());
        }
    }

    // =========================================================================
    // A name whose folded forms do not fit its column
    // =========================================================================

    @Test
    void testANameWhoseFoldIsTooLongIsRefusedEverywhere() {
        // 38 sharp s fold to 76 letters, one more than the column holds: refused, never cut.
        final String name = "ß".repeat(38);
        final ProcessMemberResponse made = create(Constants.ADMIN_ACCOUNT, name);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), made.getReturnCode(), made.getReturnMessage());
        assertTrue(made.getReturnMessage().contains("too long once case and look-alike forms are folded"), made.getReturnMessage());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), invite(Constants.ADMIN_ACCOUNT, name).getReturnCode());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), rename(MEMBER_3, name).getReturnCode());
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), createCircle(name).getReturnCode());
        assertNull(dao.findMemberByName(name));

        // 37 fit.
        final String fits = "ß".repeat(37);
        assertTrue(create(Constants.ADMIN_ACCOUNT, fits).isOk());
        assertTrue(createCircle(fits).isOk());
        assertNotNull(dao.findCircleByName(fits));
    }

    // =========================================================================
    // Circles
    // =========================================================================

    @Test
    void testACircleWhichLooksLikeAnotherIsRefusedAndMayBeRenamedToItsOwnLookAlike() {
        for (int i = 0; i < PAIRS.size(); i++) {
            final String name = "Room " + own(i) + PAIRS.get(i)[0];
            final String lookAlike = "Room " + own(i) + PAIRS.get(i)[1];
            assertTrue(createCircle(name).isOk(), name);

            final ProcessCircleResponse refused = createCircle(lookAlike);
            assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), refused.getReturnCode(), lookAlike + ": " + refused.getReturnMessage());
            assertEquals(CIRCLE_LOOKS_LIKE, refused.getReturnMessage(), lookAlike);
            assertNull(dao.findCircleByName(lookAlike), lookAlike);
        }

        // A rename to the name of another Circle's look-alike is refused, to its own look-alike it is not.
        final ProcessCircleResponse mine = createCircle("Rename qvk circle");
        assertTrue(mine.isOk());
        final ProcessCircleRequest toOther = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        toOther.setAction(Action.UPDATE);
        toOther.setCircleId(mine.getCircleId());
        toOther.setCircleName("Room " + own(0) + "аlice");
        assertEquals(ReturnCode.IDENTIFICATION_WARNING.getCode(), prepareManagementBean().processCircle(toOther).getReturnCode());

        final ProcessCircleRequest toOwn = prepareRequest(ProcessCircleRequest.class, MEMBER_1);
        toOwn.setAction(Action.UPDATE);
        toOwn.setCircleId(mine.getCircleId());
        toOwn.setCircleName("Rename qvk c1rcle");
        final ProcessCircleResponse renamed = prepareManagementBean().processCircle(toOwn);
        assertTrue(renamed.isOk(), renamed.getReturnMessage());
        assertEquals("Rename qvk c1rcle", dao.findCircleByName("Rename qvk c1rcle").getName());
    }
}
