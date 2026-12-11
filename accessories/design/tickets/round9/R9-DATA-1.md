Ticket:     R9-DATA-1: a sealed time in the hour the clock skips in spring breaks its row
Why:        A Circle or an account must never fail its own seal because of the hour at which something was written.
            Today a rotation due date or an invitation expiry whose UTC wall clock reads as an hour which the zone of
            the JVM skips (02:00-02:59 on the last Sunday of March in Europe/Berlin, which the image sets) is stored an
            hour later than it was sealed: the Circle answers INTEGRITY_ERROR to all its Trustees until the operator
            reseals. No attacker is needed.
Scope:      stone (eds-core: CommonDao and tests; eds-quarkus configuration), ops (image, scripts), documents.   Relevance: fix first
Budget:     default (4 hours, 3 load tests)
Acceptance (owner, 2026-12-10): "UTC, but also apply the JVM setting - a bit of a double fix, but it is nice to be
            consistent": the times are handled as UTC all the way, and the JVM runs in UTC as well.
            Owner decision 2026-12-11: "We stick to UTC for everything Stone related; converting to local time zones
            happens in Rune/Tolk, never in the Stone." So no value in the stone is ever zone-converted: not by an
            entity, not by a native query, not by a default of the database session.

L1 Requirement
- Must hold: a LocalDateTime of the stone is stored with exactly the digits it holds (the stone's convention: the UTC
  wall clock, Utilities.newDate(), eds-api/.../common/Utilities.java:53, Clock.systemUTC()), whatever the zone of the
  JVM, and read back the same: through an entity (so a seal over it holds) and through a native query (the lock
  columns). Nothing in the stone converts a time to a local zone; that is for Rune and Tolk.
- Must stay: no stored value moves. Checked in the code: today the entity path binds through Timestamp.valueOf and the
  driver converts back in the same default zone, so the digits written equal the ldt digits except in the skipped hour;
  direct binding writes the same digits. So a database written before this change reads the same after it (only a value
  which was already shifted by the skipped hour stays as it is; there is none to repair, clean break, no migration).
  The sweep of expired Sessions and invitations compares with the stone's UTC time (ExpirySweepZoneTest); H2 and
  PostgreSQL behave the same.
