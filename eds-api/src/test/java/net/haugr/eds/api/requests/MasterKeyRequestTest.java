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
package net.haugr.eds.api.requests;

import static net.haugr.eds.api.TestUtilities.convert;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import java.io.File;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * @author Kim Jensen
 * @since EDS 1.0
 */
final class MasterKeyRequestTest {

    @Test
    void testClass() {
        final String secret = "secret";
        final String url = "https://my.super.secret.url/to/a/master/key";

        final MasterKeyRequest request = new MasterKeyRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(convert(Constants.ADMIN_ACCOUNT));
        request.setSecret(convert(secret));
        request.setUrl(url);

        assertEquals(secret, convert(request.getSecret()));
        assertEquals(url, request.getUrl());
    }

    @Test
    void testClassFlow() {
        final String secret = "secret";
        final MasterKeyRequest request = new MasterKeyRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(convert(Constants.ADMIN_ACCOUNT));
        request.setSecret(convert(secret));

        final Map<String, String> errors = request.validate();
        assertTrue(errors.isEmpty());
        assertEquals("secret", convert(request.getSecret()));
    }

    @Test
    void testEmptyClass() {
        final MasterKeyRequest request = new MasterKeyRequest();

        final Map<String, String> errors = request.validate();
        assertEquals(3, errors.size());
        assertEquals("The Session (Credential) is missing.", errors.get(Constants.FIELD_CREDENTIAL));
        assertEquals("Either the secret or the URL must be given to alter the MasterKey.", errors.get(Constants.FIELD_SECRET));
        assertEquals("Either the secret or the URL must be given to alter the MasterKey.", errors.get(Constants.FIELD_URL));
    }

    @Test
    void testSettingBothSecretAndUrl() {
        final MasterKeyRequest request = new MasterKeyRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(convert(Constants.ADMIN_ACCOUNT));
        request.setSecret(convert("secret"));
        request.setUrl("url");

        final Map<String, String> errors = request.validate();
        assertEquals(2, errors.size());
        assertEquals("Either the secret or the URL must be given to alter the MasterKey.", errors.get(Constants.FIELD_SECRET));
        assertEquals("Either the secret or the URL must be given to alter the MasterKey.", errors.get(Constants.FIELD_URL));
    }

    @Test
    void testInvalidSecret() {
        final MasterKeyRequest request = new MasterKeyRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(convert(Constants.ADMIN_ACCOUNT));
        request.setSecret(convert(""));

        final Map<String, String> errors = request.validate();
        assertEquals(1, errors.size());
        assertEquals("The secret for the MasterKey is missing.", errors.get(Constants.FIELD_SECRET));
    }

    @Test
    void testValidHttpUrl() {
        final MasterKeyRequest request = new MasterKeyRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(convert(Constants.ADMIN_ACCOUNT));
        request.setUrl("https://javadog.io/");

        final Map<String, String> errors = request.validate();
        assertTrue(errors.isEmpty());
    }

    @Test
    void testValidFileUrl() {
        final MasterKeyRequest request = new MasterKeyRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(convert(Constants.ADMIN_ACCOUNT));
        request.setUrl("file://" + File.separator + System.getProperty("java.io.tmpdir") + File.separator + "file_name.dat");

        final Map<String, String> errors = request.validate();
        assertTrue(errors.isEmpty());
    }

    @ValueSource(strings = {
            "",
            "protocol:///path/to/file",
            "/path/to/file",
            "https://weird.domain.name/not\tAllowed\nPath"
    })
    @ParameterizedTest
    void testProtocolUrl(final String url) {
        final MasterKeyRequest request = new MasterKeyRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(convert(Constants.ADMIN_ACCOUNT));
        request.setUrl(url);

        final Map<String, String> errors = request.validate();
        assertEquals(1, errors.size());
        // A fixed message: the URL may hold a secret, and the answer is logged.
        assertEquals("The URL field is invalid.", errors.get(Constants.FIELD_URL));
    }

    /** The next MasterKey is optional, and a body without it validates as before. */
    @Test
    void testTheNextSecretIsOptional() {
        final MasterKeyRequest request = new MasterKeyRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(convert(Constants.ADMIN_ACCOUNT));
        request.setSecret(convert("secret"));
        assertNull(request.getNextSecret());
        assertTrue(request.validate().isEmpty());

        request.setNextSecret(convert("the next secret"));
        assertArrayEquals(convert("the next secret"), request.getNextSecret());
        assertTrue(request.validate().isEmpty());
    }

