Status:     L0, L1 and L2 written by the designer on 2026-12-13 from the code (feature/refactor, HEAD a355258a). R2 (design review) is open and G1/G2 are not passed. Nothing was built
            or run in the repo by the designer: the claims about code below were read at the file and line given; the claims about runs (rates, the interleaving) are the investigator's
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
Budget:     not set by the owner. Estimate below: about 4 hours (3 to 5) for tests, build and documents, plus the gate and one 15 minute load test. The default of DOD-LEVELS.md (4 hours, 3 load
            tests) is enough.
Acceptance (proposal, to be confirmed by the owner): "A request which reads a Circle while its rotation ends is either served or answered busy (retry); it never raises a row seal alarm
            and never answers INTEGRITY_ERROR on an intact database. A row which was really changed still fails its seal as before."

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
    state and `key_id = next` after the end (RotationManager.java:418-422). `key` is `optional = false` (:137), so a reader whose fetch finds it gone gets an exception or a half-built
    entity, not necessarily a seal alarm. Rare (only Trustees who joined during the rotation). Not run.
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
  1. A request which loads Trustee rows while the rotation of their Circle ends is served or answered busy (SERVICE_BUSY, "try again"); never INTEGRITY_ERROR, never a RowSealAlarm
     (no ERROR line, no `integrityFailures` count), on an intact database.
  2. A Trustee row which is really not what was sealed (an id, the trust level, the previous key or its wrapped secret changed in the database) still fails the seal when loaded, as today. Nothing
     of what the seal protects is weakened; in particular the previous key stays in the seal (R9-CRYPTO-1 relies on it: "a writer must not cut short a rotation").
  3. What is sealed does not change: the bytes of the seal of a Trustee row are the same as before for the same row, so no database, no vector and no `RowSeal` test changes, and there is no migration.
  4. An entity which does not match its row (the key it names is gone) is never handed to the request: it could be written back and resealed wrongly.
- Must stay: the lock order (PLAN.md "The order of the locks": the reader takes no new lock), the isolation (READ COMMITTED), the contract, the schema, the seal format, and the
  rotation itself (`end()` is not changed).
- Tolerated, written down: one request answered busy at the end of a rotation, once per rotation end per overtaken reader; an INFO line for it.
- Affected: `TrusteeEntity` and every loader of Trustee rows (all through the entity, none changed in the option below); PLAN.md :3884 area (the integrity paragraph gets one sentence); SECURITY.md
  only if it speaks of the alarm as proof of tampering (checked below); clients: they already treat SERVICE_BUSY as retry (Rune/Tolk NOT checked by the designer: open question 2).
