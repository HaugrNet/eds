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
package net.haugr.eds.core.services.openapi;

import java.util.EnumMap;
import java.util.Map;
import net.haugr.eds.api.common.ReturnCode;

/**
 * <p>When each return code occurs, for the client-facing documentation. The
 * texts describe where EDS raises the codes (the managers and exceptions in
 * eds-core). Every {@link ReturnCode} must have an entry; the unit test
 * {@code ReturnCodeCausesTest} enforces that.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ReturnCodeCauses {

    private static final Map<ReturnCode, String> CAUSES = new EnumMap<>(ReturnCode.class);

    static {
        CAUSES.put(ReturnCode.SUCCESS, "The request was completed.");
        CAUSES.put(ReturnCode.WARNING, "An answer of the HTTP layer with a 4xx status which has no code of its own: the wrong HTTP method (405), " +
                "an Accept header which names no JSON (406) or the wrong content type (415). The HTTP status is that of the HTTP layer; " +
                "no operation raises it.");
        CAUSES.put(ReturnCode.AUTHORIZATION_WARNING, "The Member is known, but lacks the required role (an administrator; the Stone Administrator for the settings, " +
                "the features, the Data Types, the status keys, the role of an account, the deletion of another account and the replacement of the MasterKey) or trust " +
                "level in the Circle for the operation, e.g. a Member who invites without being an administrator. Authenticating again does not help.");
        CAUSES.put(ReturnCode.AUTHENTICATION_WARNING, "The account is unknown, the credentials are wrong, or the session " +
                "is unknown or has expired, or an invitation is invalid. Authenticating again may help.");
        CAUSES.put(ReturnCode.IDENTIFICATION_WARNING, "A referenced Member, Circle, Trustee, Data Object, Folder or Data " +
                "Type does not exist or is not visible to the Member, or a name is already in use (new Member, Circle " +
                "or Data Object), or a path which no endpoint has, or a number in a query which is none.");
        CAUSES.put(ReturnCode.ILLEGAL_ACTION, "The operation is not allowed in this situation, e.g. copying or " +
                "moving folders, changing the Stone Administrator account, changing or deleting a default Data Type, " +
                "giving a room a shared value, or changing the kind of a Circle (room or chamber), " +
                "copying or moving a Data Object to or from a chamber, or sending content inline in a chamber, " +
                "making a Trustee of an account whose Member has not accepted the invitation or chosen their own " +
                "passphrase yet, or giving an unlocked EDS a MasterKey other than its own.");
        CAUSES.put(ReturnCode.VERIFICATION_WARNING, "The request failed validation: required fields are missing, values " +
                "are too long or IDs are invalid, or the content, thumbnail or entry written into a chamber does not begin " +
                "with the convention's header or is shorter than 70 bytes. returnMessage lists the fields. Or a name given to " +
                "fetch data matches more than one Data Object; returnMessage then says so and lists no field. Or a body which is not " +
                "JSON, does not fit the request or is missing.");
        CAUSES.put(ReturnCode.INTEGRITY_WARNING, "The operation would break the data structure, e.g. deleting a folder " +
                "that is not empty, or using an unknown Data Type or folder.");
        CAUSES.put(ReturnCode.SETTING_WARNING, "The setting can't be added, changed or deleted, or its value is invalid.");
        CAUSES.put(ReturnCode.ERROR, "An unexpected error occurred in EDS; returnMessage has the details.");
        CAUSES.put(ReturnCode.NETWORK_ERROR, "EDS could not read from a network resource, e.g. the MasterKey URL.");
        CAUSES.put(ReturnCode.PRECONDITION_FAILED, "If-Match doesn't match the ETag of the stored content, or an upload sent If-None-Match: * and the Data Object has content already, "
                + "or the keyVersion of a request of secrets isn't the version of the Circle's stored key, "
                + "or a new shared value of a chamber is of neither the stored version nor the next, "
                + "or another request stored a thumbnail of the Data Object at the same moment.");
        CAUSES.put(ReturnCode.CONTENT_TOO_LARGE, "A content upload larger than eds.stream.max.object.size, or a page of " +
                "entries whose content is more than a page may hold (16 MiB as it is stored); returnMessage then says to ask for " +
                "fewer entries, or without the content.");
        CAUSES.put(ReturnCode.RANGE_NOT_SATISFIABLE, "A content download with a Range outside the content.");
        CAUSES.put(ReturnCode.PASSPHRASE_CHANGE_REQUIRED, "The account was made by an administrator, who knows its passphrase, "
                + "and its Member hasn't chosen their own yet (mustChangePassphrase in the Member). Only login, "
                + "updateMember with a new passphrase, fetchMembers of the own account and logout are allowed until then.");
        CAUSES.put(ReturnCode.SERVICE_BUSY, "As many passphrases are being checked as eds.auth.concurrent.passphrases allows, "
                + "and no place came free within eds.auth.passphrase.wait.millis, or the source of the request has its share of them; "
                + "or the source has used its whole share of the memory for request bodies, or the pool of that memory is full; or a content download would exceed the downloads at once "
                + "of the Member or the stone (eds.stream.max.downloads.per.member, eds.stream.max.downloads), or the content was replaced "
                + "between the start of a download and its stream, or the Data Object was changed again and again while a fetch read it; or the request changed the same data as another request at "
                + "the same moment, and the database refused one of them (nothing was changed); or a write finds that the writes and the downloads under way "
                + "share all the database connections which the stone allows them (eds.db.pool.size, less a reserve), or the Member has four writes under way; "
                + "or the pool of the database had no free connection for the request within the acquisition time of 5 seconds (eds.db.pool.size); "
                + "or (for a read with an answer over 48 KiB, or with over 256 KiB of content) the stone or the Member has as many of them under way as are allowed; "
                + "or a copy or a move of content was cut off, as the stone stops (nothing was changed). "
                + "The request may be sent again shortly.");
        CAUSES.put(ReturnCode.INSUFFICIENT_STORAGE, "Storing the content, or the objects (the amount the stone counts for each), would exceed "
                + "eds.data.max.total.size, the ceiling for all stored content.");
        CAUSES.put(ReturnCode.CRYPTO_ERROR, "A cryptographic operation failed, e.g. a key could not be unlocked, or EDS is locked because the MasterKey is not loaded.");
        CAUSES.put(ReturnCode.INTEGRITY_ERROR, "Stored data failed its integrity check (corrupted), or the Circle's " +
                "folder structure is broken. Needs an administrator.");
        CAUSES.put(ReturnCode.SETTING_ERROR, "Never raised; the code is kept in the contract (meant: a stored setting could not be read).");
        CAUSES.put(ReturnCode.DATABASE_ERROR, "The database is not ready or not valid, or a read of it failed (a write which fails is ERROR).");
        CAUSES.put(ReturnCode.CONSTRAINT_ERROR, "A unique value already exists: the account name of an invitation, or " +
                "a new account name when renaming.");
        CAUSES.put(ReturnCode.ILLEGAL_SERVICE, "Never raised; the code is kept in the contract. Only methods which no request reaches throw it.");
    }

    private ReturnCodeCauses() {
        // Utility class, no instances.
    }

    /**
     * Returns when the given return code occurs.
     *
     * @param returnCode The return code
     * @return The explanation, or an empty string if none is defined
     */
    static String of(final ReturnCode returnCode) {
        return CAUSES.getOrDefault(returnCode, "");
    }
}
