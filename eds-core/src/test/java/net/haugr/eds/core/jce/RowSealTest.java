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
package net.haugr.eds.core.jce;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.common.TrustLevel;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.setup.DatabaseSetup;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

/**
 * <p>The format of the seal of a row: the input is fixed here byte by byte,
 * so the format can't change without this test failing; and what the seal
 * must tell apart, it does.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class RowSealTest extends DatabaseSetup {

    private static final String TABLE = "t";

    private static RowSeal.Fields row(final String first, final String second) {
        return RowSeal.of(TABLE).text(first).text(second);
    }

    @Test
    void testTheInputOfTheFormatIsFixed() {
        final byte[] input = RowSeal.of(TABLE).text("ab").number(5L).flag(true).text(null).input();

        // "EDSROW", the format 1, then each field as tag, length (4 bytes) and payload: the table, a text, a number,
        // a flag and an absent value.
        final String expected = "454453524f57" + "01"
                + "01" + "00000001" + "74"
                + "01" + "00000002" + "6162"
                + "02" + "00000008" + "0000000000000005"
                + "05" + "00000001" + "01"
                + "00" + "00000000";
        assertEquals(expected, HexFormat.of().formatHex(input));
    }

    @Test
    void testTheInputOfTheOtherTypesIsFixed() {
        final LocalDateTime time = LocalDateTime.of(1970, 1, 1, 0, 1, 1, 7);
        final byte[] input = RowSeal.of(TABLE).time(time).bytes(new byte[] { 1, 2 }).name(TrustLevel.READ).number(-1L).flag(false).input();

        final String expected = "454453524f57" + "01"
                + "01" + "00000001" + "74"
                + "04" + "0000000c" + "000000000000003d" + "00000007"
                + "03" + "00000002" + "0102"
                + "01" + "00000004" + "52454144"
                + "02" + "00000008" + "ffffffffffffffff"
                + "05" + "00000001" + "00";
        assertEquals(expected, HexFormat.of().formatHex(input));
    }

    @Test
    void testTheInputCanNotBeTakenForAnother() {
        // The boundary between fields, the type and the absent value are part of the input.
        assertFalse(Arrays.equals(row("ab", "c").input(), row("a", "bc").input()));
        assertFalse(Arrays.equals(row(null, "c").input(), row("", "c").input()));
        assertFalse(Arrays.equals(RowSeal.of(TABLE).number(null).input(), RowSeal.of(TABLE).number(0L).input()));
        assertFalse(Arrays.equals(RowSeal.of(TABLE).text("1").input(), RowSeal.of(TABLE).number(1L).input()));
        assertFalse(Arrays.equals(RowSeal.of(TABLE).text("a\u0000b").input(), RowSeal.of(TABLE).text("a").text("b").input()));
        assertFalse(Arrays.equals(RowSeal.of("t").text("x").input(), RowSeal.of("u").text("x").input()));
        assertFalse(Arrays.equals(RowSeal.of(TABLE).flag(true).input(), RowSeal.of(TABLE).flag(false).input()));
        assertFalse(Arrays.equals(RowSeal.of(TABLE).bytes(null).input(), RowSeal.of(TABLE).bytes(new byte[0]).input()));
        assertFalse(Arrays.equals(RowSeal.of(TABLE).name(null).input(), RowSeal.of(TABLE).name(TrustLevel.ADMIN).input()));
    }

    @Test
    void testATimeKeepsItsNanosecondsSoASubSecondChangeIsSeen() {
        final LocalDateTime whole = LocalDateTime.of(2030, 1, 2, 3, 4, 5);
        final String sealed = RowSeal.sign(RowSeal.of(TABLE).time(whole));

        assertTrue(RowSeal.verify(RowSeal.of(TABLE).time(whole), sealed));
        assertFalse(RowSeal.verify(RowSeal.of(TABLE).time(whole.plusNanos(1)), sealed));
        assertFalse(RowSeal.verify(RowSeal.of(TABLE).time(whole.plusSeconds(1)), sealed));
    }

    @Test
    void testASealIsTheFormatTheVersionAndThirtyTwoBytes() {
        final String sealed = RowSeal.sign(row("a", "b"));

        assertTrue(sealed.startsWith("1.1."));
        assertEquals(1, RowSeal.versionOf(sealed));
        assertEquals(32, Base64.getDecoder().decode(sealed.substring(4)).length);
        assertEquals(sealed, RowSeal.sign(row("a", "b")));
        assertTrue(RowSeal.verify(row("a", "b"), sealed));
    }

    @Test
    void testTheSealIsOfTheRowAlone() {
        final String sealed = RowSeal.sign(row("a", "b"));

        assertFalse(RowSeal.verify(row("a", "c"), sealed));
        assertFalse(RowSeal.verify(row("ab", ""), sealed));
        assertFalse(RowSeal.verify(RowSeal.of("u").text("a").text("b"), sealed));
        assertNotEquals(sealed, RowSeal.sign(row("b", "a")));
    }

    @Test
    void testATextWhichIsNotInTheFormatOfASealFails() {
        final String body = RowSeal.sign(row("a", "b")).substring(4);

        assertFalse(RowSeal.verify(row("a", "b"), null));
        assertFalse(RowSeal.verify(row("a", "b"), ""));
        assertFalse(RowSeal.verify(row("a", "b"), body));
        assertFalse(RowSeal.verify(row("a", "b"), "1." + body));
        assertFalse(RowSeal.verify(row("a", "b"), "2.1." + body));
        assertFalse(RowSeal.verify(row("a", "b"), "1.1.not base64 !"));
        assertFalse(RowSeal.verify(row("a", "b"), "1.1."));
        assertFalse(RowSeal.verify(row("a", "b"), "1.1"));
    }

    @Test
    void testASealWhichWasChangedOrCutFails() {
        final byte[] bytes = Base64.getDecoder().decode(RowSeal.sign(row("a", "b")).substring(4));
        final byte[] flipped = bytes.clone();
        flipped[0] ^= 1;

        assertFalse(RowSeal.verify(row("a", "b"), "1.1." + Base64.getEncoder().encodeToString(flipped)));
        assertFalse(RowSeal.verify(row("a", "b"), "1.1." + Base64.getEncoder().encodeToString(Arrays.copyOf(bytes, 31))));
        assertFalse(RowSeal.verify(row("a", "b"), "1.1." + Base64.getEncoder().encodeToString(Arrays.copyOf(bytes, 33))));
    }

    @Test
    void testAVersionWhichIsNotLoadedOrNotANumberHasNoKeyToCheckWith() {
        final String body = RowSeal.sign(row("a", "b")).substring(4);

        assertFalse(RowSeal.verify(row("a", "b"), "1.2." + body));
        assertFalse(RowSeal.verify(row("a", "b"), "1.x." + body));
        assertFalse(RowSeal.verify(row("a", "b"), "1.." + body));
        assertFalse(RowSeal.verify(row("a", "b"), "1.1000000." + body));
    }

    @Test
    void testTheVersionOfASealIsTheVersionOfTheMasterKeyWhichMadeIt() {
        final MasterKey masterKey = MasterKey.getInstance();
        final String first = RowSeal.sign(row("a", "b"));
        masterKey.install(deriveTestKey(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8)), 7);
        try {
            final String seventh = RowSeal.sign(row("a", "b"));
            assertTrue(seventh.startsWith("1.7."));
            assertEquals(7, RowSeal.versionOf(seventh));
            // The same key and the same row: the same MAC under another version in the text; only the key which the text names
            // is tried, and this one is loaded as 7 alone.
            assertTrue(RowSeal.verify(row("a", "b"), seventh));
            assertFalse(RowSeal.verify(row("a", "b"), first));
        } finally {
            installTestMasterKey();
        }
        assertEquals(-1, RowSeal.versionOf(null));
        assertEquals(-1, RowSeal.versionOf("2.1.abc"));
        assertEquals(-1, RowSeal.versionOf("1.1abc"));
        assertEquals(-1, RowSeal.versionOf("1.123456.abc"));
        assertEquals(65535, RowSeal.versionOf("1.65535.abc"));
    }

    @Test
    void testTheVersionOfASealHasOneSpelling() {
        for (final String stored : new String[] { "1.007.x", "1.0.x", "1.01.x", "1.00001.x", "1.65536.x", "1.99999.x", "1.1", "1..x", "1.-1.x", "1.+1.x", "1. 1.x", "1.1 .x" }) {
            assertEquals(-1, RowSeal.versionOf(stored), stored);
        }
        assertEquals(1, RowSeal.versionOf("1.1.x"));
        assertEquals(7, RowSeal.versionOf("1.7.x"));
        assertEquals(10, RowSeal.versionOf("1.10.x"));
        assertEquals(99, RowSeal.versionOf("1.99.x"));
        assertEquals(12345, RowSeal.versionOf("1.12345.x"));
        assertEquals(65535, RowSeal.versionOf("1.65535.x"));
    }

    @Test
    void testASealIsCheckedInOneSpellingOnly() {
        final String sealed = RowSeal.sign(row("a", "b"));
        assertTrue(RowSeal.verify(row("a", "b"), sealed));

        // A leading zero in the version.
        assertFalse(RowSeal.verify(row("a", "b"), "1.01." + sealed.substring(4)));
        // The padding of the Base64 taken away.
        assertTrue(sealed.endsWith("="));
        assertFalse(RowSeal.verify(row("a", "b"), sealed.substring(0, sealed.length() - 1)));
        // The last character with another value in the bits which no byte holds: the same 32 bytes.
        final String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        final char last = sealed.charAt(sealed.length() - 2);
        final int value = alphabet.indexOf(last);
        final char sibling = alphabet.charAt(value ^ 1);
        final String twin = sealed.substring(0, sealed.length() - 2) + sibling + '=';
        assertArrayEquals(Base64.getDecoder().decode(sealed.substring(4)), Base64.getDecoder().decode(twin.substring(4)));
        assertFalse(RowSeal.verify(row("a", "b"), twin));
        // Surrounding spaces and line breaks.
        assertFalse(RowSeal.verify(row("a", "b"), sealed + " "));
        assertFalse(RowSeal.verify(row("a", "b"), sealed + "\n"));
    }

    @Test
    void testASealOfAnotherMasterKeyFails() {
        final String sealed = RowSeal.sign(row("a", "b"));
        MasterKey.getInstance().install(deriveTestKey(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8)), 1);
        try {
            assertFalse(RowSeal.verify(row("a", "b"), sealed));
            assertNotEquals(sealed, RowSeal.sign(row("a", "b")));
        } finally {
            installTestMasterKey();
        }
        assertTrue(RowSeal.verify(row("a", "b"), sealed));
    }

    @Test
    void testALockedStoneCanNotSealOrCheck() {
        final RowSeal.Fields fields = row("a", "b");
        final String sealed = RowSeal.sign(fields);
        MasterKey.getInstance().lock();
        try {
            final EDSException signing = assertThrows(EDSException.class, () -> RowSeal.sign(fields));
            assertEquals(ReturnCode.CRYPTO_ERROR, signing.getReturnCode());
            assertEquals(ReturnCode.CRYPTO_ERROR, assertThrows(EDSException.class, () -> RowSeal.verify(fields, sealed)).getReturnCode());
        } finally {
            installTestMasterKey();
        }
    }

    @Test
    void testTheSealsOfTheTestMasterKeyAreFixed() {
        // The test data (data.sql) is sealed with this key: if this changes, so must the data. The value was made
        // independently of this code, in Python: PBKDF2-HMAC-SHA512 of the test secret (the salt and the 1000
        // iterations of the tests), HKDF-SHA512 (salt eds/masterkey, info eds/mk/rows), then HMAC-SHA512 over the
        // input of the format, cut to 32 bytes.
        assertEquals("1.1.Y66O9/CJh1WY2H6de5d3RnVsdZZFK09qcXqm/dWgASg=", RowSeal.sign(row("a", "b")));
    }

    @Test
    void testTheRowKeyIsOfItsOwn() {
        final MasterKey.Material material = deriveTestKey(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));

        assertEquals(32, material.rowKey().length);
        assertFalse(Arrays.equals(material.rowKey(), material.valueKey()));
        assertFalse(Arrays.equals(material.rowKey(), Arrays.copyOf(material.hmacKey(), 32)));
        assertArrayEquals(material.rowKey(), deriveTestKey(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8)).rowKey());
        assertFalse(Arrays.equals(material.rowKey(), deriveTestKey(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8)).rowKey()));
        assertFalse(material.toString().contains(Base64.getEncoder().encodeToString(material.rowKey())));
    }
}
