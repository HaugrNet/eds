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
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * <p>Base Authentication Object for all incoming Requests. It contains the
 * name of the Account, plus the credentials to unlock the Account. The
 * credentials are mandatory, and so is the name, but for a Session. The type of
 * credential is optional: without it, it is a PassPhrase if there is a name,
 * and otherwise a Session.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
@JsonbPropertyOrder({
        Constants.FIELD_ACCOUNT_NAME,
        Constants.FIELD_CREDENTIAL,
        Constants.FIELD_CREDENTIALTYPE,
        Constants.FIELD_CLAIM_CODE })
@Schema(description = "Credentials identifying the requesting Member; part of every request that needs one. With credentialType SESSION, accountName is omitted and credential holds the session key.")
public class Authentication extends AbstractRequest {

    private static final String ACCOUNT_NAME_INVALID = "AccountName is missing, null or invalid.";

    /** Account Name. */
    @Schema(description = "Account name of the requesting Member. Omitted for sessions.", maxLength = Constants.MAX_NAME_LENGTH, examples = { "alice" })
    @JsonbProperty(value = Constants.FIELD_ACCOUNT_NAME)
    @JsonbNillable
    private String accountName = null;

    /** Credential (Password or Passphrase). */
    @Schema(description = "The credential, Base64-encoded: the passphrase (as UTF-8 bytes) or the session key; at most 1024 bytes.",
            type = SchemaType.STRING, format = "byte", examples = { "Y29ycmVjdCBob3JzZSBiYXR0ZXJ5IHN0YXBsZQ==" })
    @JsonbProperty(value = Constants.FIELD_CREDENTIAL)
    @JsonbTypeAdapter(ByteArrayAdapter.class)
    @JsonbNillable
    private byte[] credential = null;

    /** Credential Type. */
    @Schema(description = "How to use the credential. Without it: PASSPHRASE if an accountName is given, otherwise SESSION. INVITATION and RECOVERY are for a few operations only, see the overview.")
    @JsonbProperty(value = Constants.FIELD_CREDENTIALTYPE)
    @JsonbNillable
    private CredentialType credentialType = null;

    /** The one-time claim code of a fresh stone. */
    @Schema(description = "Only for the request which claims a fresh stone, which has no accounts yet (the login or the MasterKey "
            + "request; no other request claims a stone): the one-time claim code "
            + "which the stone printed in its log at startup, or the operator set as EDS_CLAIM_CODE. Ignored by a stone which has "
            + "accounts, and by a test stone. Without the right code, a request which would claim a fresh stone is answered as a "
            + "login of an unknown account.",
            maxLength = Constants.MAX_CLAIM_CODE_LENGTH, examples = { "ABCD-EFGH-IJKL-MNOP-QRST-UVWX-YZ" })
    @JsonbProperty(value = Constants.FIELD_CLAIM_CODE)
    @JsonbNillable
    private String claimCode = null;

    // =========================================================================
    // Standard Methods (Constructor, Setters & Getters)
    // =========================================================================

    /**
     * Default Constructor.
     */
    public Authentication() {
        // Generating JavaDoc requires an explicit Constructor, SonarQube
        // requires explicit comment in empty methods, hence this comment
        // for the default, empty, constructor.
    }

    /**
     * Set AccountName.
     *
     * @param accountName AccountName
     */
    public final void setAccountName(final String accountName) {
        this.accountName = accountName;
    }

    /**
     * Retrieves the AccountName.
     *
     * @return AccountName
     */
    public final String getAccountName() {
        return accountName;
    }

    /**
     * Sets the Credential (Password or Passphrase).
     *
     * @param credential Credential (Password or Passphrase)
     */
    public final void setCredential(final byte[] credential) {
        this.credential = Utilities.copy(credential);
    }

    /**
     * Retrieves the Credential (Password or Passphrase).
     *
     * @return Credential (Password or Passphrase)
     */
    public final byte[] getCredential() {
        return Utilities.copy(credential);
    }

