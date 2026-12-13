Status:     L0, L1 and L2 written by the designer on 2026-12-13 from the code (feature/refactor, HEAD a355258a). R2 (design review) was done 2026-12-13 and is applied below (section "R2 applied"); G1/G2 are not passed. The designer built nothing in the repo; the R2 reviewer
            built B in a copy and ran it on Hibernate 6.6.40 only. Before R2: the claims about code below were read at the file and line given; the claims about runs (rates, the interleaving) are the investigator's
            and are marked as such. The investigator's report is in the session scratchpad (`stone-deadlock-integrity.md`, section B; `inv2/jdbc/ZScratchSealTest.java.txt`).
Ticket:     R10-DATA-2: a reader which straddles the end of a Circle Secret rotation gets a Trustee row without its previous key, fails the row seal, and raises a tamper alarm on a healthy database
Why:        When a Member leaves a Circle (and periodically) the Circle Secret is rotated, and about five seconds after the last object is moved the rotation ends and deletes the retiring
            key row. A request which reads Trustee rows at that moment can fail with INTEGRITY_ERROR ("a stored record failed its integrity check"), and the stone logs the ERROR line
            `row seal mismatch table=eds_trustees` and counts `integrityFailures`. The database is fine and a retry works, but an operator reads the line as tampering. In a group of
            about 50 people with active chats this happens at every rotation end with a concurrent reader of that Circle. An alarm which fires on a healthy database teaches the
            operator to ignore the alarm which says the promise is broken.
