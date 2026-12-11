Ticket:     R9-DATA-1: a sealed time in the hour the clock skips in spring breaks its row
Why:        A Circle or an account must never fail its own seal because of the hour at which something was written.
            Today a rotation due date or an invitation expiry whose UTC wall clock reads as an hour which the zone of
            the JVM skips (02:00-02:59 on the last Sunday of March in Europe/Berlin, which the image sets) is stored an
            hour later than it was sealed: the Circle answers INTEGRITY_ERROR to all its Trustees until the operator
            reseals. No attacker is needed.
Scope:      stone (eds-core tests, eds-quarkus configuration), ops (image, scripts), documents.   Relevance: fix first
Budget:     default (4 hours, 3 load tests)
Acceptance (owner, 2026-12-10): "UTC, but also apply the JVM setting - a bit of a double fix, but it is nice to be
            consistent": the times are handled as UTC all the way, and the JVM runs in UTC as well.

L1 Requirement
- Must hold: a LocalDateTime of an entity is stored with exactly the digits it holds (the stone's convention: the UTC
  wall clock, Utilities.newDate()), whatever the zone of the JVM, and read back the same; so a seal over it holds.
- Must stay: what existing rows hold (no value moves); the sweep of expired Sessions and invitations compares with the
  stone's UTC time (ExpirySweepZoneTest); H2 and PostgreSQL behave the same.
- Affected: every entity with a LocalDateTime (all of them: added, altered; sealed: eds_circles.rotate_circle_key_due,
  eds_members.invitation_expire), both persistence units of eds-quarkus (pg, h2), the test unit of eds-core, the image
  and the scripts which start a stone, RUNNING.md.
- Open questions: none (the owner chose both fixes).

L2 Solution
Options
 a. Accept and document. Rejected: a Circle which locks itself once a year without an attacker.
 b. hibernate.jdbc.time_zone=UTC alone. Rejected: Hibernate still converts through Timestamp.valueOf in the zone of
    the JVM first (the skipped hour is lost there), and every stored value would move by the zone's offset.
 c. Direct java.time binding: hibernate.type.java_time_use_direct_jdbc=true. The LocalDateTime goes to the driver as
    it is (setObject / getObject), no zone arithmetic. Stored digits stay as they are. Surface: one property in three
    persistence units; in Quarkus it is passed through quarkus.hibernate-orm.<unit>.unsupported-properties, which logs
    a warning at the start. Undone by removing the property. Exists in Hibernate 6.6.40 (eds-core tests) and 7.4.9
    (the stone).
 d. The JVM in UTC: -Duser.timezone=UTC in the ENTRYPOINT of the image, no TZ in the image, eds.sh and stone no longer
    pass TZ. Holds only where the image starts the stone; the log times become UTC. Undone by removing the flag.
