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

import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import jakarta.json.bind.annotation.JsonbNillable;
import net.haugr.eds.api.common.ByteArrayAdapter;
import net.haugr.eds.api.common.Constants;
import net.haugr.eds.api.common.CredentialType;
import net.haugr.eds.api.common.Utilities;
import jakarta.json.bind.annotation.JsonbProperty;
import jakarta.json.bind.annotation.JsonbPropertyOrder;
import jakarta.json.bind.annotation.JsonbTypeAdapter;
import java.io.Serial;
import java.util.Arrays;
import java.util.Map;

/**
 * <p>The MasterKey Request Object is needed to set the internally used
 * MasterKey when a stone is first set up, and to give it again to
 * &quot;unlock&quot; the stone when it is started. The MasterKey is not
 * persisted. It is never changed: an unlocked stone refuses a secret which
 * isn't its own MasterKey.</p>
 *
 * <p>The MasterKey is used to encrypt/decrypt the &quot;salt&quot; of a member,
 * which is a piece of static information used to check the member credentials.
 * The MasterKey is also used to encrypt/decrypt all IVs or Initial Vectors,
 * which is the initial random information used to encrypt and decrypt a piece
 * of data in the system. So, without the MasterKey, neither Member accounts nor
 * data can be retrieved, as it acts as a second lock for both parts.</p>
 *
 * <p>Either the secret or a URL to a secret must be given. This is mandatory
 * information, which must be provided to set or give the MasterKey. A stone
 * can't take another MasterKey later, since the keys of the Member Accounts
 * are stored encrypted with it. Beside the secret, never beside a URL, the
 * secret of the MasterKey which is to replace it may be given
 * ({@code nextSecret}), which the stone keeps in memory only, for the
 * replacement of the MasterKey.</p>
 *
 * <p>Please see {@link Authentication} for information about the account and
 * credentials information.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
@JsonbPropertyOrder({ Constants.FIELD_SECRET, Constants.FIELD_URL, Constants.FIELD_NEXT_SECRET,
        Constants.FIELD_NEW_CREDENTIAL })
@Schema(description = "Request to set the MasterKey from a secret or a URL (Stone Administrator only). The MasterKey protects the stored keys; without it, EDS can't read any data.")
public final class MasterKeyRequest extends Authentication {

    /** {@link Constants#SERIAL_VERSION_UID}. */
    @Serial
    private static final long serialVersionUID = Constants.SERIAL_VERSION_UID;

    /** The Secret as Bytes. */
    @Schema(description = "The MasterKey secret, Base64-encoded. Must meet the entropy rules (at "
            + "least 15 characters, not a common value, an estimated 128 bits or more).",
            type = SchemaType.STRING, format = "byte")
    @JsonbProperty(value = Constants.FIELD_SECRET)
    @JsonbTypeAdapter(ByteArrayAdapter.class)
    @JsonbNillable
    private byte[] secret = null;

    /** The Secret as URL. */
    @Schema(description = "URL to read the MasterKey secret from, instead of sending the secret: a file: URL without a host "
            + "(a regular file) or an https: URL (200, no redirects); at most 16 KiB, read within 10 seconds. While EDS is locked the passphrase "
            + "can't be checked first, so a stone which has accounts doesn't read this URL but the source it is configured with; send the secret to unlock it. "
            + "An https: source which the request names is read at a public address only, a file: source only if no other user of the computer "
            + "may read it and it is the file of the user who runs the stone. The URL is never stored.",
            examples = { "https://keys.example.com/eds-masterkey" })
    @JsonbProperty(value = Constants.FIELD_URL)
    @JsonbNillable
    private String url = null;

    /** The MasterKey which is to replace the current one, given beside it. */
    @Schema(description = "Optional: the secret of the MasterKey which is to replace the current one, "
            + "Base64-encoded, given with the passphrase of the Stone Administrator. The stone keeps it in "
            + "memory only (never stored, never answered) and checks it as the next MasterKey source: the "
            + "strength of a MasterKey, and not a key this EDS used. It is what the replacement of the "
            + "MasterKey (POST /masterKey/rotation) needs, so no source of the next MasterKey is on the "
            + "server. Only with secret, not with url, and not with the account recovery code. A stone which holds another next MasterKey "
            + "refuses a different one.",
            type = SchemaType.STRING, format = "byte")
    @JsonbProperty(value = Constants.FIELD_NEXT_SECRET)
    @JsonbTypeAdapter(ByteArrayAdapter.class)
    @JsonbNillable
    private byte[] nextSecret = null;

    /** The new passphrase of a Stone Administrator who gives the account recovery code. */
    @Schema(description = "Only with credential type RECOVERY: the new passphrase of the Stone Administrator, Base64-encoded, "
            + "at most 1024 bytes, which must meet the entropy rules. The request then recovers the account, as the update request with the account "
            + "recovery code does, and gives the MasterKey.",
            type = SchemaType.STRING, format = "byte")
    @JsonbProperty(value = Constants.FIELD_NEW_CREDENTIAL)
    @JsonbTypeAdapter(ByteArrayAdapter.class)
    @JsonbNillable
    private byte[] newCredential = null;

    // =========================================================================
    // Standard Methods (Constructor, Setters & Getters)
    // =========================================================================

    /**
     * Default Constructor.
     */
    public MasterKeyRequest() {
        // Generating JavaDoc requires an explicit Constructor, SonarQube
        // requires explicit comment in empty methods, hence this comment
        // for the default, empty, constructor.
    }

    /**
     * Set the Secret from Bytes.
     *
     * @param secret Secret from Bytes
     */
    public void setSecret(final byte[] secret) {
        this.secret = Utilities.copy(secret);
    }

    /**
     * Retrieves the Secret from Bytes.
     *
     * @return Secret from Bytes
     */
    public byte[] getSecret() {
        return Utilities.copy(secret);
    }

    /**
     * Set the Secret from a URL.
     *
     * @param url Secret from the URL
     */
    public void setUrl(final String url) {
        this.url = url;
    }

    /**
     * Retrieves the Secret from the URL.
     *
     * @return Secret from the URL
     */
    public String getUrl() {
        return url;
    }

    /**
     * Set the secret of the next MasterKey.
     *
     * @param nextSecret The secret of the MasterKey which is to replace the current one
     */
    public void setNextSecret(final byte[] nextSecret) {
        this.nextSecret = Utilities.copy(nextSecret);
    }

    /**
     * Retrieves the secret of the next MasterKey.
     *
     * @return The secret of the MasterKey which is to replace the current one, or null
     */
    public byte[] getNextSecret() {
        return Utilities.copy(nextSecret);
    }

    /**
     * Set the new passphrase, for a request with the account recovery code.
     *
     * @param newCredential The new passphrase
     */
    public void setNewCredential(final byte[] newCredential) {
        this.newCredential = Utilities.copy(newCredential);
    }

    /**
     * Retrieves the new passphrase, for a request with the account recovery code.
     *
     * @return The new passphrase, or null
     */
    public byte[] getNewCredential() {
        return Utilities.copy(newCredential);
    }

    /**
     * Zeroes the secrets of the request itself: the MasterKey secret, the next one, the credential and the new
     * credential. The stone calls it when the request is done, whatever the answer: a request object is not usable
     * after {@code perform}, as its credential is zeroed too.
     */
    public void wipe() {
        for (final byte[] bytes : new byte[][] { secret, nextSecret, getCredential(), newCredential }) {
            if (bytes != null) {
                Arrays.fill(bytes, (byte) 0);
            }
        }
    }

    // =========================================================================
    // Standard Methods
    // =========================================================================

    /**
     * {@inheritDoc}
     */
    @Override
    public Map<String, String> validate() {
        final Map<String, String> errors = super.validate();
        checkNotTooLong(errors, Constants.FIELD_NEW_CREDENTIAL, newCredential, Constants.MAX_CREDENTIAL_LENGTH,
                "The new Credential must be at most " + Constants.MAX_CREDENTIAL_LENGTH + " bytes.");

        if ((getCredentialType() == CredentialType.RECOVERY) && ((newCredential == null) || (newCredential.length == 0))) {
            errors.put(Constants.FIELD_NEW_CREDENTIAL, "The new passphrase is required when the account recovery code is given.");
        }
        if ((getCredentialType() != CredentialType.RECOVERY) && (newCredential != null)) {
            errors.put(Constants.FIELD_NEW_CREDENTIAL, "A new passphrase is only given together with the account recovery code.");
        }

        if (nextSecret != null) {
            if (nextSecret.length == 0) {
                errors.put(Constants.FIELD_NEXT_SECRET, "The next secret for the MasterKey is empty.");
            } else if (getCredentialType() == CredentialType.RECOVERY) {
                errors.put(Constants.FIELD_NEXT_SECRET,
                        "A next MasterKey is given with the passphrase, not with the account recovery code.");
            } else if (url != null) {
                errors.put(Constants.FIELD_NEXT_SECRET,
                        "The next MasterKey is given together with the secret of the current one, not with a URL.");
            }
        }

        if ((secret == null) == (url == null)) {
            // Both fields can neither be set nor missing.
            errors.put(Constants.FIELD_SECRET, "Either the secret or the URL must be given to alter the MasterKey.");
            errors.put(Constants.FIELD_URL, "Either the secret or the URL must be given to alter the MasterKey.");
        } else {
            if (secret != null) {
                checkNotNullOrEmpty(errors, Constants.FIELD_SECRET, secret, "The secret for the MasterKey is missing.");
            } else {
                checkUrl(errors, url);
            }
        }

        return errors;
    }
}
