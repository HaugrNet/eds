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
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.response.ValidatableResponse;
import io.restassured.specification.RequestSpecification;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import net.haugr.eds.api.common.Constants;
import org.junit.jupiter.api.BeforeEach;
import net.haugr.eds.api.common.ReturnCode;
import org.junit.jupiter.api.Test;

/**
 * <p>The ID-based resource API over HTTP (BEHAVIOUR.md, "Two styles of request"): session
 * authentication with the Authorization header, IDs in the path, and the
 * HTTP status of the Return Code.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsResourceApiTest {

    private static final String ADMIN_CREDENTIAL = encode("Admin-Passphrase-For-Testing-Only");
    private static final String MEMBER_CREDENTIAL = encode("resource member pjvgr.yxupm-37i23.8kq4h_9s");
    private static final String MESSAGE = "returnMessage";
    private static final String NEEDS_PASSPHRASE = "authenticating with Passphrase";
    private static final String GUARDED = "guarded";
    private static final String FEATURE_PATH = "/features/{feature}";
    private static final String DECLARE_PATH = "/features/declareFeature";
    private static final String UNKNOWN_ID = "4c5bc2c6-0fa5-4c3a-9d1e-1a2b3c4d5e6f";

    @BeforeEach
    void apiRoot() {
        // The REST API is below Constants.REST_API; Quarkus only knows the root
        // of the application.
        RestAssured.basePath = Constants.REST_API;
        MadeMembers.claimed("admin", ADMIN_CREDENTIAL);
    }

    @Test
    void testSettingsReadsWithOmittedEmptyAndNullMaps() {
        final String body = """
                {"accountName": "admin", "credential": "%s"%s}
                """;
        final Object omitted = given().contentType(ContentType.JSON).body(body.formatted(ADMIN_CREDENTIAL, ""))
                .when().post("/settings").then().statusCode(200).body("returnCode", equalTo(200))
                .body("settings", notNullValue()).extract().path("settings");
        for (final String value : new String[] { "{}", "null" }) {
            given().contentType(ContentType.JSON).body(body.formatted(ADMIN_CREDENTIAL, ", \"settings\": " + value))
                    .when().post("/settings").then().statusCode(200).body("returnCode", equalTo(200))
                    .body("settings", equalTo(omitted));
        }
    }

    @Test
    void testResources() {
        final String admin = login("admin", ADMIN_CREDENTIAL);

        // Members: create (the passphrase's JSON operation), read (GET), role (the same).
        final String ownerId = PassphraseActs.createMember("admin", ADMIN_CREDENTIAL, "resource-owner", MadeMembers.madeWith(MEMBER_CREDENTIAL));
        final String otherId = PassphraseActs.createMember("admin", ADMIN_CREDENTIAL, "resource-other", MadeMembers.madeWith(MEMBER_CREDENTIAL));
        MadeMembers.choose("resource-owner", MEMBER_CREDENTIAL);
        MadeMembers.choose("resource-other", MEMBER_CREDENTIAL);
        membersReadAndRole(admin, ownerId, otherId);

        // Circles: create, read, update; an unknown Circle is 404.
        final String owner = login("resource-owner", MEMBER_CREDENTIAL);
        final String circleId = as(owner).body("""
                        {"circleName": "Resource Circle"}
                        """).when().post("/circles")
                .then().statusCode(200).extract().path("circleId");
        final String targetId = as(owner).body("""
                        {"circleName": "Resource Target"}
                        """).when().post("/circles")
                .then().statusCode(200).extract().path("circleId");
        version(owner);
        circles(owner, circleId);
        chambers(owner, ownerId, circleId);
        trustees(owner, circleId, otherId);
        data(owner, circleId, targetId);
        dataTypes(admin, owner);
        refused(owner);
        secondAdministrator(ownerId, otherId, circleId);
        sessionRefusedForTheGuardedActs(admin, owner, otherId, circleId);

        // Clean up: the Circles and the Members.
        PassphraseActs.deleteCircle("resource-owner", MEMBER_CREDENTIAL, circleId);
        PassphraseActs.deleteCircle("resource-owner", MEMBER_CREDENTIAL, targetId);
        PassphraseActs.deleteMember("admin", ADMIN_CREDENTIAL, otherId);
        PassphraseActs.deleteMember("admin", ADMIN_CREDENTIAL, ownerId);
    }

    /**
     * Replacing the declaration of a feature can ask for the passphrase, which only the JSON operation carries: it
     * answers 200 with the outcome in returnCode, the resource form the HTTP status.
     */
    @Test
    void testReplacingAFeatureCanAskForThePassphrase() {
        final int asksForThePassphrase = ReturnCode.VERIFICATION_WARNING.getHttpCode();
        final String admin = login("admin", ADMIN_CREDENTIAL);
        try {
            passphraseForActs("true");

            // A new feature is offered with the Session; replacing it is refused, by both forms.
            as(admin).body(declaration(1)).when().put(FEATURE_PATH, GUARDED).then().statusCode(200);
            as(admin).body(declaration(2)).when().put(FEATURE_PATH, GUARDED)
                    .then().statusCode(asksForThePassphrase).body(MESSAGE, containsString(NEEDS_PASSPHRASE));
            declareFeature("\"credentialType\": \"SESSION\", \"credential\": \"%s\"".formatted(admin), 2)
                    .body("returnCode", equalTo(asksForThePassphrase)).body(MESSAGE, containsString(NEEDS_PASSPHRASE));

            // A wrong passphrase is the answer of a wrong login, and the Session stays good.
            declareFeature("\"accountName\": \"admin\", \"credential\": \"%s\"".formatted(encode("not the passphrase")), 2)
                    .body("returnCode", equalTo(ReturnCode.AUTHENTICATION_WARNING.getCode()));
            as(admin).when().get("/features").then().statusCode(200).body(versionOf(GUARDED), equalTo(1));

            // The resource form takes no credentials from the body.
            given().contentType(ContentType.JSON).body("""
                            {"accountName": "admin", "credential": "%s", "declaration": "{}"}
                            """.formatted(ADMIN_CREDENTIAL)).when().put(FEATURE_PATH, GUARDED)
                    .then().statusCode(ReturnCode.AUTHENTICATION_WARNING.getHttpCode());

            // The passphrase replaces it.
            declareFeature("\"accountName\": \"admin\", \"credential\": \"%s\"".formatted(ADMIN_CREDENTIAL), 2)
                    .body("returnCode", equalTo(200)).body("features[0].version", equalTo(2));
            as(admin).when().get("/features").then().statusCode(200).body(versionOf(GUARDED), equalTo(2));

            // Without the name it is refused as an invalid request, without a body as every JSON operation is.
            given().contentType(ContentType.JSON).body("""
                            {"accountName": "admin", "credential": "%s"}
                            """.formatted(ADMIN_CREDENTIAL)).when().post(DECLARE_PATH)
                    .then().statusCode(200).body("returnCode", equalTo(ReturnCode.VERIFICATION_WARNING.getCode()));
            given().contentType(ContentType.JSON).when().post(DECLARE_PATH).then().statusCode(400);
        } finally {
            passphraseForActs("false");
            as(admin).when().delete(FEATURE_PATH, GUARDED);
        }
    }

    private static void passphraseForActs(final String value) {
        given().contentType(ContentType.JSON).body("""
                        {"accountName": "admin", "credential": "%s", "settings": {"eds.auth.acts.need.passphrase": "%s"}}
                        """.formatted(ADMIN_CREDENTIAL, value)).when().post("/settings")
                .then().statusCode(200).body("returnCode", equalTo(200)).body("settings['eds.auth.acts.need.passphrase']", equalTo(value));
    }

    private static ValidatableResponse declareFeature(final String credentials, final int version) {
        return given().contentType(ContentType.JSON)
                .body("{" + credentials + ", \"feature\": \"" + GUARDED + "\", " + declaration(version).substring(1))
                .when().post(DECLARE_PATH)
                .then().statusCode(200);
    }

    /** The body with the declaration of the feature. */
    private static String declaration(final int version) {
        return "{\"declaration\": " + quoted("{\"feature\": \"" + GUARDED + "\", \"version\": " + version
                + ", \"kinds\": {\"note\": {\"add\": \"WRITE\", \"size\": 100}}}") + "}";
    }

    private static String versionOf(final String feature) {
        return "features.find { it.name == '" + feature + "' }.version";
    }

    /** Members: read (GET), and the role (the JSON operation with the passphrase). */
    private static void membersReadAndRole(final String admin, final String ownerId, final String otherId) {
        as(admin).when().get("/members/{memberId}", ownerId)
                .then().statusCode(200).body("members[0].accountName", equalTo("resource-owner"));
        as(admin).when().get("/members").then().statusCode(200).body("members.memberId", hasItem(otherId));
        PassphraseActs.alterMember("admin", ADMIN_CREDENTIAL, otherId, "ADMIN");
    }

    /** Anybody gets the version and whether it is persistent; the database and the ceiling are for a Session. */
    private static void version(final String session) {
        given().contentType(ContentType.JSON).body("{}").when().post("/version")
                .then().statusCode(200).body("version", notNullValue()).body("database", nullValue())
                .body("persistent", notNullValue()).body("storageCeiling", nullValue());
        // A token which is no Session is no failure: the liveness check answers as for anybody.
        given().contentType(ContentType.JSON).header("Authorization", "Bearer " + encode("not a session")).body("{}").when().post("/version")
                .then().statusCode(200).body("version", notNullValue()).body("database", nullValue());
        as(session).body("{}").when().post("/version")
                .then().statusCode(200).body("version", notNullValue()).body("database", notNullValue())
                .body("persistent", notNullValue()).body("storageCeiling", notNullValue());
    }

    /** Circles: read and update; an unknown Circle is 404. */
    private static void circles(final String owner, final String circleId) {
        as(owner).when().get("/circles").then().statusCode(200).body("circles.circleId", hasItem(circleId));
        as(owner).body("""
                        {"circleName": "Renamed Circle", "circleId": "%s"}
                        """.formatted(UNKNOWN_ID)).when().put("/circles/{circleId}", circleId)
                .then().statusCode(200);
        as(owner).when().get("/circles/{circleId}", circleId)
                .then().statusCode(200).body("circles[0].circleName", equalTo("Renamed Circle"));
        as(owner).when().get("/circles/{circleId}", UNKNOWN_ID)
                .then().statusCode(404).body("returnCode", equalTo(404));
        // An id in upper case is the id, in the path, and is not 'not found'.
        as(owner).when().get("/circles/{circleId}", circleId.toUpperCase())
                .then().statusCode(200).body("circles[0].circleName", equalTo("Renamed Circle"))
                .body("circles[0].circleId", equalTo(circleId));
    }

    /**
     * The kind of a Circle is chosen at its creation and kept; every answer tells it; the refusals have their
     * HTTP codes (405 for the act which is not allowed, 406 for an invalid request, 412 for a wrong version).
     */
    private static void chambers(final String owner, final String ownerId, final String roomId) {
        final int illegal = ReturnCode.ILLEGAL_ACTION.getHttpCode();
        final int invalid = ReturnCode.VERIFICATION_WARNING.getHttpCode();
        final int precondition = ReturnCode.PRECONDITION_FAILED.getHttpCode();
        final String one = "{\"e2e\":1,\"version\":1}";
        final String two = "{\"e2e\":1,\"version\":2}";
        final String three = "{\"e2e\":1,\"version\":3}";
        final String secret = "\"secrets\": [{\"memberId\": \"" + ownerId + "\", \"secret\": \"for-the-owner\"}]";

        // A room takes no shared value, a chamber needs the first one; nothing is made by a refusal.
        as(owner).body("{\"circleName\": \"Resource Refused\", \"circleKey\": \"free text\"}").when().post("/circles")
                .then().statusCode(illegal);
        as(owner).body("{\"circleName\": \"Resource Refused\", \"chamber\": true}").when().post("/circles")
                .then().statusCode(invalid);
        as(owner).body("{\"circleName\": \"Resource Refused\", \"chamber\": true, \"circleKey\": " + quoted(two) + "}").when().post("/circles")
                .then().statusCode(invalid);
        final String chamberId = as(owner).body("{\"circleName\": \"Resource Chamber\", \"chamber\": true, \"circleKey\": " + quoted(one) + "}")
                .when().post("/circles").then().statusCode(200).extract().path("circleId");

        // The answer of the Circle tells the kind, the room's too.
        as(owner).when().get("/circles/{circleId}", chamberId).then().statusCode(200)
                .body("circles[0].chamber", equalTo(true)).body("circles[0].circleKey", equalTo(one));
        as(owner).when().get("/circles/{circleId}", roomId).then().statusCode(200)
                .body("circles[0].chamber", equalTo(false)).body("circles[0].circleKey", nullValue());
        // A list carries no shared value, only the answer for one Circle does; a malformed id is refused.
        as(owner).when().get("/circles").then().statusCode(200)
                .body("circles.find { it.circleId == '" + chamberId + "' }.chamber", equalTo(true))
                .body("circles.find { it.circleId == '" + chamberId + "' }.circleKey", nullValue());
        as(owner).when().get("/circles/{circleId}", "not-an-id").then().statusCode(invalid);
        // An upper-case id answers the Circle like the lower-case one; an unknown id answers as a Circle the requester may not see.
        as(owner).when().get("/circles/{circleId}", chamberId.toUpperCase()).then().statusCode(200)
                .body("circles[0].circleId", equalTo(chamberId)).body("circles[0].circleKey", equalTo(one));

        // The kind never changes, and an update carries no shared value.
        as(owner).body("{\"chamber\": false}").when().put("/circles/{circleId}", chamberId).then().statusCode(illegal);
        as(owner).body("{\"chamber\": true}").when().put("/circles/{circleId}", roomId).then().statusCode(illegal);
        as(owner).body("{\"chamber\": true, \"circleName\": \"Resource Chamber\"}").when().put("/circles/{circleId}", chamberId).then().statusCode(200);
        as(owner).body("{\"circleKey\": " + quoted(two) + "}").when().put("/circles/{circleId}", chamberId).then().statusCode(illegal);
        as(owner).body("{\"circleKey\": " + quoted(one) + "}").when().put("/circles/{circleId}", roomId).then().statusCode(illegal);

        // The shared value goes with the secrets: a room refuses it, a chamber takes the stored version or the next.
        as(owner).body("{" + secret + ", \"circleKey\": " + quoted(one) + "}").when().put("/circles/{circleId}/secrets", roomId).then().statusCode(illegal);
        as(owner).body("{" + secret + ", \"circleKey\": " + quoted(three) + "}").when().put("/circles/{circleId}/secrets", chamberId).then().statusCode(precondition);
        as(owner).body("{" + secret + ", \"circleKey\": \"free text\"}").when().put("/circles/{circleId}/secrets", chamberId).then().statusCode(invalid);
        as(owner).body("{" + secret + ", \"keyVersion\": 0}").when().put("/circles/{circleId}/secrets", chamberId).then().statusCode(precondition);
        as(owner).body("{" + secret + ", \"keyVersion\": 1}").when().put("/circles/{circleId}/secrets", chamberId).then().statusCode(200);
        as(owner).body("{" + secret + ", \"keyVersion\": 1, \"circleKey\": " + quoted(two) + "}").when().put("/circles/{circleId}/secrets", chamberId).then().statusCode(200);
        as(owner).when().get("/circles/{circleId}", chamberId).then().statusCode(200)
                .body("circles[0].chamber", equalTo(true)).body("circles[0].circleKey", equalTo(two));

        PassphraseActs.deleteCircle("resource-owner", MEMBER_CREDENTIAL, chamberId);
    }

    /** A text as a JSON string. */
    private static String quoted(final String text) {
        return '"' + text.replace("\"", "\\\"") + '"';
    }

    private static void trustees(final String owner, final String circleId, final String otherId) {
        // Trustees of the Circle.
        PassphraseActs.addTrustee("resource-owner", MEMBER_CREDENTIAL, circleId, otherId, "READ");
        as(owner).when().get("/circles/{circleId}/trustees", circleId)
                .then().statusCode(200).body("trustees.memberId", hasItem(otherId));
        // Upper case in the path (here and in the next request), and the stone answers with the lower case id.
        as(owner).when().get("/circles/{circleId}/trustees", circleId.toUpperCase())
                .then().statusCode(200).body("trustees.memberId", hasItem(otherId));
        as(owner).body("""
                        {"secret": "wrapped-for-the-other"}
                        """).when().put("/circles/{circleId}/trustees/{memberId}", circleId.toUpperCase(), otherId.toUpperCase())
                .then().statusCode(200);
        PassphraseActs.alterTrustee("resource-owner", MEMBER_CREDENTIAL, circleId, otherId, "WRITE");
        as(owner).when().delete("/circles/{circleId}/trustees/{memberId}", circleId, otherId)
                .then().statusCode(200);
        // Secrets need either secrets or the Circle Key.
        as(owner).body("""
                        {"secrets": []}
                        """).when().put("/circles/{circleId}/secrets", circleId)
                .then().statusCode(ReturnCode.VERIFICATION_WARNING.getHttpCode());
    }

    /**
     * An administrator who is not the Stone Administrator (resource-other, made one above) reads the settings, but
     * changes none, deletes no account, runs no Circle it is not an administrator of, offers no feature and changes no Data
     * Type; a Circle it made itself, it runs: it is its administrator.
     */
    private static void secondAdministrator(final String ownerId, final String otherId, final String circleId) {
        final int refused = ReturnCode.AUTHORIZATION_WARNING.getHttpCode();
        final String settings = """
                {"accountName": "resource-other", "credential": "%s", "settings": %s}
                """;
        given().contentType(ContentType.JSON).body(settings.formatted(MEMBER_CREDENTIAL, "{}"))
                .when().post("/settings").then().statusCode(200).body("returnCode", equalTo(200));
        // The settings request is a JSON operation: it answers 200, with the outcome in returnCode.
        given().contentType(ContentType.JSON).body(settings.formatted(MEMBER_CREDENTIAL, "{\"eds.system.locale\": \"DA\"}"))
                .when().post("/settings").then().statusCode(200).body("returnCode", equalTo(refused));

        final String other = login("resource-other", MEMBER_CREDENTIAL);
        PassphraseActs.refused("/members/deleteMember", "resource-other", MEMBER_CREDENTIAL, "\"memberId\": \"%s\"".formatted(ownerId),
                ReturnCode.AUTHORIZATION_WARNING.getCode());
        as(other).body("""
                        {"circleName": "Taken over"}
                        """).when().put("/circles/{circleId}", circleId).then().statusCode(refused);
        as(other).when().put("/circles/{circleId}/rotation", circleId).then().statusCode(refused);
        PassphraseActs.refused("/circles/deleteCircle", "resource-other", MEMBER_CREDENTIAL, "\"circleId\": \"%s\"".formatted(circleId),
                ReturnCode.AUTHORIZATION_WARNING.getCode());
        as(other).body("""
                        {"trustLevel": "READ"}
                        """).when().put("/circles/{circleId}/trustees/{memberId}", circleId, ownerId).then().statusCode(refused);
        as(other).when().delete("/circles/{circleId}/trustees/{memberId}", circleId, ownerId).then().statusCode(refused);
        as(other).body("""
                        {"declaration": "{}"}
                        """).when().put(FEATURE_PATH, "notes").then().statusCode(refused);
        as(other).body("""
                        {"type": "Resource test type"}
                        """).when().put("/dataTypes/{typeName}", "second-admin-type").then().statusCode(refused);

        // The Member it names is ignored: it owns the Circle, and as its administrator it runs it.
        final String ownCircleId = as(other).body("""
                        {"circleName": "Made by the second administrator", "memberId": "%s"}
                        """.formatted(ownerId)).when().post("/circles")
                .then().statusCode(200).extract().path("circleId");
        as(other).when().get("/circles/{circleId}/trustees", ownCircleId)
                .then().statusCode(200).body("trustees.memberId", hasItem(otherId)).body("trustees.size()", equalTo(1));
        as(other).when().put("/circles/{circleId}/rotation", ownCircleId).then().statusCode(200);
        // A Circle the requester may not see answers as an unknown one does.
        final int notFound = ReturnCode.IDENTIFICATION_WARNING.getHttpCode();
        final String owner = login("resource-owner", MEMBER_CREDENTIAL);
        as(owner).when().get("/circles/{circleId}", ownCircleId).then().statusCode(notFound).body("returnCode", equalTo(notFound));
        as(owner).when().get("/circles/{circleId}", UNKNOWN_ID).then().statusCode(notFound).body("returnCode", equalTo(notFound));
        PassphraseActs.deleteCircle("resource-other", MEMBER_CREDENTIAL, ownCircleId);
    }

    /**
     * The acts which need the passphrase are refused for a Session in the JSON form (HTTP 200 and the return code 406),
     * and nothing is done; a wrong passphrase is HTTP 200 and the return code 401, so a client which holds a Session is not
     * logged out by it. The resource forms of five of them are not in the contract any more (405: the path exists for the
     * reads); the one resource form which is left, the Trustee's secret, refuses a trust level with HTTP 406.
     */
    private static void sessionRefusedForTheGuardedActs(final String admin, final String owner, final String otherId, final String circleId) {
        final int notWithASession = ReturnCode.VERIFICATION_WARNING.getHttpCode();
        final int gone = 405;
        as(admin).body("""
                        {"newAccountName": "made-by-session", "newCredential": "%s"}
                        """.formatted(MadeMembers.madeWith(MEMBER_CREDENTIAL))).when().post("/members").then().statusCode(gone);
        as(admin).body("""
                        {"memberRole": "STANDARD"}
                        """).when().put("/members/{memberId}", otherId).then().statusCode(gone);
        as(admin).when().delete("/members/{memberId}", otherId).then().statusCode(gone);
        as(owner).when().delete("/circles/{circleId}", circleId).then().statusCode(gone);
        as(owner).body("""
                        {"memberId": "%s", "trustLevel": "READ"}
                        """.formatted(UNKNOWN_ID)).when().post("/circles/{circleId}/trustees", circleId).then().statusCode(gone);
        as(owner).body("""
                        {"trustLevel": "READ"}
                        """).when().put("/circles/{circleId}/trustees/{memberId}", circleId, otherId).then().statusCode(notWithASession).body(MESSAGE, containsString(NEEDS_PASSPHRASE));

        // The JSON forms with a Session in the body: the same refusal, as the outcome of the request, by the account which may do the act.
        for (final String act : new String[] { "/members/createMember", "/members/deleteMember", "/members/alterMember", "/circles/deleteCircle",
                "/trustees/addTrustee", "/trustees/alterTrustee" }) {
            final String session = act.startsWith("/members/") ? admin : owner;
            given().contentType(ContentType.JSON).body("""
                            {"credentialType": "SESSION", "credential": "%s", "newAccountName": "made-by-session", "newCredential": "%s", "memberRole": "STANDARD",
                            "memberId": "%s", "circleId": "%s", "trustLevel": "READ"}
                            """.formatted(session, MadeMembers.madeWith(MEMBER_CREDENTIAL), otherId, circleId)).when().post(act)
                    .then().statusCode(200).body("returnCode", equalTo(notWithASession)).body(MESSAGE, containsString(NEEDS_PASSPHRASE));
        }
        given().contentType(ContentType.JSON).body("""
                        {"credentialType": "SESSION", "credential": "%s", "settings": {"eds.system.locale": "DA"}}
                        """.formatted(admin)).when().post("/settings")
                .then().statusCode(200).body("returnCode", equalTo(notWithASession)).body(MESSAGE, containsString(NEEDS_PASSPHRASE));

        // A wrong passphrase is the answer of a wrong login, and the Session stays good.
        given().contentType(ContentType.JSON).body("""
                        {"accountName": "resource-owner", "credential": "%s", "circleId": "%s"}
                        """.formatted(encode("not the passphrase"), circleId)).when().post("/circles/deleteCircle")
                .then().statusCode(200).body("returnCode", equalTo(ReturnCode.AUTHENTICATION_WARNING.getCode())).body(MESSAGE, containsString("Cannot authenticate"));
        as(owner).when().get("/circles/{circleId}", circleId).then().statusCode(200);

        // Nothing was done.
        as(admin).when().get("/members/{memberId}", otherId).then().statusCode(200).body("members[0].memberRole", equalTo("ADMIN"));
    }

    private static void data(final String owner, final String circleId, final String targetId) {
        // Data: add, list with size, metadata without content, update, copy,
        // move and delete.
        final String dataId = as(owner).body("""
                        {"circleId": "%s", "dataName": "note", "data": "%s"}
                        """.formatted(circleId, encode("twelve bytes"))).when().post("/data")
                .then().statusCode(200).extract().path("dataId");
        as(owner).queryParam("circleId", circleId).when().get("/data")
                .then().statusCode(200).body("metadata.find { it.dataId == '%s' }.size".formatted(dataId), equalTo(12));
        // A page of the listing, and of a single Data Object.
        as(owner).queryParam("circleId", circleId).queryParam("pageNumber", 1).queryParam("pageSize", 1).when().get("/data")
                .then().statusCode(200).body("metadata.size()", equalTo(1));
        as(owner).queryParam("pageNumber", 1).queryParam("pageSize", 10).when().get("/data/{dataId}", dataId)
                .then().statusCode(200).body("metadata[0].dataName", equalTo("note"));
        as(owner).when().get("/data/{dataId}", dataId)
                .then().statusCode(200)
                .body("metadata[0].dataName", equalTo("note"))
                .body("metadata[0].size", equalTo(12))
                .body("data", nullValue());
        as(owner).body("""
                        {"dataName": "renamed note"}
                        """).when().put("/data/{dataId}", dataId)
                .then().statusCode(200);
        final String copyId = as(owner).body("""
                        {"targetCircleId": "%s"}
                        """.formatted(targetId)).when().post("/data/{dataId}/copy", dataId)
                .then().statusCode(200).extract().path("dataId");
        as(owner).when().get("/data/{dataId}", copyId)
                .then().statusCode(200).body("metadata[0].circleId", equalTo(targetId));
        as(owner).body("""
                        {"targetCircleId": "%s", "dataName": "moved note"}
                        """.formatted(targetId)).when().post("/data/{dataId}/move", dataId)
                .then().statusCode(200);
        as(owner).when().get("/data/{dataId}", dataId).then().statusCode(404);
        as(owner).when().delete("/data/{dataId}", copyId).then().statusCode(200);
        as(owner).when().get("/data/{dataId}", copyId).then().statusCode(404);
    }

    private static void dataTypes(final String admin, final String owner) {
        // Data Types: of the whole stone, so changed by an administrator only;
        // everyone with a Circle reads them.
        as(owner).body("""
                        {"type": "Resource test type"}
                        """).when().put("/dataTypes/{typeName}", "resource-type")
                .then().statusCode(403).body("returnCode", equalTo(403));
        as(admin).body("""
                        {"type": "Resource test type"}
                        """).when().put("/dataTypes/{typeName}", "resource-type")
                .then().statusCode(200).body("dataType.typeName", equalTo("resource-type"));
        as(owner).when().get("/dataTypes").then().statusCode(200).body("dataTypes.typeName", hasItem("resource-type"));
        as(owner).when().delete("/dataTypes/{typeName}", "resource-type").then().statusCode(403);
        as(admin).when().delete("/dataTypes/{typeName}", "resource-type").then().statusCode(200);
    }

    private static void refused(final String owner) {
        // Invalid input, and missing or wrong authentication, with their
        // HTTP status; credentials in the body don't replace the session.
        as(owner).body("{}").when().post("/circles")
                .then().statusCode(406).body("returnCode", equalTo(406));
        given().when().get("/circles").then().statusCode(401).body("returnCode", equalTo(401));
        given().header("Authorization", "Bearer " + encode("no such session")).when().get("/circles")
                .then().statusCode(401);
        given().contentType(ContentType.JSON).body("""
                        {"accountName": "admin", "credential": "%s"}
                        """.formatted(ADMIN_CREDENTIAL)).when().get("/circles")
                .then().statusCode(401);
    }

    /**
     * The served specification is the checked-in contract, byte for byte
     * (BEHAVIOUR.md, "Rules of the contract"), without authentication.
     */
    @Test
    void testSpecificationIsTheContract() throws IOException {
        final byte[] served = given().when().get("/openapi.json")
                .then().statusCode(200).contentType(ContentType.JSON)
                .extract().asByteArray();
        assertArrayEquals(Files.readAllBytes(Path.of("..", "eds-api", "src", "main", "resources", "openapi.json")), served);
    }

    private static RequestSpecification as(final String session) {
        return given().header("Authorization", "Bearer " + session).contentType(ContentType.JSON);
    }

    private static String login(final String account, final String credential) {
        return given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "%s", "credential": "%s"}
                        """.formatted(account, credential))
                .when().post("/members/login")
                .then().statusCode(200).body("returnCode", equalTo(200))
                .extract().path("session");
    }

    private static String encode(final String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
}
