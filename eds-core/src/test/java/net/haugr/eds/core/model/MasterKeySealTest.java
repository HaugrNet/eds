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
package net.haugr.eds.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.haugr.eds.core.enums.MasterKeyState;
import net.haugr.eds.core.exceptions.CryptoException;
import net.haugr.eds.core.jce.MasterKey;
import net.haugr.eds.core.jce.RowSeal;
import net.haugr.eds.core.model.entities.MasterKeyEntity;
import net.haugr.eds.core.setup.DatabaseSetup;
import org.junit.jupiter.api.Test;

/**
 * <p>The seal of the state of a MasterKey version: what it covers is fixed, byte for byte, as the rows of the
 * databases hold it.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class MasterKeySealTest extends DatabaseSetup {

    // "EDSROW", the format 1, then each field as tag, length (4 bytes) and payload: the label, the version, the check value, the salt, the iterations.
    private static final String FIRST_FIELDS = "454453524f57" + "01"
            + "01" + "00000013" + "6564735f6d61737465726b65792f7374617465"
            + "02" + "00000008" + "0000000000000001"
            + "01" + "00000003" + "6b6376"
            + "01" + "00000004" + "73616c74"
            + "02" + "00000008" + "00000000000003e8";
    // The version of the other row of the pair, the last field.
    private static final String OTHER = "02" + "00000008" + "0000000000000002";

    private static MasterKeyEntity row(final MasterKeyState state) {
        final MasterKeyEntity row = new MasterKeyEntity();
        row.setVersion(1);
        row.setKcv("kcv");
        row.setKdfSalt("salt");
        row.setKdfIterations(1000);
        row.setState(state);

        return row;
    }

    private static String input(final MasterKeyState state) {
        return HexFormat.of().formatHex(MasterKeySeal.fieldsOf(row(state), 2).input());
    }

    @Test
    void testTheInputIsFixedAndTellsTheStatesApart() {
        assertEquals(FIRST_FIELDS + "01" + "00000006" + "414354495645" + OTHER, input(MasterKeyState.ACTIVE));
        assertEquals(FIRST_FIELDS + "01" + "00000004" + "4e455854" + OTHER, input(MasterKeyState.NEXT));
    }

    /** The first part is the one of the older version, computed apart from the stone from the MasterKey of the tests; the second of the newer. */
    @Test
    void testTheSealIsFixed() {
        final String first = "nV+buu2t/QdggF4HMXbDYA==";
        final byte[] parts = Base64.getDecoder().decode(sealed(MasterKeyState.ACTIVE, 2).getStateSeal().substring("1.2.".length()));

        assertEquals(32, parts.length);
        assertEquals(first, Base64.getEncoder().encodeToString(Arrays.copyOf(parts, 16)));
        assertNotEquals(first, Base64.getEncoder().encodeToString(Arrays.copyOfRange(parts, 16, 32)));
        assertTrue(sealed(MasterKeyState.ACTIVE, 2).getStateSeal().startsWith("1.2."));
    }

    private static MasterKey.Material ownKeys() {
        return deriveTestKey(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));
    }

    private static MasterKey.Material otherKeys() {
        return deriveTestKey("a secret of the other version".getBytes(StandardCharsets.UTF_8));
    }

    private static MasterKeyEntity sealed(final MasterKeyState state, final int other) {
        final MasterKeyEntity row = row(state);
        row.setStateSeal(MasterKeySeal.seal(row, ownKeys(), other, otherKeys()));

        return row;
    }

    private static boolean holds(final MasterKeyEntity row, final int other) {
        return MasterKeySeal.holds(row, other, 1, ownKeys()) && MasterKeySeal.holds(row, other, other, otherKeys());
    }

    /** The row of the version 1 beside a newer version 2, in use; and beside an older version 0, the next one. */
    @Test
    void testEachPartHoldsForItsKeyAlone() {
        final Map<MasterKeyEntity, Integer> rows = Map.of(sealed(MasterKeyState.ACTIVE, 2), 2, sealed(MasterKeyState.NEXT, 0), 0);

        rows.forEach((row, other) -> {
            assertTrue(holds(row, other));
            assertFalse(MasterKeySeal.holds(row, other, 1, otherKeys()));
            assertFalse(MasterKeySeal.holds(row, other, other, ownKeys()));
            assertFalse(MasterKeySeal.holds(row, other, 1, null));
        });
    }

    @Test
    void testEachFieldIsCoveredByBothParts() {
        final List<Consumer<MasterKeyEntity>> changes = List.of(row -> row.setKcv("vck"), row -> row.setKdfSalt("tlas"), row -> row.setKdfIterations(1001));
        for (final Consumer<MasterKeyEntity> change : changes) {
            final MasterKeyEntity row = sealed(MasterKeyState.ACTIVE, 2);
            change.accept(row);
            assertFalse(MasterKeySeal.holds(row, 2, 1, ownKeys()));
            assertFalse(MasterKeySeal.holds(row, 2, 2, otherKeys()));
        }
        assertFalse(holds(sealed(MasterKeyState.ACTIVE, 2), 3), "another pair");
    }

    @Test
    void testNoSealIsMadeWithoutBothKeys() {
        final MasterKeyEntity row = row(MasterKeyState.ACTIVE);
        final MasterKey.Material keys = ownKeys();

        assertThrows(CryptoException.class, () -> MasterKeySeal.seal(row, keys, 2, null));
        assertThrows(CryptoException.class, () -> MasterKeySeal.seal(row, null, 2, keys));
    }

    @Test
    void testOnlyAnOlderActiveRowOrANewerNextOneIsSealedAndNothingLocksTheStone() {
        final MasterKey masterKey = MasterKey.getInstance();
        masterKey.setKnownVersions(List.of(1, 2, 3));
        for (final MasterKeyState state : List.of(MasterKeyState.NEXT, MasterKeyState.RETIRED)) {
            assertFalse(holds(sealed(state, 2), 2), state.name());
        }
        for (final MasterKeyState state : List.of(MasterKeyState.ACTIVE, MasterKeyState.RETIRED)) {
            assertFalse(holds(sealed(state, 0), 0), state.name());
        }
        assertFalse(holds(sealed(MasterKeyState.ACTIVE, 1), 1), "no pair");
        final MasterKeyEntity old = row(MasterKeyState.ACTIVE);
        for (final String text : new String[] { null, "", "x", "1.2.", "1.2.x", "1.2.AAAA", "1.3.AAAA", "1.99999999999.AAAA", "2.2.AAAA" }) {
            old.setStateSeal(text);
            assertFalse(MasterKeySeal.holds(old, 2, 1, ownKeys()), String.valueOf(text));
            assertFalse(MasterKeySeal.holds(old, 2, 2, otherKeys()), String.valueOf(text));
            assertFalse(RowSeal.holdsPart(MasterKeySeal.fieldsOf(old, 2), text, true, otherKeys()), String.valueOf(text));
        }
        assertTrue(masterKey.isUnlocked());
        masterKey.lock();
        assertNull(masterKey.loadedMaterial(1));
    }
}
