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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HexFormat;
import java.util.List;
import net.haugr.eds.core.enums.MasterKeyState;
import net.haugr.eds.core.jce.MasterKey;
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

    /** Computed apart from the stone, from the MasterKey of the tests. */
    @Test
    void testTheSealIsFixed() {
        assertEquals("1.1.nV+buu2t/QdggF4HMXbDYBBvrBckWhS3JW1b9CH2R6c=", MasterKeySeal.seal(row(MasterKeyState.ACTIVE), 2));
    }

    @Test
    void testOnlyAnOlderActiveRowIsVouchedForAndNothingLocksTheStone() {
        final MasterKey masterKey = MasterKey.getInstance();
        final MasterKeyEntity old = row(MasterKeyState.ACTIVE);
        masterKey.install(deriveTestKey("a secret of the version two".getBytes(java.nio.charset.StandardCharsets.UTF_8)), 2);
        masterKey.setKnownVersions(List.of(1, 2, 3));
        old.setStateSeal(MasterKeySeal.seal(old, 2));
        assertTrue(MasterKeySeal.vouches(old, 2));

        for (final MasterKeyState state : List.of(MasterKeyState.NEXT, MasterKeyState.RETIRED)) {
            final MasterKeyEntity other = row(state);
            other.setStateSeal(MasterKeySeal.seal(other, 2));
            assertFalse(MasterKeySeal.vouches(other, 2), state.name());
        }
        final MasterKeyEntity current = row(MasterKeyState.ACTIVE);
        current.setVersion(2);
        current.setStateSeal(MasterKeySeal.seal(current, 2));
        assertFalse(MasterKeySeal.vouches(current, 2));
        for (final String text : new String[] { null, "", "x", "1.2.", "1.2.x", "1.3.AAAA", "1.99999999999.AAAA", "2.2.AAAA" }) {
            old.setStateSeal(text);
            assertFalse(MasterKeySeal.vouches(old, 2), String.valueOf(text));
        }
        assertTrue(masterKey.isUnlocked());
    }
}
