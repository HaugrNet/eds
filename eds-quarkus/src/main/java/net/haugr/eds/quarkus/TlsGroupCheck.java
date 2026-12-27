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

import io.quarkus.runtime.StartupEvent;
import io.vertx.core.net.PqcEnforcementPolicy;
import io.vertx.core.net.impl.SslEngineUtils;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import org.eclipse.microprofile.config.Config;
import org.jboss.logging.Logger;

/**
 * <p>Says once at the start which key exchange groups the TLS stack of the
 * stone really offers, and whether a post-quantum group is among them. The
 * groups are those of {@code quarkus.tls.stone.key-exchange-groups}, or what
 * the HTTP layer makes of them for the enforcement policy (it puts all the
 * hybrid groups in front of a list without one, or leaves only them); each is
 * asked of the JDK ({@link JdkGroups}), because the JDK keeps a name it does
 * not know and drops it silently, and Quarkus does not say anything about it.
 * A warning (never a failure) is logged when no post-quantum group is
 * offered, and when a configured group is not.</p>
 *
 * <p>Quarkus has its own start-up failure: with
 * {@code pqc-enforcement-policy=client-negotiated} or {@code strict} the
 * stone does not start at all on a JDK which has no post-quantum group in its
 * default list (RUNNING.md, "TLS settings of the stone"). This check
 * does not replace it and is not reached then; it is the line for the stones
 * which do start, and the one which says what an unknown group name did.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
@ApplicationScoped
public class TlsGroupCheck {

    /** The key of the bucket which holds the key exchange groups. */
    public static final String GROUPS_KEY = "quarkus.tls.stone.key-exchange-groups";
    /** The key of the bucket which holds the enforcement policy of post-quantum groups. */
    public static final String POLICY_KEY = "quarkus.tls.stone.pqc-enforcement-policy";

    // The groups Quarkus (Vert.x) counts as post-quantum: SslEngineUtils.PQ_COMPLIANT_GROUPS, compared without regard to case.
    private static final Set<String> POST_QUANTUM = Set.of("x25519mlkem768", "secp256r1mlkem768", "secp384r1mlkem1024");
    private static final Logger LOGGER = Logger.getLogger(TlsGroupCheck.class);

    /**
     * What the check found.
     *
     * @param configured  The groups of the setting, in order
     * @param policy      The enforcement policy of the setting, empty if there is none
     * @param set         The groups which the HTTP layer sets: the configured ones, or others for the policy
     * @param offered     The groups the JDK offers, of those which are set
     * @param notOffered  The configured groups which are set and which the JDK does not offer
     * @param postQuantum The offered groups which are post-quantum
     */
    record Report(List<String> configured, String policy, List<String> set, List<String> offered, List<String> notOffered, List<String> postQuantum) {

        /** @return True if the line is a warning: no post-quantum group is offered, or the JDK lacks a configured group. */
        boolean warns() {
            return postQuantum.isEmpty() || !notOffered.isEmpty();
        }

        /** @return The line the stone logs. */
        String line() {
            final StringBuilder line = new StringBuilder("TLS key exchange groups offered (JDK engine, the only one in this build): ").append(String.join(", ", offered)).append("; post-quantum: ")
                    .append(postQuantum.isEmpty() ? "none" : String.join(", ", postQuantum)).append(" (pqc-enforcement-policy ").append(policy.isEmpty() ? "not set" : policy)
                    .append(')');
            if (postQuantum.isEmpty() && configured.stream().noneMatch(TlsGroupCheck::isPostQuantum)) {
                line.append(". Warning: no post-quantum group is configured (").append(GROUPS_KEY).append("), the key exchange is classical only");
            } else if (postQuantum.isEmpty()) {
                line.append(". Warning: no post-quantum group is offered by the JDK, the key exchange is classical only"
                        + " (the JDK has none of the hybrid groups); not offered by the JDK: ").append(String.join(", ", notOffered));
            }
            if (!configured.equals(set)) {
                line.append(". The HTTP layer set other groups than the configured ones for the policy; configured (").append(GROUPS_KEY).append("): ").append(String.join(", ", configured));
            }
            if (!notOffered.isEmpty() && !postQuantum.isEmpty()) {
                line.append(". Warning: configured but not offered by the JDK: ").append(String.join(", ", notOffered));
            }

            return line.toString();
        }
    }

    private final Config config;
    private final Predicate<String> jdk;
    private final AtomicReference<Report> last = new AtomicReference<>();

    /**
     * CDI Constructor.
     *
     * @param config The configuration, which holds the TLS bucket
     */
    @Inject
    public TlsGroupCheck(final Config config) {
        this(config, JdkGroups::offers);
    }

    TlsGroupCheck(final Config config, final Predicate<String> jdk) {
        this.config = config;
        this.jdk = jdk;
    }

    void start(@Observes final StartupEvent event) {
        final String certificate = config.getConfigValue(TlsKeySelection.CERT_KEY).getValue();
        if ((certificate != null) && !certificate.isBlank()) {
            final String policy = config.getConfigValue(POLICY_KEY).getValue();
            final Report report = check(split(config.getConfigValue(GROUPS_KEY).getValue()), (policy == null) ? "" : policy.trim(), jdk);
            last.set(report);
            if (report.warns()) {
                LOGGER.warn(report.line());
            } else {
                LOGGER.info(report.line());
            }
        }
    }

    /**
     * The report of the last check.
     *
     * @return The report, null if the stone is plain HTTP (no certificate) and nothing was checked
     */
    Report lastReport() {
        return last.get();
    }

    /**
     * Checks the groups against what the stack offers.
     *
     * @param configured The groups of the setting
     * @param policy     The enforcement policy, empty if not set
     * @param offers     Whether the stack offers a group
     * @return The report
     */
    static Report check(final List<String> configured, final String policy, final Predicate<String> offers) {
        final List<String> set = SslEngineUtils.resolveKeyExchangeGroups(configured, policyOf(policy));
        final List<String> offered = new ArrayList<>();
        final List<String> notOffered = new ArrayList<>();
        for (final String group : set) {
            if (offersSafely(offers, group)) {
                offered.add(group);
            } else if (configured.contains(group)) {
                notOffered.add(group);
            }
        }

        return new Report(List.copyOf(configured), policy, List.copyOf(set), List.copyOf(offered), List.copyOf(notOffered), offered.stream().filter(TlsGroupCheck::isPostQuantum).toList());
    }

    // The name of the policy without regard to case, hyphens and underscores; without one it is relaxed, the default of Quarkus.
    private static PqcEnforcementPolicy policyOf(final String policy) {
        PqcEnforcementPolicy found = PqcEnforcementPolicy.RELAXED;
        for (final PqcEnforcementPolicy known : PqcEnforcementPolicy.values()) {
            if (known.name().replace("_", "").equalsIgnoreCase(policy.replace("-", "").replace("_", ""))) {
                found = known;
            }
        }
        return found;
    }

    // The check runs in the start-up observer and must never fail the start: a probe which fails offers nothing.
    private static boolean offersSafely(final Predicate<String> offers, final String group) {
        try {
            return offers.test(group);
        } catch (RuntimeException _) {
            return false;
        }
    }

    /**
     * Splits the setting at commas.
     *
     * @param setting The value of the setting, null if there is none
     * @return The names, trimmed, without empty ones
     */
    static List<String> split(final String setting) {
        return (setting == null) ? List.of() : Arrays.stream(setting.split(",")).map(String::trim).filter(name -> !name.isEmpty()).toList();
    }

    private static boolean isPostQuantum(final String group) {
        return POST_QUANTUM.contains(group.toLowerCase(Locale.ROOT));
    }
}
