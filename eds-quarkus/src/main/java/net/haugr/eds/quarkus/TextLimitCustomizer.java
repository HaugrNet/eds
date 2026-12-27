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
import net.haugr.eds.api.common.Constants;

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
     * The most tokens of one body; a brace, a bracket, a name and a value are one each. A body of many small
     * pieces, as empty objects, costs ten times its size and more of the heap, and it is parsed before the login
     * is checked. The largest request, {@link Constants#MAX_SECRETS_PER_REQUEST} secrets, has six for each.
     */
    static final long MAX_TOKENS = 20L * Constants.MAX_SECRETS_PER_REQUEST;

    /**
     * The longest name of a field, in bytes of UTF-8: the key of a setting may have 256 characters, of at most
     * three bytes each. Jackson keeps the names it has read, unknown ones too, for all requests which follow, up
     * to 6,000 of them, and each may have 50,000 bytes by default.
     */
    static final int MAX_NAME_BYTES = 3 * 256;

    /**
     * Default Constructor.
     */
    public TextLimitCustomizer() {
        // Needed by the container.
    }

    @Override
    public void customize(final ObjectMapper objectMapper) {
        objectMapper.getFactory().setStreamReadConstraints(StreamReadConstraints.builder().maxStringLength(Integer.MAX_VALUE)
                .maxTokenCount(MAX_TOKENS).maxNameLength(MAX_NAME_BYTES).build());
        objectMapper.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }
}
