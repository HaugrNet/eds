Ticket:     R9-HTTP-1: EDS_INSECURE_REQUESTS=disabled closes the plain port only from the environment or a system property
Why:        An operator who says "no plain HTTP" must get no plain HTTP, wherever the setting is written. Today the
            choice reaches the transport policy from any Quarkus config source, but the HTTP layer is told only what
            System.getProperty and System.getenv hold: with the value in a .env file or a config/application.properties
            the plain port stays open and, as the policy takes "disabled" as "no redirect", plain HTTP is served.
Scope:      stone (eds-quarkus).   Relevance: fix if cheap
Budget:     default (4 hours)
Acceptance (owner, 2026-12-10): a quick fix; the same value is read in both places.

L1 Requirement
- Must hold: whatever config source gives eds.insecure.requests (EDS_INSECURE_REQUESTS), the HTTP layer's
  quarkus.http.insecure-requests is "disabled" exactly when that value is "disabled" (trimmed, any case), else "enabled".
- Must stay: an explicit QUARKUS_HTTP_INSECURE_REQUESTS (environment) still overrides it (the class comment promises
  that); the redirect stays SecureTransport's; a system property and the environment work as before; an invalid value
  still stops the start (TransportPolicy.of).
- Affected: PlainHttpSelection (a ConfigSource registered in META-INF/services), SecureTransport/TransportPolicy,
  application.properties (eds.insecure.requests=${EDS_INSECURE_REQUESTS:}), RUNNING.md and SECURITY.md (:461).
- Open questions: none.

L2 Solution
Options
 a. Accept and document ("set it in the environment only"). Rejected: a security switch which silently does nothing.
 b. The simplest change: PlainHttpSelection becomes a ConfigSourceFactory (io.smallrye.config.ConfigSourceFactory),
    which is given a ConfigSourceContext and reads eds.insecure.requests through it, so it sees what SecureTransport
    sees (application.properties, .env, a config directory, the environment, system properties). Same key, same
    ordinal 275, same mapping. Surface: the registration moves from META-INF/services/...ConfigSource to
    ...ConfigSourceFactory; no new setting, no new answer. Undone by reverting the class.
 c. A ConfigSourceInterceptor on quarkus.http.insecure-requests. Rejected for now: it must re-implement the "explicit
    override wins" rule by looking at the ordinal of the value found, a second mechanism.
 d. Defence in depth: SecureTransport refuses every plain request (426) when the policy is "disabled", whatever the
    HTTP layer did. Not chosen as the fix (the port would still be open), but cheap; offered to the owner as an addition.
Chosen: b. To be proven first in L3 (stop rule: if a ConfigSourceContext does not see .env or the application
properties in Quarkus 3.40, back to L2 with option c or d).
Proof plan
- Failing case: a unit test which builds a SmallRyeConfig with the stone's sources and a plain properties source that
  holds eds.insecure.requests=disabled (no system property, no environment), and reads quarkus.http.insecure-requests:
  "enabled" on the base, "disabled" after.
- Must stay green: SecureTransportConfigTest, TransportPolicyTest, the eds-quarkus suite.
- Cannot be tested in a unit test: a real .env file beside a running JAR (checked once by hand: start the stone JAR
  with a .env holding EDS_INSECURE_REQUESTS=disabled and a certificate, and see that port 8080 is not listening).
Size: PlainHttpSelection.java (about 40 lines changed), one services file renamed, one new test class (about 80 lines),
a sentence in RUNNING.md / SECURITY.md, FINDINGS.md (the row leaves).

Acceptance criteria
 1. With eds.insecure.requests=disabled given only by a config source which is neither a system property nor the
    environment, quarkus.http.insecure-requests resolves to "disabled".
    Test: eds-quarkus PlainHttpSelectionTest (new). Fails on the base.
 2. With the value "enabled", "redirect", blank or absent from such a source, it resolves to "enabled"; " Disabled "
    (spaces, case) resolves to "disabled". Test: same class.
 3. A system property eds.insecure.requests=disabled still resolves to "disabled" (what worked before).
    Test: same class. Passes on the base (guards what must stay).
 4. An explicit quarkus.http.insecure-requests from a source of a higher ordinal than 275 still wins over the selection.
    Test: same class. Passes on the base.
 5. The stone JAR started with a .env file holding EDS_INSECURE_REQUESTS=disabled and a certificate does not listen
    on the plain port. Check: by hand once, reported with the command and what was seen; or reported as not run.
 6. SecureTransportConfigTest and TransportPolicyTest are green unchanged, and the eds-quarkus suite is green.
 7. RUNNING.md and SECURITY.md no longer need a caveat: their sentence "disabled opens no plain port" is true for every
    config source. Check: read by the reviewer; no text is added which says otherwise.

R2 (independent reviewer, 2026-12-10, at 3fd05031): REJECTED AS WRITTEN. G2: open.
The problem was shown on the base (six probe cases with the stone's application.properties).
Findings to resolve before G2:
 H1. A ConfigSourceFactory can not see a file given by quarkus.config.locations, which is the external file
     RUNNING.md :288-294 recommends (probe on SmallRye 3.17.2: the factory saw nothing, the HTTP layer got "enabled",
     the final config "disabled"). Option b alone can not meet "whatever config source". Resolve by one of: the start
     check the finding row names (refuse to start when the policy says disabled and the HTTP layer does not;
     reviewer's recommendation, with b); option d (426 when disabled); or narrow L1 and write the exception down.
 H2. A change not named: "disabled" without a certificate from such a source will now stop the start (Vert.x: "Cannot
     set quarkus.http.insecure-requests without enabling SSL"). Correct, but new: a criterion and a document sentence.
 H3. Precedent: TlsKeySelection is already a ConfigSourceFactory (with TlsKeySelectionTest), so b is not a new
     mechanism. Its comment "sees the sources of lower priority only" is wrong for 3.17.2, and it has the same blind
     spot for EDS_TLS_CERT: a row of its own, not fixed on the way.
 H4. Criterion 5 (a started stone with a .env) is the only check of the real assembly: mandatory.
 H5. Say whether the 15 minute load test applies (the DOD names the HTTP layer).
Criteria: 2, 3, 6 approved. 1: build the config with addDiscoveredSources() and the real application.properties; add
the variable name in a plain source, an env-style source at 295, a %profile value. 4: add that an explicit
quarkus.http.insecure-requests below 275 is still overridden. 5: no "or not run". 7: false as written, reword by the
resolution of H1. Add 8: the quarkus.config.locations case (start refused, or the documented exception). Add 9: H2.
Add 10: PlainHttpSelection leaves the ConfigSource services file and is in the ConfigSourceFactory one.
