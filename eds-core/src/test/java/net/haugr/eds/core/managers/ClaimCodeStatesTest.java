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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The comparison of the claim code, and the three states of the gate.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ClaimCodeStatesTest {

    private static final String CODE = "a-code-of-more-than-sixteen";

    @Test
    void testTheCodeIsComparedWithTheComparisonGiven() {
        final List<byte[]> compared = new ArrayList<>();
        final ClaimCode gate = ClaimCode.withComparison((given, wanted) -> {
            compared.add(given);
            return MessageDigest.isEqual(given, wanted);
        });
        gate.start(false, false, CODE);

        assertTrue(gate.permits(CODE));
        assertFalse(gate.permits("another"));
        assertFalse(gate.permits(null));

        // Null is answered before there is anything to compare; the others go through the comparison.
        assertEquals(2, compared.size());
        assertArrayEquals(CODE.getBytes(StandardCharsets.UTF_8), compared.getFirst());
    }

    @Test
    void testTheInstanceComparesInConstantTime() {
        // The comparison of the one instance is MessageDigest.isEqual: equal and unequal lengths and values.
        final ClaimCode gate = ClaimCode.getInstance();
        gate.start(false, false, CODE);
        try {
            assertTrue(gate.permits(CODE));
            assertFalse(gate.permits(CODE + "x"));
            assertFalse(gate.permits(CODE.substring(1)));
            assertFalse(gate.permits("x".repeat(CODE.length())));
        } finally {
            gate.reset();
        }
    }

    @Test
    void testTheStates() {
        final ClaimCode gate = ClaimCode.withComparison(MessageDigest::isEqual);
        assertFalse(gate.isRequired());
        assertTrue(gate.permits(null));

        gate.start(false, false, CODE);
        assertTrue(gate.isRequired());
        assertFalse(gate.permits(null));

        gate.spend();
        assertTrue(gate.isRequired());
        assertFalse(gate.permits(CODE));

        gate.reset();
        assertTrue(gate.permits(null));
    }

    @Test
    void testAClaimEndsTheCodeButLeavesAnOpenGateOpen() {
        final ClaimCode gate = ClaimCode.withComparison(MessageDigest::isEqual);

        gate.consume();
        assertFalse(gate.isRequired());
        assertTrue(gate.permits(null));

        gate.start(false, false, CODE);
        gate.consume();
        assertTrue(gate.isRequired());
        assertFalse(gate.permits(CODE));
    }
}
