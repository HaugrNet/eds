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

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import net.haugr.eds.core.exceptions.CryptoException;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.jce.DataFormat;
import net.haugr.eds.core.jce.DataStreams;
import net.haugr.eds.core.model.EncryptedDataStore;

/**
 * <p>Streams a prepared download (RUNTIME.md, "Download") from the database to
 * the client: batched reads, chunk by chunk decryption, and trimming to the
 * range. A chunk is never written before its tag has been verified.</p>
 *
 * <p>On PostgreSQL the transaction is set to {@code REPEATABLE READ READ
 * ONLY}, so all batches come from one snapshot, even if an upload commits
 * meanwhile. The header is read again in that snapshot: if the content has
 * changed since the download was prepared, the download is aborted, rather
 * than mixing two contents. (On H2 there is no snapshot; a change mid-stream
 * makes a chunk fail its tag or the stored bytes end early, and the download
 * is aborted. Before that counts as damage, the content is compared with
 * what was prepared once more: content which changed is not damaged.)</p>
 *
 * <p>A change which is found before a byte was written (a rotation, which
 * re-encrypted the content after it was prepared, or a replace) is told by a
 * retryable {@link ContentException}: the caller may prepare the download
 * again.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class ContentStreamer {

    private static final int COPY_BUFFER = 64 * 1024;

    /** The client went away while writing; not a problem of the content. */
    public static final class ClientAbortException extends IOException {

        private static final long serialVersionUID = 1L;

        /**
         * A client which went away, was too slow or lost its place.
         *
         * @param cause What the write failed with
         */
        public ClientAbortException(final IOException cause) {
            super(cause.getMessage(), cause);
        }
    }

    /**
     * The download failed for a reason other than the client: the stored
     * content failed its check (damaged), or it changed or couldn't be read
     * from the database (not damaged).
     */
    public static final class ContentException extends IOException {

        private static final long serialVersionUID = 1L;
        private final String damagedChecksum;
        private final boolean retryable;

        ContentException(final String message, final Throwable cause, final String damagedChecksum) {
            this(message, cause, damagedChecksum, false);
        }

        ContentException(final String message, final Throwable cause, final String damagedChecksum, final boolean retryable) {
            super(message, cause);
            this.damagedChecksum = damagedChecksum;
            this.retryable = retryable;
        }

        /**
         * True if the content changed (not damaged) before a single byte was
         * written to the client: the download may be prepared again for the
         * content as it is now.
         */
        public boolean isRetryable() {
            return retryable;
        }

        /** True if the stored content is damaged, not just changed. */
        public boolean isDamaged() {
            return damagedChecksum != null;
        }

        /**
         * The stored checksum of the content which was found damaged, as the
         * stream saw it; a mark of the damage is made for that content only.
         *
         * @return The checksum, null if the content is not damaged
         */
        public String damagedChecksum() {
            return damagedChecksum;
        }
    }

    private ContentStreamer() {
        // Utility class.
    }

    /**
     * Streams the download to the output, in the connection's transaction.
     *
     * @param connection JDBC Connection, in a transaction of its own
     * @param download   The prepared download
     * @param output     The response body
     * @param batchSize  Bytes per database query
     * @throws IOException ClientAbortException if writing or flushing failed, else ContentException
     */
    public static void stream(final Connection connection, final ContentDownload download, final OutputStream output, final int batchSize) throws IOException {
        stream(connection, download, output, batchSize, 0);
    }

    /**
     * Streams the download to the output, in the connection's transaction,
     * and ends it if the client takes too long to accept what is written.
     * A client which doesn't read would hold the connection, and
     * the transaction, for good.
     *
     * @param connection     JDBC Connection, in a transaction of its own
     * @param download       The prepared download
     * @param output         The response body
     * @param batchSize      Bytes per database query
     * @param writeTimeoutSeconds How long a write or flush may take, 0 for no limit
     * @throws IOException ClientAbortException if writing or flushing failed or took too long, else ContentException
     */
    public static void stream(final Connection connection, final ContentDownload download, final OutputStream output, final int batchSize,
                              final int writeTimeoutSeconds) throws IOException {
        stream(connection, download, output, batchSize, writeTimeoutSeconds, RateFloor.NONE);
    }

    /**
     * Streams the download to the output, in the connection's transaction,
     * and ends it if the client takes too long to accept a write, or takes
     * the content slower than the floor on average: a client which reads a
     * little now and then would hold the connection, and the place of the
     * download, for as long as the transaction lasts.
     *
     * @param connection          JDBC Connection, in a transaction of its own
     * @param download            The prepared download
     * @param output              The response body
     * @param batchSize           Bytes per database query
     * @param writeTimeoutSeconds How long a write or flush may take, 0 for no limit
     * @param floor               The slowest pace, started as the download starts
     * @throws IOException ClientAbortException if writing or flushing failed or took too long, else ContentException
     */
    public static void stream(final Connection connection, final ContentDownload download, final OutputStream output, final int batchSize,
                              final int writeTimeoutSeconds, final RateFloor floor) throws IOException {
        stream(connection, download, output, batchSize, writeTimeoutSeconds, floor, null);
    }

    /**
     * Streams the download as above, in a place of the streams, which ends
     * it if the place goes to another request ({@link StreamLimit}), and
     * which is told the bytes written.
     *
     * @param connection          JDBC Connection, in a transaction of its own
     * @param download            The prepared download
     * @param output              The response body
     * @param batchSize           Bytes per database query
     * @param writeTimeoutSeconds How long a write or flush may take, 0 for no limit
     * @param floor               The slowest pace, started as the download starts
     * @param place               The place of the download, null for none
     * @throws IOException ClientAbortException if writing or flushing failed, took too long or lost its place, else ContentException
     */
    public static void stream(final Connection connection, final ContentDownload download, final OutputStream output, final int batchSize,
                              final int writeTimeoutSeconds, final RateFloor floor, final StreamLimit.Place place) throws IOException {
        final ClientOutput out = new ClientOutput(output, TimeUnit.SECONDS.toNanos(writeTimeoutSeconds), floor, place);

        try {
            snapshot(connection);
            final ContentDownload.Reading reading = changed(connection, download) ? null : download.reading(storedKey(connection, download.dataId()));
            if (reading == null) {
                throw new ContentException("The content changed while the download started.", null, null, true);
            }

            final InputStream plain = plain(connection, download, reading, batchSize);

            final byte[] buffer = new byte[COPY_BUFFER];
            int read = plain.read(buffer);
            while (read != -1) {
                out.write(buffer, 0, read);
                read = plain.read(buffer);
            }
            out.flush();
        } catch (ClientAbortException | ContentException e) {
            throw e;
        } catch (IOException e) {
            // The stream of the stored bytes wraps what the database throws.
            if (causedByTheDatabase(e)) {
                throw unreadable(e);
            }
            throw failedCheck(connection, download, e, out.written());
        } catch (CryptoException e) {
            throw failedCheck(connection, download, e, out.written());
        } catch (SQLException | EDSException e) {
            // The database failed, or e.g. the content was deleted meanwhile;
            // a CryptoException, which is an EDSException too, is caught above.
            throw unreadable(e);
        }
    }

    /**
     * A chunk failed its tag, or the stored bytes are not what the header
     * tells. That is damage, unless the content was replaced while it was
     * streamed, which the snapshot rules out on PostgreSQL only. If that
     * can't be told, as the database fails now, it isn't called damage (so
     * the damage is marked at the next download which finds it). The damage
     * is told with the checksum the row has, which on PostgreSQL is read in
     * the snapshot of the stream.
     */
    private static ContentException failedCheck(final Connection connection, final ContentDownload download, final Exception cause,
                                                final long written) {
        boolean changed;
        String checksum = null;
        try {
            changed = changed(connection, download);
            if (!changed) {
                checksum = storedChecksum(connection, download.dataId());
                changed = (checksum == null);
            }
        } catch (SQLException | EDSException e) {
            cause.addSuppressed(e);
            changed = true;
        }
        if (changed) {
            return new ContentException("The content changed while it was streamed: " + cause.getMessage(), cause, null, written == 0);
        }
        return new ContentException("The stored content failed its check: " + cause.getMessage(), cause, checksum);
    }

    /** Whether the stored content is no longer the one the download was prepared for. */
    private static boolean changed(final Connection connection, final ContentDownload download) throws SQLException {
        final long id = download.dataId();
        return (EncryptedDataStore.length(connection, id) != download.storedLength())
                || !Arrays.equals(EncryptedDataStore.read(connection, id, 0, DataFormat.HEADER_BYTES), download.header().encoded());
    }

    /**
     * The database gave up (connection lost, transaction timeout, deleted
     * row): that tells nothing about the content, which must not be marked
     * as failed for it.
     */
    private static ContentException unreadable(final Exception cause) {
        return new ContentException("The stored content could not be read: " + cause.getMessage(), cause, null);
    }

    private static boolean causedByTheDatabase(final Throwable thrown) {
        for (Throwable cause = thrown.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException) {
                return true;
            }
        }
        return false;
    }

    private static void snapshot(final Connection connection) throws SQLException {
        if ("PostgreSQL".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName())) {
            try (Statement statement = connection.createStatement()) {
                statement.execute("SET TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY");
            }
        }
    }

    /**
     * The plain content of the download, decrypted as it is read. Empty
     * content has no plan, but its single chunk is still verified.
     */
    private static InputStream plain(final Connection connection, final ContentDownload download, final ContentDownload.Reading reading,
                                     final int batchSize) throws IOException {
        final long id = download.dataId();
        final DataStreams.Range plan = download.plan();
        if (plan == null) {
            final InputStream whole = EncryptedDataStore.open(connection, id, 0, download.storedLength(), batchSize);
            return (reading.objectKey() != null)
                    ? DataStreams.decryptWithObjectKey(reading.objectKey(), reading.context(), whole, download.storedLength())
                    : DataStreams.decrypt(reading.secret(), reading.context(), whole, download.storedLength());
        }

        final InputStream stored = EncryptedDataStore.open(connection, id, plan.storedOffset(), plan.storedLength(), batchSize);
        return (reading.objectKey() != null)
                ? DataStreams.decryptWithObjectKey(reading.objectKey(), reading.context(), download.header(), download.storedLength(), plan, stored)
                : DataStreams.decrypt(reading.secret(), reading.context(), download.header(), download.storedLength(), plan, stored);
    }

    /** The Circle Secret the content is on now, by its key row; -1 if the content is gone. */
    private static long storedKey(final Connection connection, final long dataId) throws SQLException {
        try (java.sql.PreparedStatement statement = connection.prepareStatement("SELECT key_id FROM eds_data WHERE id = ?")) {
            statement.setLong(1, dataId);
            try (java.sql.ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getLong(1) : -1;
            }
        }
    }

    /** The checksum of the content now, by its row; null if the content is gone. */
    private static String storedChecksum(final Connection connection, final long dataId) throws SQLException {
        try (java.sql.PreparedStatement statement = connection.prepareStatement("SELECT checksum FROM eds_data WHERE id = ?")) {
            statement.setLong(1, dataId);
            try (java.sql.ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getString(1) : null;
            }
        }
    }

    /**
     * The response body, where a failed write or flush means that the client
     * went away, which is told apart from a failure of the content. A write
     * which the client doesn't take within the timeout is ended, and counts
     * as the client going away.
     */
    private static final class ClientOutput extends FilterOutputStream {

        private final long timeoutNanos;
        private final RateFloor floor;
        private final StreamLimit.Place place;
        private long written = 0;

        private ClientOutput(final OutputStream output, final long timeoutNanos, final RateFloor floor, final StreamLimit.Place place) {
            super(output);
            this.timeoutNanos = timeoutNanos;
            this.floor = floor;
            this.place = place;
        }

        /**
         * The deadline of a write which ends with the given count: the write
         * timeout, or less, where the floor wants the bytes earlier.
         */
        private WriteDeadline deadline(final long count) throws ClientAbortException {
            final long left = floor.nanosLeft(count);
            if (left <= 0) {
                WriteDeadline.slow(floor.bytesPerSecond());
                throw new ClientAbortException(new IOException("The client took the content slower than " + floor.bytesPerSecond()
                        + " bytes a second (eds.stream.min.bytes.per.second)."));
            }
            final WriteDeadline deadline = WriteDeadline.start(((timeoutNanos > 0) && (timeoutNanos < left)) ? timeoutNanos : left);
            if (place != null) {
                try {
                    place.enter();
                } catch (IOException e) {
                    deadline.end();
                    throw new ClientAbortException(e);
                }
            }
            return deadline;
        }

        /**
         * A write failed: the place went to another request, its time was over
         * or its request had ended, which interrupted it, or as the deadline tells.
         */
        private ClientAbortException failed(final WriteDeadline deadline, final IOException cause) {
            if ((place != null) && place.leave()) {
                deadline.end();
                return new ClientAbortException(place.ended(cause));
            }
            return deadline.failed(cause);
        }

        // The write is over, however it ended; what it wrote is counted for the place.
        private void done(final WriteDeadline deadline, final long bytes) {
            if (place != null) {
                place.leave();
                place.moved(bytes);
            }
            deadline.end();
        }

        /** The bytes handed to the client so far; a failed write may have sent some of them. */
        private long written() {
            return written;
        }

        @Override
        public void write(final byte[] bytes, final int offset, final int length) throws IOException {
            final WriteDeadline deadline = deadline(written + length);
            written += length;
            try {
                out.write(bytes, offset, length);
            } catch (IOException e) {
                throw failed(deadline, e);
            } finally {
                done(deadline, length);
            }
        }

        @Override
        public void write(final int value) throws IOException {
            final WriteDeadline deadline = deadline(written + 1);
            written++;
            try {
                out.write(value);
            } catch (IOException e) {
                throw failed(deadline, e);
            } finally {
                done(deadline, 1);
            }
        }

        // Small content is only sent with the flush, so a client which
        // went away is first seen here.
        @Override
        public void flush() throws IOException {
            final WriteDeadline deadline = deadline(written);
            try {
                out.flush();
            } catch (IOException e) {
                throw failed(deadline, e);
            } finally {
                done(deadline, 0);
            }
        }
    }
}
