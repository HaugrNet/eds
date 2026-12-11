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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.core.model.entities.CircleEntity;
import net.haugr.eds.core.model.entities.KeyEntity;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The seal of a key row (R9-CRYPTO-1, criteria 4 and 16) in the stone as it runs, with the enhanced entities of
 * Quarkus: the check of the seal reads the ID of the Circle from the lazy association and does not load the row of
 * the Circle. Every
 * request which loads a Trustee or a content row loads its key row, so this is on the path of every request.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class KeyRowSealTest {

    private static final String ADMIN_CREDENTIAL = encode("Admin-Passphrase-For-Testing-Only");
    private static final String MEMBER_CREDENTIAL = encode("Member-Passphrase-For-Testing-Only");

    @Inject
    EntityManager entityManager;

    @BeforeEach
    void apiRoot() {
        RestAssured.basePath = Constants.REST_API;
        MadeMembers.claimed("admin", ADMIN_CREDENTIAL);
    }

    @Test
    void testTheSealCheckDoesNotLoadTheCircle() {
        final String memberId = given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "admin", "credential": "%s",
                         "newAccountName": "seal-member", "newCredential": "%s"}
                        """.formatted(ADMIN_CREDENTIAL, MadeMembers.madeWith(MEMBER_CREDENTIAL)))
                .when().post("/members/createMember")
                .then().statusCode(200)
                .body("returnCode", equalTo(200))
                .extract().path("memberId");
        MadeMembers.choose("seal-member", MEMBER_CREDENTIAL);
        given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "admin", "credential": "%s", "circleName": "Seal Circle", "memberId": "%s"}
                        """.formatted(ADMIN_CREDENTIAL, memberId))
                .when().post("/circles/createCircle")
                .then().statusCode(200)
                .body("returnCode", equalTo(200));
        final Number minimum = QuarkusTransaction.requiringNew().call(() ->
                (Number) entityManager.createNativeQuery("SELECT MIN(id) FROM eds_keys").getSingleResult());
        assertNotNull(minimum);
        final Long keyId = minimum.longValue();
        final Statistics statistics = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class)
                .getStatistics();

        statistics.clear();
        statistics.setStatisticsEnabled(true);
        try {
            final KeyEntity key = QuarkusTransaction.requiringNew()
                    .call(() -> entityManager.find(KeyEntity.class, keyId));

            assertNotNull(key);
            assertTrue(key.isSealed());
            assertEquals(1L, statistics.getPrepareStatementCount(), "One statement, on eds_keys.");
            assertEquals(0L, statistics.getEntityStatistics(CircleEntity.class.getName()).getLoadCount(),
                    "The Circle was not loaded.");
            assertEquals(1L, statistics.getEntityStatistics(KeyEntity.class.getName()).getLoadCount());
        } finally {
            statistics.setStatisticsEnabled(false);
        }
    }

    private static String encode(final String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
}
