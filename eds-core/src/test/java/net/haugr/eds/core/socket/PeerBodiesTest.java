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
package net.haugr.eds.core.socket;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.haugr.eds.core.peers.Peers;
import org.junit.jupiter.api.Test;

/**
 * <p>The bodies of the messages of the other stones: one of another shape is
 * ignored, not thrown at the handler, which would log it with a stack trace.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PeerBodiesTest {

    private static Peers.Message message(final String body) {
        return new Peers.Message("stone-a", "type", body);
    }

    @Test
    void testFieldsOfAShapeWhichFits() {
        assertArrayEquals(new String[] { "circle", "{\"a\":\n1}" }, PeerBodies.fields(message("circle\n{\"a\":\n1}"), 2));
        assertArrayEquals(new String[] { "c", "", "json" }, PeerBodies.fields(message("c\n\njson"), 3));
    }

    @Test
    void testFieldsOfAShapeWhichDoesNotFitAreIgnored() {
        assertEquals(0, PeerBodies.fields(message(""), 2).length);
        assertEquals(0, PeerBodies.fields(message("only-one"), 2).length);
        assertEquals(0, PeerBodies.fields(message("a\nb"), 3).length);
    }

    @Test
    void testAnIdIsRead() {
        final List<Long> ids = new ArrayList<>();
        PeerBodies.withId(message("42"), ids::add);

        assertEquals(List.of(42L), ids);
    }

    @Test
    void testAnIdWhichIsNotANumberIsIgnored() {
        final List<Long> ids = new ArrayList<>();
        PeerBodies.withId(message(""), ids::add);
        PeerBodies.withId(message("12abc"), ids::add);
        PeerBodies.withId(message("99999999999999999999"), ids::add);

        assertEquals(List.of(), ids);
    }

    @Test
    void testTheSeatsOfAStoneAreRead() {
        final Map<String, String> seats = SocketHub.seatsOf("{\"all\":[{\"c\":\"c1\",\"m\":\"m1\",\"a\":\"ann\",\"p\":true}]}");

        assertEquals("ann", seats.get("c1\nm1"));
        assertTrue(SocketHub.seatsOf("{\"all\":[]}").isEmpty());
    }

    @Test
    void testSeatsOfAnotherShapeAreIgnored() {
        assertThrows(IllegalArgumentException.class, () -> SocketHub.seatsOf(""));
        assertThrows(IllegalArgumentException.class, () -> SocketHub.seatsOf("not json"));
        assertThrows(IllegalArgumentException.class, () -> SocketHub.seatsOf("[1]"));
        assertThrows(IllegalArgumentException.class, () -> SocketHub.seatsOf("{}"));
        assertThrows(IllegalArgumentException.class, () -> SocketHub.seatsOf("{\"all\":\"x\"}"));
        assertThrows(IllegalArgumentException.class, () -> SocketHub.seatsOf("{\"all\":[1]}"));
        assertThrows(IllegalArgumentException.class, () -> SocketHub.seatsOf("{\"all\":[{\"c\":\"c1\",\"m\":\"m1\"}]}"));
        assertThrows(IllegalArgumentException.class, () -> SocketHub.seatsOf("{\"all\":[{\"c\":\"c1\",\"m\":2,\"a\":\"x\"}]}"));
    }

    @Test
    void testAPresenceIsRead() {
        final SocketHub.Seat shown = SocketHub.presenceOf("{\"c\":\"c1\",\"m\":\"m1\",\"a\":\"ann\",\"p\":true}");
        final SocketHub.Seat gone = SocketHub.presenceOf("{\"c\":\"c1\",\"m\":\"m1\",\"a\":\"\",\"p\":false}");

        assertNotNull(shown);
        assertEquals("c1\nm1", shown.key());
        assertEquals("ann", shown.accountName());
        assertTrue(shown.shown());
        assertNotNull(gone);
        assertFalse(gone.shown());
    }

    @Test
    void testAPresenceOfAnotherShapeIsIgnored() {
        assertNull(SocketHub.presenceOf(""));
        assertNull(SocketHub.presenceOf("{"));
        assertNull(SocketHub.presenceOf("[]"));
        assertNull(SocketHub.presenceOf("{\"c\":\"c1\",\"m\":\"m1\",\"a\":\"x\"}"));
        assertNull(SocketHub.presenceOf("{\"c\":\"c1\",\"m\":\"m1\",\"a\":\"x\",\"p\":\"true\"}"));
        assertNull(SocketHub.presenceOf("{\"c\":\"c1\",\"a\":\"x\",\"p\":true}"));
    }

    /** The parser throws a plain RuntimeException at 1000 levels: a body of another stone is ignored like any other which is not JSON. */
    @Test
    void testABodyNestedTooDeeplyIsIgnored() {
        final String deep = "{\"\":".repeat(1500);

        assertNull(SocketHub.presenceOf(deep));
        assertThrows(IllegalArgumentException.class, () -> SocketHub.seatsOf(deep));
    }
}
