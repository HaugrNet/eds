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
import java.io.IOException;
import java.io.OutputStream;
import java.io.Serial;
import java.io.UncheckedIOException;
import net.haugr.eds.api.common.Constants;

/**
 * <p>Whether an answer is small: a worker which writes a small answer never
 * waits for the client to read it, as the connection takes all of it at once.
 * Vert.x lets a worker wait when 64 KiB are unread; the limit leaves room for
 * the head of the answer and for what TLS adds. It holds because a connection
 * has one answer at a time: the next request on it begins only when the answer
 * before is out ({@link OneAtATime}).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class AnswerSize {

    /** The most bytes of a small answer. */
    static final int LIMIT = 48 * 1024;

    private AnswerSize() {
        // Utility class, no instances.
    }

    /**
     * Writes an answer as the REST layer does, but only counts its bytes, and
     * stops as soon as they are too many.
     *
     * @param mapper The object mapper of the stone
     * @param answer The answer
     * @return True if the answer has more bytes than a small one
     */
    static boolean isLarge(final ObjectMapper mapper, final Object answer) {
        boolean large = false;
        try {
            mapper.writeValue(new Counter(), answer);
        } catch (LimitReachedException _) {
            large = true;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }

        return large;
    }

    /** Counts what is written, and keeps nothing of it. */
    private static final class Counter extends OutputStream {

        private long count = 0;

        @Override
        public void write(final int value) throws LimitReachedException {
            add(1);
        }

        @Override
        public void write(final byte[] bytes, final int offset, final int length) throws LimitReachedException {
            add(length);
        }

        private void add(final int length) throws LimitReachedException {
            count += length;
            if (count > LIMIT) {
                throw new LimitReachedException();
            }
        }
    }

    /** Ends the counting: the answer is large, however much is left of it. */
    private static final class LimitReachedException extends IOException {

        /** {@link Constants#SERIAL_VERSION_UID}. */
        @Serial
        private static final long serialVersionUID = Constants.SERIAL_VERSION_UID;
    }
}
