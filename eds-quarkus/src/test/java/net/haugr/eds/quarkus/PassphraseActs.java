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
package net.haugr.eds.quarkus;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;

import io.restassured.http.ContentType;
import io.restassured.response.ValidatableResponse;

/**
 * <p>The acts which need the passphrase of the account in the request, not
 * a Session (AUTH-4): creating an account, changing a role, deleting an
 * account or a Circle, adding a Trustee and changing the access of a Trustee.
 * The tests which only need the act done do it here, with the JSON
 * operation which carries the account name and the passphrase, both
 * Base64-encoded as the API takes them.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PassphraseActs {

    private PassphraseActs() {
        // Utility class, no instances.
    }

    /**
     * Creates an account with the passphrase the administrator knows (see {@link MadeMembers}).
     *
     * @param account    The administrator
     * @param credential The administrator's passphrase, Base64-encoded
     * @param name       The new account's name
     * @param made       The passphrase to make the account with, Base64-encoded
     * @return The new account's ID
     */
    static String createMember(final String account, final String credential, final String name, final String made) {
        return post("/members/createMember", account, credential, """
                "newAccountName": "%s", "newCredential": "%s"
                """.formatted(name, made)).extract().path("memberId");
    }

    static void alterMember(final String account, final String credential, final String memberId, final String role) {
        post("/members/alterMember", account, credential, """
                "memberId": "%s", "memberRole": "%s"
                """.formatted(memberId, role));
    }

    static void deleteMember(final String account, final String credential, final String memberId) {
        post("/members/deleteMember", account, credential, """
                "memberId": "%s"
                """.formatted(memberId));
    }

    static void deleteCircle(final String account, final String credential, final String circleId) {
        post("/circles/deleteCircle", account, credential, """
                "circleId": "%s"
                """.formatted(circleId));
    }

    static void addTrustee(final String account, final String credential, final String circleId, final String memberId, final String level) {
        post("/trustees/addTrustee", account, credential, """
                "circleId": "%s", "memberId": "%s", "trustLevel": "%s"
                """.formatted(circleId, memberId, level));
    }

    static void alterTrustee(final String account, final String credential, final String circleId, final String memberId, final String level) {
        post("/trustees/alterTrustee", account, credential, """
                "circleId": "%s", "memberId": "%s", "trustLevel": "%s"
                """.formatted(circleId, memberId, level));
    }

    /**
     * A JSON operation which must be refused: HTTP 200 and the given return code (the refusal is the outcome of the request).
     *
     * @param operation  The operation, e.g. {@code /circles/deleteCircle}
     * @param account    The account
     * @param credential The account's passphrase, Base64-encoded
     * @param fields     The other fields of the request
     * @param returnCode The return code expected
     */
    static void refused(final String operation, final String account, final String credential, final String fields, final int returnCode) {
        given().contentType(ContentType.JSON)
                .body("{\"accountName\": \"%s\", \"credential\": \"%s\", %s}".formatted(account, credential, fields.strip()))
                .when().post(operation)
                .then().statusCode(200).body("returnCode", equalTo(returnCode));
    }

    /** The JSON operation, with the credentials in its body, which must be done (HTTP 200 and the return code 200). */
    private static ValidatableResponse post(final String operation, final String account, final String credential, final String fields) {
        return given().contentType(ContentType.JSON)
                .body("{\"accountName\": \"%s\", \"credential\": \"%s\", %s}".formatted(account, credential, fields.strip()))
                .when().post(operation)
                .then().statusCode(200).body("returnCode", equalTo(200));
    }
}