Scope:      the stone (eds-core: `TrusteeEntity`, its tests, PLAN.md/SECURITY.md text). Not Rune, not Tolk, not the contract, not the schema, not the seal format.
Relevance:  Medium (the investigator's rating; the designer agrees): no data is lost and no secret is exposed, but one request fails and a false tamper alarm is raised in normal use of
            a healthy group, with no ops person to tell the false from the true. It is not "fix first" (a retry works) and it is not an attacker case.
Budget:     not set by the owner. Estimate below: B alone 5 to 6 hours, B plus C 7 to 8 hours, plus the gate and one 15 minute load test. The default of DOD-LEVELS.md (4 hours, 3 load
            tests) is NOT enough for B plus C: the owner sets the budget (or takes B alone).
Acceptance (proposal, to be confirmed by the owner): "A request which reads a Circle while its rotation ends is served (B plus C); where a loader without the join is overtaken it is answered busy
            (retry) as a safety net; it never raises a row seal alarm and never answers INTEGRITY_ERROR on an intact database. A row which was really changed still fails its seal as before."

What the investigator said, checked in the code
 1. "RotationManager.end() sets previous_key to null on every Trustee, flushes, clears, deletes the retiring key row and commits": TRUE. RotationManager.java:398 `end`; the loop 416-427
    (`setPreviousKey(null)`, `setPreviousCircleKey(null)` at 424-425, `dao.save`), `flush`/`clear` 430-431, `dao.deleteKey` 432 (RotationDao.java:219-223, a bulk `delete from KeyEntity`).
    The commit is the end of the job's transaction (not in the method). A Trustee whose `key` is the retiring key is switched to the next key in the same loop (418-422).
    The end holds the Circle lock (`findAndLockCircle`, 399) and the retiring key row (`lockKeyUnlessHeld`, 407); a reader takes neither.
 2. "A reader reads the Trustee rows first, Hibernate's batched eager fetch finds the key gone, and the Trustee is built with previousKey = null": PLAUSIBLE, mechanism supported by code
    and by the investigator's emulation, interleaving not seen. In the code: `TrusteeEntity.previousKey` is `@ManyToOne(fetch = EAGER)` WITHOUT `optional = false`
    (TrusteeEntity.java:159-161), so a missing target is not an error but null; the entity is loaded by a JPQL query (11 named queries at :43-90 and :118, `CommonDao.holdTrusteeIfThere`
    :573, `RowResealer` :63), and a JPQL query does not join the eager associations of the mapping, it loads them in further statements (the investigator saw
    `select ... from eds_keys where id in (...)` in `runs/sS-1/stone.log`). Not verified by the designer: that `find` and `refresh` (one entity by id) load the key in the same statement and are
    therefore not exposed; it is what Hibernate normally does, but not proven here (open for R2).
 3. "The seal mismatches": TRUE. `sealFields()` (TrusteeEntity.java:254-261) puts `idOf(previousKey)` (:260; the investigator said "~245", the line is 254-261) into the seal; the
    stored seal was computed over the id of the retiring key (the old committed row), the loaded entity has null, so `isSealed()` is false. `@PostLoad checkSealAfterLoad` (:287-290)
    calls `RowSealListener.check` (RowSealListener.java:90-97), which calls `RowSealAlarm.failed(...)` and throws `RecordIntegrityException` (:94-96; the investigator said 92-97).
    `RecordIntegrityException` is an `EDSException` (exceptions/RecordIntegrityException.java:32), so the request fails with INTEGRITY_ERROR; PLAN.md :3884 describes the counter and the ERROR line.
 4. "Only the previous key is exposed in this way": TRUE for what is silent. The mappings of every sealed entity were read: every `@ManyToOne` of a sealed entity is `optional = false`
    (TrusteeEntity member/circle/key :129-139, InvitationEntity :57-66, MetadataEntity :140-146, EntryEntity :52-58, CircleFeatureEntity :48-54, KeyEntity.circle :72 lazy), except
    `TrusteeEntity.previousKey`. A missing parent of a non-optional association is not read as null by Hibernate but fails the load (EntityNotFoundException, which the stone
    answers in a place or two, see below), so it does not make a seal alarm; the precedent is the comment at FeatureDao.java:44-47 ("an entry which was removed meanwhile would have lost
    them (EntityNotFoundException)"), fixed there with `join fetch`. Not run by the designer: what exactly Hibernate does for a missing non-optional target in a batched fetch (open for R2).
 5. "The same family: a Trustee who joined with the retiring secret only (key_id = retiring)": TRUE as a case, and different in symptom. Such a row has `key_id = retiring` in the old
    state and `key_id = next` after the end (RotationManager.java:418-422). `key` is `optional = false` (:137). R2 CORRECTION: the case is NOT REACHABLE. `start()` moves every Trustee of the Circle off the retiring key (RotationManager.java:183-185: `setPreviousKey(active)`, `setKey(next)`),
    and a new Trustee gets `source.getKey()` = the next key (AbstractManager.java:1237, `grantCircleSecrets`; invitations need an ACTIVE key). So during a rotation no Trustee row has key_id = retiring and the
    branch at RotationManager.java:418 is defensive. Even if a row had it, a missing target of a non-optional association throws `jakarta.persistence.EntityNotFoundException` from the query before `@PostLoad`
    (R2 ran it with the FK dropped); CommonService.failed (:205-229) answers that as a generic ERROR with a reference, not as busy. So `key` is not exposed and B does not cover it (no test, no acceptance).
 6. "Not the cause": entries and `findEntries` (RotationDao.java:96): not checked again by the designer; the table in every occurrence was eds_trustees (investigator, 6 of 6).
 7. Rates: 3 of 45 H2 stress runs, 2 of 14 PostgreSQL runs, 1 of 10 flow.ts runs; in every occurrence the log line "The Circle Secret of the Circle ... is rotated" (RotationManager.java:441) was 3-8 ms
    before the alarm. These are the investigator's numbers, not re-measured; parallel JVMs changed the timing.
 8. The investigator's "smallest fix" (add read-only id columns and seal over them, or `@Fetch(JOIN)`): the id columns are right and are the recommendation, with one addition (a
    half-built entity must not be handed to the request, see option B). `@Fetch(FetchMode.JOIN)` is NOT enough as proposed: in Hibernate 6 the fetch mode of a mapping does not apply to
    JPQL; each query needs `join fetch` (the FeatureDao way). Designer's reading of Hibernate, not run.

Is it R10-DATA-1?  NO, and it should not be merged with it. R10-DATA-1 (FINDINGS.md :146, :707) is a request which runs while its OWN Member rotates keys, and fails with 500 "A cryptographic
operation failed" (the account-level check `holdOwnAccount`, AbstractManager.java:1796, checks that the row exists). That is a stale wrap or key of the account, a crypto failure, in a
different table (eds_members) and a different layer. This one is a Trustee row read across the end of a Circle Secret rotation: a row seal failure. The family is the same only at the level
"a request's snapshot is overtaken by a key transition which commits meanwhile"; the cause, the place and the fix are different. One thing may be shared: the answer. If the owner decides that a
request overtaken by a transition is answered SERVICE_BUSY (retry), R10-DATA-1's "answer 409 or retry" gets the same rule; R10-DATA-1 stays its own row and its own reproduction.

L1 Requirement
- Must hold:
  1. A request which loads Trustee rows while the rotation of their Circle ends is served (C: the keys come in the same statement); where a loader lacks the join it is answered busy (SERVICE_BUSY,
     "try again") by B's check; never INTEGRITY_ERROR, never a RowSealAlarm (no ERROR line, no `integrityFailures` count), on an intact database.
  2. A Trustee row which is really not what was sealed (an id, the trust level, the previous key or its wrapped secret changed in the database) still fails the seal when loaded, as today. Nothing
     of what the seal protects is weakened; in particular the previous key stays in the seal (R9-CRYPTO-1 relies on it: "a writer must not cut short a rotation").
  3. What is sealed does not change: the bytes of the seal of a Trustee row are the same as before for the same row, so no database, no vector and no `RowSeal` test changes, and there is no migration.
  4. An entity which does not match its row (the key it names is gone) is never handed to the request: it could be written back and resealed wrongly.
- Must stay: the lock order (PLAN.md "The order of the locks": the reader takes no new lock), the isolation (READ COMMITTED), the contract, the schema, the seal format, and the
  rotation itself (`end()` is not changed).
- Tolerated, written down: with B alone, one request answered busy at the end of a rotation, once per rotation end per overtaken reader. With C added, none in the flow; busy only for a loader without the join
  (`find`/`refresh`, a future query not caught by the guard test). An INFO line for each busy answer, written by a helper in RowSealAlarm's package (see B).
- Affected: `TrusteeEntity` (B); with C also the 11 named queries (TrusteeEntity.java:43-90, :118), `CommonDao.holdTrusteeIfThere` (:573) and `RowResealer.TRUSTEES` (:63); PLAN.md :3884 area (the integrity paragraph gets one sentence); SECURITY.md
  only if it speaks of the alarm as proof of tampering (checked below); clients: they retry SERVICE_BUSY only for some requests (checked by R2 and by the designer, see decision).
- Who else is exposed (answers the owner's question). Checked in the code:
  * TrusteeEntity.previousKey: exposed, this ticket.
  * TrusteeEntity.key (joined with the retiring secret only): NOT exposed (R2: unreachable, start() moves every Trustee to the next key; see check 5). Not covered, not claimed.
  * InvitationEntity.key (`ON DELETE CASCADE`, eds-schema.sql:453; `optional = false`): the rotation deletes the pending invitations of the Circle at its START (RotationDao.deleteInvitations :148-151),
    before the retiring key can be deleted, so the end deletes no invitation row; not exposed at the end. At the start only the invitation row goes, the key stays.
  * DataEntity.key (schema :588): not a sealed entity (investigator: DataEntity is not Sealed; the designer did not re-read it); the end only runs when no content is on the retiring key (RotationManager.java:408-410).
  * MetadataEntity.circle/type, EntryEntity.metadata/circleFeature, CircleFeatureEntity.circle/feature, KeyEntity.circle, TrusteeEntity.member/circle: parents deleted only together with their
    children (deleting a Circle or a Member, a Data Object); non-optional, so no silent null and no seal alarm; the failure on a straddle is an EntityNotFoundException (the FeatureDao precedent),
    which is a different ticket if it shows up. Not run.
  * The other ends: the rotation of the master key (MasterKeyRotationManager) re-seals rows in place and deletes no row a sealed row names (grep of `delete`/`remove` in it: only sessions,
    :414, :442; not a sealed table); the rotation of a Member's keys changes the Member and Trustee rows, deletes no key row the designer could find (RotationDao has one `deleteKey`, :219, called
    from `end()` only, and `deleteInvitations`; both read). Whether a reader of a row sealed under the OLD master key version straddling the master key rotation can fail: not examined (open question 4).
  * So the only place which deletes a row that a nullable sealed association names is `RotationManager.end()` -> `TrusteeEntity.previousKey`.

L2 Solution

Options
 A. Accept and document. "A request may fail once at the end of a rotation; the alarm line is a false alarm then." Costs nothing; but the alarm is the stone's evidence of tampering and the
    promise of the project is that the admin sees only ciphertext: an alarm which cries on a healthy database is read as the promise broken, and no operator can tell the two lines apart (same
    text). Rejected as the answer; the text of "what this does not close" is kept for what stays.
 B. RECOMMENDED. The seal of a Trustee is computed over the ids as they are in the ROW, not over the associations: add two read-only columns to `TrusteeEntity`, `keyId` and `previousKeyId`
    (`@Column(name = "key_id", insertable = false, updatable = false)` and the same for `previous_key_id`), keep the associations as they are for use and writing, and let `sealFields()` use the
    id fields: same numbers, so the seal bytes do not change. The setters `setKey`/`setPreviousKey` also set the id fields, AND `sealBeforeWrite()` (@PrePersist/@PostPersist/@PreUpdate, TrusteeEntity.java:279-284) resyncs both id fields from the
    associations at its top, idempotently (R2 major 2: a key set before it has an id, a new KeyEntity persisted later, would leave `keyId` stale null in a setter-only sync, so the row is written with the right
    `key_id` but sealed over null, a false alarm on the next load: the bug class this ticket removes, made by us; no live caller does it today, tests like SealedEntitiesTest.java:185-201 do). The setter
    sync stays so that `sealFields()` is right for entities which never reach the listener. The seal is then checked against the one statement which read the row, and cannot be broken by a second statement. Then, in `@PostLoad` after the seal
    check passed: if `previousKeyId != null` and `previousKey == null` (previousKey ONLY; `key` is non-optional and cannot be null here, see check 5), the rotation ended between the two statements: throw
    `EDSException(SERVICE_BUSY, "... try again")` (not an integrity failure, no alarm), so no entity which does not match its row reaches the request (a write of it would
    reseal wrongly). The seal check runs first, so busy only happens when the stored seal is valid: nobody tampered (R2 verified).
    The busy check is skipped when the rows are being sealed anew: RowResealer.reseal runs under `RowSealListener.withoutCheck` (RowResealer.java:104, loads Trustees by `TRUSTEES` :63; `SEALING` flag,
    RowSealListener.java:42, :91). The check uses the same flag (a package-private `RowSealListener.sealing()`), so a reseal run never throws busy; there the entity is resealed from the association
    (null), which is what the run writes. The run is offline at start, without concurrent rotation.
    The INFO line: entities have no logger and ManagementBean.java:209 logs a request failure at DEBUG only. So the line is written by a new method `RowSealAlarm.overtaken(table, key)` next to `failed`
    (RowSealAlarm.java:37 has the logger), called just before the throw; text: table and row id only, no secret, no key id. (Alternative: drop the line; CommonService.failed already logs busy answers at INFO
    (:219) but only for ConflictFailures, not for an EDSException from the Management bean, so the method is needed.) Changes: TrusteeEntity (about 35 lines), RowSealAlarm (one method), RowSealListener (one accessor), tests, two sentences of documents. New surface: one new busy answer at a place where today there is an integrity answer; no lock, no setting, no
    schema, no contract (the OpenAPI text lists SERVICE_BUSY for every operation: OperationDocumenter.java:202, so no generated file changes: to be confirmed by the contract test). Undo: revert the commit.
    Trade-off: the id fields duplicate the association (two sources in the entity; the setters keep them equal and a test pins it). B alone: a reader which straddles is answered busy once instead of served (see the decision: not enough alone).
 C. `join fetch` in every Trustee loader (the FeatureDao way): the Trustee and its keys come in ONE statement, so a reader sees the old state whole (seal holds, keys present) or the new state
    whole. Touches 11 named queries, `CommonDao.holdTrusteeIfThere` and `RowResealer`; a future query without it brings the bug back (guard test: scan the named queries). Does not change
    what is sealed. But the reader then runs with the OLD state (rotation under way, retiring key in memory) after the key row is gone: its later reads on the retiring secret fail somewhere
    else (a content row is already on the new key), so the failure moves, it does not go (and it is the case R10-DATA-1 is about). Rejected as the ONLY fix; RECOMMENDED AS AN ADDITION TO B (see DECISION). It must be `left join fetch t.previousKey` (and `left join fetch t.key`); an INNER join would drop every Trustee with a
    null previous key, which is every Trustee outside a rotation (R2 verified the reasoning; the plain JPQL second select is true for all 11 named queries and RowResealer.TRUSTEES, a string query; `em.find` of
    one id normally joins many-to-one in the same statement, not verified, which is why B stays as the net).
 D. Take a lock which `end()` takes: readers would take the Circle lock or the retiring key row. Rejected: every read would wait for the writers and the rotation (the lock order and the load
    behaviour of PLAN.md "The order of the locks" change; a deadlock surface of the kind the load test found in R9).
 E. Read the Trustees in a snapshot (REPEATABLE READ for reads). Rejected: changes the isolation the lock rules rely on (PLAN.md :3700-3704), and PostgreSQL only as a `SET TRANSACTION`.
 F. Make `previousKey` LAZY so that the id is the proxy's id (no second statement). Rejected: changes how every use of the Trustee loads (LazyInitialization surface at every `getPreviousKey()`),
    and the half-built case remains.
 G. OWNER DECISION, seal change: take `previous_key_id` out of the seal, or seal a different value. Rejected: it would drop what R9-CRYPTO-1 gave (the state of a rotation under way is covered), it changes
    the seal format and needs the owner's decision before the freeze (DOD-LEVELS.md G2). Listed only because the requirement allows it; the recommended option does not need it.

Chosen: B PLUS C (recommendation; owner may overrule, see DECISION). B covers every loader of Trustee rows (a future query too), keeps the sealed bytes identical, and turns the failure into the answer the stone
already uses for "try again". C makes the straddling reader be served, which the clients need (see DECISION). A, D, E, F rejected as above; G only with the owner.

DECISION (recommendation; the owner may overrule: B alone, or B plus C)
 B alone makes a straddling reader fail ONCE with SERVICE_BUSY, and the clients retry only a few requests. Read in the code: eds-quarkus/src/main/webui/src/busy.json rows are GET and HEAD on any path,
 DELETE /data/{}, PUT /data/{}/thumbnail, POST /data/{}/token, POST /trustees/fetchTrustees; busy.ts and Tolk's eds-cli/internal/client/busy.go read the same table (busy.go:62 matches method and path
 against the rows; the file's own text says every other write is not repeated because its user is there). socket.ts has no busy handling at all (grep "busy" finds nothing; it reconnects only). The
 investigator saw 4 of the 6 occurrences as socket frames, and every write (POST/PUT) loads Trustee rows. So after B the same request still fails once for the user, only with a different, honest word, and
 flow.ts (which failed 1 in 6 to 10 runs on this) would still fail whenever the overtaken request is a non-retried one. Therefore: B for safety (no false alarm for any query, present or future) PLUS C so that
 the straddling reader is SERVED and nothing fails in the flow. The reader which is served runs with the old state whole, as in option C's text above; a later read on the retiring secret in the same request
 is the R10-DATA-1 family and stays out. Owner: accept B plus C (7 to 8 hours), or B alone (5 to 6 hours) and accept one failed socket frame or write per rotation end per overtaken reader.

Proof plan (tests first)
 - T1, the failing case on the unchanged code, deterministic (eds-core, H2 in every build; PostgreSQL variant in -Pit like the lock-order tests): the helpers it needs (`beginRotation` :1706,
   `reencryptAll` :1650, `endOrMore` :1657, `inOwnTransaction` :1790, `createCircle` :1694, `raceAWholeRotation` :1557) are `private` in AbstractRotationLockOrderTest (R2 and the designer read them).
   So T1 goes INSIDE that class (the H2 and PostgreSQL subclasses RotationLockOrderH2Test/PostgresTest then run it), or the helpers are first extracted to package-private (a separate, behaviour-free
   step, counted in the estimate). No sleeps. `LockDatabase.factory()` is a plain `Persistence.createEntityManagerFactory` (LockDatabase.java:109, :156), so `unwrap(SessionFactory.class)` works. The reader is a thread with a FRESH EntityManager (a key already in its persistence context is not selected again) whose session has a
   Hibernate `StatementInspector` (opened with `SessionFactory.withOptions().statementInspector(...)`, the API is the designer's reading of Hibernate 6.6, to be checked by the implementer):
   the inspector matches ONLY the first `from eds_keys` statement after the Trustee select (not earlier statements, not later ones) and, once, counts down a latch "trustees read" and waits on a latch "rotation ended" (barrier,
   with a timeout and a failure message). The main thread, after "trustees read", drives a REAL rotation to its end on the same Circle (a Circle with content, `RotationManager.start`, the content
   moved, then `end(rotation)`, committed), then releases the reader. Today the reader's query throws RecordIntegrityException and `RowSealAlarm`'s count has risen by one: the test fails now
   (R2 must run it on the base). After: the reader gets an `EDSException` with SERVICE_BUSY (or, in a variant with `join fetch`, the rows) and the alarm count is unchanged. With C the same barrier is placed, and the variant checks that the rows are SERVED (the inspector finds no separate `from eds_keys` statement, so the barrier never trips: assert
   that and that the reader gets the old state whole). The B variant needs a loader without the join: `em.createQuery` of an unjoined string query inside the test, or the named query before C is applied.
 - T2: DROPPED (R2 major 1). A Trustee on the retiring key is unreachable (start() moves every Trustee, RotationManager.java:183-185) and a missing `key` row throws EntityNotFoundException before @PostLoad.
 - T3 (guards the sealed bytes): `RowSealTest`, `TrusteeEntityTest`, `SealedEntitiesTest`, `RowSealIdentityTest`, `RowSealAttackTest`, `RowSealSecondWaveTest`, `KeyRowSealTest` stay green WITHOUT change; plus one new
   assertion that the seal of a Trustee computed by the new code equals a stored constant of the old computation (a row sealed before the change loads after it).
 - T4 (tamper still detected): a SQL change of `previous_key_id` of a sealed Trustee row to another existing key row, of `key_id`, and of `trust_level`, each fails the load with
   INTEGRITY_ERROR and one alarm; a `previous_key_id` set to NULL by SQL while the seal names a key fails too.
 - T5 (setters and resync): after `setPreviousKey(null)` / `setKey(next)` the entity seals the new ids at flush and loads back sealed (the id fields follow the associations); plus the case `setKey(unsaved key)`,
   persist the key, persist the Trustee, reload: sealed (the resync at the top of `sealBeforeWrite()`).
 - T6 (RowResealer): a Trustee whose previous key row is missing (FK dropped in the test) loaded under `RowSealListener.withoutCheck` raises no busy and no alarm.
 - T7 (C, guard): every `@NamedQuery` of TrusteeEntity, `holdTrusteeIfThere` and `RowResealer.TRUSTEES` that returns the entity contains `left join fetch` of previousKey (scan the query strings).
 - T8 (production Hibernate): T1 (the B variant), T3 (the seal constant), T4 and T5 run once in eds-quarkus on Hibernate 7.4.9 (pom.xml:116) as well; eds-core tests run 6.6.40 (pom.xml:106).
 - Cannot be tested: the real interleaving under load; covered by the repeated stress run (below).

Acceptance criteria
 1. On a database in which a rotation ends between the two statements of a Trustee load (T1: barrier at the second statement, on a loader without the join), the reader's call ends with SERVICE_BUSY, not
    INTEGRITY_ERROR; the alarm counter (`RowSealAlarm`) does not change and no ERROR line is logged. Test: T1 inside AbstractRotationLockOrderTest (or after extracting its helpers), H2 and PostgreSQL; it
    fails on the base (RecordIntegrityException, counter +1).
 2. (Dropped: the Trustee-on-the-retiring-key case is unreachable, see check 5.) With C: the same straddle through every Trustee query of the stone SERVES the rows (old state whole), no busy, no alarm (T1 variant, T7).
 3. A previous key of a Trustee row which is present at the fetch loads as before: key, previous key and seal agree, no exception (a rotation under way is read as today); existing tests of the rotation stay green.
 4. The seal of a Trustee row is byte for byte the same as before the change for the same row: an old row loads, a new row equals the constant of the old computation (T3); `RowSeal` vectors and
    every existing seal test are unchanged and green.
 5. A Trustee row which was changed in the database (`key_id`, `previous_key_id` to another key or to NULL, `trust_level`, `member_id`, `circle_id`, `previous_circle_key`) fails its seal on load with
    INTEGRITY_ERROR and one alarm, as before (T4; the existing `RowSealAttackTest` cases stay green).
 6. The id fields and the associations of `TrusteeEntity` never disagree after a setter or at a write: a test sets both and reads the seal fields, and an unsaved key set before its id exists is sealed
    right at persist (T5); an entity whose id field names a key which the association does not hold is not handed out by a load (criterion 1 is the proof); under `withoutCheck` it raises nothing (T6).
 7. Nothing else changes: no schema file, no OpenAPI/contract file, no seal constant, no setting and no lock (the diff touches `TrusteeEntity`, tests and documents only; verified by reading the diff and by
    the contract and golden-schema tests staying green).
 8. The documents say it: PLAN.md at the integrity paragraph (:3884) states that a request overtaken by the end of a rotation is answered busy and raises no alarm; "The order of the locks" is unchanged (no
    sentence of it is touched: the reader takes no lock); SECURITY.md is read for any text which treats the alarm as always meaning tampering, and changed if there is one.
 9. The flake is gone in the loop which found it: the stress script of the investigator on H2 (45 runs) and PostgreSQL (14 runs) and `flow.ts` (10 runs) show 0 seal alarms, 0 INTEGRITY_ERROR and, after C,
    0 busy answers in the flow: a busy answer is NOT allowed in the flow (flow.ts must not fail and no socket frame may fail) once C is in; with B alone a busy answer is counted as the tolerated
    case and the count says so. This is evidence by run, not a test: the rate was 3/45, 2/14, 1/10.
10. B and its tests also pass once on the production Hibernate 7.4.9 in eds-quarkus (T8).

Verification (L4)
 - Full gate (`./eds.sh build --test`): build, all unit and FitNesse tests, coverage, flow gate, Sonar, as in ITERATIONS.md section 3. Not run by the designer.
 - Load test: ONE 15 minute run, 16 users, matched pool (memory: "Load gate 16 users matched pool"), because every authenticated request loads Trustee rows and the entity's load path changes (not a limits/stream/HTTP
   change, but the hot path of every request). No 4 hours run for this ticket; the 4 hours run of the release gate is the one that follows anyway.
 - The repeated stress and flow loops of criterion 9, with the same scripts the investigator used.
- Hibernate: one run of the new tests in eds-quarkus (7.4.9), see T8.
 - R4 reads: every loader of Trustee rows, every place that calls `setKey`/`setPreviousKey` (RotationManager.java:183, :185, :419, :424; ProcessMemberManager.java:1285) and the busy answer in the sockets (SocketHub.java:931:
   SERVICE_BUSY is not counted as an error class there).

Documents which change: PLAN.md (the integrity paragraph, one or two sentences; check "Transactions and locks" :3696-3711 stays true); SECURITY.md (only if a sentence treats the alarm as always tampering: grep
of `RowSealAlarm|row seal` found only database-writer paragraphs, :89, :213, :494, :627, which stay true); FINDINGS.md (the row of this ticket, status; R10-DATA-1 gets a line "not the same cause, see R10-DATA-2");
no REQUIREMENTS change (no change of behaviour a user can name except the retry).

Size: TrusteeEntity about 35 lines (two fields, two setters, resync, `sealFields`, the PostLoad check), RowSealAlarm and RowSealListener a few lines, T1 about 200 lines (barrier, inspector, driver of a real
rotation) inside or beside AbstractRotationLockOrderTest, T5 to T8 about 100 lines; documents about 10 lines. Option C adds about 30 lines (13 queries, one guard test, the served variant of T1).
Estimate (restated after R2, which called 4 hours optimistic): B alone 5 to 6 hours: T1 3 h (private helpers, inspector barrier, PostgreSQL variant), entity with the resync 1 h, T5/T6/T8 and the eds-quarkus run
1 h, documents 0.5 h, gate and one load test in the background. B plus C 7 to 8 hours: C adds about 2 hours (13 queries, the guard test, the served variant of T1, and a check that no query with paging or
`order by`/count changes its result with the join; the earlier 1.5 hours did not count the guard test and the re-run of the lock-order and rotation tests). R2 and R4 of the build not included.

Risks
- A new class of risk with C: a join fetch of two keys on every Trustee query widens the hot path of every request (the load test covers it) and the reader is served the old state: see option C.
 - The busy answer hides a persistent condition: if a database ever held `previous_key_id` naming a missing key for good (the FK, eds-schema.sql:420, makes that impossible on an intact schema; a writer would
   have to drop the constraint), the stone would answer busy forever instead of INTEGRITY_ERROR. Mitigation: the INFO line (RowSealAlarm.overtaken) names the row and is repeated; open question 3.
 - The id fields are a second copy of state: if a later change adds a setter without syncing, a row is sealed wrongly. Mitigation: T5 and a test which compares id fields and associations after every setter.
 - A reader overtaken by the end may now be answered busy where today it is answered "integrity": clients must retry (open question 2).
 - Hibernate details: R2 ran B on 6.6.40 (dual mapping accepted, @PostLoad exception unwrapped, previous-key case reproduced and fixed); NOT run: Hibernate 7.4.9, PostgreSQL, `find`/`refresh` single-statement load, `merge` of a detached Trustee
   copying the read-only fields (no caller seen), T1 itself.

Open questions for the owner (default stands if unanswered)
 1. B plus C (served, 7 to 8 hours) or B alone (busy once, 5 to 6 hours)? Recommendation: B plus C (see DECISION). Default if unanswered: B plus C.
 2. ANSWERED by reading: Rune and Tolk retry only the rows of busy.json (reads, DELETE /data/{}, thumbnail, token, fetchTrustees); socket frames and all other writes are not retried. A ticket for socket
    frames is not proposed here (a retry of a write is a client decision; busy.json says why).
 3. Is "busy" on a missing previous key (a persistent state on a database whose constraint was dropped) acceptable, or must the stone read the row once more and raise the alarm if the key is still gone? Default:
    acceptable; no second read (a second read is a second statement of the kind this ticket removes).
 4. A reader which straddles the rotation of the MASTER key (rows re-sealed in batches under a new MAC key version): out of this ticket; wanted as its own check? Default: not now; written as not examined.
 5. Priority: Medium, in before the 2.0 freeze or after? Nothing here changes the schema or the seal, so it can go after go-live without a migration. Default: before the 4 hour load test, because the false
    alarm would show in that test's log. The budget (7 to 8 hours with C) is the owner's.

What this does not close
 - A reader overtaken by the end is answered busy once; its request has to be retried (by the client). Not "never fails".
 - The EntityNotFound-type failures of the other, non-optional associations on a straddle (a Data Object or a Circle deleted while a reader loads its children): not shown to occur here, not run; a ticket if seen.
 - R10-DATA-1 (the Member's own rotation, 500 "A cryptographic operation failed"): different cause.
 - The reader which, in the old state, goes on to read content which is already on the new key (option C's remaining failure): same family, other row.
 - A reader which straddles the rotation of the master key: not examined.
 - The exact interleaving was not seen in a SQL log (the investigator: SQL logging slows the run, 0 of 13 logged runs reproduced it); the mechanism is supported by the emulation (a Trustee whose previous key row is gone
   loads with null and fails the seal) and by the timing, and T1 will prove the interleaving by construction, not by observation.
 - The designer did not build, run or measure anything in the repo.

R2 applied (2026-12-13; the reviewer's report: session scratchpad `r2-data-2.md`; each claim checked in the code by the designer)
 Applied (verified):
  - Major 1, T2/criterion 2 unachievable: TRUE. CommonService.failed :205-229 has no branch for EntityNotFoundException (generic ERROR with reference); start() moves every Trustee off the retiring key
    (RotationManager.java:183-185); a new Trustee gets `source.getKey()` (AbstractManager.java:1237). T2 and acceptance 2 dropped; the @PostLoad check covers `previousKey` only; check 5 and "who else is exposed" corrected.
  - Major 2, setter-only sync: TRUE as reasoning (sealBeforeWrite :279-284 reads the entity; a key without id at `setKey` leaves `keyId` null). Resync at the top of `sealBeforeWrite()` added, T5 case added. Not prototyped by the reviewer.
  - Major 6, clients and flow gate: TRUE. busy.json rows read (six rows); busy.go:62 matches against the same table; socket.ts has no busy handling (grep). Led to the DECISION: B plus C.
  - Minor 3 (Hibernate 6.6.40 in core tests, 7.4.9 in production, pom.xml:106, :116): TRUE; T8 and acceptance 10.
  - Minor 4 (RowResealer under withoutCheck): TRUE (RowResealer.java:104, :63; flag RowSealListener.java:42, :91). Specified: the busy check is skipped under the flag; T6.
  - Minor 5 (INFO line): TRUE (ManagementBean.java:209 logs DEBUG; the logger of the package is in RowSealAlarm.java:37). Specified: `RowSealAlarm.overtaken(table, key)`.
  - Minor 7 (C must be a left join): TRUE; written into option C. Minor 8 (T1 helpers private, fresh reader session, inspector matches only the first `from eds_keys` after the Trustee select): TRUE (lines read); written into T1.
  - Minor 10 (estimate): applied, restated: B alone 5 to 6 hours, B plus C 7 to 8 hours.
 Corrected: the reviewer's "answer to open question 2" is kept, but the ticket does not add a Rune/Tolk socket ticket: the retry rules are a client decision stated in busy.json. The reviewer's T3 remark (the existing
  SealedEntitiesTest assertion near :201 already pins the bytes) is taken as: the new constant assertion goes there; the "row sealed before the change loads" test needs the MasterKey of the test setup.
 Rejected: none. Minor 9 (T4 sub-case to another existing key works; NULL is already covered by TrusteeSealTest.java:49, :75): noted, T4 stays as written (an overlap is harmless).
 Not verified by R2 or by the designer: Hibernate 7.4.9, PostgreSQL, `find`/`refresh` single-statement load, T1 itself, the contract/golden-schema tests (reasoned only), the gate and the load test.
