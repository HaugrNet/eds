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

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.ws.rs.core.Response;
import java.io.IOException;
import java.io.InterruptedIOException;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.api.responses.EDSResponse;
import net.haugr.eds.core.LogCapture;
import net.haugr.eds.core.ShareBean;
import net.haugr.eds.core.model.Settings;
import net.haugr.eds.core.stream.ContentDownload;
import net.haugr.eds.core.stream.ContentStreamer.ClientAbortException;
import net.haugr.eds.core.stream.StreamLimit;
import org.junit.jupiter.api.Test;

/**
 * A request answered with an error Return Code (HTTP 5xx on the endpoints
 * with status codes) is logged as WARN, with the Return Code and message.
 * Before, it was logged as completed, and a 500 left no trace in the log.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class CommonServiceLogTest {

    private final Settings settings = Settings.getInstance();

    @Test
    void testAnErrorAnswerIsLoggedAsWarn() {
        try (LogCapture log = LogCapture.of(CommonService.class);
             Response response = CommonService.runStreamRequest(settings,
                     () -> new EDSResponse(ReturnCode.DATABASE_ERROR, "The database is gone."), "POST /test")) {

            assertEquals(500, response.getStatus());
            assertThat(log.warnings()).singleElement().asString()
                    .startsWith("POST /test completed in ")
                    .endsWith(" ms with DATABASE_ERROR: The database is gone.");
        }
    }

    @Test
    void testAnErrorAnswerOfAnEndpointWithoutStatusIsLoggedAsWarn() {
        try (LogCapture log = LogCapture.of(CommonService.class);
             Response response = CommonService.runRequest(settings,
                     () -> new EDSResponse(ReturnCode.CRYPTO_ERROR, "Tag mismatch"), "POST /test")) {

            assertEquals(200, response.getStatus());
            assertThat(log.warnings()).singleElement().asString().endsWith(" ms with CRYPTO_ERROR: Tag mismatch");
        }
    }

    @Test
    void testAnUnexpectedErrorTellsTheClientNothingOfItsCause() {
        final String secret = "could not execute statement [insert into eds_settings (name) values (?)] java.lang.NullPointerException";
        try (LogCapture log = LogCapture.of(CommonService.class);
             Response response = CommonService.runRequest(settings, () -> {
                 throw new IllegalStateException(secret);
             }, "POST /test")) {
            final EDSResponse body = (EDSResponse) response.getEntity();

            assertEquals(ReturnCode.ERROR.getCode(), body.getReturnCode());
            assertThat(body.getReturnMessage()).startsWith("An unexpected error occurred;").doesNotContain("statement").doesNotContain("NullPointer");
            // The log has the details, under the reference the client was told.
            final String reference = body.getReturnMessage().replaceAll("^.*reference (\\w+)\\.$", "$1");
            assertThat(reference).hasSize(8);
            assertThat(log.errors()).singleElement().asString().contains(reference);
        }
    }

    /** A client which leaves, is too slow or loses its place is no fault of the stone: no error, no stack, no reference. */
    @Test
    void testAClientWhichAbortedIsNoError() {
        final Throwable[] aborts = {
                new ClientAbortException(new IOException("Broken pipe")),
                new IllegalStateException("wrapped", new ClientAbortException(new IOException("Broken pipe"))),
        };
        for (final Throwable abort : aborts) {
            try (LogCapture log = LogCapture.of(CommonService.class)) {
                final EDSResponse answer = CommonService.failed(abort, "GET /x");

                assertThat(log.errors()).isEmpty();
                assertThat(log.warnings()).isEmpty();
                assertEquals(ReturnCode.ERROR.getCode(), answer.getReturnCode());
                assertThat(answer.getReturnMessage()).isEqualTo(CommonService.DOWNLOAD_ENDED).doesNotContain("reference");
            }
        }
    }

    /** What the HTTP layer throws for an answer whose client closed the connection, or whose connection failed: every client can cause it, so it is no error. */
    @Test
    void testAnAnswerWhichAClosedConnectionDoesNotTakeIsNoError() {
        final Throwable[] unread = {
                new IOException("Failed to write", new IOException("Connection has been closed")),
                new IOException("Failed to write", new IOException(new IOException("Broken pipe"))),
                new IOException(new IOException("Failed to write", new IOException("Connection has been closed"))),
        };
        for (final Throwable failure : unread) {
            try (LogCapture log = LogCapture.of(CommonService.class)) {
                final EDSResponse answer = CommonService.failed(failure, "POST /x");

                assertThat(log.errors()).isEmpty();
                assertThat(log.warnings()).isEmpty();
                assertThat(answer.getReturnMessage()).isEqualTo(CommonService.DOWNLOAD_ENDED);
            }
        }
    }

    @Test
    void testAnyOtherFailureOfAStreamIsStillAnError() {
        final Throwable[] failures = {
                new IOException("Broken pipe"),
                new IllegalStateException(new IOException("The database failed.")),
                // A write which failed for another reason than the connection.
                new IOException("Failed to write", new IllegalStateException("Response has already been written")),
                new IOException("Failed to write"),
                // The thread which waited to write was interrupted, or an error of the JVM or its libraries ended the write.
                new IOException("Failed to write", new InterruptedIOException("Interrupted while waiting for data to be written")),
                new IOException("Failed to write", new IOException(new OutOfMemoryError("Direct memory"))),
        };
        for (final Throwable failure : failures) {
            try (LogCapture log = LogCapture.of(CommonService.class)) {
                final EDSResponse answer = CommonService.failed(failure, "GET /x");

                assertThat(log.errors()).singleElement().asString().contains("with error (reference ");
                assertThat(answer.getReturnMessage()).contains("reference");
            }
        }
    }

    /** The causes of a failure are looked through to a limit, as a chain can have any length: what lies deeper is an error like any other. */
    @Test
    void testAnAbortDeepInTheCausesIsStillAnError() {
        Throwable failure = new ClientAbortException(new IOException("Broken pipe"));
        for (int i = 0; i < 20; i++) {
            failure = new IllegalStateException("wrapped", failure);
        }
        try (LogCapture log = LogCapture.of(CommonService.class)) {
            final EDSResponse answer = CommonService.failed(failure, "GET /x");

            assertThat(log.errors()).singleElement().asString().contains("with error (reference ");
            assertThat(answer.getReturnMessage()).contains("reference");
        }
    }

    /** The place of a download went to another request before its first byte: the client is told to try again, and the limit logs how many there were. */
    @Test
    void testADownloadWhichLostItsPlaceIsAnsweredAsBusy() {
        final Throwable[] revocations = {
                new ClientAbortException(new StreamLimit.Revoked()),
                new IllegalStateException("wrapped", new ClientAbortException(new StreamLimit.Revoked(new IOException("Interrupted")))),
        };
        for (final Throwable revocation : revocations) {
            try (LogCapture log = LogCapture.of(CommonService.class)) {
                final EDSResponse answer = CommonService.failed(revocation, "GET /x");

                assertEquals(ReturnCode.SERVICE_BUSY.getCode(), answer.getReturnCode());
                assertEquals(StreamLimit.REVOKED, answer.getReturnMessage());
                assertThat(log.errors()).isEmpty();
                assertThat(log.warnings()).isEmpty();
            }
        }
    }

    @Test
    void testAWarningOrSuccessIsNotLoggedAsWarn() {
        try (LogCapture log = LogCapture.of(CommonService.class);
             Response warning = CommonService.runStreamRequest(settings,
                     () -> new EDSResponse(ReturnCode.IDENTIFICATION_WARNING, "No such Data Object."), "GET /test");
             Response success = CommonService.runStreamRequest(settings, () -> new EDSResponse(""), "GET /test")) {
            assertEquals(404, warning.getStatus());
            assertEquals(200, success.getStatus());

            assertThat(log.warnings()).isEmpty();
        }
    }

    @Test
    void testAnUnknownReturnCodeIsAnError() {
        assertTrue(CommonService.isError(null));
        assertFalse(CommonService.isError(ReturnCode.INTEGRITY_WARNING));
        assertTrue(CommonService.isError(ReturnCode.INSUFFICIENT_STORAGE));
        // A busy stone is summed up by its limit, not logged for each request.
        assertFalse(CommonService.isError(ReturnCode.SERVICE_BUSY));
    }

    @Test
    void testADownloadAnsweredWithAnErrorIsLoggedAsWarn() {
        final DataService service = new DataService(failingDownloads(ReturnCode.INTEGRITY_ERROR, "The content is damaged."));
        try (LogCapture log = LogCapture.of(DataService.class);
             Response response = service.downloadContent("5d2a0c7e-8c4f-4d7b-9a2e-3f1b6c0d9e8a", "Bearer AAAA", null, null, null)) {
            assertEquals(500, response.getStatus());
            assertThat(log.warnings()).singleElement().asString()
                    .startsWith("GET ")
                    .endsWith(" of the Data Object 5d2a0c7e-8c4f-4d7b-9a2e-3f1b6c0d9e8a answered with INTEGRITY_ERROR: The content is damaged.");
        }
    }

    /** A locked stone answers before it looks at the ID, which is then any text a client without an account writes in the path. */
    @Test
    void testTextInThePlaceOfAnIdIsNotLogged() {
        final DataService service = new DataService(failingDownloads(ReturnCode.CRYPTO_ERROR, "The stone is locked."));
        try (LogCapture log = LogCapture.of(DataService.class);
             Response response = service.downloadContent("x\n2026-12-31 INFO forged", "Bearer AAAA", null, null, null)) {
            assertEquals(ReturnCode.CRYPTO_ERROR.getHttpCode(), response.getStatus());
            assertThat(log.warnings()).singleElement().asString().doesNotContain("forged").doesNotContain("\n").contains("(no valid ID)");
        }
    }

    @Test
    void testADownloadAnsweredWithAWarningIsNotLoggedAsWarn() {
        final DataService service = new DataService(failingDownloads(ReturnCode.IDENTIFICATION_WARNING, "No such Data Object."));
        try (LogCapture log = LogCapture.of(DataService.class);
             Response response = service.contentHeaders("an-id", "Bearer AAAA", null, null, null)) {
            assertEquals(404, response.getStatus());
            assertThat(log.warnings()).isEmpty();
        }
    }

    private static ShareBean failingDownloads(final ReturnCode returnCode, final String message) {
        return new ShareBean() {
            @Override
            public ContentDownload prepareContent(final byte[] sessionToken, final String dataId, final String range, final String ifRange) {
                return ContentDownload.failed(new EDSResponse(returnCode, message));
            }
        };
    }
}
