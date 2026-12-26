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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.quarkus.runtime.LaunchMode;
import io.quarkus.runtime.StartupEvent;
import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * A stone whose limit on the number of headers is not active does not start.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class HeadGuardStartTest {

    private static final String SWITCH = "io.netty.bootstrap.extensions";
    private static final String SERVICE_FILE = "META-INF/services/io.netty.bootstrap.ChannelInitializerExtension";

    /** The start of a stone, for a class loader of its own. */
    public static final class Start implements Runnable {

        @Override
        public void run() {
            new HeadGuardStart().start(new StartupEvent());
        }
    }

    /** The classes of this test once more, with a Netty which has read nothing yet, but without the file which names the guard. */
    private static final class WithoutTheServiceFile extends URLClassLoader {

        private WithoutTheServiceFile(final URL[] classPath) {
            super(classPath, ClassLoader.getPlatformClassLoader());
        }

        @Override
        public Enumeration<URL> findResources(final String name) throws IOException {
            return SERVICE_FILE.equals(name) ? Collections.emptyEnumeration() : super.findResources(name);
        }
    }

    private static URL[] classPath() throws IOException {
        final List<URL> entries = new ArrayList<>();
        for (final String entry : System.getProperty("java.class.path").split(File.pathSeparator)) {
            entries.add(Path.of(entry).toUri().toURL());
        }

        return entries.toArray(new URL[0]);
    }

    @Test
    void testTheStartSwitchesTheExtensionsOfNettyOn() {
        // The build sets it for the tests; a stone has only what the start sets.
        final String before = System.getProperty(SWITCH, "serviceload");
        try {
            for (final String given : new String[] { "", "log" }) {
                System.setProperty(SWITCH, given);
                new Start().run();
                assertEquals("serviceload", System.getProperty(SWITCH));
            }
        } finally {
            System.setProperty(SWITCH, before);
        }
    }

    @Test
    void testTheStartIsRefusedWhenNettyDoesNotFindTheGuard() throws Exception {
        try (URLClassLoader loader = new WithoutTheServiceFile(classPath())) {
            final Runnable start = (Runnable) loader.loadClass(Start.class.getName()).getConstructor().newInstance();
            assertTrue(assertThrows(IllegalStateException.class, start::run).getMessage().contains("Netty did not load net.haugr.eds.quarkus.HeadGuard"));
        }
    }

    @Test
    void testNettyCallsTheGuardForAListener() {
        assertTrue(HeadGuardStart.called());
    }

    @Test
    void testWithoutTheGuardNoStoneStartsButThatOfADeveloper() {
        for (final LaunchMode mode : LaunchMode.values()) {
            assertDoesNotThrow(() -> HeadGuardStart.check(mode, true), mode.name());
            if (mode == LaunchMode.DEVELOPMENT) {
                assertDoesNotThrow(() -> HeadGuardStart.check(mode, false));
            } else {
                assertEquals("The stone does not start, as its limit on the number of headers of a request is not active: without it, clients without an account"
                                + " can fill the memory. Netty did not load net.haugr.eds.quarkus.HeadGuard. Either the JAR is not as it was built, or something"
                                + " used Netty before the stone (a Java agent, for example).",
                        assertThrows(IllegalStateException.class, () -> HeadGuardStart.check(mode, false), mode.name()).getMessage());
            }
        }
    }
}
