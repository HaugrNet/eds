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
package net.haugr.eds.core.managers;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import net.haugr.eds.api.common.ReturnCode;
import net.haugr.eds.core.exceptions.EDSException;
import net.haugr.eds.core.model.entities.CircleEntity;

/**
 * <p>What the stone refuses of the content of a chamber (R9-E2E-7, E2E.md). A chamber promises that whoever runs the stone sees only
 * ciphertext, and the promise holds only as long as every writer seals. The stone can not tell whether bytes are well sealed; it
 * knows the kind of each Circle, which never changes, the length of what it receives and its first bytes, and that is all this
 * class uses: content of a chamber is at least the shortest content of the convention and begins with its magic, it is never sent
 * inline (it is sealed for the id of its Data Object, which does not exist before it is added), and the stone's own copy and move
 * are refused when either Circle is a chamber, as the content is sealed for one Circle and one Data Object. Only the magic is read,
 * not the format, the suite or the key version, so a later suite with the same container needs no change here. A room is never
 * touched, and nothing here takes a lock or reads a row.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class ChamberContent {

    /** The answer to a copy or a move with a chamber on either side. */
    static final String CROSSING = "A copy or move to or from a chamber is refused: its content is encrypted by its clients for one Circle and one Data Object. "
            + "Read it, open it and store it anew with a client.";
    /** The answer to content of a chamber which is shorter than the shortest content of the convention. */
    static final String TOO_SHORT = "The content of a chamber must be encrypted by a client (E2E.md): it is shorter than the convention's shortest content, 70 bytes.";
    /** The answer to content of a chamber which does not begin with the header of the convention. */
    static final String NO_HEADER = "The content of a chamber must be encrypted by a client (E2E.md): it does not begin with the convention's header.";
    /** The answer to content which is sent with the request which makes or changes a Data Object of a chamber. */
    static final String INLINE = "A chamber takes no content in addData or updateData: register the Data Object, then upload its content with "
            + "PUT /data/{dataId}/content, sealed for its ID (E2E.md).";

    /** The first four bytes of the content of the convention: EDSE. These are the client's header, not the layer of the stone (DataFormat). */
    private static final byte[] MAGIC = { 'E', 'D', 'S', 'E' };
    /** The header of the convention: the magic, format, suite, key version, flag, chunk size, salt and nonce prefix. */
    private static final int HEADER_BYTES = 54;
    /** The tag of the one chunk which the shortest content has, an empty one. */
    private static final int TAG_BYTES = 16;
    /** The shortest content of the convention: the header and one empty chunk. */
    private static final int MINIMUM = HEADER_BYTES + TAG_BYTES;

    private ChamberContent() {
        // Utility class.
    }

    /**
     * Refuses the stone's own copy and move when the source or the target is a chamber, the same chamber included.
     *
     * @param source The Circle of the Data Object
     * @param target The Circle it goes to
     */
    static void refuseCrossing(final CircleEntity source, final CircleEntity target) {
        if (source.isChamber() || target.isChamber()) {
            throw new EDSException(ReturnCode.ILLEGAL_ACTION, CROSSING);
        }
    }

    /**
     * Refuses content which is sent inline with a Data Object of a chamber, also an empty one.
     *
     * @param circle The Circle of the Data Object
     * @param data   The content sent with the request, or null if it has none
     */
    static void refuseInline(final CircleEntity circle, final byte[] data) {
        if (circle.isChamber() && (data != null)) {
            throw new EDSException(ReturnCode.ILLEGAL_ACTION, INLINE);
        }
    }

    /**
     * Refuses content of a chamber, which is in memory, if it is shorter than the shortest content or does not begin with the magic.
     *
     * @param circle  The Circle the content is for
     * @param content The content, or null if there is none to check
     */
    static void refuseUnsealed(final CircleEntity circle, final byte[] content) {
        if (!circle.isChamber() || (content == null)) {
            return;
        }
        if (content.length < MINIMUM) {
            throw tooShort();
        }
        for (int i = 0; i < MAGIC.length; i++) {
            if (content[i] != MAGIC[i]) {
                throw noHeader(null);
            }
        }
    }

    /**
     * Refuses a body of known length under the shortest content, for a chamber, before any row is held.
     *
     * @param circle The Circle of the Data Object
     * @param length The length the request tells, or -1 if it is not known
     */
    static void refuseShort(final CircleEntity circle, final long length) {
        if (circle.isChamber() && (length >= 0) && (length < MINIMUM)) {
            throw tooShort();
        }
    }

    /**
     * @return The refusal of content which is shorter than the shortest content
     */
    static EDSException tooShort() {
        return new EDSException(ReturnCode.VERIFICATION_WARNING, TOO_SHORT);
    }

    /**
     * @param cause What stopped the body when it was found not to begin with the magic, or null
     * @return The refusal of content which does not begin with the magic
     */
    static EDSException noHeader(final Throwable cause) {
        return (cause != null) ? new EDSException(ReturnCode.VERIFICATION_WARNING, NO_HEADER, cause) : new EDSException(ReturnCode.VERIFICATION_WARNING, NO_HEADER);
    }

    /**
     * What was seen of the body of an upload: for a chamber, the first four bytes are compared with the magic as they pass, and the bytes are
     * counted. It holds no stream, so there is nothing to close; {@link #watch} makes the stream which reports to it. A body which does not
     * begin with the magic fails the read, and is remembered: the failure is wrapped on its way, so the upload asks {@link #refused()} and
     * answers with the fixed text. A body which ends short is known only at its end, {@link #tooShort()}. For a room nothing is checked.
     */
    static final class Verdict {

        private final boolean checking;
        private long count = 0;
        private boolean refused = false;

        /**
         * @param circle The Circle of the Data Object
         */
        Verdict(final CircleEntity circle) {
            this.checking = circle.isChamber();
        }

        /**
         * @param body The body of the request, which the HTTP layer owns and closes
         * @return A stream which passes the body on and reports what it sees to this verdict; it does not close the body
         */
        InputStream watch(final InputStream body) {
            return new Watched(body, this);
        }

        /**
         * @return True if the body did not begin with the magic
         */
        boolean refused() {
            return refused;
        }

        /**
         * @return True if the body of a chamber, as far as it was read, is shorter than the shortest content and was not refused already
         */
        boolean tooShort() {
            return checking && !refused && (count < MINIMUM);
        }

        private void see(final byte[] bytes, final int offset, final int read) throws IOException {
            for (int i = 0; (i < read) && ((count + i) < MAGIC.length); i++) {
                if (bytes[offset + i] != MAGIC[(int) count + i]) {
                    refused = true;
                    throw new IOException("The content does not begin with the header of the convention.");
                }
            }
            count += read;
        }
    }

    /** The stream of a {@link Verdict}. */
    private static final class Watched extends FilterInputStream {

        private final Verdict verdict;

        private Watched(final InputStream body, final Verdict verdict) {
            super(body);
            this.verdict = verdict;
        }

        @Override
        public int read() throws IOException {
            final int value = super.read();
            if (verdict.checking && (value != -1)) {
                verdict.see(new byte[] { (byte) value }, 0, 1);
            }

            return value;
        }

        @Override
        public int read(final byte[] bytes, final int offset, final int length) throws IOException {
            final int read = super.read(bytes, offset, length);
            if (verdict.checking && (read > 0)) {
                verdict.see(bytes, offset, read);
            }

            return read;
        }
    }
}
