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
import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.agroal.api.AgroalDataSource;
import io.quarkus.agroal.DataSource;
import io.quarkus.scheduler.Scheduler;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.SanitizerBean;
import net.haugr.eds.core.services.ConflictFailures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>A stone whose pool of the database has no free connection answers a
 * request as busy, through the real chain of the pool, Hibernate
 * and the transaction manager, not as an error of the database (594) or of
 * the stone (500). The test holds every connection of the pool itself.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsStarvedPoolTest {

    // Beyond the size of the pool, so a pool which never refuses ends the loop.
    private static final int MARGIN = 10;
    private static final String SANITY_JOB = "eds-sanitizer";

    @Inject
    @DataSource("h2")
    AgroalDataSource pool;

    @Inject
    Scheduler scheduler;

    @Inject
    SanitizerBean sanitizer;

    @BeforeEach
    void apiRoot() {
        RestAssured.basePath = Constants.REST_API;
        scheduler.pause(SANITY_JOB);
    }

    /**
     * A sanity run which came while the test held the connections has failed, and the stone tells that until the next run,
     * also to the classes after this one, which use the same stone: so there is a next run.
     */
    @AfterEach
    void leaveASoundCheck() {
        sanitizer.sanitize();
        scheduler.resume(SANITY_JOB);
    }

    @Test
    void testAStoneWithoutAFreeConnectionIsBusyNotInError() {
        final List<Connection> held = new ArrayList<>();
        try {
            // Until the pool refuses, which it does after its own acquisition timeout.
            final int limit = pool.getConfiguration().connectionPoolConfiguration().maxSize() + MARGIN;
            SQLException last = null;
            for (int i = 0; (last == null) && (i < limit); i++) {
                try {
                    held.add(pool.getConnection());
                } catch (SQLException e) {
                    last = e;
                }
            }
            assertNotNull(last, "The pool still gave a connection after " + held.size());

            given().contentType(ContentType.JSON)
                    .body("""
                            {"accountName": "no-such-member", "credential": "AAAA"}
                            """)
                    .when().post("/members/login")
                    .then().statusCode(200)
                    .body("returnCode", equalTo(ReturnCode.SERVICE_BUSY.getCode()))
                    .body("returnMessage", equalTo(ConflictFailures.STARVED));
        } finally {
            held.forEach(EdsStarvedPoolTest::release);
        }
    }

    private static void release(final Connection connection) {
        try {
            connection.close();
        } catch (SQLException _) {
            // The pool takes it back or has it gone.
        }
    }
}
