Ticket:     R9-HTTP-1: EDS_INSECURE_REQUESTS=disabled closes the plain port only from the environment or a system property
Status:     L2 revised 2026-12-11 after the R2 of 2026-12-10, the owner's decision "option a" (the start check) and the second R2 (ACCEPTED once
            the named changes are made; they are made below, see the R2 record); G2 may be passed on a read of this revision
Why:        An operator who says "no plain HTTP" must get no plain HTTP, wherever the setting is written. Today the
            choice reaches the transport policy from any Quarkus config source, but the HTTP layer is told only what
            System.getProperty and System.getenv hold: with the value in a .env file or a config/application.properties
            the plain port stays open and, as the policy takes "disabled" as "no redirect", plain HTTP is served.
Scope:      stone (eds-quarkus).   Relevance: fix if cheap
Budget:     default (4 hours)
Acceptance (owner, 2026-12-10): a quick fix; the same value is read in both places.
Owner decision (2026-12-11): the start check ("option a"): the stone refuses to start when the policy says disabled and the
            HTTP layer would still open the plain port.

L1 Requirement (revised)
- Must hold: for every way the value can reach the stone, either the HTTP layer's quarkus.http.insecure-requests is
  "disabled" exactly when eds.insecure.requests (EDS_INSECURE_REQUESTS) is "disabled" (trimmed, any case), else "enabled";
  or the stone does not start and says why. There is no case in which the policy says disabled and the plain port opens.
  Sources which a ConfigSourceFactory sees (environment, system property, .env, application.properties, %profile values)
  are made to work; a file of quarkus.config.locations (which no factory sees, FINDINGS R9-HTTP-8) is refused at the start.
- Must stay: an explicit QUARKUS_HTTP_INSECURE_REQUESTS (a source above ordinal 275, e.g. the environment at 300) still
  overrides the selection when it says "disabled" or when the policy is not disabled; the redirect stays SecureTransport's;
  a system property and the environment work as before; an invalid value still stops the start (TransportPolicy.of,
  TransportPolicy.java:89-113).