- Affected: every entity with a LocalDateTime (sealed: eds_circles.rotate_circle_key_due, eds_members.invitation_expire),
  the native update of the login lock (CommonDao.beginAttempt, CommonDao.java:1283-1308, called from
  AuthAttempts.begin, AuthAttempts.java:157-158, on every authentication while the lock is on) which writes the
  unsealed eds_members.first_failed_at and locked_until, both persistence units of eds-quarkus (pg, h2:
  application.properties:59-66), the test unit of eds-core (src/test/resources/META-INF/persistence.xml, the only
  persistence.xml), the image (accessories/podman/Containerfile:31-38, :75), eds.sh:987 (-e TZ=Europe/Berlin), the stone
  script accessories/podman/stone:1574 (-e TZ from the host's /etc/timezone or the setting TZ), RUNNING.md.
  The session zone of the database follows the JVM (pgjdbc sends it), so the DEFAULT CURRENT_TIMESTAMP columns
  (eds-schema.sql:89 eds_versions.installed, and added/altered :123 and on) are in the zone of the JVM today and become
  UTC with option d; the entities set added/altered themselves, so only eds_versions.installed is visible. That is a
  change of one informational column for a stone started after the change and no stored value moves.
- Mixed versions (R2 D4): a stone from before this change on the same database, running in a JVM which skips the hour,
  reads a skipped-hour value which a new stone wrote one hour late and fails the seal. Clean break and one stone per
  database (the other stone is the same version): during an upgrade, stones on one database are stopped and upgraded
  together; RUNNING.md says so in one sentence. Not a mechanism.
- Open questions: none (the owner chose both fixes and, 2026-12-11, UTC for everything in the stone).

L2 Solution
Options
 a. Accept and document. Rejected: a Circle which locks itself once a year without an attacker.
 b. hibernate.jdbc.time_zone=UTC alone. Rejected: Hibernate still converts through Timestamp.valueOf in the zone of
    the JVM first (the skipped hour is lost there), and every stored value would move by the zone's offset.
 c. Direct java.time binding: hibernate.type.java_time_use_direct_jdbc=true. The LocalDateTime of an entity goes to
    the driver as it is (setObject / getObject), no zone arithmetic. Stored digits stay as they are. Surface: one
    property in the test unit and in the two Quarkus units, where it passes through
    quarkus.hibernate-orm.<unit>.unsupported-properties (the start logs a WARN "sets unsupported properties" per active
    unit: expected, named in RUNNING.md). Undone by removing the property. Exists in Hibernate 6.6.40 (eds-core tests)
    and 7.4.9 (the stone). It does not reach a native query (R2 D1, shown on H2: stored 03:30).
 d. The JVM in UTC: -Duser.timezone=UTC in the ENTRYPOINT of the image (before -jar), no zone of its own in the image
    (no ENV TZ, no /etc/localtime, no /etc/timezone, no tzdata), eds.sh and stone pass no TZ. Holds only where the image
    starts the stone; the log times and the session zone of the database become UTC. Undone by restoring the lines.
 e. The three parameters of CommonDao.beginAttempt bound through the JDBC driver (D1, second R2). Tried and
    rejected, RUN by the second R2 (H2 2.4.240 and PostgreSQL 18, Hibernate 6.6.40 and 7.4.9, Europe/Berlin,
    2027-03-28T02:30): an explicit Hibernate type on setParameter (plain, StandardBasicTypes.LOCAL_DATE_TIME,
    LocalDateTime.class, standardBasicTypeForJavaType(LocalDateTime.class), also with java_time_use_direct_jdbc=true)
    all store 03:30, as the base does. Only Session.doWork with PreparedStatement.setObject(i, LocalDateTime) stores
    02:30, with and without the property. THE DESIGN: both statements of beginAttempt run through
    entityManager.unwrap(Session.class).doWork (the precedent is LockTimeout, CommonDao/LockTimeout :133, :145).
    - The SQL becomes positional: ":windowStart" occurs twice and ":now" three times in statement 1 (CommonDao.java:1286-1292),
      so every occurrence is bound by index; a small private helper in CommonDao binds a list of values by index
      (setObject for LocalDateTime, setLong/setInt for the Id and max). The statements and the order of the two stay;
      "the same SQL" is only approximately true: the text changes from named to "?" and nothing else.
    - A JPA createNativeQuery flushes pending entity changes first; doWork does not. beginAttempt must keep that
      behaviour: call entityManager.flush() before the first doWork (the caller AuthAttempts.begin may hold a loaded
      member whose changes the update must see, and the first statement locks the row).
    - Surface: CommonDao only; same locks and statement order (LockSiteGuardTest is a source-text scan: its entry
      "beginAttempt" at LockSiteGuardTest.java:165 in UNGUARDED_WRITES stays true; it is run and counted in the L4
      record); no new setting, error or answer.
Result of the search for other time bindings: CommonDao.beginAttempt is the only native or JDBC time binding of
the stone; all others are JPQL parameters typed from the attribute, so the property reaches them.
Chosen: c, d and e (the doWork binding) together (the owner's choice for c and d; e because c does not reach the native query and the owner
ruled on 2026-12-11 that nothing in the stone is zone-converted, so it is a fix with a test, not an acceptance in
writing). d still makes a stone in the image consistent; c and e hold for every way a stone is started.
Proof plan
- The failing cases, run on the unchanged code: eds-core SealedTimeZoneTest (branch iteration/round-9; the proof is
  in R9-DATA-1-proof/), run with -Duser.timezone=Pacific/Auckland: both tests end in RecordIntegrityException; with the
  property added to eds-core/src/test/resources/META-INF/persistence.xml (R9-DATA-1-proof/persistence.patch) both pass,
  and ExpirySweepZoneTest stays green. For the native query (criterion 10, new): written first, it must fail on the
  base with the text 2027-09-26 03:30, as R2 showed.
- Must stay green: the whole eds-core suite in the default zone; eds-quarkus tests; SchemaFingerprintTest; FitNesse;
  the flow step; AuthenticationLimitTest (the lock behaviour in the default zone).
- Needs PostgreSQL: criterion 5, run with -Pit and mandatory (below).
Size: persistence.xml (1 line), application.properties (2 lines, one per unit), CommonDao.beginAttempt (about 30
lines with the binding helper and the flush), eds-core/pom.xml (the zone execution runs three classes; default-test excludes them), eds-core tests: the
proof class split into AbstractSealedTimeZoneTest + SealedTimeZoneTest (H2) + SealedTimeZonePostgresTest (the pattern of
AbstractPqcSizesTest / PqcSizesPostgresTest, LockDatabase.postgresql), 1 new test in eds-quarkus, 1 script test in
eds-core, Containerfile (remove 4 lines, add 1 flag), eds.sh and stone (1 line each), RUNNING.md (a paragraph), FINDINGS.md
(row :17 leaves, the finding block :533-536 leaves, the OPS item "(k) TZ=Europe/Berlin in the image" at :1074 is removed or
marked closed, tickets/round9/tools/head.md :17 repeats the row, and the owner-decision bullet "The time zone" is corrected: direct binding moves no value, it does not
change what development databases hold). About 250 lines with the tests.

Budget and load test: default budget. The 15 minute load test APPLIES, one of the three: DOD-LEVELS.md makes it a gate
before the commit for a change to the limits, the streams, the HTTP layer or the transactions, and this change rewrites the statement of the login lock (a limit) which runs on the authentication path (positional
JDBC binding through doWork instead of a JPA native query). It is one of the three loads of the budget. Run it once on the tree to be committed: 16 users, -Deds.load.pool=40, 0 FAILED
(RUNNING.md, "The two load profiles"); the realistic profile (about 10 users, default pool) is run with it, as for an
iteration. It is a regression guard for throughput and errors; it is not a proof of the time behaviour (the load
harness runs in the host's zone and the unit tests prove that).

Acceptance criteria
 1. In a JVM whose zone skips the hour, a Circle whose rotation due date lies in that hour is stored, loaded again and
    passes its seal, and the date read is the date written.
    Test: eds-core SealedTimeZoneTest.testTheDueDateOfARotationInTheSkippedHourIsStoredAsSealed (zone execution).
    Fails on the base (RecordIntegrityException).
 2. The same for the invitation expiry of an account.
    Test: SealedTimeZoneTest.testTheExpiryOfAnInvitationInTheSkippedHourIsStoredAsSealed. Fails on the base.
 3. No stored value moves, in the zone execution (Pacific/Auckland, 12 or 13 hours east of UTC), on a time which exists
    (2027-06-15T10:15:30): (a) the due date written through the entity CircleEntity.rotateCircleKeyDue is found with the
    same digits when the column is read as text by a native scalar select
    (select cast(rotate_circle_key_due as varchar) from eds_circles where id = :id); (b) a time put into an unsealed
    column by a native update with a SQL literal (eds_members.first_failed_at, which no entity maps) is read back by a
    native select with the same digits. A native literal into a sealed column is not a case: it fails the seal by design.
    Test: SealedTimeZoneTest, two more tests. They pass on the base for an hour which exists (they guard what must stay).
 4. The sweep of expired Sessions and invitations is unchanged: ExpirySweepZoneTest green. The zone execution
    "zone-east-of-utc" of eds-core/pom.xml runs exactly these classes: ExpirySweepZoneTest, SealedTimeZoneTest and
    SealedTimeZonePostgresTest (a <test> list, comma separated), and the execution "default-test" excludes all three
    (**/ExpirySweepZoneTest.java, **/SealedTimeZoneTest.java, **/SealedTimeZonePostgresTest.java, and the abstract
    class is not run on its own). Check: mvn -pl eds-core test shows the three classes in the log of the execution
    zone-east-of-utc and in no other; the count of tests of default-test falls by the number of tests of these classes. forkCount 8 and parallel methods
    (eds-core/pom.xml:135-137) apply to the zone execution too: the classes must not share state beyond their own database.
 5. On PostgreSQL criteria 1, 2 and 3 hold; mandatory, not "or not run". Test:
    SealedTimeZonePostgresTest (same cases as the H2 class through the abstract class), run by mvn -pl eds-core verify -Pit
    (the container of accessories/test/postgres.sh) in the zone execution. Check: the surefire report of that execution
    lists SealedTimeZonePostgresTest with 0 skipped (the class has assumeTrue on the URL, so a skipped class is a failure of
    this criterion, not a pass). Without -Pit the class skips; the criterion is not met until the -Pit run is in the L4
    record with its counts and the 0 skipped (that the -Pit system property reaches the zone execution is untested).
 6. Both persistence units of the stone map the two sealed attributes to a direct java.time binding. Test: eds-quarkus,
    two @QuarkusTest classes, one per unit, so the application.properties lines for quarkus.hibernate-orm.h2 and
    quarkus.hibernate-orm.pg are each covered. In each: inject the unit's EntityManager (@PersistenceUnit("h2") /
    ("pg")), unwrap SessionFactoryImplementor, and assert that
    getMappingMetamodel().getEntityDescriptor(CircleEntity.class).findAttributeMapping("rotateCircleKeyDue")
    .getSingleJdbcMapping().getJdbcType() is an instance of LocalDateTimeJdbcType (TimestampJdbcType without the
    property), and the same for MemberEntity.invitationExpire. The property map is not asserted; no behavioural
    fallback (verified by the second R2 to work). The pg half needs no PostgreSQL: a @TestProfile sets the System
    property eds.db.url=jdbc:postgresql://127.0.0.1:1/eds and the app starts with only WARNs. Isolation: the System
    property is set in a QuarkusTestResourceLifecycleManager (start sets, stop clears) rather than in
    getConfigOverrides(), as DatabaseSelection.configuredUrl() reads the System property and a leak would reach other
    @QuarkusTest classes; the class is marked @ResourceLock(Resources.SYSTEM_PROPERTIES) like DatabaseStartupTest.
    The h2 half is a separate class without the profile. Fails on the base.
 7. The image starts the JVM in UTC and sets no zone of its own. Test: eds-core, a script test beside ScriptsProxyTest
    (same FILES idea, root = Path.of("..")): accessories/podman/Containerfile has the ENTRYPOINT (:75, exec form)
    ["java","-Duser.timezone=UTC","-jar","/app/eds.jar"], and no line matching TZ, /etc/localtime, /etc/timezone or tzdata; eds.sh and
    accessories/podman/stone contain no TZ= (and the stone script no TZ setting). Fails on the base. The
    comment at Containerfile:31-33 ("Set timezone. ...") is reworded in the same change to say only what the apk upgrade
    line does. The flag stays although the image sets no zone, because it beats an operator's -e TZ=... .
 8. The whole suite of eds-core (default zone) and of eds-quarkus is green on the final commit, and so is
    ./eds.sh build --test (the unit tests, FitNesse, the flow step flow-gate.sh), with the numbers from the logs in the
    L4 record. The 15 minute load test applies (above): 0 FAILED on the tree to be committed.
 9. RUNNING.md says: the stone runs and logs in UTC and stored times are UTC whatever the zone of the host (and times
    shown in a local zone are made by Rune and Tolk); no document tells the operator to set TZ for the stone (true today for RUNNING.md: the work is the
    new statements; checked: accessories/design/TOLK.md:531 is Tolk's calendar zone, not the stone's; SECURITY.md needs
    nothing). The RUNNING.md paragraph on the zone execution, now at lines 2355-2358, names all three classes, not only
    ExpirySweepZoneTest); the WARN "Persistence-unit [h2] (or [pg]) sets unsupported properties" at the start (only for the active unit; both
    spellings) is named as expected; one sentence says
    that stones on one database are upgraded together (D4). Check: read by the reviewer, plus grep of RUNNING.md,
    README.md and accessories/design for "TZ" in an instruction to set it.
