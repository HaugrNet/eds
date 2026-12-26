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

import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.jackson.ObjectMapperCustomizer;
import jakarta.enterprise.context.ApplicationScoped;

/**
 * <p>Lets the object mapper of the stone read a text as long as the body which holds it. A content of the
 * JSON data field is Base64: with {@code eds.data.max.inline.size} above about 15 MiB its text is longer
 * than the 20,000,000 characters which Jackson takes by default, and the whole body would be refused with
 * a bare 400. The body gate bounds the text already: no text is longer than its body.</p>
 *
 * <p>And lets it refuse a body which goes on after its JSON (white space aside), as it refuses one which is
 * no JSON, with 400: by default Jackson reads the first value and says nothing of the rest.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public final class TextLimitCustomizer implements ObjectMapperCustomizer {

    /**
     * Default Constructor.
     */
    public TextLimitCustomizer() {
        // Needed by the container.
    }

    @Override
    public void customize(final ObjectMapper objectMapper) {
        objectMapper.getFactory().setStreamReadConstraints(StreamReadConstraints.builder().maxStringLength(Integer.MAX_VALUE).build());
        objectMapper.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }
}