    /**
     * Sets the Credential Type.
     *
     * @param credentialType Credential Type
     */
    public final void setCredentialType(final CredentialType credentialType) {
        this.credentialType = credentialType;
    }

    /**
     * Retrieves Credential Type.
     *
     * @return Credential Type
     */
    public final CredentialType getCredentialType() {
        return credentialType;
    }

    /**
     * Sets the claim code, which only the request that claims a fresh stone
     * needs.
     *
     * @param claimCode The claim code, or null
     */
    public final void setClaimCode(final String claimCode) {
        this.claimCode = claimCode;
    }

    /**
     * Retrieves the claim code.
     *
     * @return The claim code, or null
     */
    public final String getClaimCode() {
        return claimCode;
    }

    // =========================================================================
    // Standard Methods
    // =========================================================================

    /**
     * {@inheritDoc}
     */
    @Override
    public Map<String, String> validate() {
        final Map<String, String> errors = new ConcurrentHashMap<>();

        // To properly process an Authenticated Request, then EDS requires
        // information about the type of Credential used. If none is set, then
        // EDS will set one based on the given information, assuming that if
        // the account name is set, then a PassPhrase is used, otherwise a
        // Session is used. If neither is correct, then EDS will simply fail
        // to handle the request properly, with error information.
        if (credentialType == null) {
            if (accountName != null) {
                credentialType = CredentialType.PASSPHRASE;
            } else {
                credentialType = CredentialType.SESSION;
            }
        }

        // Bounded, whatever the stone's state: the check tells nothing about it.
        checkNotTooLong(errors, Constants.FIELD_CLAIM_CODE, claimCode, Constants.MAX_CLAIM_CODE_LENGTH, "The ClaimCode is too long.");

        // Bounded for every kind, before anything is held or derived for it.
        checkNotTooLong(errors, Constants.FIELD_CREDENTIAL, credential, Constants.MAX_CREDENTIAL_LENGTH,
                "The Credential must be at most " + Constants.MAX_CREDENTIAL_LENGTH + " bytes.");

        // Also for a Session, which needs no name: the name of a refused request may be kept for the delay of the next one.
        checkNotTooLong(errors, Constants.FIELD_ACCOUNT_NAME, accountName, Constants.MAX_NAME_LENGTH, ACCOUNT_NAME_INVALID);

        // With a defined CredentialType, it is possible to perform additional
        // checks to ensure that the required information is present.
        switch (credentialType) {
            case SESSION:
                checkNotNullOrEmpty(errors, Constants.FIELD_CREDENTIAL, credential, "The Session (Credential) is missing.");
                break;
            case INVITATION:
                checkNotNullOrEmpty(errors, Constants.FIELD_ACCOUNT_NAME, accountName, ACCOUNT_NAME_INVALID);
                checkNotNullOrEmpty(errors, Constants.FIELD_CREDENTIAL, credential, "The Credential is missing.");
                break;
            case RECOVERY:
                // Depends on the request alone, so a wrong length tells nothing about any account.
                checkNotNullOrEmpty(errors, Constants.FIELD_ACCOUNT_NAME, accountName, ACCOUNT_NAME_INVALID);
                if ((credential == null) || (credential.length != Constants.RECOVERY_KEY_BYTES)) {
                    errors.put(Constants.FIELD_CREDENTIAL, "The account recovery code must be exactly " + Constants.RECOVERY_KEY_BYTES + " bytes.");
                }
                break;
            default:
                checkNotNullOrEmpty(errors, Constants.FIELD_ACCOUNT_NAME, accountName, ACCOUNT_NAME_INVALID);
                checkNotNullOrEmpty(errors, Constants.FIELD_CREDENTIAL, credential, "The Credential is missing.");
                credentialType = CredentialType.PASSPHRASE;
                break;
        }

        return errors;
    }
}
