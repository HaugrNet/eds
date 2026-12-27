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

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.container.ContainerResponseContext;
import java.util.Set;
import net.haugr.eds.api.responses.EntryResponse;
import net.haugr.eds.core.features.EntryContent;
import org.jboss.resteasy.reactive.server.ServerResponseFilter;
import org.jboss.resteasy.reactive.server.SimpleResourceInfo;

/**
 * <p>Keeps the answers to the writes of entries small. A worker writes an
 * answer, and waits without a deadline while the client doesn't read it: with
 * large answers, one account which reads none would take every worker. A write
 * is done when it is answered, so it can't be refused then; what is large is
 * left out of its answer instead, always, and the client reads it with a
 * GET. A refusal is small by itself: its message is bounded
 * ({@link net.haugr.eds.api.common.Constants#MAX_RETURN_MESSAGE_LENGTH}),
 * whatever the client sent.</p>
 *
 * <p>What is left out is null, never an empty text or an empty or shorter
 * list, so that no client takes it for what is stored.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class AnswerFilter {

    // Before the filter which counts the answers for the status, which has the default of 5000. Today the order changes nothing which
    // can be seen: that one reads the return code, the HTTP status and the header of the length, and this one leaves all three alone.
    private static final int PRIORITY = 6000;
    // The methods of CircleFeatureService which answer with one entry.
    private static final Set<String> WRITES = Set.of("postEntry", "putEntry", "putEntryClosed");
    private static final String DELETE = "deleteEntry";

    private final ObjectMapper mapper;

    /**
     * Constructor.
     *
     * @param mapper The object mapper of the stone, which writes the answers
     */
    @Inject
    public AnswerFilter(final ObjectMapper mapper) {
        this.mapper = mapper;
    }

    /**
     * Leaves out of the answer to the write of an entry what is large.
     *
     * @param response  The response
     * @param operation The method which answered; null if none did, and then the answer isn't one with entries
     */
    @ServerResponseFilter(priority = PRIORITY)
    public void leaveOut(final ContainerResponseContext response, final SimpleResourceInfo operation) {
        if ((operation != null) && (response.getEntity() instanceof EntryResponse answer)) {
            final String method = operation.getMethodName();
            if (WRITES.contains(method)) {
                answer.setEntries(answer.getEntries().stream().map(EntryContent::withoutLong).toList());
            } else if (DELETE.equals(method) && AnswerSize.isLarge(mapper, answer)) {
                answer.setEntries(null);
            }
        }
    }
}