Chosen: c and d together (the owner's choice). c is the fix which holds for every way a stone is started; d makes the
whole stone consistent and removes the dependence on the zone of the host for a stone in the image.
Proof plan
- The failing case exists and was run on the unchanged code: eds-core SealedTimeZoneTest (branch iteration/round-9),
  run with -Duser.timezone=Pacific/Auckland: both tests end in RecordIntegrityException. With the property added to
  eds-core/src/test/resources/META-INF/persistence.xml both pass, and ExpirySweepZoneTest stays green.
- Must stay green: the whole eds-core suite in the default zone; eds-quarkus tests; FitNesse; the flow step.
- Cannot be tested here without PostgreSQL: criterion 5 (run once with the PostgreSQL container, or reported as not run).
Size: persistence.xml (1 line), application.properties (2 lines), eds-core/pom.xml (the zone execution runs a second
class), 1 new test class in eds-core, 1 new test in eds-quarkus, Containerfile (2-4 lines), eds.sh and stone (1-2 lines
each), RUNNING.md and SECURITY.md (a paragraph), FINDINGS.md (the row leaves). About 150 lines with the tests.

Acceptance criteria
 1. In a JVM whose zone skips the hour, a Circle whose rotation due date lies in that hour is stored, loaded again and
    passes its seal, and the date read is the date written.
    Test: eds-core SealedTimeZoneTest.testTheDueDateOfARotationInTheSkippedHourIsStoredAsSealed (zone execution).
    Fails on the base (RecordIntegrityException).
 2. The same for the invitation expiry of an account.
    Test: SealedTimeZoneTest.testTheExpiryOfAnInvitationInTheSkippedHourIsStoredAsSealed. Fails on the base.
 3. No stored value moves: in the zone execution (a JVM 12 or 13 hours east of UTC), a time written through an entity
    is found in the column with the same digits when the column is read as text by a native query, and a time put into
    the column by a native SQL literal is read through the entity with the same digits.
    Test: SealedTimeZoneTest (two more tests). Passes on the base for an hour which exists (it guards what must stay).
 4. The sweep of expired Sessions and invitations is unchanged: ExpirySweepZoneTest green in the zone execution, and
    both classes run in that execution (eds-core/pom.xml).
 5. On PostgreSQL criteria 1 and 3 hold. Check: SealedTimeZoneTest's cases run against the PostgreSQL container of
    the -Pit profile (a PostgreSQL variant of the class, as the other *PostgresTest classes), or reported as not run.
 6. Both persistence units of the stone bind java.time directly.
    Test: eds-quarkus, a @QuarkusTest which reads the property of the active unit's EntityManagerFactory
    (hibernate.type.java_time_use_direct_jdbc is true). Fails on the base.
 7. The image starts the JVM in UTC and sets no zone of its own: the ENTRYPOINT of accessories/podman/Containerfile
    holds -Duser.timezone=UTC, and neither the Containerfile, eds.sh nor the stone script sets or passes TZ.
    Test: eds-core, a script test beside ScriptsProxyTest which reads the three files. Fails on the base.
 8. The whole suite of eds-core (default zone) and of eds-quarkus is green on the final commit.
 9. RUNNING.md says that the stone runs and logs in UTC and that stored times are UTC whatever the host's zone; no
    document still tells the operator to set TZ for the stone. Check: read by the reviewer.

R2 (independent reviewer, 2026-12-10, at 3fd05031): ACCEPTED ONCE THE NAMED CHANGES ARE MADE. G2: open.
The problem and the proof were run and hold (base: 2 errors, RecordIntegrityException; with the property: green;
PostgreSQL 18 with pgjdbc 42.7.13: setObject(LocalDateTime) keeps 02:30, setTimestamp stores 03:30).
Findings to resolve before G2:
 D1. The property does not reach a LocalDateTime bound to a NATIVE query: CommonDao.beginAttempt (:1283-1308) binds
     :now, :windowStart, :lockedUntil into eds_members.first_failed_at / locked_until; shown on H2 with 6.6.40 (stored
     03:30), read the same in 7.4.9. Unsealed columns: the login lock window is an hour off in the skipped hour on a
     JVM which is not in UTC. Resolve: bind with an explicit type and add a criterion and test, or accept in writing
     (option d covers it in the image).
 D2. Criterion 6 must assert the mapped JDBC type of the two sealed attributes in the stone's metamodel (or the
     behaviour), not the property map: the setting is @Incubating and the Quarkus passthrough has a build-time and a
     run-time half.
 D3. The pg unit and PostgreSQL may never be checked: criterion 5 becomes mandatory under -Pit, criterion 6 covers
     both quarkus.hibernate-orm.pg and .h2 lines.
 D4. Mixed versions on one database: an old stone reads a skipped-hour value an hour late and fails the seal of a
     row a new stone wrote in that hour. One sentence in the note and RUNNING.md, or accepted in writing.
 D5. The Containerfile sets the zone in three places (ENV TZ, /etc/localtime, /etc/timezone, tzdata): criterion 7
     names all; the PostgreSQL session zone follows the JVM, so DEFAULT CURRENT_TIMESTAMP (eds_versions.installed)
     becomes UTC.
 D6. RUNNING.md :2330-2332 names ExpirySweepZoneTest as the one test of the zone execution; the start logs a WARN
     "sets unsupported properties" per active unit, to be named as expected; SealedTimeZoneTest must be excluded
     from default-test in eds-core/pom.xml.
Criteria: 1, 2 approved. 3: the read-back is a scalar select or an unsealed column (a native literal into a sealed
column fails the seal). 4: name every class of the zone execution and the exclusion. 5: no "or not run". 6: see D2,
D3. 7: see D5. 8: add ./eds.sh build --test (FitNesse, the flow step) and say whether the load test applies.
9: add RUNNING.md :2330, the warning and the upgrade sentence. Add 10: the native-query path (D1). Add 11: no schema
change (SchemaFingerprintTest green).
