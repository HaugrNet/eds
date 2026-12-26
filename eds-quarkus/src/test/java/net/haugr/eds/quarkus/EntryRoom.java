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

import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.response.ValidatableResponse;
import io.restassured.specification.RequestSpecification;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import net.haugr.eds.api.common.Constants;

/**
 * <p>A Circle with one feature, and a Member who writes its entries over the
 * resource API: made for a test, and removed with everything in it when it is
 * closed. The feature has the kinds {@code note}, which may be of 8 MB, and
 * {@code reply}, which is about a note.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class EntryRoom implements AutoCloseable {

    private static final String ADMIN = "admin";
    private static final String ADMIN_CREDENTIAL = encode("Admin-Passphrase-For-Testing-Only".getBytes(StandardCharsets.UTF_8));
    private static final String CREDENTIAL = encode("entry room member tkvfr.wzupb-48c17.6md2q_5x".getBytes(StandardCharsets.UTF_8));
    private static final String DECLARATION = """
            {"feature":"%s","version":1,"kinds":{\
            "note":{"add":"WRITE","change":["author"],"remove":["author"],"close":["author"],"size":8000000},\
            "reply":{"add":"WRITE","remove":["author"],"about":"note","size":100}}}""";

    private final String account;
    private final String memberId;
    private final String circleId;
    private final String feature;
    private final String session;

    /**
     * Makes the Member, the Circle and the feature.
     *
     * @param account The name of the Member, as it stands in a JSON text
     * @param feature The name of the feature
     */
    EntryRoom(final String account, final String feature) {
        RestAssured.basePath = Constants.REST_API;
        MadeMembers.claimed(ADMIN, ADMIN_CREDENTIAL);
        this.account = account;
        this.feature = feature;
        memberId = PassphraseActs.createMember(ADMIN, ADMIN_CREDENTIAL, account, MadeMembers.madeWith(CREDENTIAL));
        MadeMembers.choose(account, CREDENTIAL);
        session = login(account, CREDENTIAL);
        final String declaration = DECLARATION.formatted(feature).replace("\"", "\\\"");
        as(login(ADMIN, ADMIN_CREDENTIAL)).body("{\"declaration\": \"" + declaration + "\"}").when().put("/features/{feature}", feature).then().statusCode(200);
        circleId = as(session).body("{\"circleName\": \"Room of " + feature + "\"}").when().post("/circles").then().statusCode(200).extract().path("circleId");
        as(session).body("{\"state\": \"ON\"}").when().put("/circles/{circleId}/features/{feature}", circleId, feature).then().statusCode(200);
    }

    /** The path of the entries, below the root of the API. */
    String entries() {
        return "/circles/" + circleId + "/features/" + feature + "/entries";
    }

    /** The Session of the Member. */
    String session() {
        return session;
    }

    /** A request of the Member, with a JSON body if it has one. */
    RequestSpecification request() {
        return as(session);
    }

    /** Adds a note, which must be done. */
    ValidatableResponse note(final String content) {
        return request().body("{\"kind\": \"note\", \"content\": \"" + content + "\"}").when().post(entries()).then().statusCode(200);
    }

    /** Changes a note, or closes or opens it with the path {@code /closed}, which must be done. */
    ValidatableResponse change(final String entryId, final String path, final String body) {
        return request().body(body).when().put(entries() + '/' + entryId + path).then().statusCode(200);
    }

    /** Logs a Member in, on a connection of its own, and gives the Session. */
    static String login(final String account, final String credential) {
        return given().contentType(ContentType.JSON).body(loginBody(account, credential))
                .when().post("/members/login").then().statusCode(200).body("returnCode", equalTo(200)).extract().path("session");
    }

    /** The body of a login of the Member of this room. */
    String loginBody() {
        return loginBody(account, CREDENTIAL);
    }

    private static String loginBody(final String account, final String credential) {
        return "{\"accountName\": \"" + account + "\", \"credential\": \"" + credential + "\"}";
    }

    /** A content of so many bytes, as Base64. */
    static String content(final int bytes) {
        return encode(new byte[bytes]);
    }

    @Override
    public void close() {
        try {
            PassphraseActs.deleteCircle(account, CREDENTIAL, circleId);
        } finally {
            try {
                as(login(ADMIN, ADMIN_CREDENTIAL)).when().delete("/features/{feature}", feature).then().statusCode(200);
            } finally {
                PassphraseActs.deleteMember(ADMIN, ADMIN_CREDENTIAL, memberId);
            }
        }
    }

    private static RequestSpecification as(final String token) {
        return given().header("Authorization", "Bearer " + token).contentType(ContentType.JSON);
    }

    private static String encode(final byte[] value) {
        return Base64.getEncoder().encodeToString(value);
    }
}
