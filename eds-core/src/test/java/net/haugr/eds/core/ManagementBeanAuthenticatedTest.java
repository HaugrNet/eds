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
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.requests.Authentication;
import net.haugr.eds.api.requests.FetchCircleRequest;
import net.haugr.eds.api.requests.SettingRequest;
import net.haugr.eds.api.responses.AuthenticateResponse;
import net.haugr.eds.api.responses.FetchCircleResponse;
import net.haugr.eds.api.responses.SettingResponse;
import net.haugr.eds.core.enums.StandardSetting;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;

/**
 * <p>This Test Class is testing the Authenticated Service Class.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.1
 */
final class ManagementBeanAuthenticatedTest extends DatabaseSetup {

    /**
     * If there was a problem with the database check, which is made initially,
     * then the isReady flag is set to false in the settings, and any request
     * should fail.
     */
    @Test
    void testRequestWhenNotReady() {
        final Settings mySettings = newSettings();
        final ManagementBean bean = prepareManagementBean(mySettings);
        mySettings.set(StandardSetting.IS_READY.getKey(), "false");

        final SettingRequest request = new SettingRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(Crypto.stringToBytes("Invalid Credentials"));

        final SettingResponse response = bean.settings(request);
        assertEquals(ReturnCode.DATABASE_ERROR.getCode(), response.getReturnCode());
        assertEquals("The Database is invalid, EDS neither can nor will work correctly until resolved.", response.getReturnMessage());
    }

