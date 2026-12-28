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
package net.haugr.eds.core.socket;

import java.io.IOException;
import java.io.Writer;

/**
 * <p>Sends a long text as the parts of one message, each as soon as it is full, so the text is never held as a whole. The end of
 * the message is sent by {@link #finish()} only: a flush or a close sends nothing, as both also happen when the text was cut by a
 * failure, and a cut text must not look like a whole one.</p>
 *
 * <p>Each part becomes UTF-8 by itself, so the two halves of a character are never sent in two parts: a first half at the end of a
 * part waits for the next one.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class PartWriter extends Writer {

    /** The most characters of a part. So little that a part never fills the channel (64 KiB), and a ping comes between two of them. */
    static final int PART_CHARACTERS = 32 * 1024;

    /** Where the parts go. */
    @FunctionalInterface
    interface Target {

        /**
         * Sends a part, and waits until it is written.
         *
         * @param part The part
         * @param last Whether the message ends with it
         * @throws IOException if it can't be sent
         */
        void send(String part, boolean last) throws IOException;
    }

    private final Target target;
    private final char[] buffer = new char[PART_CHARACTERS];
    private int held = 0;

    PartWriter(final Target target) {
        this.target = target;
    }

    @Override
    public void write(final char[] text, final int offset, final int length) throws IOException {
        int written = 0;
        while (written < length) {
            if (held == PART_CHARACTERS) {
                sendFull();
            }
            final int fits = Math.min(PART_CHARACTERS - held, length - written);
            System.arraycopy(text, offset + written, buffer, held, fits);
            held += fits;
            written += fits;
        }
    }

    private void sendFull() throws IOException {
        final char end = buffer[PART_CHARACTERS - 1];
        final int kept = Character.isHighSurrogate(end) ? 1 : 0;
        target.send(new String(buffer, 0, PART_CHARACTERS - kept), false);
        buffer[0] = end;
        held = kept;
    }

    /**
     * The text is complete: sends what is left of it, as the end of the message.
     *
     * @throws IOException if it can't be sent
     */
    void finish() throws IOException {
        target.send(new String(buffer, 0, held), true);
        held = 0;
    }

    @Override
    public void flush() {
        // Only a full part is sent, and the end.
    }

    @Override
    public void close() {
        // Says nothing of whether the text is complete, see finish().
    }
}
