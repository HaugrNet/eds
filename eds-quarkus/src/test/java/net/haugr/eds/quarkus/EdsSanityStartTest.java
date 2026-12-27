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
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.path.json.JsonPath;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.Utilities;
import net.haugr.eds.core.SanitizerBean;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.managers.MasterKeyManager;
import net.haugr.eds.core.model.Settings;
import org.eclipse.microprofile.config.ConfigProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The sanity check after the start in the stone as it runs, with its database and its transactions: the first tick of the
 * {@link SanitizerSchedule} marks a damaged Data Object which is due, also while the stone is locked, and the health
 * of the management port tells it.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsSanityStartTest {

    private static final String ADMIN_CREDENTIAL = encode("Admin-Passphrase-For-Testing-Only");
    private static final String MEMBER = "sanity-start-member";
    private static final String MEMBER_CREDENTIAL = encode("Member-Passphrase-For-Testing-Only");

    @Inject
    EntityManager entityManager;

    @Inject
    SanitizerBean sanitizerBean;

    @Inject
    DatabaseStartup databaseStartup;

    @BeforeEach
    void apiRoot() {
        RestAssured.basePath = Constants.REST_API;
        MadeMembers.claimed("admin", ADMIN_CREDENTIAL);
    }

    @Test
    void testTheFirstTickAfterTheStartMarksADamagedObjectOnALockedStone() throws Exception {
        assertTrue(databaseStartup.isStartOver());
        assertHealth(200, 0);
        final String memberId = post("/members/createMember", """
                {"accountName": "admin", "credential": "%s", "newAccountName": "%s", "newCredential": "%s"}
                """.formatted(ADMIN_CREDENTIAL, MEMBER, MadeMembers.madeWith(MEMBER_CREDENTIAL))).getString("memberId");
        MadeMembers.choose(MEMBER, MEMBER_CREDENTIAL);
        final String circleId = post("/circles/createCircle", """
                {"accountName": "admin", "credential": "%s", "circleName": "Sanity Start Circle", "memberId": "%s"}
                """.formatted(ADMIN_CREDENTIAL, memberId)).getString("circleId");
        final String dataId = post("/data/addData", """
                {"accountName": "%s", "credential": "%s", "circleId": "%s", "dataName": "damaged", "data": "%s"}
                """.formatted(MEMBER, MEMBER_CREDENTIAL, circleId, encode("some content"))).getString("dataId");
        damage(dataId);
        final String secret = Base64.getEncoder().encodeToString(MasterKey.readMasterKeySecretFromUrl(System.getProperty(MasterKeyManager.MASTERKEY_URL_PROPERTY)));

        MasterKey.getInstance().lock();
        try {
            new SanitizerSchedule(sanitizerBean, databaseStartup, Settings.getInstance(), Utilities::newDate).runSanitizing();

            assertFalse(MasterKey.getInstance().isUnlocked(), "the stone was locked all the time");
            assertEquals("FAILED", statusOf(dataId));
            assertHealth(503, 1);
        } finally {
            post("/masterKey", """
                    {"accountName": "admin", "credential": "%s", "secret": "%s"}
                    """.formatted(ADMIN_CREDENTIAL, secret));
            post("/data/deleteData", """
                    {"accountName": "%s", "credential": "%s", "dataId": "%s"}
                    """.formatted(MEMBER, MEMBER_CREDENTIAL, dataId));
            sanitizerBean.recount();
        }
        assertHealth(200, 0);
    }

    /** Changes the stored checksum, so the content does not match it, and makes the object due for a check. */
    private void damage(final String dataId) {
        final int changed = QuarkusTransaction.requiringNew().call(() -> entityManager
                .createNativeQuery("UPDATE eds_data SET checksum = 'not a checksum', sanity_checked = DATE '2000-01-01' WHERE metadata_id = (SELECT id FROM eds_metadata WHERE external_id = ?)")
                .setParameter(1, dataId).executeUpdate());
        assertEquals(1, changed);
    }

    private String statusOf(final String dataId) {
        return QuarkusTransaction.requiringNew().call(() -> String.valueOf(entityManager
                .createNativeQuery("SELECT sanity_status FROM eds_data WHERE metadata_id = (SELECT id FROM eds_metadata WHERE external_id = ?)")
                .setParameter(1, dataId).getSingleResult()));
    }

    private static void assertHealth(final int status, final int failed) {
        final int port = ConfigProvider.getConfig().getOptionalValue("quarkus.management.test-port", Integer.class).orElse(9001);
        given().basePath("").port(port).when().get("/q/health/group/sanity").then().statusCode(status)
                .body("checks[0].data.failedObjects", equalTo(failed))
                .body("checks[0].data.failedObjectsKnown", equalTo(true))
                .body("checks[0].data.checkFailed", equalTo(false));
    }

    private static JsonPath post(final String path, final String body) {
        return given().contentType(ContentType.JSON).body(body).when().post(path).then().statusCode(200).body("returnCode", equalTo(200)).extract().jsonPath();
    }

    private static String encode(final String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
}
