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
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The size of a page of entries over HTTP in the running stone (FEATURES.md, "Reading"): a page is bounded
 * by the bytes of its content as well as by the number of its entries. A page with more content than a page
 * may hold is refused, and the same entries are read in a smaller page, without the content, and one by
 * one.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsEntryPageTest {

    private static final String ADMIN_CREDENTIAL = encode("Admin-Passphrase-For-Testing-Only");
    private static final String MEMBER_CREDENTIAL = encode("page member pjvgr.yxupm-37i23.8kq4h_9s");
    private static final String ENTRIES = "/circles/{circleId}/features/{feature}/entries";
    private static final String ALBUM = "album";
    /** The content of a photo: thirteen of them are 26 MiB, more than the content of a page may be. */
    private static final int PHOTO_BYTES = 2 * 1024 * 1024;
    private static final int PHOTOS = 13;
    private static final String DECLARATION = """
            {"feature":"album","version":1,"kinds":{\
            "photo":{"add":"WRITE","size":2097152}}}""";

    @BeforeEach
    void apiRoot() {
        RestAssured.basePath = Constants.REST_API;
        MadeMembers.claimed("admin", ADMIN_CREDENTIAL);
    }

    @Test
    void testAPageWithMoreContentThanAPageMayHoldIsRefusedAndItsEntriesAreReadInSmallerPages() {
        final String admin = login("admin");
        final String memberId = PassphraseActs.createMember("admin", ADMIN_CREDENTIAL, "page-alice", MadeMembers.madeWith(MEMBER_CREDENTIAL));
        MadeMembers.choose("page-alice", MEMBER_CREDENTIAL);
        final String session = login("page-alice");
        as(admin).body(declaration()).when().put("/features/{feature}", ALBUM).then().statusCode(200);
        final String circleId = as(session).body("""
                        {"circleName": "Page Circle"}
                        """).when().post("/circles").then().statusCode(200).extract().path("circleId");
        as(session).body("""
                        {"state": "ON"}
                        """).when().put("/circles/{circleId}/features/{feature}", circleId, ALBUM).then().statusCode(200);
        try {
            final String photo = Base64.getEncoder().encodeToString(new byte[PHOTO_BYTES]);
            for (int i = 0; i < PHOTOS; i++) {
                as(session).body("{\"kind\": \"photo\", \"content\": \"" + photo + "\"}").when().post(ENTRIES, circleId, ALBUM).then().statusCode(200);
            }

            // The page of all of them is refused, with the status of the return code.
            as(session).when().get(ENTRIES, circleId, ALBUM)
                    .then().statusCode(ReturnCode.CONTENT_TOO_LARGE.getHttpCode())
                    .body("returnCode", equalTo(ReturnCode.CONTENT_TOO_LARGE.getCode()))
                    .body("returnMessage", equalTo("The page is too large: its content is more than 16 MiB as it is stored;"
                            + " ask for fewer entries, or without the content."));

            // Fewer entries: the page is given, each entry with its content.
            final List<String> contents = as(session).when().get(ENTRIES + "?limit=5", circleId, ALBUM)
                    .then().statusCode(200).extract().path("entries.content");
            assertEquals(5, contents.size());
            contents.forEach(content -> assertEquals(photo.length(), content.length()));
            // Without the content: the page of all of them is given, and an entry is read by itself.
            final List<String> ids = as(session).when().get(ENTRIES + "?content=false", circleId, ALBUM)
                    .then().statusCode(200).body("entries[0].content", nullValue()).extract().path("entries.entryId");
            assertEquals(PHOTOS, ids.size());
            final String one = as(session).when().get(ENTRIES + "/{entryId}", circleId, ALBUM, ids.getLast())
                    .then().statusCode(200).extract().path("entries[0].content");
            assertEquals(photo.length(), one.length());
        } finally {
            try {
                PassphraseActs.deleteCircle("page-alice", MEMBER_CREDENTIAL, circleId);
            } finally {
                try {
                    as(admin).when().delete("/features/{feature}", ALBUM).then().statusCode(200);
                } finally {
                    PassphraseActs.deleteMember("admin", ADMIN_CREDENTIAL, memberId);
                }
            }
        }
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private static String declaration() {
        return "{\"declaration\": \"" + DECLARATION.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}";
    }

    private static RequestSpecification as(final String session) {
        return given().header("Authorization", "Bearer " + session).contentType(ContentType.JSON);
    }

    private static String login(final String account) {
        final String credential = "admin".equals(account) ? ADMIN_CREDENTIAL : MEMBER_CREDENTIAL;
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
