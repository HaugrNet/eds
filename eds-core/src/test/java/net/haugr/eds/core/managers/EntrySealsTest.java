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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import net.haugr.eds.core.enums.KeyAlgorithm;
import net.haugr.eds.core.jce.Crypto;
import net.haugr.eds.core.jce.SecretEDSKey;
import net.haugr.eds.core.model.entities.CircleFeatureEntity;
import net.haugr.eds.core.model.entities.EntryEntity;
import net.haugr.eds.core.model.entities.FeatureEntity;
import net.haugr.eds.core.model.entities.MetadataEntity;
import net.haugr.eds.core.model.entities.RowSealAlarm;
import org.junit.jupiter.api.Test;

/**
 * The author and the owner tag of an entry (FEATURES.md), sealed with the
 * Circle Secret, and sealed anew when it is rotated (RUNTIME.md, "Rotating a
 * Circle Secret").
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class EntrySealsTest {

    private static final String CIRCLE_ID = "d8838d7d-71e7-433d-8790-af7c080e9de9";
    private static final String ENTRY_ID = "8e9c7a10-6f0b-4d1e-9a51-3c2f4b6d7e81";
    private static final String OTHER_ENTRY_ID = "1f0c7a10-6f0b-4d1e-9a51-3c2f4b6d7e82";
    private static final String MEMBER_ID = "d842fa67-5387-44e6-96e3-4e8a7ead4c8d";

    private final SecretEDSKey current = Crypto.generateSymmetricKey(KeyAlgorithm.AES_GCM_256);
    private final SecretEDSKey retiring = Crypto.generateSymmetricKey(KeyAlgorithm.AES_GCM_256);
    private final SecretEDSKey other = Crypto.generateSymmetricKey(KeyAlgorithm.AES_GCM_256);
    private final AtomicInteger reads = new AtomicInteger();

    @Test
    void testTheRetiringSecretIsReadOnlyIfTheCurrentOneFails() {
        final Supplier<SecretEDSKey> previous = previous(retiring);

        assertEquals(MEMBER_ID, EntrySeals.openAuthor(current, previous, CIRCLE_ID, sealedWith(current)));
        assertEquals(0, reads.get());
        assertEquals(MEMBER_ID, EntrySeals.openAuthor(current, previous, CIRCLE_ID, sealedWith(retiring)));
        assertEquals(1, reads.get());
    }

    @Test
    void testAnAuthorWhichOpensWithNeitherSecretIsNoneAndIsCounted() {
        final long failures = RowSealAlarm.failures();
        assertNull(EntrySeals.openAuthor(current, previous(retiring), CIRCLE_ID, sealedWith(other)));
        // Without a rotation there is no retiring secret.
        assertNull(EntrySeals.openAuthor(current, previous(null), CIRCLE_ID, sealedWith(retiring)));
        assertEquals(2, reads.get());
        // Not in silence: each is a failure of its row.
        assertTrue(RowSealAlarm.failures() >= failures + 2);
    }

    @Test
    void testAnEntryWithoutAuthorHasNone() {
        final EntryEntity entry = sealedWith(current);
        entry.setAuthor(null);

        assertNull(EntrySeals.openAuthor(current, previous(retiring), CIRCLE_ID, entry));
        assertEquals(0, reads.get());
        assertFalse(EntrySeals.reseal(retiring, current, CIRCLE_ID, entry));
        assertNull(entry.getAuthor());
    }

    @Test
    void testAnEntryIsSealedAnewWithTheNewSecret() {
        final EntryEntity entry = sealedWith(retiring);

        assertTrue(EntrySeals.reseal(retiring, current, CIRCLE_ID, entry));
        assertEquals(MEMBER_ID, EntrySeals.openAuthor(current, previous(null), CIRCLE_ID, entry));
        assertEquals(EntrySeals.ownerTag(current, CIRCLE_ID, MEMBER_ID), entry.getOwnerTag());

        // Once is enough: an entry sealed with the new secret stays as it is.
        final byte[] author = entry.getAuthor();
        assertFalse(EntrySeals.reseal(retiring, current, CIRCLE_ID, entry));
        assertArrayEquals(author, entry.getAuthor());
    }

    @Test
    void testAnEntrySealedWithAnotherSecretIsLeftAsItIs() {
        final EntryEntity entry = sealedWith(other);
        final byte[] author = entry.getAuthor();
        final long failures = RowSealAlarm.failures();

        assertFalse(EntrySeals.reseal(retiring, current, CIRCLE_ID, entry));
        assertArrayEquals(author, entry.getAuthor());
        assertEquals(EntrySeals.ownerTag(other, CIRCLE_ID, MEMBER_ID), entry.getOwnerTag());
        // Not in silence, the entry is a failed row, as when it is read.
        assertTrue(RowSealAlarm.failures() >= failures + 1);
    }

    @Test
    void testAnEntryWhichIsSealedAnewOrHasNoAuthorIsNotAFailure() {
        final long failures = RowSealAlarm.failures();
        final EntryEntity sealed = sealedWith(retiring);
        final EntryEntity without = sealedWith(current);
        without.setAuthor(null);

        assertTrue(EntrySeals.reseal(retiring, current, CIRCLE_ID, sealed));
        assertFalse(EntrySeals.reseal(retiring, current, CIRCLE_ID, sealed));
        assertFalse(EntrySeals.reseal(retiring, current, CIRCLE_ID, without));
        assertEquals(failures, RowSealAlarm.failures());
    }

    /**
     * The sealed author of an entry belongs to that entry: copied to another entry of the same Circle, with the same
     * secret and the same author, it doesn't open; nor does it in another feature or another Circle.
     */
    @Test
    void testTheSealedAuthorOfOneEntryDoesNotOpenForAnother() {
        final EntryEntity original = sealedWith(current, ENTRY_ID, "chat");
        final Supplier<SecretEDSKey> none = previous(null);
        assertEquals(MEMBER_ID, EntrySeals.openAuthor(current, none, CIRCLE_ID, original));

        final EntryEntity copy = entryOf(OTHER_ENTRY_ID, "chat");
        copy.setAuthor(original.getAuthor());
        assertNull(EntrySeals.openAuthor(current, none, CIRCLE_ID, copy));

        final EntryEntity otherFeature = entryOf(ENTRY_ID, "calendar");
        otherFeature.setAuthor(original.getAuthor());
        assertNull(EntrySeals.openAuthor(current, none, CIRCLE_ID, otherFeature));

        final EntryEntity sameEntry = entryOf(ENTRY_ID, "chat");
        sameEntry.setAuthor(original.getAuthor());
        assertEquals(MEMBER_ID, EntrySeals.openAuthor(current, none, CIRCLE_ID, sameEntry));
        assertNull(EntrySeals.openAuthor(current, none, "0f838d7d-71e7-433d-8790-af7c080e9de9", sameEntry));
    }

    @Test
    void testTwoEntriesOfOneAuthorHaveSealedAuthorsWhichDiffer() {
        final EntryEntity first = sealedWith(current, ENTRY_ID, "chat");
        final EntryEntity second = sealedWith(current, OTHER_ENTRY_ID, "chat");

        assertFalse(java.util.Arrays.equals(first.getAuthor(), second.getAuthor()));
        assertEquals(first.getOwnerTag(), second.getOwnerTag());
    }

    // =========================================================================
    // Internal helper methods
    // =========================================================================

    /** The retiring secret, as the manager gives it: counting how often it is read. */
    private Supplier<SecretEDSKey> previous(final SecretEDSKey secret) {
        return () -> {
            reads.incrementAndGet();
            return secret;
        };
    }

    private EntryEntity sealedWith(final SecretEDSKey circleSecret) {
        return sealedWith(circleSecret, ENTRY_ID, "chat");
    }

    private static EntryEntity sealedWith(final SecretEDSKey circleSecret, final String entryId, final String featureName) {
        final EntryEntity entry = entryOf(entryId, featureName);
        entry.setAuthor(EntrySeals.sealAuthor(circleSecret, CIRCLE_ID, entry, MEMBER_ID));
        entry.setOwnerTag(EntrySeals.ownerTag(circleSecret, CIRCLE_ID, MEMBER_ID));
        return entry;
    }

    private static EntryEntity entryOf(final String entryId, final String featureName) {
        final MetadataEntity metadata = new MetadataEntity();
        metadata.setExternalId(entryId);
        final FeatureEntity feature = new FeatureEntity();
        feature.setName(featureName);
        final CircleFeatureEntity circleFeature = new CircleFeatureEntity();
        circleFeature.setFeature(feature);
        final EntryEntity entry = new EntryEntity();
        entry.setMetadata(metadata);
        entry.setCircleFeature(circleFeature);
        return entry;
    }
}