    /** The next MasterKey is given with the secret only: not with a URL, and not alone. */
    @Test
    void testTheNextSecretGoesNeitherWithTheUrlNorAlone() {
        final MasterKeyRequest withUrl = new MasterKeyRequest();
        withUrl.setAccountName(Constants.ADMIN_ACCOUNT);
        withUrl.setCredential(convert(Constants.ADMIN_ACCOUNT));
        withUrl.setUrl("https://javadog.io/");
        withUrl.setNextSecret(convert("the next secret"));
        assertEquals(Map.of(Constants.FIELD_NEXT_SECRET, "The next MasterKey is given together with the secret of the current one, not with a URL."),
                withUrl.validate());

        final MasterKeyRequest alone = new MasterKeyRequest();
        alone.setAccountName(Constants.ADMIN_ACCOUNT);
        alone.setCredential(convert(Constants.ADMIN_ACCOUNT));
        alone.setNextSecret(convert("the next secret"));
        final Map<String, String> errors = alone.validate();
        assertEquals(2, errors.size());
        final String message = "Either the secret or the URL must be given to alter the MasterKey.";
        assertEquals(message, errors.get(Constants.FIELD_SECRET));
        assertEquals(message, errors.get(Constants.FIELD_URL));
    }

    /** An empty next secret is refused on its field, and its text holds no secret. */
    @Test
    void testAnEmptyNextSecretIsRefused() {
        final MasterKeyRequest request = new MasterKeyRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredential(convert(Constants.ADMIN_ACCOUNT));
        request.setSecret(convert("secret"));
        request.setNextSecret(convert(""));

        final Map<String, String> errors = request.validate();
        assertEquals(1, errors.size());
        assertEquals("The next secret for the MasterKey is empty.", errors.get(Constants.FIELD_NEXT_SECRET));
    }

    /** The next MasterKey is given with the passphrase, not with the account recovery code. */
    @Test
    void testTheNextSecretIsRefusedWithTheRecoveryCode() {
        final MasterKeyRequest request = new MasterKeyRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredentialType(CredentialType.RECOVERY);
        request.setCredential(new byte[Constants.RECOVERY_KEY_BYTES]);
        request.setNewCredential(convert("a new passphrase"));
        request.setSecret(convert("secret"));
        request.setNextSecret(convert("the next secret"));

        final Map<String, String> errors = request.validate();
        assertEquals(1, errors.size());
        assertEquals("A next MasterKey is given with the passphrase, not with the account recovery code.",
                errors.get(Constants.FIELD_NEXT_SECRET));
    }

    /** The new passphrase has the bound of a credential, so nothing longer is ever normalised. */
    @Test
    void testTheNewCredentialIsBounded() {
        final MasterKeyRequest request = new MasterKeyRequest();
        request.setAccountName(Constants.ADMIN_ACCOUNT);
        request.setCredentialType(CredentialType.RECOVERY);
        request.setCredential(new byte[Constants.RECOVERY_KEY_BYTES]);
        request.setSecret(convert("secret"));

        request.setNewCredential(new byte[Constants.MAX_CREDENTIAL_LENGTH]);
        assertEquals(Map.of(), request.validate());

        request.setNewCredential(new byte[Constants.MAX_CREDENTIAL_LENGTH + 1]);
        assertEquals(Map.of(Constants.FIELD_NEW_CREDENTIAL, "The new Credential must be at most " + Constants.MAX_CREDENTIAL_LENGTH + " bytes."),
                request.validate());
    }

    /** The four secrets of the request are zeroed (the getters return the fields themselves). */
    @Test
    void testWipeZeroesTheFourSecretFields() {
        final MasterKeyRequest request = new MasterKeyRequest();
        request.setSecret(convert("secret"));
        request.setNextSecret(convert("the next secret"));
        request.setCredential(convert("credential"));
        request.setNewCredential(convert("new credential"));

        request.wipe();

        assertArrayEquals(new byte[6], request.getSecret());
        assertArrayEquals(new byte[15], request.getNextSecret());
        assertArrayEquals(new byte[10], request.getCredential());
        assertArrayEquals(new byte[14], request.getNewCredential());
    }

    /** A request without a next secret, or with none of the fields, is wiped without a failure. */
    @Test
    void testWipeOfAnEmptyRequestDoesNothing() {
        final MasterKeyRequest request = new MasterKeyRequest();
        request.wipe();

        assertNull(request.getSecret());
        assertNull(request.getNextSecret());
    }
}
