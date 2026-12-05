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
package net.haugr.eds.core.jce;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.util.Arrays;
import javax.net.SocketFactory;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import net.haugr.eds.core.LocalListener;
import org.junit.jupiter.api.Test;

/**
 * Every socket which the factory for the https source of the MasterKey makes
 * speaks TLS 1.3 only, whichever way it is made.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class TlsThirteenSocketsTest {

    private static final String[] TLS13 = { "TLSv1.3" };

    private static void assertTlsThirteen(final Socket socket) throws IOException {
        try (socket) {
            assertArrayEquals(TLS13, ((SSLSocket) socket).getEnabledProtocols());
        }
    }

    @Test
    void testEverySocketOfTheFactoryIsLimitedToTlsOneThree() throws IOException {
        final SSLSocketFactory factory = new TlsThirteenSockets();
        final InetAddress loopback = InetAddress.getLoopbackAddress();

        try (LocalListener listener = LocalListener.silent()) {
            final int port = listener.port();
            assertTlsThirteen(factory.createSocket());
            assertTlsThirteen(factory.createSocket("127.0.0.1", port));
            assertTlsThirteen(factory.createSocket(loopback, port));
            assertTlsThirteen(factory.createSocket("127.0.0.1", port, loopback, 0));
            assertTlsThirteen(factory.createSocket(loopback, port, loopback, 0));
            try (Socket connected = SocketFactory.getDefault().createSocket(loopback, port)) {
                assertTlsThirteen(factory.createSocket(connected, "127.0.0.1", port, true));
            }
        }
    }

    @Test
    void testTheCipherSuitesAreThoseOfTheJdk() {
        final SSLSocketFactory jdk = (SSLSocketFactory) SSLSocketFactory.getDefault();
        final SSLSocketFactory factory = new TlsThirteenSockets();

        assertArrayEquals(jdk.getDefaultCipherSuites(), factory.getDefaultCipherSuites());
        assertArrayEquals(jdk.getSupportedCipherSuites(), factory.getSupportedCipherSuites());
        assertTrue(Arrays.asList(factory.getSupportedCipherSuites()).contains("TLS_AES_256_GCM_SHA384"));
    }
}