10. The native-query path: the three parameters of CommonDao.beginAttempt (:now, :windowStart, :lockedUntil) are stored
    with the digits they hold. Test: eds-core SealedTimeZoneTest (and the PostgreSQL class), zone execution, in this
    order for one account: (1) beginAttempt(id, SKIPPED, SKIPPED.minusMinutes(15), 1, SKIPPED.plusMinutes(15)) with
    SKIPPED = 2027-09-26T02:30 (the hour Auckland skips) returns true; (2) a native select
    cast(first_failed_at as varchar), cast(locked_until as varchar) from eds_members reads 2027-09-26 02:30:00... and
    2027-09-26 02:45:00... (not 03:30 / 03:45); (3) beginAttempt at 02:44 returns false (locked); (4) beginAttempt at
    02:46 returns true (the lock has ended). The text check (2) runs before (3) and (4); (3) before (4), as (4) clears
    the lock. Fails on the base two ways: locked_until reads 03:45 and (4) returns false. The rest of the behaviour is
    guarded by AuthenticationLimitTest, unchanged; LockSiteGuardTest is run (criterion 8).
11. No schema change: the column types stay TIMESTAMP; eds-schema.sql and eds-schema-v4.golden.sql are not touched and
    SchemaFingerprintTest (eds-core/src/test/java/net/haugr/eds/core/model/SchemaFingerprintTest.java) is green
    unchanged; PostgresSchemaTest under -Pit is green. No migration is added (clean break). Check: git diff shows no
    change under META-INF/eds-schema.sql or src/test/resources/schema/, and the two tests pass.

