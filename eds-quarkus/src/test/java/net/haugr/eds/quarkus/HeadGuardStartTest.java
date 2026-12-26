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
package net.haugr.eds.quarkus;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.runtime.LaunchMode;
import org.junit.jupiter.api.Test;

/**
 * A stone whose limit on the number of headers is not active does not start.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class HeadGuardStartTest {

    @Test
    void testNettyCallsTheGuardForAListener() {
        assertTrue(HeadGuardStart.called());
    }

    @Test
    void testWithoutTheGuardNoStoneStartsButThatOfADeveloper() {
        for (final LaunchMode mode : LaunchMode.values()) {
            assertDoesNotThrow(() -> HeadGuardStart.check(mode, true), mode.name());
            if (mode == LaunchMode.DEVELOPMENT) {
                assertDoesNotThrow(() -> HeadGuardStart.check(mode, false));
            } else {
                assertEquals("The stone does not start, as its limit on the number of headers of a request is not active: without it, clients without an account"
                                + " can fill the memory. Netty did not load net.haugr.eds.quarkus.HeadGuard. Either the JAR is not as it was built, or something"
                                + " used Netty before the stone (a Java agent, for example).",
                        assertThrows(IllegalStateException.class, () -> HeadGuardStart.check(mode, false), mode.name()).getMessage());
            }
        }
    }
}
