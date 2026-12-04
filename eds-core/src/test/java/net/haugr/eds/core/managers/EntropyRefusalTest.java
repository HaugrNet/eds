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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import net.haugr.eds.core.exceptions.VerificationException;
import org.junit.jupiter.api.Test;

/**
 * The refusal of a weak machine-made secret (the MasterKey source) names the
 * rule which is kept: 15 characters and 128 bits.
 */
final class EntropyRefusalTest {

    @Test
    void testTheRefusalNamesTheRuleWhichIsKept() {
        final byte[] weak = "aaaa".getBytes(StandardCharsets.UTF_8);
        final VerificationException refused = assertThrows(VerificationException.class,
                () -> AbstractManager.verifyEntropy("MasterKey secret", weak));

        assertEquals("The MasterKey secret is too weak. Use at least 15 characters and an estimated entropy of 128 bits;"
                + " random characters of all kinds, several random words or at least 16 random bytes work well.", refused.getMessage());
    }
}
