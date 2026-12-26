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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfigBuilder;
import io.vertx.core.net.impl.SslEngineUtils;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;

/**
 * The stone says at its start which key exchange groups its TLS stack really
 * offers, and whether a post-quantum group is among them. The JDK does not
 * tell: it keeps a group name it does not know in the list it is given and
 * drops it silently when it makes the hello, so the check asks the JDK for a
 * hello which offers one group only.
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class TlsGroupCheckTest {

    private static final String HYBRID_1024 = "SecP384r1MLKEM1024";
    private static final String HYBRID_768 = "X25519MLKEM768";
    private static final String P384 = "secp384r1";
    private static final String POLICY = "client-negotiated";
    private static final String OTHER_GROUPS = ". The HTTP layer set other groups than the configured ones for the policy; configured (" + TlsGroupCheck.GROUPS_KEY + "): ";
    private static final String NOT_OFFERED = "no post-quantum group is offered";
    // Held by the class: the logger manager keeps a logger weakly, and the handler would be lost.
    private static final Logger LOGGER = Logger.getLogger(TlsGroupCheck.class.getName());

    private static TlsGroupCheck.Report report(final String groups, final Set<String> offeredByTheStack) {
        return TlsGroupCheck.check(TlsGroupCheck.split(groups), POLICY, offeredByTheStack::contains);
    }

    private static Handler collecting(final List<String> messages) {
        return new Handler() {
            @Override
            public void publish(final LogRecord entry) {
                messages.add(entry.getLevel() + " " + entry.getMessage());
            }

            @Override
            public void flush() {
                // nothing is buffered
            }

            @Override
            public void close() {
                // nothing is held
            }
        };
    }

    @Test
    void testTheJdkOffersTheGroupsOfTheStoneAndNotAnUnknownOne() {
        // The build runs on a JDK 25 with the hybrid groups: a JDK without them fails this on purpose, as TlsListenerTest does.
        for (final String group : new String[] { HYBRID_1024, HYBRID_768, P384, "secp256r1", "x25519" }) {
            assertTrue(JdkGroups.offers(group), group);
        }
        for (final String group : new String[] { "NoSuchGroup", "MLKEM1024", "" }) {
            assertFalse(JdkGroups.offers(group), group);
        }
    }

    @Test
    void testTheStackReportsAPostQuantumGroupWhenItOffersOne() {
        final TlsGroupCheck.Report report = report(HYBRID_1024 + ',' + HYBRID_768 + ',' + P384, Set.of(HYBRID_1024, HYBRID_768, P384));

        assertEquals(List.of(HYBRID_1024, HYBRID_768, P384), report.offered());
        assertEquals(List.of(HYBRID_1024, HYBRID_768), report.postQuantum());
        assertTrue(report.notOffered().isEmpty());
        assertFalse(report.warns());
        assertTrue(report.line().contains("post-quantum: " + HYBRID_1024 + ", " + HYBRID_768), report.line());
    }

    @Test
    void testAStackWithoutThePostQuantumGroupsIsWarnedAbout() {
        // What a JDK 25 without the October 2026 update offers, if it drops the names: P-384 and no hybrid.
        final TlsGroupCheck.Report report = report(HYBRID_1024 + ',' + HYBRID_768 + ',' + P384, Set.of(P384));

        assertEquals(List.of(P384), report.offered());
        assertTrue(report.postQuantum().isEmpty());
        assertEquals(List.of(HYBRID_1024, HYBRID_768), report.notOffered());
        assertTrue(report.warns());
        assertTrue(report.line().contains(NOT_OFFERED), report.line());
        assertTrue(report.line().contains(HYBRID_1024), report.line());
    }

    @Test
    void testAGroupTheStackDoesNotKnowIsWarnedAboutWhileTheRestIsOffered() {
        final TlsGroupCheck.Report report = report(HYBRID_768 + ",Bogus," + P384, Set.of(HYBRID_768, P384));

        assertEquals(List.of("Bogus"), report.notOffered());
        assertEquals(List.of(HYBRID_768), report.postQuantum());
        assertTrue(report.warns());
        assertTrue(report.line().contains("not offered by the JDK: Bogus"), report.line());
    }

    @Test
    void testTheNamesOfThePostQuantumGroupsAreMatchedWithoutRegardToCase() {
        assertEquals(List.of("x25519mlkem768"), report("x25519mlkem768," + P384, Set.of("x25519mlkem768", P384)).postQuantum());
    }

    @Test
    void testASettingWithoutAPostQuantumGroupIsSaidToBeSo() {
        final TlsGroupCheck.Report report = report(P384, Set.of(P384));

        assertTrue(report.postQuantum().isEmpty());
        assertTrue(report.warns());
        assertTrue(report.line().contains("no post-quantum group is configured"), report.line());
    }

    /** The HTTP layer puts all the hybrid groups in front of a list without one, and serves them: the line names them, and not a warning that there is none. */
    @Test
    void testTheHybridGroupsWhichTheHttpLayerAddsAreNamed() {
        for (final String policy : new String[] { POLICY, "CLIENT_NEGOTIATED" }) {
            final TlsGroupCheck.Report report = TlsGroupCheck.check(List.of("x25519"), policy, JdkGroups::offers);

            assertEquals(SslEngineUtils.getPqCompliantGroups(), report.postQuantum());
            assertEquals("x25519", report.offered().getLast());
            assertTrue(report.notOffered().isEmpty());
            assertFalse(report.warns());
            assertFalse(report.line().contains("classical only"), report.line());
            assertTrue(report.line().endsWith(OTHER_GROUPS + "x25519"), report.line());
        }
    }

    /** A hybrid the HTTP layer adds and the JDK lacks is not one which is configured. */
    @Test
    void testAnAddedGroupWhichTheJdkLacksIsNotSaidToBeConfigured() {
        final TlsGroupCheck.Report report = report(P384, Set.of(HYBRID_768, P384));

        assertEquals(List.of(HYBRID_768, P384), report.offered());
        assertTrue(report.notOffered().isEmpty());
        assertFalse(report.warns());
    }

    @Test
    void testTheStrictPolicyLeavesNoClassicalGroup() {
        for (final List<String> configured : List.of(List.of(HYBRID_1024, P384), List.of(HYBRID_768, "SecP256r1MLKEM768", HYBRID_1024, P384))) {
            final TlsGroupCheck.Report report = TlsGroupCheck.check(configured, "strict", _ -> true);

            assertEquals(SslEngineUtils.getPqCompliantGroups(), report.offered());
            // P-384 is configured and left out, for the policy, not for the JDK: the line says so, and is no warning.
            assertTrue(report.notOffered().isEmpty());
            assertFalse(report.warns());
            assertTrue(report.line().endsWith(OTHER_GROUPS + String.join(", ", configured)), report.line());
        }
    }

    @Test
    void testNothingIsAddedUnderARelaxedPolicyNorToAListWithAHybrid() {
        for (final String policy : new String[] { "relaxed", "" }) {
            final TlsGroupCheck.Report relaxed = TlsGroupCheck.check(List.of(P384), policy, _ -> true);

            assertEquals(List.of(P384), relaxed.offered());
            assertTrue(relaxed.warns());
            assertTrue(relaxed.line().contains("the key exchange is classical only"), relaxed.line());
        }
        final TlsGroupCheck.Report listed = TlsGroupCheck.check(List.of(HYBRID_768, P384), POLICY, _ -> true);
        assertEquals(List.of(HYBRID_768, P384), listed.offered());
        assertFalse(listed.line().contains("other groups"), listed.line());
    }

    @Test
    void testTheSettingIsSplitAtCommasAndTrimmed() {
        assertEquals(List.of(HYBRID_768, P384), TlsGroupCheck.split(" " + HYBRID_768 + " , " + P384 + ",, "));
        assertTrue(TlsGroupCheck.split(null).isEmpty());
        assertTrue(TlsGroupCheck.split("  ").isEmpty());
    }

    @Test
    void testTheHelloOfAGroupWhichIsKnownListsItAndOfAnUnknownOneListsNothing() {
        assertEquals(1, JdkGroups.groupsOf(JdkGroups.helloOf(HYBRID_1024)));
        assertEquals(0, JdkGroups.groupsOf(JdkGroups.helloOf("NoSuchGroup")));
    }

    @Test
    void testAnUnreadableHelloOffersNothingAndNeverFails() {
        assertEquals(0, JdkGroups.groupsOf(new byte[0]));
        assertEquals(0, JdkGroups.groupsOf(new byte[] { 22, 3, 3, 0, 4, 1, 0, 0, 0 }));
        final byte[] hello = JdkGroups.helloOf(P384);
        assertEquals(0, JdkGroups.groupsOf(Arrays.copyOf(hello, 60)));
    }

    @Test
    void testAProbeWhichFailsOffersNothingAndTheStartNeverFails() {
        for (final RuntimeException failure : new RuntimeException[] { new UnsupportedOperationException("no"), new IllegalStateException("no") }) {
            final TlsGroupCheck.Report report = TlsGroupCheck.check(List.of(HYBRID_1024, P384), POLICY, _ -> {
                throw failure;
            });

            assertTrue(report.offered().isEmpty());
            assertEquals(List.of(HYBRID_1024, P384), report.notOffered());
            final Map<String, String> settings = Map.of(TlsKeySelection.CERT_KEY, "cert.pem", TlsGroupCheck.GROUPS_KEY, HYBRID_1024);
            new TlsGroupCheck(new SmallRyeConfigBuilder().withSources(new PropertiesConfigSource(settings, "test", 100)).build(), _ -> {
                throw failure;
            }).start(null);
        }
    }

    @Test
    void testTheLineSaysTheEngineAndThatItIsTheJdkOne() {
        assertTrue(report(HYBRID_1024, Set.of(HYBRID_1024)).line().startsWith("TLS key exchange groups offered (JDK engine, the only one in this build): "));
    }

    @Test
    void testTheStartLogsTheLineAndRemembersTheReport() {
        final List<String> messages = new ArrayList<>();
        final Handler handler = collecting(messages);
        LOGGER.addHandler(handler);
        try {
            final Map<String, String> settings = Map.of(TlsKeySelection.CERT_KEY, "cert.pem", TlsGroupCheck.GROUPS_KEY, HYBRID_1024 + ',' + P384, TlsGroupCheck.POLICY_KEY, POLICY);
            final TlsGroupCheck check = new TlsGroupCheck(new SmallRyeConfigBuilder().withSources(new PropertiesConfigSource(settings, "test", 100)).build(),
                    group -> !HYBRID_1024.equals(group));
            assertNull(check.lastReport());
            check.start(null);
            assertEquals(1, messages.size(), messages.toString());
            assertTrue(messages.get(0).startsWith("WARN") && messages.get(0).contains(NOT_OFFERED), messages.get(0));
            assertEquals(List.of(P384), check.lastReport().offered());

            // Plain HTTP (no certificate): the groups are not used, nothing is said.
            final TlsGroupCheck plain = new TlsGroupCheck(new SmallRyeConfigBuilder().withSources(new PropertiesConfigSource(Map.of(TlsGroupCheck.GROUPS_KEY, P384), "test", 100)).build(),
                    _ -> true);
            plain.start(null);
            assertEquals(1, messages.size(), messages.toString());
            assertNull(plain.lastReport());
        } finally {
            LOGGER.removeHandler(handler);
        }
    }

    @Test
    void testAnInfoLineIsLoggedWhenAPostQuantumGroupIsOffered() {
        final List<String> messages = new ArrayList<>();
        final Handler handler = collecting(messages);
        LOGGER.addHandler(handler);
        try {
            final Map<String, String> settings = Map.of(TlsKeySelection.CERT_KEY, "cert.pem", TlsGroupCheck.GROUPS_KEY, HYBRID_1024 + ',' + P384);
            new TlsGroupCheck(new SmallRyeConfigBuilder().withSources(new PropertiesConfigSource(settings, "test", 100)).build(), _ -> true).start(null);
            assertEquals(1, messages.size(), messages.toString());
            assertTrue(messages.get(0).startsWith("INFO") && messages.get(0).contains("post-quantum: " + HYBRID_1024), messages.get(0));
        } finally {
            LOGGER.removeHandler(handler);
        }
    }
}
