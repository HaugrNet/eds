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
package net.haugr.eds.core.source;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * What the HTTP layer is told to do when a request ends: nothing without a registrar, the action handed over with one.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class RequestEndTest {

    @AfterEach
    void removeTheRegistrar() {
        RequestEnd.install(null);
    }

    @Test
    void testWithoutARegistrarNothingIsRegisteredAndNothingFails() {
        final List<String> ran = new ArrayList<>();

        assertDoesNotThrow(() -> RequestEnd.onEnd(() -> ran.add("ran")));

        assertEquals(List.of(), ran);
    }

    @Test
    void testTheRegistrarGetsTheActionAndRemovingItStopsThat() {
        final List<Runnable> registered = new ArrayList<>();
        final List<String> ran = new ArrayList<>();
        RequestEnd.install(registered::add);

        RequestEnd.onEnd(() -> ran.add("ran"));
        assertEquals(1, registered.size());
        assertEquals(List.of(), ran);
        registered.getFirst().run();
        assertEquals(List.of("ran"), ran);

        RequestEnd.install(null);
        RequestEnd.onEnd(() -> ran.add("ran again"));
        assertEquals(1, registered.size());
    }

    @Test
    void testARegistrarWhichFailsHasTheActionRunAndTheFailureGoesOn() {
        final List<String> ran = new ArrayList<>();
        RequestEnd.install(_ -> {
            throw new IllegalStateException("No request.");
        });

        final IllegalStateException failure = assertThrows(IllegalStateException.class, () -> RequestEnd.onEnd(() -> ran.add("ran")));

        assertEquals("No request.", failure.getMessage());
        assertEquals(List.of("ran"), ran);
    }
}
