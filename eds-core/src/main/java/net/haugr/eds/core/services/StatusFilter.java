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
package net.haugr.eds.core.services;

import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.ContainerResponseContext;
import jakarta.ws.rs.container.ContainerResponseFilter;
import jakarta.ws.rs.core.StreamingOutput;
import jakarta.ws.rs.ext.Provider;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.core.source.RequestEnd;
import net.haugr.eds.core.source.RequestFacts;
import net.haugr.eds.core.status.StatusCollector;

/**
 * <p>Counts the requests for the status of the stone (STATUS.md): how
 * many, how many of them failed, how long they took and how much they
 * carried. Nothing about a request itself is kept.</p>
 *
 * <p>A request counts as failed with an HTTP status from 400, or, for the
 * JSON API, which always answers with 200, with a return code which isn't
 * a success. The sizes are those the headers tell; a body without a length
 * isn't counted.</p>
 *
 * <p>A request is counted when its answer is made, and the account whose it is with it. The answer of a download is
 * only made while it is sent, so a download is counted when the request has
 * ended ({@link RequestEnd}): sent, or left by its client. Its time is that
 * until the sending began, as the rest depends on the client: a slow one would
 * make the stone look slow.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@Provider
public final class StatusFilter implements ContainerRequestFilter, ContainerResponseFilter {

    private static final String STARTED = "eds.status.started";
    private static final String FACTS = "eds.status.facts";
    private static final String DOWNLOAD = "eds.status.download";

    /**
     * Default Constructor.
     */
    public StatusFilter() {
        // Generating JavaDoc requires an explicit Constructor, SonarQube
        // requires explicit comment in empty methods, hence this comment
        // for the default, empty, constructor.
    }

    @Override
    public void filter(final ContainerRequestContext request) {
        request.setProperty(STARTED, System.nanoTime());
        final RequestFacts facts = RequestFacts.current();
        facts.countedWithItsAnswer();
        request.setProperty(FACTS, facts);
    }

    @Override
    public void filter(final ContainerRequestContext request, final ContainerResponseContext response) {
        final Object started = request.getProperty(STARTED);
        final long nanos = (started instanceof Long start) ? (System.nanoTime() - start) : 0;
        final boolean failure = (response.getStatus() >= 400)
                || ((response.getEntity() instanceof EDSResponse answer) && !answer.isOk());
        final long account = (request.getProperty(FACTS) instanceof RequestFacts facts) ? facts.memberId() : RequestFacts.NO_MEMBER;
        final Answer answer = new Answer(account, nanos, failure, request.getLength(), response.getLength());
        if (request.getProperty(DOWNLOAD) instanceof Download download) {
            // Refused before its first byte: the answer of the same request is another one now.
            download.answer.set(answer);
        } else if (response.getEntity() instanceof StreamingOutput) {
            final Download download = new Download(answer);
            request.setProperty(DOWNLOAD, download);
            RequestEnd.onEnd(download::ended);
        } else {
            answer.count();
        }
    }

    private record Answer(long account, long nanos, boolean failure, long in, long out) {

        private void count() {
            StatusCollector.getInstance().request(account, nanos, failure, in, out);
        }
    }

    /** A download which is counted once, though its end may be told twice. */
    private static final class Download {

        private final AtomicBoolean counted = new AtomicBoolean(false);
        private final AtomicReference<Answer> answer;

        private Download(final Answer answer) {
            this.answer = new AtomicReference<>(answer);
        }

        private void ended() {
            if (counted.compareAndSet(false, true)) {
                answer.get().count();
            }
        }
    }
}
