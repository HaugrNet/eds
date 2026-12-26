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
package net.haugr.eds.core;

import net.haugr.eds.core.model.LockTimeout;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;

/**
 * <p>The lock order tests on H2, in every build ({@link AbstractRotationLockOrderTest}).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class RotationLockOrderH2Test extends AbstractRotationLockOrderTest {

    @BeforeAll
    static void openDatabase() {
        use(LockDatabase.h2());
    }

    /** The tests are about the order of the locks: a pause of the whole JVM, on a computer which is too busy, must not end a wait. */
    @BeforeEach
    void longLockWait() {
        System.setProperty(LockTimeout.PROPERTY, "10000");
    }

    @AfterEach
    void normalLockWait() {
        System.clearProperty(LockTimeout.PROPERTY);
    }
}
