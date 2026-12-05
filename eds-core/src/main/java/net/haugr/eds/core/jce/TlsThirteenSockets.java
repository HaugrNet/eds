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

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * <p>The sockets of the JDK for the connections of an https source of the
 * MasterKey, which speak TLS 1.3 and nothing older. The source gives what the
 * MasterKey is derived from, so it is not asked over TLS 1.2. The factory is
 * set on the one connection (not through {@code jdk.tls.client.protocols},
 * which is for the whole JVM, and the connections to PostgreSQL with it), and
 * it does not touch the key exchange groups: the operator's server may offer
 * x25519 only.</p>
 *
 * <p>{@code SSLContext.getInstance("TLSv1.3")} is not enough: it leaves TLS 1.2
 * enabled. The protocols are set on each socket the factory makes.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class TlsThirteenSockets extends SSLSocketFactory {

    private static final String[] PROTOCOLS = { "TLSv1.3" };

    private final SSLSocketFactory delegate;

    TlsThirteenSockets() {
        this((SSLSocketFactory) SSLSocketFactory.getDefault());
    }

    TlsThirteenSockets(final SSLSocketFactory delegate) {
        this.delegate = delegate;
    }

    private static Socket restricted(final SSLSocket tls) {
        final SSLParameters parameters = tls.getSSLParameters();
        parameters.setProtocols(PROTOCOLS);
        tls.setSSLParameters(parameters);

        return tls;
    }

    @Override
    public String[] getDefaultCipherSuites() {
        return delegate.getDefaultCipherSuites();
    }

    @Override
    public String[] getSupportedCipherSuites() {
        return delegate.getSupportedCipherSuites();
    }

    // The one which the JDK calls on the socket it connected itself.
    @Override
    public Socket createSocket(final Socket socket, final String host, final int port, final boolean autoClose) throws IOException {
        return restricted((SSLSocket) delegate.createSocket(socket, host, port, autoClose));
    }

    @Override
    public Socket createSocket() throws IOException {
        return restricted((SSLSocket) delegate.createSocket());
    }

    @Override
    public Socket createSocket(final String host, final int port) throws IOException {
        return restricted((SSLSocket) delegate.createSocket(host, port));
    }

    @Override
    public Socket createSocket(final String host, final int port, final InetAddress localAddress, final int localPort) throws IOException {
        return restricted((SSLSocket) delegate.createSocket(host, port, localAddress, localPort));
    }

    @Override
    public Socket createSocket(final InetAddress host, final int port) throws IOException {
        return restricted((SSLSocket) delegate.createSocket(host, port));
    }

    @Override
    public Socket createSocket(final InetAddress address, final int port, final InetAddress localAddress, final int localPort) throws IOException {
        return restricted((SSLSocket) delegate.createSocket(address, port, localAddress, localPort));
    }
}
