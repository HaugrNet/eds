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

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import io.vertx.core.net.NetClientOptions;
import java.io.IOException;
import java.net.Socket;
import java.net.URL;
import java.security.GeneralSecurityException;
import java.util.Map;

/**
 * One request at a time on a connection over TLS, where the first bytes in clear text come after the handshake.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@QuarkusTest
@TestProfile(OneAtATimeTlsTest.Secured.class)
final class OneAtATimeTlsTest extends OneAtATimeCases {

    /** A stone with a certificate made for the test, which takes requests in clear text as well, for the test itself. */
    public static final class Secured implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            TlsListenerTest.Secured.made();

            return Map.of("EDS_TLS_CERT", System.getProperty(TlsListenerTest.Secured.CERT_PROPERTY), "EDS_TLS_KEY", System.getProperty(TlsListenerTest.Secured.KEY_PROPERTY),
                    "EDS_INSECURE_REQUESTS", "enabled", "quarkus.http.test-ssl-port", "0", "quarkus.http.test-port", "0");
        }
    }

    @TestHTTPResource(value = "/", tls = true)
    URL root;

    @Override
    URL root() {
        return root;
    }

    @Override
    Socket connected() throws IOException, GeneralSecurityException {
        return prepared(TlsListenerTest.trusting().getSocketFactory().createSocket(root.getHost(), root.getPort()));
    }

    @Override
    NetClientOptions options() {
        return new NetClientOptions().setSsl(true).setTrustAll(true).setHostnameVerificationAlgorithm("");
    }
}
