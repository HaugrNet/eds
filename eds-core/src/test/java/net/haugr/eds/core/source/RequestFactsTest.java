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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * What the core tells the HTTP layer of the request at hand.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class RequestFactsTest {

    @AfterEach
    void removeTheProvider() {
        RequestFacts.install(null);
    }

    @Test
    void testWithoutARequestTheFactsAreNobodysAndAreNotKept() {
        RequestFacts.current().member(7);
        assertEquals(0, RequestFacts.current().memberId());

        // A provider which has no request, as in a job of the stone.
        RequestFacts.install(() -> null);
        assertNotSame(RequestFacts.current(), RequestFacts.current());
    }

    @Test
    void testTheFactsOfTheRequestAreTheOnesOfItsProvider() {
        final RequestFacts facts = new RequestFacts();
        RequestFacts.install(() -> facts);
        assertEquals(0, facts.memberId());
        assertFalse(facts.isChanging());

        RequestFacts.current().member(7);
        RequestFacts.current().changes();

        assertSame(facts, RequestFacts.current());
        assertEquals(7, facts.memberId());
        assertTrue(facts.isChanging());
    }
}
