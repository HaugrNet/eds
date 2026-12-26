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

import io.netty.bootstrap.ChannelInitializerExtension;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.DefaultEventLoopGroup;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.local.LocalAddress;
import io.netty.channel.local.LocalServerChannel;
import io.quarkus.runtime.LaunchMode;
import io.quarkus.runtime.StartupEvent;
import io.quarkus.vertx.http.HttpServerOptionsCustomizer;
import io.vertx.core.http.HttpServerOptions;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.interceptor.Interceptor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * <p>Switches {@link HeadGuard} on, gives it the sizes of the configuration, and stops the start of a stone where it is not
 * active, before the ports open. Netty tells every extension of a new listener, so one is opened inside the JVM, which nobody can
 * reach. That also finds a Netty which read the switch before the stone set it, as it reads it once.</p>
 *
 * <p>The stone of a developer ({@code quarkus:dev}) starts with a warning: Netty is in another class loader there and cannot find
 * the guard.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class HeadGuardStart implements HttpServerOptionsCustomizer {

    private static final Logger LOGGER = LoggerFactory.getLogger(HeadGuardStart.class);

    /** First of all that happens at the start, before the database is touched. */
    void start(@Observes @Priority(Interceptor.Priority.PLATFORM_BEFORE) final StartupEvent event) {
        // Over whatever the operator gave: without it the stone would not start.
        System.setProperty(ChannelInitializerExtension.EXTENSIONS_SYSTEM_PROPERTY, "serviceload");
        check(LaunchMode.current(), called());
    }

    static void check(final LaunchMode mode, final boolean called) {
        if (!called && (mode == LaunchMode.DEVELOPMENT)) {
            LOGGER.warn("The limit on the number of headers of a request is not active in the development mode.");
        } else if (!called) {
            throw new IllegalStateException("The stone does not start, as its limit on the number of headers of a request is not active: without it, clients"
                    + " without an account can fill the memory. Netty did not load " + HeadGuard.class.getName() + ". Either the JAR is not as it was built,"
                    + " or something used Netty before the stone (a Java agent, for example).");
        }
    }

    /** Whether Netty calls the guard for a listener which is opened now. */
    static boolean called() {
        final int before = HeadGuard.LISTENERS.get();
        try (EventLoopGroup group = new DefaultEventLoopGroup(1)) {
            new ServerBootstrap().group(group).channel(LocalServerChannel.class).childHandler(new ChannelInboundHandlerAdapter())
                    .bind(new LocalAddress(HeadGuardStart.class)).syncUninterruptibly().channel().close().syncUninterruptibly();
            // Lets the listener finish, without a wait for more to do. Closing the group alone would refuse the last work of the listener.
            group.shutdownGracefully(0, 1, TimeUnit.SECONDS);
        }

        return HeadGuard.LISTENERS.get() > before;
    }

    @Override
    public void customizeHttpServer(final HttpServerOptions options) {
        HeadGuard.sizes(options);
    }

    @Override
    public void customizeHttpsServer(final HttpServerOptions options) {
        HeadGuard.sizes(options);
    }

    @Override
    public void customizeDomainSocketServer(final HttpServerOptions options) {
        HeadGuard.sizes(options);
    }
}