R2 (independent reviewer, 2026-12-10, at 3fd05031): ACCEPTED ONCE THE NAMED CHANGES ARE MADE. G2: open until the
second R2 on this revision (below). The problem and the proof were run and hold (base: 2 errors,
RecordIntegrityException; with the property: green; PostgreSQL 18 with pgjdbc 42.7.13: setObject(LocalDateTime) keeps
02:30, setTimestamp stores 03:30). The findings and what this revision did are in "R2 record".

R2 record (revision of 2026-12-11, by the designer; the reviewer judges it again)
 D1 (native query not reached by the property): CONFIRMED by reading (CommonDao.java:1283-1308 binds three
    LocalDateTime parameters into unsealed columns; the property configures the mapped attribute types, not a
    parameter whose type is inferred). Resolved by option e and criterion 10 with a test; the owner's decision of
    2026-12-11 turned the "accept in writing" branch into a fix. Not run here: which of e1 / e2 is needed.
 D2 (criterion 6 asserted the property map): accepted. Criterion 6 asserts the mapped type of the two sealed attributes
    in the metamodel (or the behaviour), not the map.
 D3 (pg unit and PostgreSQL may never be checked): accepted. Criterion 5 is mandatory under -Pit with 0 skipped;
    criterion 6 covers both units. Detail found while verifying: the existing *PostgresTest classes use the pattern
    AbstractXTest + XPostgresTest with LockDatabase.postgresql(...), which builds the same "net.haugr.jpa" unit
    (LockDatabase.java:156), so the persistence.xml property is in force on PostgreSQL and a JPA-level test is
    possible; PostgresSchemaTest etc. use raw JDBC and would not have shown it.
 D4 (mixed versions): accepted as a statement, not a mechanism: L1 "Mixed versions" and criterion 9 (one sentence in
    RUNNING.md).
 D5 (Containerfile zone in three places): CONFIRMED (ENV TZ :34, tzdata :36, ln :37, echo :38) and widened: eds.sh:987
    and accessories/podman/stone:1574 also pass TZ (the second takes the host's /etc/timezone). Criterion 7 names all
    of them; the session-zone effect on DEFAULT CURRENT_TIMESTAMP (eds_versions.installed) is in L1.
 D6 (RUNNING.md line, WARN, exclusion): accepted. The R2 line numbers :2330-2332 are stale: the paragraph is now at
    :2355-2358 of RUNNING.md. Criterion 4 names every class and the exclusion; criterion 9 the WARN.
 Criteria 3-9 reworked, 10 and 11 added, as named by R2. Criterion 8 adds ./eds.sh build --test and the load test
 decision (applies, with the reason above). Criterion 3 narrowed to what can be read back (no native literal into a
 sealed column).
 Found while verifying, not in the R2 review: (1) FINDINGS.md "Owner decisions waiting" says UTC for the JVM and the
 JDBC binding "changes what existing development databases hold by the zone's offset"; that holds for option b
 (hibernate.jdbc.time_zone), not for the chosen direct binding, which moves no value: the bullet is corrected in the
 same commit. (2) The proof test class has to become abstract + two classes for criterion 5.
 Not verified here (no build run, by instruction): that e1 differs from the unchanged binding; the metamodel API of
 criterion 6; that the -Pit profile's systemPropertyVariables reach the zone execution (check in the first -Pit run).

R2 record, second review (independent, 2026-12-11; H2 2.4.240, PostgreSQL 18, Hibernate 6.6.40 and 7.4.9, Europe/Berlin)
 Verdict: accepted once the named changes are made. This revision made them:
 1 BLOCKING, e1 does not differ from the base: CONFIRMED by their probes (every explicit-type variant stores 03:30).
    e1 is struck and its failure is recorded as run; e2 (Session.doWork + setObject) is the design, with the positional
    SQL and index-binding helper, the flush before doWork, the LockTimeout precedent and the LockSiteGuardTest run.
 2 Verified OK: the property works in both Hibernate versions and touches only LocalDateTime; criterion 6 is now the
    metamodel check (instanceof LocalDateTimeJdbcType), the behavioural fallback is dropped; the pg half runs in a
    @QuarkusTest without PostgreSQL through eds.db.url, so it no longer waits for -Pit. The WARN is named for [h2] and
    [pg] in RUNNING.md (criterion 9).
 2b isolation: the System property is set by a QuarkusTestResourceLifecycleManager and the class takes
    @ResourceLock(Resources.SYSTEM_PROPERTIES); the h2 half is a separate class.
 3 Completeness: stated in L2 (beginAttempt is the only native/JDBC time binding).
 4 Criterion 10 now states the order; criterion 5 keeps the 0-skipped check in the L4 record; criterion 7 gives the exec
    form ENTRYPOINT, the reworded comment and why the flag stays; criterion 4 notes forkCount 8 and parallel methods.
 5 Load test: justified by the login-lock statement on the authentication path, one of the three loads.
 6 Documents: RUNNING.md has no TZ instruction today; the FINDINGS.md places, head.md :17 and TOLK.md :531 are listed
    in the size line and criterion 9.
 Left uncertain (not run here): the exact line numbers of LockTimeout (:133, :145) and FINDINGS.md (:533-536, :1074) are
 taken from the review, not re-read; the flush-before-doWork need is reasoned, the criterion 10 test and
 AuthenticationLimitTest decide it.