- Who else is exposed (answers the owner's question). Checked in the code:
  * TrusteeEntity.previousKey: exposed, this ticket.
  * TrusteeEntity.key (joined with the retiring secret only): exposed with another symptom, rare; covered by the busy check of option B (criterion 5).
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
    id fields: same numbers, so the seal bytes do not change. The setters `setKey`/`setPreviousKey` also set the id fields (so a write seals the new state at flush: the id fields are
    the state the row will have). The seal is then checked against the one statement which read the row, and cannot be broken by a second statement. Then, in `@PostLoad` after the seal
    check passed: if `previousKeyId != null` and `previousKey == null`, or the same for `key`, the rotation ended between the two statements: throw
    `EDSException(SERVICE_BUSY, "... try again")` (not an integrity failure, no alarm; INFO log), so no entity which does not match its row reaches the request (a write of it would
    reseal wrongly). Changes: TrusteeEntity (about 25 lines), tests, two sentences of documents. New surface: one new busy answer at a place where today there is an integrity answer; no lock, no setting, no
    schema, no contract (the OpenAPI text lists SERVICE_BUSY for every operation: OperationDocumenter.java:202, so no generated file changes: to be confirmed by the contract test). Undo: revert the commit.
    Trade-off: the id fields duplicate the association (two sources in the entity; the setters keep them equal and a test pins it). A reader which straddles is answered busy once instead of served.
 C. `join fetch` in every Trustee loader (the FeatureDao way): the Trustee and its keys come in ONE statement, so a reader sees the old state whole (seal holds, keys present) or the new state
    whole. Touches 11 named queries, `CommonDao.holdTrusteeIfThere` and `RowResealer`; a future query without it brings the bug back (guard test: scan the named queries). Does not change
    what is sealed. But the reader then runs with the OLD state (rotation under way, retiring key in memory) after the key row is gone: its later reads on the retiring secret fail somewhere
    else (a content row is already on the new key), so the failure moves, it does not go (and it is the case R10-DATA-1 is about). Rejected as the only fix; sound as an addition if R2 wants
    the straddle to be served: costs about 1.5 hours more.
 D. Take a lock which `end()` takes: readers would take the Circle lock or the retiring key row. Rejected: every read would wait for the writers and the rotation (the lock order and the load
    behaviour of PLAN.md "The order of the locks" change; a deadlock surface of the kind the load test found in R9).
 E. Read the Trustees in a snapshot (REPEATABLE READ for reads). Rejected: changes the isolation the lock rules rely on (PLAN.md :3700-3704), and PostgreSQL only as a `SET TRANSACTION`.
 F. Make `previousKey` LAZY so that the id is the proxy's id (no second statement). Rejected: changes how every use of the Trustee loads (LazyInitialization surface at every `getPreviousKey()`),
    and the half-built case remains.
 G. OWNER DECISION, seal change: take `previous_key_id` out of the seal, or seal a different value. Rejected: it would drop what R9-CRYPTO-1 gave (the state of a rotation under way is covered), it changes
    the seal format and needs the owner's decision before the freeze (DOD-LEVELS.md G2). Listed only because the requirement allows it; the recommended option does not need it.

Chosen: B. It is the smallest change, covers every loader of Trustee rows (a future query too), keeps the sealed bytes identical, and turns the failure into the answer the stone already uses for "try
again". C is the optional addition (open question 1). A, D, E, F rejected as above; G only with the owner.

Proof plan (tests first)
 - T1, the failing case on the unchanged code, deterministic (eds-core, H2 in every build; PostgreSQL variant in -Pit like the lock-order tests): a new test class, in the style of
   `AbstractRotationLockOrderTest` (H2 in `RotationLockOrderH2Test`'s way, PostgreSQL in the -Pit class), no sleeps. The reader is a thread with its own EntityManager whose session has a
   Hibernate `StatementInspector` (opened with `SessionFactory.withOptions().statementInspector(...)`, the API is the designer's reading of Hibernate 6.6, to be checked by the implementer):
   the inspector recognises the statement which loads keys (`from eds_keys`) of the reader's query and, once, counts down a latch "trustees read" and waits on a latch "rotation ended" (barrier,
   with a timeout and a failure message). The main thread, after "trustees read", drives a REAL rotation to its end on the same Circle (a Circle with content, `RotationManager.start`, the content
   moved, then `end(rotation)`, committed), then releases the reader. Today the reader's query throws RecordIntegrityException and `RowSealAlarm`'s count has risen by one: the test fails now
   (R2 must run it on the base). After: the reader gets an `EDSException` with SERVICE_BUSY (or, in a variant with `join fetch`, the rows) and the alarm count is unchanged.
 - T2: the same for a Trustee whose key is the retiring key (joined during the rotation; set up with the Trustee's `key` on the retiring key before the end): busy, no alarm (criterion 5).
 - T3 (guards the sealed bytes): `RowSealTest`, `TrusteeEntityTest`, `SealedEntitiesTest`, `RowSealIdentityTest`, `RowSealAttackTest`, `RowSealSecondWaveTest`, `KeyRowSealTest` stay green WITHOUT change; plus one new
   assertion that the seal of a Trustee computed by the new code equals a stored constant of the old computation (a row sealed before the change loads after it).
 - T4 (tamper still detected): a SQL change of `previous_key_id` of a sealed Trustee row to another existing key row, of `key_id`, and of `trust_level`, each fails the load with
   INTEGRITY_ERROR and one alarm; a `previous_key_id` set to NULL by SQL while the seal names a key fails too.
 - T5 (setters): after `setPreviousKey(null)` / `setKey(next)` the entity seals the new ids at flush and loads back sealed (the id fields follow the associations).
 - Cannot be tested: the real interleaving under load; covered by the repeated stress run (below).

Acceptance criteria
 1. On a database in which a rotation ends between the two statements of a Trustee load (T1: barrier at the second statement), the reader's call ends with SERVICE_BUSY, not INTEGRITY_ERROR; the alarm
    counter (`RowSealAlarm`) does not change and no ERROR line is logged. Test: new class in eds-core, H2 and PostgreSQL; it fails on the base (RecordIntegrityException, counter +1).
 2. The same with a Trustee whose key row is the retiring one: SERVICE_BUSY, no alarm (T2).
 3. A previous key of a Trustee row which is present at the fetch loads as before: key, previous key and seal agree, no exception (a rotation under way is read as today); existing tests of the rotation stay green.
 4. The seal of a Trustee row is byte for byte the same as before the change for the same row: an old row loads, a new row equals the constant of the old computation (T3); `RowSeal` vectors and
    every existing seal test are unchanged and green.
 5. A Trustee row which was changed in the database (`key_id`, `previous_key_id` to another key or to NULL, `trust_level`, `member_id`, `circle_id`, `previous_circle_key`) fails its seal on load with
    INTEGRITY_ERROR and one alarm, as before (T4; the existing `RowSealAttackTest` cases stay green).
 6. The id fields and the associations of `TrusteeEntity` never disagree after a setter: a test sets both and reads the seal fields (T5); and an entity whose id field names a key which the association
    does not hold is not handed out by a load (criterion 1 and 2 are the proof).
 7. Nothing else changes: no schema file, no OpenAPI/contract file, no seal constant, no setting and no lock (the diff touches `TrusteeEntity`, tests and documents only; verified by reading the diff and by
    the contract and golden-schema tests staying green).
 8. The documents say it: PLAN.md at the integrity paragraph (:3884) states that a request overtaken by the end of a rotation is answered busy and raises no alarm; "The order of the locks" is unchanged (no
    sentence of it is touched: the reader takes no lock); SECURITY.md is read for any text which treats the alarm as always meaning tampering, and changed if there is one.
 9. The flake is gone in the loop which found it: the stress script of the investigator on H2 (45 runs) and PostgreSQL (14 runs) and `flow.ts` (10 runs) show 0 seal alarms and 0 INTEGRITY_ERROR (a busy
    answer may show once; the flow's retry or the script's count must say how it is counted). This is evidence by run, not a test: the rate was 3/45, 2/14, 1/10.

Verification (L4)
 - Full gate (`./eds.sh build --test`): build, all unit and FitNesse tests, coverage, flow gate, Sonar, as in ITERATIONS.md section 3. Not run by the designer.
 - Load test: ONE 15 minute run, 16 users, matched pool (memory: "Load gate 16 users matched pool"), because every authenticated request loads Trustee rows and the entity's load path changes (not a limits/stream/HTTP
   change, but the hot path of every request). No 4 hours run for this ticket; the 4 hours run of the release gate is the one that follows anyway.
 - The repeated stress and flow loops of criterion 9, with the same scripts the investigator used.
 - R4 reads: every loader of Trustee rows, every place that calls `setKey`/`setPreviousKey` (RotationManager.java:183, :185, :419, :424; ProcessMemberManager.java:1285) and the busy answer in the sockets (SocketHub.java:931:
   SERVICE_BUSY is not counted as an error class there).

Documents which change: PLAN.md (the integrity paragraph, one or two sentences; check "Transactions and locks" :3696-3711 stays true); SECURITY.md (only if a sentence treats the alarm as always tampering: grep
of `RowSealAlarm|row seal` found only database-writer paragraphs, :89, :213, :494, :627, which stay true); FINDINGS.md (the row of this ticket, status; R10-DATA-1 gets a line "not the same cause, see R10-DATA-2");
no REQUIREMENTS change (no change of behaviour a user can name except the retry).

Size: TrusteeEntity about 25 lines (two fields, two setters, `sealFields`, the PostLoad check), a new test class of about 200 lines (barrier, inspector, driver of a real rotation) and about 60 lines in
existing test classes; documents about 10 lines. Option C adds about 30 lines (11 queries, one guard test).
Estimate: about 4 hours (3 to 5): tests 2 h (the barrier with a real rotation is most of it), entity 1 h, documents 0.5 h, gate and one load test run in the background. R2 and R4 not included.

Risks
 - The busy answer hides a persistent condition: if a database ever held `previous_key_id` naming a missing key for good (the FK, eds-schema.sql:420, makes that impossible on an intact schema; a writer would
   have to drop the constraint), the stone would answer busy forever instead of INTEGRITY_ERROR. Mitigation: the INFO line names the row and is repeated; open question 3.
 - The id fields are a second copy of state: if a later change adds a setter without syncing, a row is sealed wrongly. Mitigation: T5 and a test which compares id fields and associations after every setter.
 - A reader overtaken by the end may now be answered busy where today it is answered "integrity": clients must retry (open question 2).
 - Hibernate details (what happens for the non-optional missing target, `find`/`refresh` joins, `StatementInspector` on a per-session basis) are the designer's reading, not run: R2 must run them.

Open questions for the owner (default stands if unanswered)
 1. Should a reader which straddles be SERVED (option C added) or answered busy? Default: busy (B only); C only if R2 shows the busy answers are seen by users often.
 2. Do Rune and Tolk retry SERVICE_BUSY on a read? Not checked. Default: assumed yes (the stone answers busy in many places already, e.g. CommonDao.java:621, :1479, ContentCopier :190); the implementer checks
    Rune's `api` layer, and if not, a ticket for Rune is added, not this one.
 3. Is "busy" on a missing previous key (a persistent state on a database whose constraint was dropped) acceptable, or must the stone read the row once more and raise the alarm if the key is still gone? Default:
    acceptable; no second read (a second read is a second statement of the kind this ticket removes).
 4. A reader which straddles the rotation of the MASTER key (rows re-sealed in batches under a new MAC key version): out of this ticket; wanted as its own check? Default: not now; written as not examined.
 5. Priority: Medium, in before the 2.0 freeze or after? Nothing here changes the schema or the seal, so it can go after go-live without a migration. Default: before the 4 hour load test, because the false
    alarm would show in that test's log.

What this does not close
 - A reader overtaken by the end is answered busy once; its request has to be retried (by the client). Not "never fails".
 - The EntityNotFound-type failures of the other, non-optional associations on a straddle (a Data Object or a Circle deleted while a reader loads its children): not shown to occur here, not run; a ticket if seen.
 - R10-DATA-1 (the Member's own rotation, 500 "A cryptographic operation failed"): different cause.
 - The reader which, in the old state, goes on to read content which is already on the new key (option C's remaining failure): same family, other row.
 - A reader which straddles the rotation of the master key: not examined.
 - The exact interleaving was not seen in a SQL log (the investigator: SQL logging slows the run, 0 of 13 logged runs reproduced it); the mechanism is supported by the emulation (a Trustee whose previous key row is gone
   loads with null and fails the seal) and by the timing, and T1 will prove the interleaving by construction, not by observation.
 - The designer did not build, run or measure anything in the repo.
