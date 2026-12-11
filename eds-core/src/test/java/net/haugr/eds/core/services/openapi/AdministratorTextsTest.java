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
package net.haugr.eds.core.services.openapi;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.AnnotatedElement;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.api.requests.ProcessMemberRequest;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.junit.jupiter.api.Test;

/**
 * The texts of the contract say who may do what as the code has it since
 * ACCESS-1: most acts are for an administrator (the role ADMIN), and only the
 * settings, the features, the Data Types, the role of an account and the
 * deletion of another account are for the Stone Administrator.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class AdministratorTextsTest {

    private static String body(final String tag, final String operation) {
        return OperationDocs.load(tag).get(operation).body();
    }

    private static String schemaOf(final AnnotatedElement element) {
        return element.getAnnotation(Schema.class).description();
    }

    @Test
    void testAnyAdministratorMayFetchTheTrusteesOfAnotherMember() {
        final String text = body("Trustees", "POST /trustees/fetchTrustees");

        assertFalse(text.contains("Other Members than the requester: Stone Administrator only."));
        assertTrue(text.contains("Other Members than the requester: an administrator only."));
    }

    @Test
    void testEveryAdministratorGetsAllCirclesAndTheSettingStays() {
        final String text = body("Circles", "POST /circles/fetchCircles");

        assertFalse(text.contains("Returns all Circles to the Stone Administrator."));
        assertTrue(text.contains("Returns all Circles to every administrator."));
        assertTrue(text.contains("`eds.show.all.circles`"));
    }

    @Test
    void testEveryAdministratorGetsTheSanityFailuresOfAllCircles() {
        final String text = body("Sanity", "POST /sanitized");

        assertFalse(text.contains("the Stone Administrator gets the failures in all Circles"));
        assertTrue(text.contains("an administrator gets the failures in all Circles"));
    }

    @Test
    void testSysopIsTheRoleAdminAndNotTheStoneAdministrator() {
        final String text = schemaOf(TrustLevel.class);

        assertFalse(text.contains("SYSOP means the Stone Administrator"));
        assertTrue(text.contains("SYSOP means an administrator"));
    }

    @Test
    void testTheInvitationNeedsACircleOnlyForWhoIsNoAdministrator() throws NoSuchFieldException {
        final String text = schemaOf(ProcessMemberRequest.class.getDeclaredField("circleId"));

        assertFalse(text.contains("Required for Members who aren't the Stone Administrator"));
        assertTrue(text.contains("Required unless the Member has the role ADMIN"));
    }

    @Test
    void testTheCauseOfAuthorizationNamesTheStoneAdministratorOnlyForItsActs() {
        final String text = ReturnCodeCauses.of(ReturnCode.AUTHORIZATION_WARNING);

        assertFalse(text.contains("required role (Stone Administrator)"));
        assertFalse(text.contains("MasterKey operation"));
        assertFalse(text.contains("deletion of another account"));
        assertTrue(text.contains("the Data Types and the role of an account)"));
        assertTrue(text.contains("lacks the required role (an administrator"));
    }
}
