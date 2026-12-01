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
    void testASealIsTheFormatAndThirtyTwoBytes() {
        final String sealed = RowSeal.sign(row("a", "b"));

        assertTrue(sealed.startsWith("1."));
        assertEquals(32, Base64.getDecoder().decode(sealed.substring(2)).length);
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
    void testASealWhichIsNotOneFails() {
        final String sealed = RowSeal.sign(row("a", "b"));
        final String body = sealed.substring(2);
        final byte[] bytes = Base64.getDecoder().decode(body);
        final byte[] flipped = bytes.clone();
        flipped[0] ^= 1;

        assertFalse(RowSeal.verify(row("a", "b"), null));
        assertFalse(RowSeal.verify(row("a", "b"), ""));
        assertFalse(RowSeal.verify(row("a", "b"), body));
        assertFalse(RowSeal.verify(row("a", "b"), "2." + body));
        assertFalse(RowSeal.verify(row("a", "b"), "1." + Base64.getEncoder().encodeToString(flipped)));
        assertFalse(RowSeal.verify(row("a", "b"), "1." + Base64.getEncoder().encodeToString(Arrays.copyOf(bytes, 31))));
        assertFalse(RowSeal.verify(row("a", "b"), "1." + Base64.getEncoder().encodeToString(Arrays.copyOf(bytes, 33))));
        assertFalse(RowSeal.verify(row("a", "b"), "1.not base64 !"));
        assertFalse(RowSeal.verify(row("a", "b"), "1."));
    }

    @Test
    void testASealOfAnotherMasterKeyFails() {
        final String sealed = RowSeal.sign(row("a", "b"));
        MasterKey.getInstance().install(MasterKey.derive(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8)), 1);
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
        // independently of this code: HKDF-SHA512 of the test secret (salt eds/masterkey, info eds/mk/rows), then
        // HMAC-SHA512 over the input of the format, cut to 32 bytes.
        assertEquals("1.+AWl80Ri1HIlmdIrBDcLtD3eEKwM63VohYvu3i71EsY=", RowSeal.sign(row("a", "b")));
    }

    @Test
    void testTheRowKeyIsOfItsOwn() {
        final MasterKey.Material material = MasterKey.derive(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8));

        assertEquals(32, material.rowKey().length);
        assertFalse(Arrays.equals(material.rowKey(), material.wrapKey().getEncoded()));
        assertFalse(Arrays.equals(material.rowKey(), Arrays.copyOf(material.hmacKey(), 32)));
        assertArrayEquals(material.rowKey(), MasterKey.derive(TEST_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8)).rowKey());
        assertFalse(Arrays.equals(material.rowKey(), MasterKey.derive(NEW_MASTERKEY_SECRET.getBytes(StandardCharsets.UTF_8)).rowKey()));
        assertFalse(material.toString().contains(Base64.getEncoder().encodeToString(material.rowKey())));
    }
}
