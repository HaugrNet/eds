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
import java.util.Locale;
import java.util.Map;
import org.eclipse.microprofile.config.spi.ConfigSource;

/**
 * <p>Tells the HTTP layer whether to open the plain HTTP port at all. The
 * HTTP layer knows {@code enabled}, {@code redirect} and {@code disabled}, but
 * its redirect goes to the {@code Host} header of the request, which the
 * client chooses. So the port is opened for everything but
 * {@code EDS_INSECURE_REQUESTS=disabled}, and the redirect is the
 * {@link SecureTransport}'s, to the configured public host name.</p>
 *
 * <p>The choice is read as {@link SecureTransport} reads it, through the
 * configuration: {@code eds.insecure.requests}, which application.properties
 * takes from {@code ${EDS_INSECURE_REQUESTS:}}. So the environment, a system
 * property, the {@code .env} file, application.properties and the profile
 * values are all seen. A file given by {@code quarkus.config.locations} is
 * not: a factory is given the plain and the profile sources only, and
 * {@link SecureTransport} refuses to start for what the factory can not see.</p>
 *
 * <p>The ordinal of the source made is above application.properties and below
 * the environment, so {@code QUARKUS_HTTP_INSECURE_REQUESTS} still overrides
 * it explicitly.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class PlainHttpSelection implements ConfigSourceFactory {

    /** The key of the choice, as {@code EDS_INSECURE_REQUESTS} is the variable. */
    public static final String PROPERTY = "eds.insecure.requests";
    /** The variable of the choice. */
    public static final String VARIABLE = "EDS_INSECURE_REQUESTS";
    /** The key of the HTTP layer which says whether the plain port is opened. */
    public static final String HTTP_LAYER = "quarkus.http.insecure-requests";

    private static final int ORDINAL = 275;

    /**
     * What the HTTP layer is told for a choice.
     *
     * @param choice {@code enabled}, {@code redirect}, {@code disabled}, or anything else
     * @return {@code disabled} for disabled, else {@code enabled}
     */
    static String forHttpLayer(final String choice) {
        return ((choice != null) && "disabled".equals(choice.trim().toLowerCase(Locale.ROOT))) ? "disabled" : "enabled";
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Iterable<ConfigSource> getConfigSources(final ConfigSourceContext context) {
        final ConfigValue choice = context.getValue(PROPERTY);
        final String told = forHttpLayer((choice == null) ? null : choice.getValue());

        return List.of(new PropertiesConfigSource(Map.of(HTTP_LAYER, told), "EDS plain HTTP selection", ORDINAL));
    }
}
