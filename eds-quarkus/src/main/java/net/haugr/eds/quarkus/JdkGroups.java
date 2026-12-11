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

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLParameters;

/**
 * <p>Asks the JDK's TLS stack whether it offers a key exchange group. The JDK
 * keeps a name it does not know in the list of groups it is given
 * ({@code SSLParameters.getNamedGroups} returns it again), and leaves it out
 * silently when it makes the hello, so the list says nothing. What the JDK
 * makes is a TLS 1.3 client hello which offers the one group, without a
 * certificate and without a connection, and the hello tells: the
 * {@code supported_groups} extension is empty when the JDK does not know the
 * group.</p>
 *
 * <p>This is the same JDK stack the listener of the stone is served by (the
 * JDK engine of Vert.x, which Quarkus chooses when the JDK has a
 * post-quantum group); a stone which is served by another engine is not
 * asked, and the stone does not start with a policy the JDK can not honour
 * (see RUNNING.md).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class JdkGroups {

    private static final int HELLO_BUFFER = 65_536;
    private static final int RANDOM_LENGTH = 32;
    private static final int SUPPORTED_GROUPS = 10;
    private static final int GROUP_LENGTH = 2;

    private JdkGroups() {
    }

    /**
     * Whether the JDK offers a group.
     *
     * @param group The name of the group, as the JDK names it ({@code secp384r1}, {@code X25519MLKEM768})
     * @return True if the hello of the JDK lists it
     */
    static boolean offers(final String group) {
        return groupsOf(helloOf(group)) > 0;
    }

    /**
     * The TLS 1.3 client hello the JDK makes when it is asked to offer one group.
     *
     * @param group The name of the group
     * @return The bytes of the hello record, empty if the JDK makes none
     */
    static byte[] helloOf(final String group) {
        try {
            final SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, null, null);
            final SSLEngine engine = context.createSSLEngine("localhost", 443);
            engine.setUseClientMode(true);
            final SSLParameters parameters = engine.getSSLParameters();
            parameters.setProtocols(new String[] { "TLSv1.3" });
            parameters.setNamedGroups(new String[] { group });
            engine.setSSLParameters(parameters);
            engine.beginHandshake();
            final ByteBuffer out = ByteBuffer.allocate(HELLO_BUFFER);
            final SSLEngineResult result = engine.wrap(ByteBuffer.allocate(0), out);
            out.flip();
            final byte[] hello = new byte[out.remaining()];
            out.get(hello);
            engine.closeOutbound();

            return (result.getStatus() == SSLEngineResult.Status.OK) ? hello : new byte[0];
        } catch (GeneralSecurityException | SSLException | IllegalArgumentException _) {
            return new byte[0];
        }
    }

    /**
     * The number of groups in the {@code supported_groups} extension of a client hello.
     *
     * @param hello The TLS record which holds the hello
     * @return The number, zero for a hello without the extension and for bytes which are no hello
     */
    static int groupsOf(final byte[] hello) {
        try {
            final ByteBuffer in = ByteBuffer.wrap(hello);
            // The record header (type, version, length), then the handshake header (type, length of three bytes), the version and the random.
            in.position(5 + 4 + 2 + RANDOM_LENGTH);
            skip(in, in.get() & 0xff);
            skip(in, in.getShort() & 0xffff);
            skip(in, in.get() & 0xff);
            final int end = in.position() + (in.getShort() & 0xffff);
            while (in.position() < end) {
                final int type = in.getShort() & 0xffff;
                final int length = in.getShort() & 0xffff;
                if (type == SUPPORTED_GROUPS) {
                    return (in.getShort() & 0xffff) / GROUP_LENGTH;
                }
                skip(in, length);
            }

            return 0;
        } catch (BufferUnderflowException | IllegalArgumentException _) {
            return 0;
        }
    }

    private static void skip(final ByteBuffer in, final int length) {
        in.position(in.position() + length);
    }
}
