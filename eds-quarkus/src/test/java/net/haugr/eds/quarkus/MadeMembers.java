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
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * <p>An account which an administrator makes has the passphrase the
 * administrator knows, and its Member must choose their own before the stone
 * allows anything else (SECURITY.md). The tests which make an account for
 * their own use make it with {@link #madeWith(String)} and then let the
 * Member {@link #choose(String, String) choose} the passphrase the test goes on
 * with.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MadeMembers {

    private MadeMembers() {
        // Utility class, no instances.
    }

    /**
     * The passphrase an administrator makes the account with, for the
     * passphrase the Member will choose: another one, as the stone refuses the same.
     *
     * @param own The passphrase the Member chooses, Base64-encoded
     * @return The passphrase to make the account with, Base64-encoded
     */
    static String madeWith(final String own) {
        final String text = new String(Base64.getDecoder().decode(own), StandardCharsets.UTF_8);
        return Base64.getEncoder().encodeToString(("made " + text).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * The login of the administrator, which claims the test stone if it has no accounts yet: only a login (or the
     * MasterKey request) claims a stone, as its answer carries the account recovery code. A login of an account which
     * exists changes nothing the tests look at.
     *
     * @param account    The administrator's name
     * @param credential The administrator's passphrase, Base64-encoded
     */
    static void claimed(final String account, final String credential) {
        given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "%s", "credential": "%s"}
                        """.formatted(account, credential))
                .when().post("/members/login")
                .then().statusCode(200).body("returnCode", equalTo(200));
    }

    /**
     * The Member chooses their passphrase, as the first thing they do.
     *
     * @param account The account's name
     * @param own     The passphrase to choose, Base64-encoded
     */
    static void choose(final String account, final String own) {
        given().contentType(ContentType.JSON)
                .body("""
                        {"accountName": "%s", "credential": "%s", "newCredential": "%s"}
                        """.formatted(account, madeWith(own), own))
                .when().post("/members/updateMember")
                .then().statusCode(200).body("returnCode", equalTo(200));
    }
}
