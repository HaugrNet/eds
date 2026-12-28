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
package net.haugr.eds.api.common;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

/**
 * <p>This is the types of credentials allowed for the Authentication Process.
 * It can be a Passphrase, a Session, an Invitation token issued by an
 * administrator of the stone or of a Circle, or the account recovery code.</p>
 *
 * <p>Regardless of the type, the information given will be used to decrypt the
 * Asymmetric Key, which was generated and stored with the Account. The Private
 * part of the Key is encrypted using the credentials, and the Public part of
 * the Key is stored as is, so it can be used by others for encryption.</p>
 *
 * @author Kim Jensen
 * @since EDS 1.0
 */
@Schema(description = "How the credential in a request is to be used. Values: PASSPHRASE (the default if an accountName is given; the credential is the Member's "
        + "passphrase), SESSION (the default without an accountName; the credential is a session key from a login), "
        + "INVITATION (the credential is the invitation token from an invite; used once to set the new Member's passphrase), "
        + "RECOVERY (the credential is the Member's account recovery code, 32 bytes; used with the update request to choose a new passphrase "
        + "when the old one is forgotten, and in the MasterKey request by the Stone Administrator).")
public enum CredentialType {

    /**
     * If the Passphrase is chosen, then the information will be used together
     * with both an Account and a System-specific Salt. This should create
     * enough entropy to generate a Symmetric key, which can be used to unlock
     * the Asymmetric Key for the Account.
     */
    PASSPHRASE,

    /**
     * <p>For websites where members have a session, this can be added to the
     * EDS for convenience - and also to prevent that a member must continuously
     * provide the login credentials. It also helps prevent that websites
     * have to store users' credentials alongside a session. Sessions have a
     * pre-defined maximum life-time, after which a Session is considered dead
     * and attempts to use it after this point will lead to a user error.</p>
     *
     * <p>If a session is used, then the credentials will hold the user session
     * while the accountName is omitted.</p>
     */
    SESSION,

    /**
     * If the Invitation is chosen, it is because a Member has been invited to
     * create their own Account. The invitation token is returned once to
     * whoever invites, who passes it on to the potential Member. The Member
     * then uses it once to set their own Credentials.
     */
    INVITATION,

    /**
     * The Member forgot the passphrase and gives the account recovery code
     * instead, which the stone made when the Member had chosen the
     * passphrase, and which only the Member holds. It is used with the update
     * request, together with the new passphrase, and burns the code: the
     * answer holds a new one. The credential is the 32 bytes of the code.
     */
    RECOVERY
}
