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
package net.haugr.eds.core.managers;

import java.util.Arrays;
import java.util.Base64;
import java.util.function.Supplier;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.SecretEDSKey;
import net.haugr.eds.core.model.entities.EntryEntity;
import net.haugr.eds.core.model.entities.RowSealAlarm;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>What the stone keeps about the author of an entry of a feature
 * (FEATURES.md), without the database showing it: the author, sealed with
 * a subkey of the Circle Secret which is also of the entry (its Circle, its
 * feature and its own ID), and the owner tag, a keyed value of the
 * Circle Secret by which a Member's own entries are found. Both are made
 * anew when the Circle Secret is rotated (RUNTIME.md, "Rotating a Circle
 * Secret"). The row of the entry is sealed under the MasterKey as well
 * (<code>row_mac</code>), which is what stops a Member who can write the
 * database from giving an entry an author: he has the Circle Secret, not the
 * MasterKey.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class EntrySeals {

    private static final Logger LOGGER = LoggerFactory.getLogger(EntrySeals.class);
    private static final String SUBKEY_SALT = "eds/circle";
    private static final String OWNER_LABEL = "eds/entry/owner|";
    private static final String AUTHOR_LABEL = "eds/entry/author|";

    private EntrySeals() {
    }

    private static SecretEDSKey subkey(final SecretEDSKey circleSecret, final String label) {
        final byte[] secret = circleSecret.getEncoded();
        try {
            return Crypto.deriveKey(secret, Crypto.stringToBytes(SUBKEY_SALT), Crypto.stringToBytes(label));
        } finally {
            Arrays.fill(secret, (byte) 0);
        }
    }

    /**
     * A keyed value of the Circle Secret for a Member, by which their own
     * entries are found.
     *
     * @param circleSecret The Circle Secret
     * @param circleId     The Circle
     * @param memberId     The Member
     * @return The owner tag
     */
    static String ownerTag(final SecretEDSKey circleSecret, final String circleId, final String memberId) {
        final byte[] tag = subkey(circleSecret, OWNER_LABEL + circleId + '|' + memberId).getEncoded();
        try {
            return Base64.getEncoder().encodeToString(tag);
        } finally {
            Arrays.fill(tag, (byte) 0);
        }
    }

    /**
     * What the sealed author of an entry holds to: the Circle, the feature and the entry itself (the external ID
     * of its content row, which never changes), so the sealed author of one entry opens for no other.
     */
    private static String authorLabel(final String circleId, final EntryEntity entry) {
        return AUTHOR_LABEL + circleId + '|' + entry.getCircleFeature().getFeature().getName() + '|' + entry.getMetadata().getExternalId();
    }

    /**
     * Seals the author of an entry, to the entry: its Circle, its feature and its own ID are part of the
     * subkey and of the associated data. The entry must have its content row and its feature.
     *
     * @param circleSecret The Circle Secret
     * @param circleId     The Circle
     * @param entry        The entry, not yet written
     * @param memberId     The author
     * @return The sealed author
     */
    static byte[] sealAuthor(final SecretEDSKey circleSecret, final String circleId, final EntryEntity entry, final String memberId) {
        final String label = authorLabel(circleId, entry);
        return Crypto.seal(subkey(circleSecret, label), Crypto.stringToBytes(label), Crypto.stringToBytes(memberId));
    }

    /**
     * Opens the author of an entry while the Circle Secret may be rotated
     * (RUNTIME.md, "Rotating a Circle Secret"): the entries are sealed anew one by one, so it is
     * either secret: the one the request reads with, or the other of the rotation.
     *
     * @param current  The Circle Secret the request reads with
     * @param other    The other one, read only if needed: the retiring one, or that of a rotation which began since the Trustee was read; null for none
     * @param circleId The Circle
     * @param entry    The entry
     * @return The Member's external ID, or null if there is none or it opens with neither secret
     */
    static String openAuthor(final SecretEDSKey current, final Supplier<SecretEDSKey> other, final String circleId, final EntryEntity entry) {
        String author = tryOpenAuthor(current, circleId, entry);
        final SecretEDSKey second = ((author == null) && (entry.getAuthor() != null)) ? other.get() : null;
        if (second != null) {
            author = tryOpenAuthor(second, circleId, entry);
        }
        if ((author == null) && (entry.getAuthor() != null)) {
            // The row holds its seal, so the author was given to it by a holder of the MasterKey, or damaged: the
            // entry is shown without an author, so it doesn't hide the others, and the failure is counted and logged
            // as a row which fails, never passed over in silence.
            RowSealAlarm.failed(EntryEntity.TABLE, entry.getMetadata().getExternalId());
        }
        return author;
    }

    private static String tryOpenAuthor(final SecretEDSKey circleSecret, final String circleId, final EntryEntity entry) {
        if (entry.getAuthor() == null) {
            return null;
        }
        try {
            final String label = authorLabel(circleId, entry);
            return Crypto.bytesToString(Crypto.open(subkey(circleSecret, label), Crypto.stringToBytes(label), entry.getAuthor()));
        } catch (RuntimeException e) {
            LOGGER.debug("The author of the entry {} doesn't open with this secret.", entry.getMetadata().getExternalId(), e);
            return null;
        }
    }

    /**
     * Seals the author and the owner tag of an entry anew, under another
     * Circle Secret: when the Circle Secret is rotated. An entry sealed
     * with the new secret already is left as it is. An author which opens
     * with neither secret is left as it is and counted as a failed row
     * (RowSealAlarm).
     *
     * @param from     The Circle Secret they may be sealed with
     * @param to       The new Circle Secret
     * @param circleId The Circle
     * @param entry    The entry, which is changed
     * @return True if the entry was changed
     */
    static boolean reseal(final SecretEDSKey from, final SecretEDSKey to, final String circleId, final EntryEntity entry) {
        if (tryOpenAuthor(to, circleId, entry) != null) {
            return false;
        }
        final String memberId = tryOpenAuthor(from, circleId, entry);
        if (memberId == null) {
            if (entry.getAuthor() != null) {
                // The author opens with neither secret: the entry keeps a tag which matches no Trustee, so it would
                // look as if its author had left. Not in silence: counted and logged as a row which fails, as
                // when it is read (openAuthor).
                RowSealAlarm.failed(EntryEntity.TABLE, entry.getMetadata().getExternalId());
            }
            return false;
        }
        entry.setAuthor(sealAuthor(to, circleId, entry, memberId));
        entry.setOwnerTag(ownerTag(to, circleId, memberId));
        return true;
    }
}
