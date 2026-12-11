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
 * The comparison of the claim code, and the four states of the gate.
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
        gate.start(true, false, null);
        assertFalse(gate.isRequired());
        assertTrue(gate.permits(null));

        gate.start(false, false, CODE);
        assertTrue(gate.isRequired());
        assertFalse(gate.permits(null));

        gate.spend();
        assertTrue(gate.isRequired());
        assertFalse(gate.permits(CODE));

        // Back to where no stone was started: nothing claims it, with or without the code.
        gate.reset();
        assertTrue(gate.isRequired());
        assertFalse(gate.permits(null));
        assertFalse(gate.permits(CODE));
    }

    /**
     * R9-AUTHZ-1, criterion 1: until the start of the stone has set the gate,
     * nothing claims the stone. A request which comes before the start is
     * done found the gate open, and claimed the stone without the code.
     */
    @Test
    void testAGateWhichNoStartHasSetPermitsNothing() {
        final ClaimCode gate = ClaimCode.withComparison(MessageDigest::isEqual);

        assertTrue(gate.isRequired());
        assertFalse(gate.permits(null));
        assertFalse(gate.permits(""));
        assertFalse(gate.permits(CODE));

        // An account which is seen doesn't open it either.
        gate.consume();
        assertTrue(gate.isRequired());
        assertFalse(gate.permits(null));
    }

    /** R9-AUTHZ-1, criterion 1: from the closed gate, each start sets the state it sets from any other. */
    @Test
    void testEachStartSetsAClosedGate() {
        final ClaimCode armed = ClaimCode.withComparison(MessageDigest::isEqual);
        armed.start(false, false, CODE);
        assertTrue(armed.permits(CODE));
        assertFalse(armed.permits(null));

        final ClaimCode testStone = ClaimCode.withComparison(MessageDigest::isEqual);
        testStone.start(true, false, CODE);
        assertFalse(testStone.isRequired());
        assertTrue(testStone.permits(null));

        final ClaimCode withAccounts = ClaimCode.withComparison(MessageDigest::isEqual);
        withAccounts.start(false, true, CODE);
        assertTrue(withAccounts.isRequired());
        assertFalse(withAccounts.permits(CODE));
    }

    @Test
    void testAClaimEndsTheCodeButLeavesAnOpenGateOpen() {
        final ClaimCode gate = ClaimCode.withComparison(MessageDigest::isEqual);
        gate.start(true, false, null);

        gate.consume();
        assertFalse(gate.isRequired());
        assertTrue(gate.permits(null));

        gate.start(false, false, CODE);
        gate.consume();
        assertTrue(gate.isRequired());
        assertFalse(gate.permits(CODE));
    }
}
