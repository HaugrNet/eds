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

import io.smallrye.config.ConfigSourceContext;
import io.smallrye.config.ConfigSourceFactory;
import io.smallrye.config.ConfigValue;
import io.smallrye.config.PropertiesConfigSource;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import org.eclipse.microprofile.config.spi.ConfigSource;

/**
 * <p>Gives the TLS bucket of the stone ({@code quarkus.tls.stone}, selected for
 * the HTTP server in application.properties) its key material from
 * {@code EDS_TLS_CERT} and {@code EDS_TLS_KEY}, and only when both hold a
 * value. The bucket refuses an empty path and fails the start, and a script
 * which passes a variable which is set but empty is no reason for that: empty
 * and blank are as unset, and the stone is plain HTTP.</p>
 *
 * <p>A value is read from every source of the configuration, as
 * {@code ${EDS_TLS_CERT:}} was in application.properties: the environment, a
 * system property, the {@code .env} file, application.properties. The ordinal
 * of the source made is above application.properties and below the
 * environment, so {@code QUARKUS_TLS_STONE_KEY_STORE_PEM_0_CERT} still
 * overrides it explicitly.</p>
 *
 * <p>Never set {@code jdk.tls.server.SignatureSchemes} beside this: with a
 * certificate of another key type every handshake fails and the stone starts
 * all the same. The certificate of another key type than P-384 is only warned
 * about ({@link TlsCertificateCheck}).</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class TlsKeySelection implements ConfigSourceFactory {

    /** The variable of the certificate file (the certificate first, then the chain). */
    public static final String CERT_VARIABLE = "EDS_TLS_CERT";
    /** The variable of the private key file. */
    public static final String KEY_VARIABLE = "EDS_TLS_KEY";
    /** The key of the bucket which holds the certificate file. */
    public static final String CERT_KEY = "quarkus.tls.stone.key-store.pem.0.cert";
    /** The key of the bucket which holds the key file. */
    public static final String KEY_KEY = "quarkus.tls.stone.key-store.pem.0.key";

    private static final int ORDINAL = 275;
    // The factory is given the plain sources and the profile sources of the build, not the sources made by other
    // factories (a file of quarkus.config.locations), whatever the priority: SecureTransport refuses to start
    // for the files it can not see.
    private static final int PRIORITY = 10_000;

    /**
     * The value of a variable, trimmed.
     *
     * @param context The configuration read so far
     * @param name    The name of the variable
     * @return The value, null if it is absent, empty or blank
     */
    private static String valueOf(final ConfigSourceContext context, final String name) {
        final ConfigValue value = context.getValue(name);
        final String text = (value == null) ? null : value.getValue();

        return ((text == null) || text.isBlank()) ? null : text.trim();
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Iterable<ConfigSource> getConfigSources(final ConfigSourceContext context) {
        final String cert = valueOf(context, CERT_VARIABLE);
        final String key = valueOf(context, KEY_VARIABLE);

        return ((cert == null) || (key == null)) ? List.of() : List.of(new PropertiesConfigSource(Map.of(CERT_KEY, cert, KEY_KEY, key), "EDS TLS key material", ORDINAL));
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public OptionalInt getPriority() {
        return OptionalInt.of(PRIORITY);
    }
}
