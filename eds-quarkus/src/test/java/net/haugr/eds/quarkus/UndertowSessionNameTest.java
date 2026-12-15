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

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Method;
import org.junit.jupiter.api.Test;

/**
 * <p>The stone forces the transport of an abusive WebSocket connection shut by calling
 * {@code UndertowSession.forceClose()}, which it finds by the name of the class, as the Jakarta API has no such
 * method. A library which renames the class or the method would leave the stone with the graceful close only,
 * silently. This test fails first, with the name in the message; {@link EdsSocketAbortTest} shows the effect.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class UndertowSessionNameTest {

    @Test
    void testTheLibraryClassWhichTheStoneForcesShutIsStillThere() throws ClassNotFoundException, NoSuchMethodException {
        final Class<?> session = Class.forName("io.undertow.websockets.UndertowSession");
        final Method force = session.getMethod("forceClose");

        assertEquals(0, force.getParameterCount());
    }
}
