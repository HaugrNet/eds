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

import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.io.IOException;
import net.haugr.eds.api.requests.ProcessDataRequest;
import org.junit.jupiter.api.Test;

/**
 * <p>A text of a request is read whole, as long as the body which holds it is allowed: Jackson's own
 * limit of 20,000,000 characters to a text would refuse a content of a larger inline size
 * ({@code eds.data.max.inline.size}, up to 64 MiB, which is Base64 of up to about 90 million characters)
 * with a bare 400.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
final class JacksonTextLimitTest {

    /** More than the 20,000,000 characters which Jackson takes by default. */
    private static final int LONG_TEXT = 21_000_000;

    @Inject
    ObjectMapper mapper;

    @Test
    void testATextLongerThanJacksonsDefaultIsRead() throws IOException {
        final String text = "A".repeat(LONG_TEXT);

        final ProcessDataRequest request = mapper.readValue("{\"dataName\":\"" + text + "\"}", ProcessDataRequest.class);

        assertEquals(LONG_TEXT, request.getDataName().length());
    }
}
