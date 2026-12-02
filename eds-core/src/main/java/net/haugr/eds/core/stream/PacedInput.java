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
package net.haugr.eds.core.stream;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * <p>The body of an upload, which must arrive at the pace of a
 * {@link RateFloor}: a read which returns later than its bytes were due
 * fails, and so the upload, which is rolled back and gives its place and its
 * connection of the database back. A read which waits for the client for
 * long is ended by the read timeout of the HTTP layer; this ends the client
 * which sends a byte just before each.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class PacedInput extends FilterInputStream {

    private final RateFloor floor;
    private long count = 0;

    /**
     * The body, at the pace of the floor.
     *
     * @param body  The body of the request, which its owner closes
     * @param floor The slowest pace
     */
    public PacedInput(final InputStream body, final RateFloor floor) {
        super(body);
        this.floor = floor;
    }

    /**
     * Closes nothing: the body is the request's, and its owner closes it. This is not a resource of its own.
     */
    @Override
    public void close() {
        // The body stays open for its owner.
    }

    @Override
    public int read() throws IOException {
        final int value = super.read();
        if (value != -1) {
            counted(1);
        }
        return value;
    }

    @Override
    public int read(final byte[] bytes, final int offset, final int length) throws IOException {
        final int read = super.read(bytes, offset, length);
        if (read > 0) {
            counted(read);
        }
        return read;
    }

    @Override
    public long skip(final long n) throws IOException {
        final long skipped = super.skip(n);
        if (skipped > 0) {
            counted(skipped);
        }
        return skipped;
    }

    private void counted(final long read) throws IOException {
        count += read;
        if (floor.behind(count)) {
            throw new IOException("The content arrived slower than " + floor.bytesPerSecond() + " bytes a second (eds.stream.min.bytes.per.second).");
        }
    }
}