- New and named (R2 H2): "disabled" without a certificate from a .env or application.properties used to start with a plain
  port; it now stops the start with a message of ours (Vert.x would say "Cannot set quarkus.http.insecure-requests without
  enabling SSL"). That is correct: "no plain HTTP" and "no HTTPS" leaves nothing to serve.
- Affected: PlainHttpSelection (today a ConfigSource, META-INF/services/org.eclipse.microprofile.config.spi.ConfigSource),
  SecureTransport (SecureTransport.java:64-66 builds the policy from the final Config; certificateOf :75-93), TlsKeySelection
  (comment :63 is wrong), application.properties (:94 eds.insecure.requests=${EDS_INSECURE_REQUESTS:}), RUNNING.md
  (:317 the table row of EDS_INSECURE_REQUESTS; :288-294 the quarkus.config.locations example) and accessories/design/SECURITY.md.
- Open questions: none.

Evidence from the code (checked 2026-12-11 on feature/refactor)
- PlainHttpSelection.choice() (PlainHttpSelection.java:58-62) reads System.getProperty("eds.insecure.requests") and
  System.getenv("EDS_INSECURE_REQUESTS") only; getProperties()/getValue() map it with forHttpLayer (:54-56, :69, :85) at ordinal 275 (:46).
  So the HTTP layer is told "disabled" only for those two.
- SecureTransport reads the same name through the final Config (SecureTransport.java:65-66, valueOf :96-100): eds.insecure.requests
  with the expression ${EDS_INSECURE_REQUESTS:} of application.properties:94, so it sees every source, the quarkus.config.locations
  file included. TransportPolicy.of treats "disabled" as "no redirect" (TransportPolicy.java:106-108), and plain() then PASSes
  (TransportPolicy.java:138-140). That is the gap: the two read different things.
- TlsKeySelection is already a ConfigSourceFactory (TlsKeySelection.java:51, registered in the ConfigSourceFactory services file),
  priority 10 000 (:64). Its blind spot is the one of R2 H3: when both EDS_TLS_CERT and EDS_TLS_KEY come from a file of
  quarkus.config.locations, no source for the bucket is made; SecureTransport.certificateOf then sees both variables set
  (passes the half-set test), finds no key store (the KEY_STORES loop) and returns false, so the policy is "no certificate" and the stone serves plain HTTP
  and no HTTPS, silently. The operator who wrote "TLS" gets none: same class of failure as this ticket.
- The start-up probes (TlsGroupCheck.java:118 and TlsCertificateCheck.java:72, both @Observes StartupEvent) must never fail the start
  (TlsGroupCheck.java:167). The new check is the opposite kind (it must fail the start), so it does not go there; it goes
  where the policy is made and a failure is already the style: the constructor of SecureTransport, which throws
  IllegalStateException for the same kind of misconfiguration (certificateOf) and is created when the Filters event is observed (SecureTransport.java:115),
  as the router is built, in the same start as the HTTP server.
  Probed by the second reviewer (2026-12-11): quarkus.http.insecure-requests is a RUN_TIME property and readable through Config in
  the SecureTransport constructor; the plain socket is NOT bound at that point, so the refusal ends the start before any port is
  open. addDiscoveredSources() works in a unit test. The factory needs to read only eds.insecure.requests (the application.properties
  expression ${EDS_INSECURE_REQUESTS:} at ordinal 250 and the env-style names are resolved through it by the context); it does not
  have to know the name EDS_INSECURE_REQUESTS itself. Criterion 5 observes the result (process ended, nothing listening).

L2 Solution
Options
 a. The start check (owner's decision). In SecureTransport, before the policy is made, compare the final configuration with what
    the HTTP layer will be told, and refuse to start on a difference. See "The check".
 b. PlainHttpSelection becomes a ConfigSourceFactory (the TlsKeySelection precedent) so that it sees application.properties,
    .env, %profile values and the environment through the ConfigSourceContext. Kept WITH a, for a reason, not for symmetry:
    without it every value outside the environment and system properties would be refused by the check, including the two the
    documents and the container image use (.env beside the JAR; application.properties). With it only the one place no factory can
    reach (quarkus.config.locations) is refused. b makes the common cases work, a makes the rest safe. b is small (same key, same
    ordinal 275, same mapping; the services registration moves) and is the pattern already in the module.
 c. A ConfigSourceInterceptor on quarkus.http.insecure-requests. Rejected: it must re-implement "an explicit override wins" by the
    ordinal of the value found, a second mechanism; and with a it adds nothing.
 d. 426 for every plain request when the policy is disabled. Rejected as a fix (a port that is open is not closed); not needed
    once a refuses the start. Dropped, not offered.
Chosen: a + b. Undone by reverting two small changes. Stop rule: if a ConfigSourceContext does not see the .env or
application.properties in the real assembly (criterion 1), drop b and keep a alone (the check then refuses those files too and
the message says "environment or system property"); that is a smaller feature, not a failure.

The check (what it compares, where it runs, what the operator sees)
 Where: a private static method of SecureTransport called from the Config constructor (SecureTransport.java:65-66) before
 TransportPolicy.of; the policy constructor (SecureTransport.java:102) used by tests is untouched.
 Compares, both read from the final Config (config.getConfigValue(name).getValue(), blank = absent, as valueOf :96-100):
   want = PlainHttpSelection.forHttpLayer(valueOf(config, "eds.insecure.requests"))      (what the policy was told)
   got  = PlainHttpSelection.forHttpLayer(valueOf(config, "quarkus.http.insecure-requests"))   (what the HTTP layer will use, trimmed and
          lower-cased, as the HTTP layer reads it: QUARKUS_HTTP_INSECURE_REQUESTS=DISABLED or " Disabled " is disabled)
 1. want is "disabled" and got is not "disabled" (forHttpLayer maps redirect, enabled and anything else to "enabled", so the message prints
    the raw value found, or "(not set)" when it is absent or blank) -> IllegalStateException:
      "EDS_INSECURE_REQUESTS=disabled would not close the plain port: the HTTP layer has quarkus.http.insecure-requests=<raw value or (not set)>.
       Set EDS_INSECURE_REQUESTS in the environment, in a .env file in the working directory of the process (that is where it is read
       from, not beside the JAR), in config/application.properties there or in application.properties; a file given by
       quarkus.config.locations is not read in time for it. If QUARKUS_HTTP_INSECURE_REQUESTS is set, remove it or set it to disabled."
    (This also covers an explicit QUARKUS_HTTP_INSECURE_REQUESTS=enabled against EDS_INSECURE_REQUESTS=disabled: a contradiction
    refuses, it does not pick a side.)
 2. want is "disabled" and no certificate (certificateOf false) -> IllegalStateException:
      "EDS_INSECURE_REQUESTS=disabled needs a TLS certificate (EDS_TLS_CERT and EDS_TLS_KEY): without one the stone would serve nothing."
    The two cases are checked in this order of reading, but after the existing LEGACY and half-set checks of certificateOf.
    TransportPolicy.of is NOT changed (TransportPolicyTest.java:46 and :91 build the policy with disabled and a certificate, and the
    unit tests of the policy stay as they are).
 3. TlsKeySelection blind spot (included, see below): EDS_TLS_CERT and EDS_TLS_KEY both set in the final config, and certificateOf
    would return false (no key store of the bucket) -> IllegalStateException:
      "EDS_TLS_CERT and EDS_TLS_KEY are set but the TLS configuration 'stone' has no key store: set them in the environment, in a
       .env file in the working directory of the process, in config/application.properties or in application.properties; a file given by quarkus.config.locations is not read in time for them."
 A value of eds.insecure.requests only in a source of ordinal 100 to 249 (below application.properties at 250, whose line 94 expression
 ${EDS_INSECURE_REQUESTS:} shadows it) is ignored by the policy and the HTTP layer alike: consistent, not a gap, and no check fires.
 An explicit QUARKUS_TLS_STONE_KEY_STORE_PEM_0_CERT (or p12/jks) makes certificateOf true, so case 3 does not fire for it.
 A stone with no value for either variable is unchanged: no check fires, no message.

Include the TlsKeySelection blind spot (R9-HTTP-8) in this ticket: YES. Same mechanism, same failure class (a security choice
silently not applied; here the operator gets plain HTTP where they configured a certificate), about 8 lines in the same method,
one test class shared with this ticket, no new setting. The ticket's row R9-HTTP-8 then leaves FINDINGS.md with this one, and the
wrong comment in TlsKeySelection.java:63 is corrected: the factory is given the plain sources and the profile sources of the
build, not the sources made by other factories (the quarkus.config.locations file), whatever the priority; the PRIORITY constant
stays (harmless; removing it is not part of this ticket). Added criteria: 9b and 10b below.

Proof plan
- Config in the tests: a plain SmallRyeConfigBuilder has no default sources. A test that wants the real assembly uses
  addDiscoveredSources() (the factories) and adds application.properties and its other sources by hand; it uses addDefaultSources()
  only when it wants the system properties and the environment, and only then needs the guard on EDS_INSECURE_REQUESTS.
- Failing cases, all unit tests in eds-quarkus, written first (they fail on the base): PlainHttpSelectionTest (criteria 1, 2, 3, 4, 10, 11) and
  SecureTransportStartCheckTest (new; criteria 8, 9, 9b, 11). Config is built with
  new SmallRyeConfigBuilder().addDefaultInterceptors().addDiscoveredSources() plus the real application.properties of main
  resources as a PropertiesConfigSource (ordinal 250, as Quarkus gives it). With addDefaultSources() the test first asserts that
  EDS_INSECURE_REQUESTS is not set in the environment of the run (clear message); without it the guard is not needed.
- Must stay green unchanged: SecureTransportConfigTest, TlsKeySelectionTest, and the eds-quarkus suite. CHANGED (named): TransportPolicyTest
  .testTheChoiceOfThePlainPortFollowsTheDisabledMode (lines 105-117) does `new PlainHttpSelection()` and uses it as a ConfigSource;
  once the class is a ConfigSourceFactory the eds-quarkus tests do not compile. The test is rewritten: its forHttpLayer assertions
  stay in TransportPolicyTest, its source assertions (key, value, ordinal 275, property names) move to PlainHttpSelectionTest as
  assertions on getConfigSources(context) (the TlsKeySelectionTest style, with a ConfigSourceContext stub). The rest of
  TransportPolicyTest is unchanged.
- The real assembly: criterion 5, by hand, mandatory.
- Load test: the 15 minute run does NOT apply. Ruling of the coordinator (2026-12-11): the exemption stands, the change is start-time
  only with no request-path code. DOD-LEVELS.md:219 makes it a gate for a change to "the limits, the streams, the HTTP
  layer or the transactions"; this change touches the HTTP layer only in the start (which source gives one key and one refusal
  before the router is built), adds no code to the request path, no filter, no limit, no stream, no transaction. check() of
  SecureTransport is untouched. Budget: 0 load tests. If the reviewer reads the DOD wording as binding, one run is cheap, but the
  author does not see what it could show.
Size: PlainHttpSelection.java (about 50 lines changed), one services file moved, SecureTransport.java (about 30 lines added),
TlsKeySelection.java (comment, 2 lines), two new test classes (about 200 lines), TransportPolicyTest (one test rewritten, about 12
lines), and the documents of criterion 7 (list there), FINDINGS.md (R9-HTTP-1 and R9-HTTP-8 leave; the 2026-12-10 follow-up line is removed).

Acceptance criteria
 1. Built with addDiscoveredSources() and the real application.properties (ordinal 250, whose line 94 reads ${EDS_INSECURE_REQUESTS:}):
    with eds.insecure.requests=disabled given by (i) a plain properties source at ordinal 260 (the place of config/application.properties;
    the name eds.insecure.requests), (ii) an env-style source at ordinal 295 holding EDS_INSECURE_REQUESTS=disabled (the .env file is
    that kind of source), and (iii) a profile value %prod.eds.insecure.requests in a source at ordinal 260 with the profile "prod",
    none of them a system property or the environment, quarkus.http.insecure-requests resolves to "disabled". Ordinals below 250 are
    shadowed by line 94 and would fail after the fix: they are not used (see the note under The check).
    Test: PlainHttpSelectionTest (new), three cases. Fails on the base.
 2. With the value "enabled", "redirect", blank or absent from such a source it resolves to "enabled"; " Disabled " (spaces, case)
    resolves to "disabled". Test: same class.
 3. A system property eds.insecure.requests=disabled still resolves to "disabled": the test adds an explicit system-properties source
    to the builder (the builder has no default sources), or sets the property with System.setProperty inside try/finally and clears
    it. Test: same class. Passes on the base (guards what must stay).
 4. Ordinals. The selection is given by a plain source at 260 (this fails on the base, so no "passes on the base" is claimed for it).
    (a) An explicit quarkus.http.insecure-requests from a source ABOVE 275 (300) still wins over the selection: the config says "enabled".
    This case passes on the base when the selection comes from a system property (the old way): the test uses that for this case, as a
    guard. (b) An explicit quarkus.http.insecure-requests from a source BELOW 275 (260 or less) is overridden: selection disabled, source
    enabled gives "disabled"; fails on the base when the selection comes from the plain source of 260, passes with a system property.
    Test: same class.
 5. MANDATORY, by hand, once, in the evidence of the ticket (commands and what was seen; a run which was not made is not done). In a
    clean directory D (the working directory of the process: a .env is read from there), with the JAR built
    (eds-quarkus/target/eds-rune.jar), a self-signed P-384 certificate and key (openssl ecparam -name secp384r1 -genkey -noout
    -out key.pem; openssl req -new -x509 -key key.pem -out cert.pem -days 2 -subj /CN=localhost), the test database
    (EDS_TEST_STONE=true as RUNNING.md :280), nothing of EDS_INSECURE_REQUESTS, EDS_TLS_*, QUARKUS_HTTP_* in the shell, and ports 8080
    and 8443 free (ss -ltn first). Port 9000 (the management interface, plain, 127.0.0.1) always listens: "nothing listens" below
    means 8080 and 8443. The stone is started in the background and stopped by its PID (never pkill). For each refusal poll
    ss -ltn every 0.1 s from the start until the process ends and see that 8080 is never listed; the exit code is non-zero (1 was
    observed in the probe).
    a) .env in D: EDS_INSECURE_REQUESTS=disabled, EDS_TLS_CERT=$D/cert.pem, EDS_TLS_KEY=$D/key.pem; cd $D; EDS_TEST_STONE=true java -jar
       <path>/eds-rune.jar. Expected: starts; 8443 listens, 8080 does not; curl -sk https://localhost:8443/ answers 200; curl -s
       --max-time 3 http://localhost:8080/ exits 7 (connection refused).
    b) Stop. The same .env without the two TLS lines. Expected: exit non-zero, the message of case 2 (needs a TLS certificate); 8080
       and 8443 never listen.
    c) Stop. No .env; the three lines in $D/ext.properties; run with -Dsmallrye.config.locations=$D/ext.properties (the property
       the library reads; quarkus.config.locations is what RUNNING.md :288-294 documents and is mapped to it by Quarkus: use
       -Dquarkus.config.locations as well in a second run and report both if they differ). Expected: exit non-zero, the message of
       case 1 (the HTTP layer has quarkus.http.insecure-requests=(not set)); 8080 never listens. Order of the checks: case 1 comes
       first, so it is the one seen here.
    c2) Sub-case of c with only the two TLS lines in ext.properties (no EDS_INSECURE_REQUESTS): exit non-zero, the message of case 3.
    d) Control: no .env, no variables, no file: starts and listens on 8080, as before.
    e) The recommended route config/application.properties (ordinal 260; it failed on the base): $D/config/application.properties with
       the three lines of a (as eds.insecure.requests=disabled, EDS_TLS_CERT=..., EDS_TLS_KEY=... or the names the file route
       accepts, as the implementer finds them and writes down), no .env. Expected: as a). Then without the two TLS lines: as b).
 6. SecureTransportConfigTest and TlsKeySelectionTest are green unchanged; TransportPolicyTest is green with ONE changed test (the
    rewrite named in the proof plan; every other test of it unchanged); and the eds-quarkus suite is green with the counts reported.
 7. The documents say, and only say: "disabled opens no plain application port (8080)" (the management interface at 127.0.0.1:9000 is
    separate and stays); a file given by quarkus.config.locations can not carry EDS_INSECURE_REQUESTS, EDS_TLS_CERT or EDS_TLS_KEY (the
    stone refuses to start and says so; use the environment, a .env file in the working directory, or application.properties);
    "disabled" without a certificate stops the start. Documents to change, each read by the reviewer and quoting the messages word
    for word: RUNNING.md :317 (the table row) and :288-294; accessories/design/SECURITY.md :461 and :470; application.properties
    comments at lines 68-71 and 88-93; accessories/podman/stone help text at :780-785; eds-cli/internal/stonesettings/hints.go:56
    ("disabled" now needs a certificate) with hints_test.go, which checks the RUNNING.md row against the hint's RowWords (keep those
    words consistent; run that Go test once: nice -n 19 env GOMAXPROCS=2 go test ./internal/stonesettings/...); FINDINGS.md section
    bodies at :547 and :711 (removed with the rows) and the mention at :969 (read, change only if it names these rows); the Javadoc of
    PlainHttpSelection (the ordinal sentence, now a factory) and the @throws of the SecureTransport constructor (the three new refusals).
 8. The locations case: with eds.insecure.requests=disabled given only by a file named by smallrye.config.locations (a temp file; the
    property is a plain source of the builder; a plain SmallRyeConfigBuilder does NOT process quarkus.config.locations, so using that
    name would load nothing and the test would pass vacuously), with addDiscoveredSources() and the real application.properties:
    first assert the file IS loaded (config.getConfigValue("eds.insecure.requests").getValue() is "disabled" and its source name is
    the file's) and that the HTTP layer value is not "disabled" (the blind spot is real); then new SecureTransport(config) throws
    IllegalStateException with the message of case 1 (names "(not set)" or the value found). The same when
    QUARKUS_HTTP_INSECURE_REQUESTS=enabled is an env-style source of ordinal 300 (a contradiction refuses; the raw value is named).
    Test: SecureTransportStartCheckTest (new). Fails on the base (the constructor makes the policy and returns).
 9. (R2 H2) With the selection disabled and no certificate (no EDS_TLS_CERT, EDS_TLS_KEY and no key store), the constructor throws
    IllegalStateException with the message of case 2; with a certificate and the selection disabled it does not throw and the policy
    answers PASS for a plain request as before. Test: same class. The throw fails on the base.
 9b. (TlsKeySelection blind spot) EDS_TLS_CERT and EDS_TLS_KEY both given only by a smallrye.config.locations file: the constructor
    throws IllegalStateException with the message of case 3; given by the environment, a .env-style source or application.properties
    it does not throw. Test: same class (the first case fails on the base: the stone would be plain HTTP; it uses smallrye.config.locations and first asserts,
    as in criterion 8, that the file is loaded and CERT_KEY is absent, so it cannot pass vacuously). With neither variable set, no
    throw, no message.
 10. PlainHttpSelection is no longer in META-INF/services/org.eclipse.microprofile.config.spi.ConfigSource and is in
    META-INF/services/io.smallrye.config.ConfigSourceFactory. Test: PlainHttpSelectionTest reads both resources through the class
    loader and asserts it (a missed registration would otherwise leave the stone with no selection at all: the default of "enabled"
    from the HTTP layer, with the check refusing the start, not a silent failure; criterion 1 would catch it too).

 11. (normalised comparison) With the selection disabled and an explicit QUARKUS_HTTP_INSECURE_REQUESTS=DISABLED, " Disabled " or
    "disabled" from an env-style source at 300 (the HTTP layer accepts all of them as disabled) and a certificate, the constructor does
    not throw. Blank or absent from the HTTP layer value prints "(not set)" in the message of case 1. Test: SecureTransportStartCheckTest.
 10b. The comment of TlsKeySelection (:63) no longer says the factory sees "the sources of lower priority": it says what the probe
    showed (plain and profile sources only, not a file of quarkus.config.locations). Check: read by the reviewer.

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

R2 record (designer's revision, 2026-12-11; to be reviewed again by a fresh reviewer before G2)
 H1 (a factory cannot see a quarkus.config.locations file): resolved by the start check (the owner's option a), kept together with
    b. L1 no longer says "whatever source", it says "works, or the stone does not start". The check compares the final
    eds.insecure.requests with the final quarkus.http.insecure-requests in the constructor of SecureTransport. Option d dropped
    (not needed once the start is refused); c still rejected. New criterion 8 proves it.
 H2 (disabled without a certificate now stops the start): named in L1, a message of its own (case 2), criterion 9, and the document
    sentence in criterion 7. TransportPolicy.of is deliberately not changed (its tests build disabled with a certificate, and the
    check needs the certificate decision of certificateOf anyway).
 H3 (TlsKeySelection precedent, wrong comment, same blind spot): the precedent is used as the reason b is not a new mechanism; the
    comment is corrected (criterion 10b); the blind spot is included in this ticket (case 3, criterion 9b) because it is the same
    mechanism and about 8 lines, and R9-HTTP-8 leaves FINDINGS.md with this ticket. If the owner wants the ticket narrower, case 3,
    9b and 10b are cut out together and R9-HTTP-8 stays; nothing else depends on them.
 H4 (criterion 5 is the only test of the real assembly): mandatory, "or not run" removed, with the exact command sequence of a to d
    and the expected result of each.
 H5 (load test): answered in the proof plan: it does not apply, with the reason (no request path, filter, limit, stream or
    transaction is touched); budget 0 load tests.
 Criteria changes: 1 built with addDiscoveredSources() and the real application.properties, with the plain, the env-style at 295 and
    the %profile case; 4 the below-275 override added (above-275 kept); 5 as H4; 7 reworded to the resolution of H1 and quoting the
    messages; 8, 9, 10 added as named by the review; 9b and 10b added for H3. Criteria 2, 3, 6 unchanged (6 now names
    TlsKeySelectionTest too).
 Second review (independent, 2026-12-11): ACCEPTED ONCE NAMED CHANGES ARE MADE. Probes confirmed: quarkus.http.insecure-requests is
    RUN_TIME and readable in the SecureTransport constructor; the plain socket is not bound there (the "bound for a few milliseconds"
    caveat is deleted); addDiscoveredSources() works in a unit test; the factory does not see a smallrye.config.locations file; reading
    eds.insecure.requests is enough for the factory. What changed per finding:
  1 (blocking, TransportPolicyTest does not compile): the rewrite of testTheChoiceOfThePlainPortFollowsTheDisabledMode is named; the
    "unchanged" claims in the proof plan, criterion 6 and the Size line are corrected.
  2 (wrong key in 8/9b): smallrye.config.locations, with the explanation and assertions that the file is loaded (no vacuous pass).
  3 (ordinal below 250 shadowed): criterion 1 uses 260 for (i) and (iii); the note under The check says 100-249 is ignored
    consistently, not a gap.
  4 (exact "disabled"): the check normalises through forHttpLayer; <got> prints the raw value or "(not set)"; criterion 11 added.
  5 (criteria 3, 4): the source of the selection is stated, "passes on the base" corrected per case, the system-property source named,
    the environment guard limited to addDefaultSources().
  6 (manual 5): 5e (config/application.properties) and c2 added; curl results, exit code, 0.1 s polling, free ports, port 9000, stop by
    PID, check order are written; c uses smallrye.config.locations first.
  7 (.env location): the working directory of the process, in both messages and in 5.
  8 ("no plain port"): "no plain application port (8080)" in criterion 7.
  9 (documents): the list is in criterion 7 (application.properties, podman stone, hints.go and hints_test.go, FINDINGS bodies and
    :969, the Javadocs, SECURITY.md :470).
  10 (load test): recorded as the coordinator's ruling in the proof plan.
 Left uncertain: the exact key names the config/application.properties route accepts for EDS_TLS_CERT and EDS_TLS_KEY (5e: the
    implementer writes down what works; if a name does not work in that file it is a finding, not a silent change).
