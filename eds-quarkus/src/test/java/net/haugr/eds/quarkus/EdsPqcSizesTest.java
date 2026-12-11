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
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.KEM;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.ReturnCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * <p>PQC-1a through the REST layer and the real HTTP stack: the values of a post-quantum suite (hybrid
 * ML-KEM-1024 + P-384, the sizes the JDK makes) pass the request validation and the body classes, are stored
 * and read back. The key of a Member (two suites in one field) and the vault of expanded keys, a chamber
 * through every key version which fits and the one which does not, and 500 secrets of 2.4 KB in one request in
 * both forms of the operation, which is more than the 1 MiB of an ordinary JSON request. What the managers do
 * with them on H2 and PostgreSQL is the part of {@code AbstractPqcSizesTest} of eds-core.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class EdsPqcSizesTest {

    private static final String ADMIN_CREDENTIAL = encode("Admin-Passphrase-For-Testing-Only");
    private static final String MEMBER_CREDENTIAL = encode("pqc sizes member pjvgr.yxupm-37i23.8kq4h_9s");
    private static final String OWNER = "pqc-sizes-owner";
    private static final String CIRCLE_SECRETS = "/circles/{circleId}/secrets";
    private static final String SEPARATOR = ".";
    private static final int LARGEST_VERSION = 369;
    private static final int POINT_BYTES = 97;
    private static final int ONE_MIB = 1024 * 1024;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder B64U = Base64.getUrlEncoder().withoutPadding();

    @BeforeEach
    void apiRoot() {
        RestAssured.basePath = Constants.REST_API;
        MadeMembers.claimed("admin", ADMIN_CREDENTIAL);
    }

    @Test
    void testTheValuesOfASuiteTwoPassTheRestLayerAndAreReadBack() throws GeneralSecurityException {
        final String ownerId = PassphraseActs.createMember("admin", ADMIN_CREDENTIAL, OWNER, MadeMembers.madeWith(MEMBER_CREDENTIAL));
        MadeMembers.choose(OWNER, MEMBER_CREDENTIAL);
        final String session = login();

        // The key of the Member: a suite 2 key and a suite 1 key in one field, and the vault of expanded keys.
        final KeyPair mlkem = KeyPairGenerator.getInstance("ML-KEM-1024").generateKeyPair();
        final KeyPair ec = ecKey();
        final String suite2 = "eds-e2e:1:2:" + B64U.encodeToString(concat(tail(mlkem.getPublic().getEncoded(), 1568), point(ec)));
        final String suite1 = "eds-e2e:1:1:" + B64U.encodeToString(point(ec));
        final String publicKey = suite2 + SEPARATOR + suite1;
        assertTrue(suite2.length() == 2232 && publicKey.length() == 2232 + 1 + 12 + 130, "The key is of the size of the note: " + publicKey.length());
        final String vault = "{\"e2e\":1,\"suite\":2,\"salt\":\"" + B64U.encodeToString(random(32)) + "\",\"key\":\"" + B64U.encodeToString(random(3168 + 4896 + 48 + 28)) + "\"}";
        given().contentType(ContentType.JSON)
                .body("{\"accountName\": \"%s\", \"credential\": \"%s\", \"publicKey\": \"%s\", \"vault\": %s}".formatted(OWNER, MEMBER_CREDENTIAL, publicKey, quoted(vault)))
                .when().post("/members/updateMember").then().statusCode(200).body("returnCode", equalTo(200));
        as(session).when().get("/members/{memberId}", ownerId).then().statusCode(200)
                .body("members[0].publicKey", equalTo(publicKey)).body("members[0].vault", equalTo(vault));

        // A chamber through every key version which fits: each change is a request with the value of its version.
        final String chamberId = as(session).body("{\"circleName\": \"PQC Sizes Chamber\", \"chamber\": true, \"circleKey\": " + quoted(chamberValue(1)) + "}")
                .when().post("/circles").then().statusCode(200).extract().path("circleId");
        String value = chamberValue(1);
        for (int version = 2; version <= LARGEST_VERSION; version++) {
            value = chamberValue(version);
            as(session).body("{\"circleKey\": " + quoted(value) + ", \"keyVersion\": " + (version - 1) + "}")
                    .when().put(CIRCLE_SECRETS, chamberId).then().statusCode(200);
        }
        as(session).when().get("/circles/{circleId}", chamberId).then().statusCode(200).body("circles[0].circleKey", equalTo(value));
        // The next one is over the limit of 32768 characters: refused as an invalid request, and the value stays.
        as(session).body("{\"circleKey\": " + quoted(chamberValue(LARGEST_VERSION + 1)) + ", \"keyVersion\": " + LARGEST_VERSION + "}")
                .when().put(CIRCLE_SECRETS, chamberId).then().statusCode(ReturnCode.VERIFICATION_WARNING.getHttpCode());
        as(session).when().get("/circles/{circleId}", chamberId).then().statusCode(200).body("circles[0].circleKey", equalTo(value));

        // 500 secrets of suite 2 in one request pass the body class (more than 1 MiB) and the validation, in both forms; the
        // stone then says that its Members are no Trustees, which is its answer and not 413. One more is an invalid request.
        final String secret = wrap(mlkem, ec);
        final String body = secretsBody(secret, Constants.MAX_SECRETS_PER_REQUEST);
        assertTrue(body.length() > ONE_MIB, "The body is of " + body.length() + " bytes");
        final int unknown = ReturnCode.IDENTIFICATION_WARNING.getHttpCode();
        as(session).body(body).when().put(CIRCLE_SECRETS, chamberId).then().statusCode(unknown);
        given().contentType(ContentType.JSON)
                .body("{\"accountName\": \"%s\", \"credential\": \"%s\", \"circleId\": \"%s\", %s".formatted(OWNER, MEMBER_CREDENTIAL, chamberId, body.substring(1)))
                .when().post("/trustees/setSecrets").then().statusCode(200).body("returnCode", equalTo(unknown));
        as(session).body(secretsBody(secret, Constants.MAX_SECRETS_PER_REQUEST + 1)).when().put(CIRCLE_SECRETS, chamberId)
                .then().statusCode(ReturnCode.VERIFICATION_WARNING.getHttpCode());

        PassphraseActs.deleteCircle(OWNER, MEMBER_CREDENTIAL, chamberId);
        PassphraseActs.deleteMember("admin", ADMIN_CREDENTIAL, ownerId);
    }

    // =========================================================================
    // Internal helper methods
    // =========================================================================

    private static String secretsBody(final String secret, final int count) {
        final StringBuilder body = new StringBuilder("{\"secrets\": [");
        for (int i = 0; i < count; i++) {
            body.append((i > 0) ? "," : "").append("{\"memberId\": \"").append(UUID.randomUUID()).append("\", \"secret\": ").append(quoted(secret)).append('}');
        }
        return body.append("]}").toString();
    }

    /** The JSON of a wrap of suite 2: a real encapsulation (1568 bytes), an ephemeral P-384 point and a sealed room key. */
    private static String wrap(final KeyPair mlkem, final KeyPair ec) throws GeneralSecurityException {
        final byte[] ct = KEM.getInstance("ML-KEM").newEncapsulator(mlkem.getPublic()).encapsulate().encapsulation();
        return "{\"e2e\":1,\"suite\":2,\"by\":\"key\",\"version\":1,\"ct\":\"" + B64U.encodeToString(ct) + "\",\"epk\":\"" + B64U.encodeToString(point(ec))
                + "\",\"key\":\"" + B64U.encodeToString(random(60)) + "\"}";
    }

    /** The shared value of a chamber at the version, with a sealed room key of 60 bytes for each of the versions before it. */
    private static String chamberValue(final int version) {
        final StringBuilder earlier = new StringBuilder();
        for (int i = 1; i < version; i++) {
            earlier.append((i > 1) ? "," : "").append('"').append(i).append("\":\"").append(B64U.encodeToString(random(60))).append('"');
        }
        return "{\"e2e\":1,\"suite\":2,\"version\":" + version + ",\"earlier\":{" + earlier + "}}";
    }

    private static KeyPair ecKey() throws GeneralSecurityException {
        final KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp384r1"));
        return generator.generateKeyPair();
    }

    /** The uncompressed point of a P-384 key: 0x04, X and Y of 48 bytes each. */
    private static byte[] point(final KeyPair ec) {
        final ECPublicKey key = (ECPublicKey) ec.getPublic();
        final byte[] point = new byte[POINT_BYTES];
        point[0] = 4;
        final byte[] x = key.getW().getAffineX().toByteArray();
        final byte[] y = key.getW().getAffineY().toByteArray();
        System.arraycopy(x, Math.max(0, x.length - 48), point, 1 + Math.max(0, 48 - x.length), Math.min(48, x.length));
        System.arraycopy(y, Math.max(0, y.length - 48), point, 49 + Math.max(0, 48 - y.length), Math.min(48, y.length));
        return point;
    }

    private static byte[] tail(final byte[] bytes, final int length) {
        return Arrays.copyOfRange(bytes, bytes.length - length, bytes.length);
    }

    private static byte[] concat(final byte[] first, final byte[] second) {
        final byte[] both = Arrays.copyOf(first, first.length + second.length);
        System.arraycopy(second, 0, both, first.length, second.length);
        return both;
    }

    private static byte[] random(final int bytes) {
        final byte[] value = new byte[bytes];
        RANDOM.nextBytes(value);
        return value;
    }

    /** A text as a JSON string. */
    private static String quoted(final String text) {
        return '"' + text.replace("\"", "\\\"") + '"';
    }

    private static RequestSpecification as(final String session) {
        return given().header("Authorization", "Bearer " + session).contentType(ContentType.JSON);
    }

    private static String login() {
        return given().contentType(ContentType.JSON)
                .body("{\"accountName\": \"%s\", \"credential\": \"%s\"}".formatted(OWNER, MEMBER_CREDENTIAL))
                .when().post("/members/login")
                .then().statusCode(200).body("returnCode", equalTo(200))
                .extract().path("session");
    }

    private static String encode(final String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
}
