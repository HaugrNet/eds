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
package net.haugr.eds.core.peers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The key of a claim ({@link Claims#key}): one 64 bit number which is the same
 * for the same kind and id, and for no other, so the lock of a claim is the
 * lock of exactly one work, whatever the id is.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ClaimsKeyTest {

    private static final long SETUP_LOCK = 0x4544535345545550L;
    private static final long SCHEMA_LOCK = 0x4544535343484D41L;
    private static final List<Integer> KINDS = List.of(Claims.ROTATION, Claims.SANITY, Claims.MASTERKEY);
    private static final List<Long> IDS = List.of(0L, 1L, (long) Integer.MAX_VALUE, 1L << 32, (1L << 32) + 1, 5_000_000_001L, (1L << 56) - 1);

    @Test
    void testEveryKindAndIdHasAKeyOfItsOwn() {
        final Set<Long> keys = new HashSet<>();
        for (final int kind : KINDS) {
            for (final long id : IDS) {
                assertTrue(keys.add(Claims.key(kind, id)), kind + "/" + id);
            }
        }
        assertEquals(KINDS.size() * IDS.size(), keys.size());
    }

    @Test
    void testTheKeyHasTheKindOnTopAndTheIdBelow() {
        assertEquals(1L << 56, Claims.key(1, 0));
        assertEquals((2L << 56) | 5_000_000_001L, Claims.key(2, 5_000_000_001L));
        assertEquals((3L << 56) | ((1L << 56) - 1), Claims.key(3, (1L << 56) - 1));
        assertNotEquals(Claims.key(Claims.ROTATION, 1), Claims.key(Claims.ROTATION, 1 + (1L << 32)), "two Circles which differ by 2^32 are two works");
    }

    @Test
    void testNoKeyOfAClaimIsAKeyOfTheLocksOfASchemaOrASetup() {
        for (final int kind : KINDS) {
            for (final long id : IDS) {
                assertNotEquals(SETUP_LOCK, Claims.key(kind, id));
                assertNotEquals(SCHEMA_LOCK, Claims.key(kind, id));
            }
        }
        // The highest kind is still below the top byte of those locks, which is 0x45.
        assertTrue(Claims.key(Claims.MAX_KIND, (1L << 56) - 1) < SETUP_LOCK);
        assertTrue(Claims.key(Claims.MAX_KIND, (1L << 56) - 1) < SCHEMA_LOCK);
    }

    @Test
    void testAKindOutOfItsRangeIsRefused() {
        for (final int kind : new int[] { 0, -1, Claims.MAX_KIND + 1, 0x45, 127, 128 }) {
            assertThrows(IllegalArgumentException.class, () -> Claims.key(kind, 1), "kind " + kind);
        }
        assertTrue(Claims.key(Claims.MAX_KIND, 1) > 0);
    }

    @Test
    void testAnIdOutOfItsRangeIsRefused() {
        for (final long id : new long[] { -1, Long.MIN_VALUE, 1L << 56, Long.MAX_VALUE }) {
            assertThrows(IllegalArgumentException.class, () -> Claims.key(Claims.ROTATION, id), "id " + id);
        }
    }

    @Test
    void testAClaimIsCheckedAlsoWithoutASource() {
        Claims.install(null);

        assertNotNull(Claims.tryClaim(Claims.ROTATION, (1L << 56) - 1), "a stone which is alone has every claim");
        for (int i = 0; i < 10; i++) {
            assertNotNull(Claims.tryClaim(Claims.ROTATION, i), "and as many as it likes");
        }
        assertThrows(IllegalArgumentException.class, () -> Claims.tryClaim(Claims.ROTATION, 1L << 56));
        assertThrows(IllegalArgumentException.class, () -> Claims.tryClaim(0, 1));
    }
}
