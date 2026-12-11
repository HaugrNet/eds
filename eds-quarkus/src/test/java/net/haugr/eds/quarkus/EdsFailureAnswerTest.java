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

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>The stone answers a failure which no endpoint caught with the EDS answer
 * (the mapper of eds-core is registered), and the answers of the HTTP layer
 * itself stay as they were: a body which isn't JSON is the client's fault, an
 * unknown path is not found, a media type which isn't taken is refused.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsFailureAnswerTest {

    @BeforeEach
    void apiRoot() {
        RestAssured.basePath = Constants.REST_API;
    }

    @Test
    void testTheAnswersOfTheHttpLayerStay() {
        given().contentType(ContentType.JSON).body("{\"accountName\": ").when().post("/members/login")
                .then().statusCode(400);
        given().when().get("/no-such-endpoint").then().statusCode(404);
        given().contentType(ContentType.TEXT).body("text").when().post("/members/login").then().statusCode(415);
    }

    @Test
    void testAnUploadWithoutASessionIsTheEdsAnswer() {
        given().contentType("application/octet-stream").body(new byte[4])
                .when().put("/data/{dataId}/content", "4c5bc2c6-0fa5-4c3a-9d1e-1a2b3c4d5e6f")
                .then().statusCode(ReturnCode.AUTHENTICATION_WARNING.getHttpCode())
                .body("returnCode", equalTo(ReturnCode.AUTHENTICATION_WARNING.getCode()));
    }
}