    /**
     * A stone has no account to begin with, and no name for one: the first
     * who comes becomes its Stone Administrator, under the name given.
     * After that an unknown name is unknown, "admin" as any other.
     */
    @Test
    void testFirstAccountBecomesStoneAdministrator() {
        for (final net.haugr.eds.core.model.entities.MemberEntity member : dao.findAllAscending(net.haugr.eds.core.model.entities.MemberEntity.class, "id")) {
            dao.delete(member);
        }
        deleteCircles(entityManager);
        assertEquals(0L, dao.countMembers());
        final ManagementBean bean = prepareManagementBean();

        // Only a login (or the MasterKey request) claims the stone: its answer carries the account recovery code.
        final AuthenticateResponse notClaimed = bean.authenticated(prepareRequest(Authentication.class, "dude"));
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), notClaimed.getReturnCode(), notClaimed.getReturnMessage());
        assertEquals(0L, dao.countMembers());
        assertTrue(claimByLogin(bean, "dude").isOk());
        final AuthenticateResponse first = bean.authenticated(prepareRequest(Authentication.class, "dude"));
        assertEquals(ReturnCode.SUCCESS.getCode(), first.getReturnCode(), first.getReturnMessage());
        assertEquals(net.haugr.eds.api.common.MemberRole.ADMIN, dao.findMemberByName("dude").getMemberRole());
        assertEquals(1L, dao.countMembers());

        // The stone has an account now, so nobody else is made one by coming.
        for (final String name : new String[] { Constants.ADMIN_ACCOUNT, "sysop" }) {
            final AuthenticateResponse later = bean.authenticated(prepareRequest(Authentication.class, name));
            assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), later.getReturnCode());
            assertEquals("Cannot authenticate the Account from the given Credentials.", later.getReturnMessage());
        }
        assertEquals(1L, dao.countMembers());

        // And the first one is known again, by the passphrase it came with.
        assertEquals(ReturnCode.SUCCESS.getCode(), bean.authenticated(prepareRequest(Authentication.class, "dude")).getReturnCode());
        final Authentication wrong = prepareRequest(Authentication.class, "dude");
        wrong.setCredential(credentialOf("someone else"));
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), bean.authenticated(wrong).getReturnCode());
    }

    /**
     * The Stone Administrator may be claimed under the name admin in any case, never under a name which only looks like it
     * (a Cyrillic a), as no other account may take that name later; and a name whose fold is too long is no name.
     */
    @Test
    void testTheClaimOfAStoneIsRefusedForANameWhichLooksLikeAdmin() {
        for (final net.haugr.eds.core.model.entities.MemberEntity member : dao.findAllAscending(net.haugr.eds.core.model.entities.MemberEntity.class, "id")) {
            dao.delete(member);
        }
        deleteCircles(entityManager);
        final ManagementBean bean = prepareManagementBean();

        for (final String name : new String[] { "\u0430dmin", "adm1n", "\uFF41dmin", "\u00DF".repeat(38) }) {
            final net.haugr.eds.api.responses.ProcessMemberResponse refused = claimByLogin(bean, name);
            assertFalse(refused.isOk(), name);
            assertEquals(0L, dao.countMembers(), name);
        }
        assertTrue(claimByLogin(bean, "ADMIN").isOk());
        assertEquals(1L, dao.countMembers());
        assertEquals(net.haugr.eds.api.common.MemberRole.ADMIN, dao.findMemberByName("admin").getMemberRole());
    }

    @Test
    void testAuthenticateNullRequest() {
        final ManagementBean bean = prepareManagementBean();
        final Authentication request = null;

        // Null is passed on purpose, to check how it is refused.
        @SuppressWarnings("findbugs:NP_NULL_PARAM_DEREF_ALL_TARGETS_DANGEROUS")
        final AuthenticateResponse response = bean.authenticated(request);
        assertEquals(ReturnCode.VERIFICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("Cannot Process a NULL Object.", response.getReturnMessage());
    }

    @Test
    void testAuthenticate() {
        final ManagementBean bean = prepareManagementBean();
        final Authentication request = prepareRequest(Authentication.class, MEMBER_1);
        final AuthenticateResponse response = bean.authenticated(request);

        assertNotNull(response);
        assertTrue(response.isOk());
        assertEquals(ReturnCode.SUCCESS.getCode(), response.getReturnCode());
        assertEquals("member1 successfully authenticated.", response.getReturnMessage());
        assertEquals(MEMBER_1_ID, response.getMemberId());
    }

    @Test
    void testAccessWithInvalidPassword() {
        final ManagementBean bean = prepareManagementBean();
        final SettingRequest request = new SettingRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(Crypto.stringToBytes("Invalid Credentials"));

        final SettingResponse response = bean.settings(request);
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("Cannot authenticate the Account from the given Credentials.", response.getReturnMessage());
    }

    @Test
    void testAccessSettingsAsMember() {
        final ManagementBean bean = prepareManagementBean();
        final SettingRequest request = prepareRequest(SettingRequest.class, MEMBER_1);

        final SettingResponse response = bean.settings(request);
        assertEquals(ReturnCode.AUTHORIZATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("Cannot complete this request, as it is only allowed for the Stone Administrator.", response.getReturnMessage());
    }

    @Test
    void testAuthorizationWithInvalidCredentials() {
        final ManagementBean bean = prepareManagementBean();
        final FetchCircleRequest request = prepareRequest(FetchCircleRequest.class, MEMBER_5);
        request.setCredential(Crypto.stringToBytes("something wrong"));

        final FetchCircleResponse response = bean.fetchCircles(request);
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("Cannot authenticate the Account from the given Credentials.", response.getReturnMessage());
    }

    @Test
    void testAuthorizationWithCredentialTypingMistake() {
        final ManagementBean bean = prepareManagementBean();
        final FetchCircleRequest request = prepareRequest(FetchCircleRequest.class, MEMBER_5);
        request.setCredential(credentialOf(MEMBER_4));

        final FetchCircleResponse response = bean.fetchCircles(request);
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("Cannot authenticate the Account from the given Credentials.", response.getReturnMessage());
    }

    @Test
    void testFetchCirclesAsNonExistingMember() {
        final ManagementBean bean = prepareManagementBean();
        final FetchCircleRequest request = prepareRequest(FetchCircleRequest.class, "member6");

        final FetchCircleResponse response = bean.fetchCircles(request);
        assertEquals(ReturnCode.AUTHENTICATION_WARNING.getCode(), response.getReturnCode());
        assertEquals("Cannot authenticate the Account from the given Credentials.", response.getReturnMessage());
    }

    @Test
    void testAnUnknownNameIsAnsweredAsAWrongPassphraseAfterTheSameWork() {
        // Neither the answer nor the time may tell whether a name
        // exists; an unknown name derives a key as a known one does.
        final ManagementBean bean = prepareManagementBean();
        final Authentication wrong = prepareRequest(Authentication.class, MEMBER_1);
        wrong.setCredential(credentialOf("not the passphrase of member1"));
        Crypto.takePasswordKeyDerivationsOfThisThread();
        final AuthenticateResponse refused = bean.authenticated(wrong);
        final long derivedForWrong = Crypto.takePasswordKeyDerivationsOfThisThread();

        final AuthenticateResponse unknown = bean.authenticated(prepareRequest(Authentication.class, "nobody by this name"));
        final long derivedForUnknown = Crypto.takePasswordKeyDerivationsOfThisThread();

        assertEquals(refused.getReturnCode(), unknown.getReturnCode());
        assertEquals(refused.getReturnMessage(), unknown.getReturnMessage());
        assertEquals(1L, derivedForWrong);
        assertEquals(derivedForWrong, derivedForUnknown);
    }
}
