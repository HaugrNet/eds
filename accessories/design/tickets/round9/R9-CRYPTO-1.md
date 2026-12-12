Status:     Designed (2026-12-11); revised after two R2 reviews (2026-12-11, see "R2 record"). G2 open. Owner decision taken: option a, seal `eds_keys`.
Ticket:     R9-CRYPTO-1: `eds_keys` is sealed like the other rows which grant authority, so a row put in or changed with SQL fails loudly
Why:        Whether a rotation which is due starts is decided by two kinds of row: the sealed due date of the Circle and the key rows
            (`eds_keys`: which Circle Secret is ACTIVE, which is RETIRING). The date is sealed, the key rows are not. One row inserted
            by a database writer makes `RotationManager.begin` answer "nothing to do", the claim is granted every time and nothing is
            counted, so a removed Trustee's Circle Secret stays in use and new content stays readable to the person who was removed.
            SECURITY.md says the writer "cannot null the date a removed Trustee's Circle Secret is due to be rotated": the date is
            safe, its effect was not. The promise of EDS is that whoever has the database cannot do such a thing unseen. The owner
            (2026-12-11): "this is a core part of the security, so it should be safe."
Scope:      stone (eds-core: eds-schema.sql, KeyEntity, TrusteeEntity (the seal of the previous key), RotationManager.begin, RotationBean
            (rotate, removeLeft, endStep), RowSealListener (one new method), RowResealer, MasterKeyRotationManager, SchemaManager, test
            data; read, not changed: AbstractManager and the Trustee flows (add Trustee, key change, invitation acceptance, removal), which are
            the writers of the previous key; tests: SealedEntitiesTest and the others named in the criteria), documents (SECURITY.md, RUNNING.md, PLAN.md, REQUIREMENTS.md only if its text needs it, FINDINGS.md).
            Not the clients, not the contract (no field changes), not freshness (R5-CRYPTO-1).
Relevance:  Owner decision (2026-12-11); a schema change, so before go-live (model-freeze rule).
Budget:     8 hours (set by the coordinator at R2: the 7 hour estimate plus the extension of the Trustee seal, "The Trustee seal" below; the
            default of 4 hours is not enough), 1 load test (15 minutes, 16 users, pool 40). To be confirmed by the owner together with the extension.
Acceptance (owner, 2026-12-11): "option a, definitely": `eds_keys` is sealed. A schema change is allowed (clean break, no migration; a
            database made before it is refused at the start with a clear message, as in R9-E2E-6; the schema version stays 4).

L1 Requirement
- Must hold: a row of `eds_keys` which a writer without the MasterKey inserted, changed (status, algorithm, Circle) or moved to another
  Circle fails its seal when it is loaded; the answer is INTEGRITY_ERROR (or, in the background rotation, an ERROR line of the job) and the
  tamper counter of `RowSealAlarm` counts it. `begin()` never answers "nothing to do" because of such a row: a Circle which has NO ACTIVE row after the Circle lock is never legal (`start` inserts the new ACTIVE row in the same transaction as the change of the old one; the end step deletes only a RETIRING row), so it is an integrity failure; the silent null stays only for "an ACTIVE row exists, with another id than the handoff's" and "a RETIRING row exists which is not the handoff's previous key".
- Must stay: the rotation of the Circle Secret (start, the end step, the handoff, a rotation under way, AGAIN), the creation of a Circle,
  every request which loads a Trustee (the key row comes with it), the lock order (the Circle first, then the content rows;
  AbstractRotationLockOrderTest), the MasterKey replacement (every sealed table is rewrapped), the reseal start mode.
- Affected: eds-schema.sql, the golden schema, KeyEntity, RotationManager, RowResealer, MasterKeyRotationManager.Table (the job and its
  tests which count tables), SchemaManager (a second probe), the generated test data (`data.sql`, `GenerateTestData`), tests which write
  `eds_keys` with SQL, the documents. Not affected: the contract (`openapi.json`), Rune, Tolk, the other stone on the same database (see
  "Several stones" below), the data format (the key row id is already part of the AADs).
- Which requests load a key row (this decides the load test): `TrusteeEntity.key` and `DataEntity.key` and `InvitationEntity.key` are
  `@ManyToOne(fetch = EAGER)` (TrusteeEntity.java:137, DataEntity.java:127, InvitationEntity.java:65), so every request which loads a
  Trustee, a content row or an invitation loads the key row and the seal check (@PostLoad) runs for it, once for each key row in the
  persistence context of the request. That is the hot path of every content request (ProcessDataManager.java:458 reads `trustee.getKey()`).
  The cost is one HMAC over about 60 bytes (microseconds); the row was loaded before as well.
- Failures tolerated: a Circle whose key row fails its seal answers INTEGRITY_ERROR to every request which reads the Circle's keys
  (FetchCircleManager.java:107-108 loads all ACTIVE and RETIRING rows of the listed Circles, so a list of Circles fails as a whole, the
  rule for every sealed row, RUNNING.md "Sealed rows and repairs"). Availability, not silence.
- Open questions for the owner: none that blocks. One confirmation is asked (not a question of design): the Trustee extension and the budget of 8 hours, see "The Trustee seal".

What was read in the code (every claim of this note)
 1. `RotationManager.begin` (eds-core/.../managers/RotationManager.java:132-153): locks the Circle (`findAndLockCircle`, which also
    refreshes it, CommonDao.java:489-496), reads `findKey(circle, ACTIVE)` and `findKey(circle, RETIRING)`, returns null (the caller treats
    null as "nothing to do") when the ACTIVE row is not the handoff's key, or when a RETIRING row exists which is not the handoff's
    previous key. Both are legal races (a rotation by another stone), which is why the silent null cannot simply become an error; the fix is
    that a row which is not what it was sealed as is never read as a row.
 2. `RotationDao.findKey` (model/RotationDao.java:57-65): the named query `key.findByCircleAndStatus` ordered by id descending, at most one
    row. `findKeys` (:73-80) for many Circles. Both load entities, so a @PostLoad check on `KeyEntity` runs for them.
 3. `KeyEntity` (model/entities/KeyEntity.java:53-): circle (LAZY ManyToOne, `updatable = false`), algorithm (`updatable = false`), status;
    no seal, no `row_mac`. `eds_keys` (eds-schema.sql:350-362): id, circle_id, algorithm, status, altered, added; no `row_mac`.
 4. The writers of key rows, all of them (grep `new KeyEntity`, `KeyEntity k`, `eds_keys` in eds-core/src/main): (i) ProcessCircleManager.java:203
    creates the first row (ACTIVE) with `dao.save`, in the transaction of the creation; (ii) `RotationManager.start` (:158-175) inserts the
    new ACTIVE row and sets the old one to RETIRING, after `begin` locked the Circle; (iii) `RotationDao.deleteKey` (:219-222), a JPQL
    delete in the end step (RotationManager.java:419), which needs no seal; (iv) `RotationDao.lockKeyUnlessHeld` (:205), a `FOR UPDATE
    SKIP LOCKED` select by id, writes nothing. `DataDao.updateContentKey` (:107) changes `eds_data.key_id`, not a key row. Nobody else
    sets the status of a key row or its Circle.
 5. The seals today: nine tables (SECURITY.md :499-505 lists them; RowResealer.java:100-113 reseals them; MasterKeyRotationManager.Table
    :80-90 rewraps them). `CircleEntity.sealFields()` (:187-196) is the style: `RowSeal.row(TABLE, getId()).text(..).flag(..).bytes(..)`;
    `TrusteeEntity.sealFields()` (:250-255) binds a row to others by id: `.number(idOf(member)).number(idOf(circle)).number(idOf(key)).name(trustLevel)`.
    `RowSeal.Fields` has `text`, `name(Enum)`, `number(Long)`, `bytes`, `time`, `flag` (jce/RowSeal.java:120-178). The table name and the id
    are the first fields of every seal (`RowSeal.row`, :220), so a seal made for one table or row never verifies for another.
 6. The listener (model/entities/RowSealListener.java:62-72): `check` throws `RecordIntegrityException` and calls
    `RowSealAlarm.failed(table, key)` (the counter and the one log line a minute per row) when the row is not sealed or not sane.
    The callbacks the entities add: `@PrePersist @PostPersist @PreUpdate` call `sign`, `@PostLoad` calls `check` (CircleEntity.java:217-229).
 7. `RotationBean.rotate` (RotationBean.java:~120-135) catches a RuntimeException of a step and logs `ERROR ... stopped: <message>`, then
    `CircleRotations.finished(handoff)`; `rotateOnce` (:~150) returns when `begin` gives null. So a failing load inside `begin` is an ERROR
    line plus the alarm of the listener; today the null is not even a line.
 8. The start-up probe pattern (R9-E2E-6, built): `SchemaManager.prepare` (SchemaManager.java:~140-150) ends with
    `chamberFlagExists(connection) ? READY : FAILED`; the probe is `SELECT chamber FROM eds_circles WHERE 1 = 0` (:277-284) and logs "The
    database was made before the chamber flag of eds_circles: create it anew (RUNNING.md)". Its test is SchemaManagerTest
    `testDatabaseMadeBeforeTheChamberFlagIsRefused` with the old script `schema/eds-schema-before-chamber.sql` as a test resource. The
    schema version is 4 and stays (`SchemaMigrations` is empty, PLAN.md :156, :3649-3657).
 9. SECURITY.md: the sentence the finding calls ":538" is now at :547 ("Someone with the database cannot null the date a removed Trustee's
    Circle Secret is due to be rotated ..."); the table of covered columns is :497-507; "What a database writer can still do" is :526-538.

L2 Solution

Options
 a. Seal `eds_keys` (CHOSEN, owner). A column `row_mac` on `eds_keys`; `KeyEntity` implements `Sealed`; every load checks it. What it
    changes: schema (one column), one entity, the reseal mode and the MasterKey replacement each get the table, a second start-up
    probe, test data. New surface: one more sealed table (so one more table of rows which fail closed: availability, as for every
    sealed row); a check per key load (hot path, microseconds); the error for a bad row at `begin` (an existing text, the integrity
    answer); a second probe at the start (a development aid, goes with the others at go-live); the reseal mode and `MasterKeyRotation`
    cover the table. Undone: drop the column and the entity's interface; development databases are made anew.
 b. Raise only the alarm and an ERROR when a Circle whose rotation is due has key rows which disagree with the sealed Trustee rows.
    Rejected: a heuristic (what "disagrees" means is a rule which can be bypassed: the Trustee rows name a key id, not that it is
    the newest) and it still reads unsealed rows as truth.
 c. Accept and write it into SECURITY.md. Rejected by the owner: the effect (a removed person keeps reading) is exactly what the promise
    is about, and the fix is small.
 d. Seal the order only, an "epoch" row. Rejected: freshness (R5-CRYPTO-1), accepted for 2.0, would change the model.

What the seal covers (the fields, in this order; the table name and the row's own id come first by `RowSeal.row`)
 `RowSeal.row(TABLE, getId()).number(idOf(circle)).name(algorithm).name(status)`
 - `circle_id` as `.number`: a row cannot be moved to another Circle (the Trustee rows seal `key_id`, the key row seals the Circle, so the
   chain Trustee -> key -> Circle is bound; moving the row fails its seal, as for `eds_metadata`).
 - `algorithm` (it decides which key is generated and how the wrapped secret is read) and `status` (ACTIVE / RETIRING: the thing the
   rotation decides on) as `.name(Enum)`, as `trustLevel` of the Trustee.
 - The id: by `RowSeal.row`, so a row cannot be given the seal of another row, nor two rows exchange their ids.
 - Not covered: `altered`, `added` (as in the other tables; the time is not a decision), and no wrapped-key material, because there
   is none in this table: the Circle Secret is wrapped in `eds_trustees` (`circle_key`, `previous_circle_key`, `external_key`) and
   `eds_circles.external_key`, whose AADs bind the key row id (AbstractManager.trusteeBinding :1279), and `eds_data.key_id` which is
   inside the AAD of every content chunk (DataFormat.Context). The key row id is therefore authenticated from three sides; the key
   row now also authenticates itself.
 - `sealKey()` (the name in the log, never a secret): the id of the key row as text (`String.valueOf(getId())`). It must not read the
   Circle: the association is LAZY, and `check` runs inside the load. The seal itself reads `circle.getId()`; the implementer proves with a
   test (Hibernate statistics, the number of statements of loading a key row) that this does not load the Circle row. R2 probed it on
   Hibernate 6.6.40 and 7.4.9 (H2, plain): `getId()` of the lazy proxy inside @PostLoad loads nothing, so no mirror column. Hibernate 7.4 with
   the enhancement of Quarkus is unproven, so the same test also runs under eds-quarkus (criterion 16).
 - `isSane()`: true (no bounds; the enums are the bounds, a value outside them fails the load with a mapping error, not silently).
 - The seal format number stays 1 (`RowSeal.FORMAT`): a new table does not change what a seal of an existing table means. The Trustee
   extension (below) DOES add fields to an existing table and so changes the seal of every Trustee row; the format number still stays 1,
   because old rows fail either way (clean break: development databases are made anew or sealed anew, nothing is migrated) and a
   second number would only name a state which no database holds.

How rows are created and updated (the rule R9-E2E-6 noted: no writer without lock + refresh)
 - Creation (ProcessCircleManager.java:203): `dao.save(keyEntity)` signs at @PrePersist and again at @PostPersist (the id is known after the
   insert; the flush writes it). The Circle is new and locked by being new; nothing to read first.
 - Start of a rotation (RotationManager.start, :158-175): the new row is a persist (as above). The old row goes ACTIVE -> RETIRING by the
   entity (`@PreUpdate` signs). It was read by `begin` AFTER `findAndLockCircle`, which holds the Circle for the transaction, and every
   writer of key rows takes that lock first (creation: the Circle is new; start: `begin`; delete: the end step, which locks the Circle,
   RotationManager.java:~380-420). Because a stale entity would seal what it held, `begin` calls `dao.refresh(active)` and
   `dao.refresh(retiring)` on the rows it found, after the lock, as `removeLeft` does for entries (RotationManager.java:273 "the row is
   read anew after the lock, which protects a long-lived EntityManager"). Hibernate fires @PostLoad on a refresh (to be shown by test 7,
   not assumed); so the refresh also checks the seal of a row which was in the context already.
   Consequence of the stale case with the refresh in place: none. Without it, a status written from a stale ACTIVE would seal RETIRING
   over what another stone already wrote; the sealed fields are all of the row's own columns, and `circle` and `algorithm` are
   `updatable = false`, so the worst a stale write can do is a seal which fails at the next load (fail closed); the refresh and the lock
   keep that from happening at all.
 - End (RotationBean/RotationManager end step :395-420): `deleteKey` is a JPQL delete by id: a deleted row has no seal to keep; the
   Trustee rows are moved to the new key first (already so). Nothing new.
 - No new writer is introduced. Rule for the future (written in the Javadoc of `KeyEntity`): a writer of a key row takes the Circle first
   and reads the row anew; a statement which changes a covered column leaves the seal failing (Sealed Javadoc).

What a bad seal does at begin(), the job and the end step (R2 changes 1, 3, 4)
 - `begin()` after the Circle lock and the refresh: (i) a key row which fails its seal throws in the @PostLoad (`RowSealAlarm.failed`, then
   `RecordIntegrityException`). (ii) R2 found that this alone is not enough: after `UPDATE eds_keys SET status = 'RETIRING'` on the only
   ACTIVE row, `findKey(ACTIVE)` returns no row and no @PostLoad fires; a row moved to another Circle is likewise not in the result. So
   `begin` treats `active == null` as an integrity failure: `RowSealAlarm.failed("eds_keys", circle.getExternalId())` and `throw new
   RecordIntegrityException()` (the listener's `checkFixed` is package-private; see "The new method of the listener" below). Only "an ACTIVE row exists, with another id" and
   "a RETIRING row which is not the handoff's previous key" stay a silent null. A query which returns an entity already in the persistence
   context does not fire @PostLoad (R2 probe), which is why the refresh stays.
 - Why the refresh stays in `begin`: R2's probes show `refresh` fires @PostLoad (also with PESSIMISTIC_WRITE). A production EntityManager is
   scoped to the transaction, so there it hardly matters; it matters for eds-core tests with a long-lived context and for the rule "lock,
   then read anew before a seal-changing write". Cost: two selects per offer (an offer happens only when a rotation is due or under way).
 - The background job (change 3): `RotationBean.rotate` catches the RuntimeException, logs an ERROR with the stack and calls only
   `CircleRotations.finished(handoff)`; `offer` therefore accepts the next Trustee request at once and `RotationRunner.afterTheRequest`
   starts a new job each time (claim, Circle lock, failing load, ERROR with stack): one forged row in a due Circle would give every request of
   every Trustee a failing job. So: `rotate` catches `RecordIntegrityException` separately, logs ONE line without the stack (`The rotation of the
   Circle Secret of the Circle {} stops: a row of eds_keys or eds_trustees failed its seal. It is tried again in an hour.`) and calls
   `CircleRotations.retryLater(circleId)` (an hour, as for a rotation which cannot end), before `finished`. The counter was raised by the
   listener already. A second offer within the hour is refused (`isHeldBack`, CircleRotations.java:~125).
 - The end step (change 4): `RotationBean.endStep` (:237-246) catches every RuntimeException at DEBUG and answers MORE, meant for "an object
   written with the retiring secret while the end ran". A tampered RETIRING or next row makes `end()` throw, which then becomes five rounds
   of five seconds and the misleading WARN "Data Objects are left ...". `endStep` rethrows `RecordIntegrityException` (it is not the case
   the catch was written for) so that `rotate`'s handler above is the one place which tells. Other exceptions stay as they are.
 - The honest silent nulls and "not tampering" cases are as above. The list of Circles and the Circle's own requests load every row of a
   status (FetchCircleManager.java:107-108, `addRotations`), so a forged extra key row fails the whole list of Circles of every Member of that
   Circle with INTEGRITY_ERROR, and `fetchCirclesForAdmin` the Administrator's whole list on the stone. Documented (RUNNING.md, SECURITY.md).
   A row with a lower id than the newest of its status is inert for `begin` (it is not loaded there) and fails in the lists. No check of
   "exactly one ACTIVE" beyond "at least one" is added (a second valid ACTIVE row needs the MasterKey).
 - What the scalar counts do not see: `StatusManager`'s counts (`rotationsDue` and the like, :274, :279) read `eds_keys` as scalars, without
   loading rows, so a forged RETIRING row hides a due rotation from `rotationsDue` until an offer raises `integrityFailures`. Written
   into RUNNING.md; not closed (it would read every row of the table for the status).

The new method of the listener (R2)
 - `public static void missing(final String table, final String key)` in `RowSealListener`, beside `checkFixed`. It does what `checkFixed` does for a
   row which fails, and honours the same `SEALING` thread-local: unless the rows are being sealed anew (`withoutCheck`), it calls
   `RowSealAlarm.failed(table, key)` and throws `new RecordIntegrityException()`; under `withoutCheck` it does nothing. `begin` calls
   `RowSealListener.missing("eds_keys", circle.getExternalId())` when `active == null`. Test: `RowSealListenerTest` (the alarm is counted and the
   exception thrown; nothing is thrown or counted under `withoutCheck`).
 - Two meanings under `table=eds_keys key=` in the log: the key of a row which failed its seal is the key row's id (`KeyEntity.sealKey()`), the
   key of a Circle without an ACTIVE row is the Circle's external id. RUNNING.md says so in one sentence (the alternative, logging the id of the
   missing row, has no id to log).

What is NOT closed
 - Replay of a whole old row with its seal (an old RETIRING row put back, an old status): R5-CRYPTO-1, accepted for 2.0. The effect here is
   bounded: a replayed RETIRING row whose key is gone has no Trustee row and no content on it; the honest check (`previousKeyId` equal) answers
   null, as for a rotation by another stone. It can delay the next rotation by the length of one offer; it cannot keep an old secret in use
   without also restoring Trustee rows, which is the replay of the accepted limit.
 - An operator who starts the stone in the reseal mode (`EDS_RESEAL_ON_START=true`) seals the rows as they are, also a forged key row.
   Same as for `chamber` and `external_key` (SECURITY.md :536); whoever can start the stone with the mode can give it a MasterKey source.
 - Whoever has the MasterKey and the database (SECURITY.md :529) can make any row, also this one.
 - A deletion of rows (accepted for all tables).

Repair and retry (R2): after a tampered row is repaired, the rotation waits up to an hour (`retryLater`) or until the stone restarts; RUNNING.md says it.

Reseal mode and rotation of the seal key for this table
 - RowResealer (RowResealer.java:61-67 queries, :100-113 the list): add `KEYS = "select e from KeyEntity e where e.id > :last order by e.id asc"`
   and `counts.add(table(entityManager, "eds_keys", KEYS, KeyEntity.class))`; the log line `Sealed anew: table=eds_keys rows=.. wrongBefore=..`
   names a forged row. A forged row which was inserted is sealed by it: stated above (not closed). The reseal order: after the Circles.
 - MasterKeyRotationManager.Table (:80-90): add `KEYS("KeyEntity")` after `CIRCLES`. `anew` (:~498-509) returns the no-op `() -> { }` for a table
   with nothing wrapped, so the replacement of the MasterKey seals the key rows anew under the new key version, like the Circle rows.
   Tests which count tables (`MasterKeyRotationTest` :571, :593, :951 use `Table.values().length`; BigIdentityTest :106, :151 loop over
   `Table.values()`) follow without change; the implementer runs them. A key row which fails its seal is "left as it is, counted" by the job
   (:~480), as every row.
 - The status number of rows left under an old key version counts the new table; RUNNING.md says it with the rest.
 - A forged or unsealed key row is FAILED in the job (left as it is, counted), so `stale` stays above 0 and the job never flips: repair or delete
   the row, or use the reseal mode (RUNNING.md).
 - Locks of the job (R2 note): `rewrapUnchecked` takes `PESSIMISTIC_WRITE` with `SKIP LOCKED` on every table, so key rows are locked `FOR UPDATE`
   a batch at a time. On PostgreSQL an upload whose foreign key check takes `KEY SHARE` on a key row waits for that batch, and the end step of
   a rotation (`lockKeyUnlessHeld`, SKIP LOCKED) answers MORE and the job `retryLater` for an hour. ACCEPTED, for the length of a replacement of
   the MasterKey, which is rare and announced; written in RUNNING.md. Not new code.

The Trustee seal (an EXTENSION decided by the coordinator at R2; to be confirmed by the owner)
 - R2 found a hole of the same kind in the Trustee row: `TrusteeEntity.sealFields()` (:250-255: member, circle, key, trust level) does not
   cover `previous_key_id` or `previous_circle_key`. A writer who sets `previous_key_id` to NULL during a rotation makes `CircleRotations.offer`
   (:~125) build a Handoff with `previousKeyId == null`; `begin` sees the RETIRING row, `Objects.equals(retiring.id, null)` is false and returns
   null: the rotation never resumes, the old secret stays, no seal fails. Sealing the key rows alone would leave that open, so this ticket
   closes it too: the owner wants the core security safe, the model is not frozen, and the clean break is in force.
 - The change: `sealFields()` gets `.number(idOf(previousKey)).text(previousCircleKey)` APPENDED (the others keep their order). It changes the
   seal of EVERY Trustee row (a null adds bytes), so every existing development database fails at its Trustee rows: made anew, or the
   reseal mode once (RUNNING.md). No column is added, so the probe cannot detect it; the message of a failing Trustee is the integrity
   answer with `table=eds_trustees` in the log, and RUNNING.md says it in the schema paragraph. The schema version stays 4.
 - The writers of the two columns (grep): RotationManager.java:170-171 (start) and :410-411 (end), both under the Circle lock after `begin`;
   AbstractManager.java:1241-1242 (`grantCircleSecrets`, a new Trustee row) and :1260 (`rewrapCircleSecrets`, the requesting Member's own row when
   they change their keys); MasterKeyRotationManager.java:534 (`anewTrustee`, which ends in `reseal()`). Not verified by the designer: whether
   the add-Trustee and key-change requests hold the Circle lock when they write the row (the lock rule of the manager is the protection; with
   the seal, a stale entity writes the previous key and its seal together). Criterion 20 makes the implementer show it.
 - Why this stays in THIS ticket (coordinator's reason): both are seal gaps of the same rotation state; one schema and clean-break event, one
   gate, one load test; splitting means two seal changes, two R2 and two regenerations of the test data. The alternative, a separate
   second part with its own criteria block, is what criteria 19 to 21 already are, so it can be cut out whole.
 - Design choice: the TEXT of `previous_circle_key` is sealed (it detects the replay of an old wrap and any change, at the price of coupling
   the seal to the MasterKey wrapping of that column, which the replacement of the MasterKey already reseals after rewrapping), instead of
   only a flag "is null". The asymmetry: `circle_key` is not sealed, because it is bound by its AAD to the key id (`trusteeBinding`) and its
   unwrap fails when it is changed; `previous_circle_key` is sealed because its absence or a swap is silent (no unwrap happens when the key id is gone).
 - Honest scope: this is not asked for in the finding, it was decided by the coordinator on the review of R2 and adds about 1 hour (budget 8
   hours). If the owner does not want it, criteria 19 to 21 and this section leave and the hole is written into SECURITY.md as a
   limit. It is flagged for the owner: the extension and the budget of 8 hours need his confirmation before the implementation; the coordinator proceeds under the autonomous mandate and the owner's "core part of the security, should be safe".

The clean break and the start (as R9-E2E-6)
 - `eds_keys` gets `row_mac VARCHAR(64) DEFAULT '' NOT NULL, -- Seal of the id, the Circle, the algorithm and the status, made with a key of the
   MasterKey` straight into `CREATE TABLE eds_keys` (eds-schema.sql:350). The schema version stays 4; `SchemaMigrations` stays empty; the golden
   `eds-schema-v4.golden.sql` is made anew with `-Deds.schema.golden.update=true`. The comment of the table (:335-349) gets one sentence.
 - Existing development databases: the column is missing; the first load of a key row would be a SQL error. A second probe AFTER the chamber probe
   (the chamber probe first, then this one, so a database with neither column gets the chamber message): `SELECT row_mac FROM eds_keys WHERE 1 = 0` (as `chamberFlagExists`; one method for both, two messages is cleaner: a method
   `columnExists(connection, "eds_keys", "row_mac")`), on failure the start stops with "The database was made before the seal of eds_keys:
   create it anew (RUNNING.md)". The probe is a development aid and goes with the other at go-live. Not repairable by the reseal mode, which
   seals what the entity holds and needs the column.
 - A development database which HAS the column but whose key rows were made unsealed (by SQL, or by a build before the entity was
   sealed): each fails its seal, so the Circles fail; made anew, or the reseal mode once (it seals whatever is there, forged or not;
   RUNNING.md says to check the Circles after).
 - Several stones on one database (PLAN.md "Several stones"): a stone of an older build on the same database writes key rows with an
   empty `row_mac` and fails the seal of rows a new stone wrote; stones of different builds which cover different columns show as tampering
   until the rows are sealed anew (SECURITY.md :536 already says this in general; the sentence stays and RUNNING.md names `eds_keys`).
   Not a case for 2.0 (clean break).

The load test
 - It applies: ONE run of 15 minutes (16 users, the pool matched, `-Deds.load.pool=40`, 0 FAILED) before the commit. Reason: the
   check is not on the streaming path of the bytes, but the key row is loaded by every request which loads a Trustee or a content row
   (see L1), so it is on the path of every upload and download. The expected cost is one HMAC-SHA-256 over about 60 bytes per key row per
   request, and the longer Trustee seal adds the text of `previous_circle_key` to the input only while a rotation runs (microseconds; the
   rotation loads of the load profile add the Circle lock path, which does not change). The rule of DOD-LEVELS (:219) names
   "limits, streams, HTTP layer or transactions"; this is none of them, so it is a decision, not an obligation: judged against the
   cost of a regression on a path every request takes, one run. The realistic profile and the 40-user run are not needed.
   If the run shows a loss, the first suspect is a `sealKey()` or the check loading the Circle through the lazy association (test 4).

Proof plan
 - Failing on the base, written first: (1) a key row inserted by SQL (ACTIVE or RETIRING) with an empty seal in a Circle whose rotation is
   due, then `begin(handoff)`: on the base returns null, no alarm (the finding); after the fix throws `RecordIntegrityException` and
   `RowSealAlarm` counts one. (2) The status of the honest ACTIVE row changed to RETIRING with SQL; (3) the Circle of a row changed
   with SQL (moved to another Circle); (4) the Trustee's `previous_key_id` set to NULL mid-rotation (criterion 19); (5) criteria 3a2, 8, 8b
   on the base as each says.
 - Stay green: the whole core suite (default zone, H2); the rotation tests (CircleRotation*, RotationBeanTest, AbstractRotationLockOrderTest
   H2 and PostgreSQL), MasterKeyRotationTest, BigIdentityTest, SchemaFingerprintTest (golden made anew), SchemaManagerTest, FitNesse and the
   flow step of `./eds.sh build --test`, one load test.
 - Cannot be tested without PostgreSQL: the variants under `-Pit` with the PostgreSQL container; reported as not run if there is none
   (as the other `*PostgresTest` classes `assumeTrue`).

Acceptance criteria (numbered; each says its test and whether it fails on the base)
 1. A row inserted into `eds_keys` by SQL (`INSERT INTO eds_keys(circle_id, algorithm, status) VALUES (<circle>, 'AES_GCM_256', 'RETIRING')`,
    and the same with 'ACTIVE') in a Circle whose rotation is due: `RotationManager.begin(handoff)` throws `RecordIntegrityException`
    (it does not return null), `RowSealAlarm` counts one failure for `table=eds_keys`, and no rotation starts (no new key row, the Trustee
    rows unchanged). Test: `KeySealTest.testAKeyRowPutInBySqlFailsTheBeginAndIsCounted` (H2). Fails on the base (begin returns null, no count).
 2. The same on PostgreSQL. Test: `KeySealPostgresTest` (the abstract steps in `AbstractKeySealTest`, as `RotationLockOrderH2Test` /
    `RotationLockOrderPostgresTest`; `assumeTrue` without a test database; mandatory under `-Pit`). Fails on the base.
 3. Changed rows, as the code sees them. (a) A changed `algorithm` of the ACTIVE row: `begin` throws `RecordIntegrityException` (the row is
    loaded). (b) The status of the only ACTIVE row changed to RETIRING, or its `circle_id` changed to another Circle: `begin` throws
    `RecordIntegrityException` because the Circle has no ACTIVE row (criterion 3a2 below); the list of Circles (`FetchCircleManager`, the
    RETIRING rows, and the Circle to which a row was moved when it is in the batch) answers INTEGRITY_ERROR. Tests:
    `KeySealTest.testAChangedAlgorithmFailsTheBegin`, `KeySealTest.testAChangedStatusOrCircleFailsTheListAndTheBegin`, and `RowSealAttackTest`
    gets the case of the list. Fail on the base (begin returns null in (b), no seal in (a)).
 3a2. A Circle with no ACTIVE key row (its status or Circle changed by SQL; a deleted row only if the test removes the Trustee and content rows which reference it first, otherwise that case is dropped) gives `RecordIntegrityException` and one failure
    on `table=eds_keys` in `begin`, not null; a Circle with an ACTIVE row of another id than the handoff's still gives null (rotated
    meanwhile). Test: `KeySealTest.testNoActiveRowIsAnIntegrityFailureButAnotherIdIsNot`. The first half fails on the base (null).
 4. A key row of another Circle given to this Circle (moved by SQL) fails; the seal of one row put on another row (exchanged ids, copied
    `row_mac`) fails. Mechanics (R2): `trustee_key_fk`, `trustee_previous_key_fk` and `data_key_fk` have no cascade, so SQL cannot exchange the ids
    of, or delete, a key row which a Trustee or content row references (H2 and Hibernate reject it): these cases use UNREFERENCED key rows which the
    test inserts itself (a second Circle's row, copied seals between two such rows). Test: `RowSealIdentityTest.testKeyRowsCannotBeMovedOrExchanged`. Fails on the base. And: the check of a key row
    does not load its Circle row (Hibernate statistics: loading a key row by id issues one statement on `eds_keys`, none on `eds_circles`)
    - `KeyEntityTest.testTheSealCheckDoesNotLoadTheCircle` in eds-core and the same in a `@QuarkusTest` of eds-quarkus. It guards the hot path; passes on the base (it guards what must stay).
 5. An honest rotation: creation seals the first row, `start` inserts a sealed ACTIVE row and re-seals the old row as RETIRING, the end step
    deletes the old one; after each step every row of `eds_keys` verifies (`isSealed()`), and a second rotation right after works. Test:
    `KeySealTest.testTheRotationKeepsEveryKeyRowSealed` (H2) and the existing rotation tests green unchanged. Guards what must stay.
 6. `KeyEntity` is sealed on write: persist signs at @PrePersist and @PostPersist (the id), a status change signs at @PreUpdate; a
    seal of an older status does not verify. Test: `KeyEntityTest.testEntity` extended (the seal verifies after the persist and after the
    update). Fails on the base (no `isSealed`). The existing `testCircleCannotChange` WILL FAIL after the seal (R2): setting the
    non-updatable `circle` on a managed entity still fires @PreUpdate and writes a seal computed from the new in-memory Circle while
    `circle_id` stays, so the next load fails the seal. It is rewritten: `KeyEntityTest.testChangingTheCircleOfAManagedKeyPoisonsTheRow` expects
    `RecordIntegrityException` on the next `find` (and, by native SQL, `circle_id` unchanged). That is fail closed, not silent; the Javadoc of
    `KeyEntity` and of `sealFields` says: changing an `updatable = false` column of a managed entity poisons the row (the seal and the column
    disagree); nothing does it. The same case is covered in `RowSealIdentityTest`.
 7. Lock and refresh: while another stone's committed rotation has set the row to RETIRING, a `begin` of a stone whose context holds the old
    ACTIVE entity returns null ("rotated since", legal) and the row still verifies; `begin` calls `refresh` after the Circle lock, and
    the refresh fires the seal check (a key row whose seal was broken after it was loaded into the context fails at the refresh). Test:
    `AbstractKeySealTest.testBeginReadsTheRowsAnewAfterTheLock` (H2 and PostgreSQL, two connections). R2 probed that `refresh` fires @PostLoad and that a query returning an entity already in the context does not, so the second half needs the refresh and fails on the base.
 8. A bad seal in a running rotation stops loudly ONCE and does not spawn a job per request: the job with a tampered key row (or Trustee
    row, criterion 19) ends with one ERROR line without a stack, counts one failure, calls `CircleRotations.retryLater` and frees the
    Circle; a SECOND `offer` within the hour starts no job (no claim, no Circle lock, no second line). Test:
    `KeySealTest.testTheRotationJobStopsLoudlyOnceAndIsHeldBack`. Fails on the base (no line, a job per offer).
 8b. A tampered RETIRING or next row in the middle of a rotation (after `start`, before the end): the end step does not hide it. `endStep`
    rethrows `RecordIntegrityException`; the rotation does not run five rounds of five seconds and does not log the WARN "Data Objects are
    left ..."; the handler of criterion 8 tells it. Test: `KeySealTest.testATamperedRetiringRowMidRotationEndsLoudly`. Run twice: with a Circle which has a feature with a
    `leave: remove` kind and with a Circle which has none (R2: `removeLeft` loads the Trustees, so a tampered Trustee row throws there first,
    and `RotationBean.removeLeft` (:~280-297) catches every RuntimeException, logs a WARN with the stack in round 0, leaves `sweepDone`
    false and never reaches `endStep`: five rounds with pauses, an alarm per round, then the WARN "Data Objects are left ..." and
    `retryLater`). So `removeLeft` also rethrows `RecordIntegrityException` (the `Interrupted` catch stays as it is). Fails on the base
    because the exception is missing: on the base a tampered RETIRING row is not detected at all, `end()` proceeds, and no MORE and no WARN
    appear; the red is the absent exception and the absent count.
 9. Replay of a whole old valid row is not detected (accepted, R5-CRYPTO-1): a key row, unreferenced, deleted and put back with its old seal verifies (an unreferenced row of the test, see criterion 4).
    Test: `KeySealTest.testAReplayedKeyRowVerifiesAsAccepted` (documents the limit; it guards against a claim in the documents which is
    wrong). Passes on the base for the same reason.
10. The reseal start mode seals `eds_keys` anew: after `RowResealer.reseal`, a tampered row verifies and the log line has `table=eds_keys`,
    `wrongBefore` = the number of tampered rows. Test: `RowResealerTest` (:82 asserts the exact ordered list of counts: it gains `Count("eds_keys", 3, 0)` after the Circles' count, and a case with a tampered row). Fails on the base (no line).
11. The MasterKey replacement seals `eds_keys` anew: after a replacement to version 2, every key row carries version 2 and verifies; the
    status counts rows of the table. Test: `MasterKeyRotationTest` (the existing tests which loop `Table.values()` pass; one new case
    `testKeyRowsAreSealedAnewWithTheNewVersion`). Fails on the base (`Table.KEYS` does not exist).
12. The schema: `eds_keys` has `row_mac VARCHAR(64) DEFAULT '' NOT NULL` (the line sits after `status`, before `altered`, in eds-schema.sql:350-);
    the golden is made anew; the version stays 4 and `SchemaMigrations` is empty. Test: `SchemaFingerprintTest` (the existing three). It
    CANNOT fail on the base: it proves only that script and golden agree, so it guards the golden against being merged as text or left
    stale; the reviewer reads the diff of the golden for exactly the one column (the golden holds no comments, so the comment of the script does not appear there). The failing proof of the column is criterion 13
    and the suite.
13. A database made before the seal of `eds_keys` is refused at the start with "The database was made before the seal of eds_keys: create it anew
    (RUNNING.md)": `SchemaManager.prepare()` returns FAILED and the log holds the message. Test:
    `SchemaManagerTest.testDatabaseMadeBeforeTheSealOfTheKeysIsRefused` on an H2 database made from the current script text with the one line
    `row_mac ...` of `CREATE TABLE eds_keys` removed (the line is the one after `status` of that table; the test cuts it out; no new resource) and asserts the KEYS text; the existing `testDatabaseMadeBeforeTheChamberFlagIsRefused` is changed to assert the CHAMBER text (today it asserts only "create it anew", which both messages contain). Fails on the base
    (the start is READY).
14. The generated test data seals its key rows: `GenerateTestData` writes `row_mac` for the three `eds_keys` rows (ids 1 to 3, so the seal can use
    `withId`), `data.sql` is regenerated, never edited; the comment in `GenerateTestData` which cites a `TestDataSealTest` (it does not exist)
    is corrected. Test: `SealedEntitiesTest.testTheKeyRowsOfTheTestDataAreSealed` (the class already loads every row of `data.sql`, :424; its other changes are named in criterion 21).
    It fails on the base only as a compile error (no `isSealed` on `KeyEntity`), which the reviewer accepts as "red".
15. Other tests and the table counts: no test loads a raw-inserted key row as an entity (R2 grepped: `StoreTestDatabases.createDataRow` :124,
    `PostgresLockModeTest` :138, `PostgresSchemaTest` :341 insert and read by ids only). `MasterKeyRotationTest` (:571, :593, :951 use
    `MasterKeyRotationManager.Table.values().length`) follows without change; `BigIdentityTest` (:106, :151) loops over its OWN private enum
    `Table`, not the job's, and is not affected (add KEYS there only if the implementer finds it needs it). `RowResealerTest` :82 asserts the
    exact ordered list of counts and gains `Count("eds_keys", 3, 0)` at the position chosen in `RowResealer.reseal` (after the Circles); this
    is criterion 10's test. The tests which run `rotate` are in `CircleRotationTest` (there is no RotationBeanTest). Check: `-Pit` green.
16. The whole suite of eds-core (default zone, H2) and of eds-quarkus is green on the final commit; the PostgreSQL variants ran or are named
    as not run; `./eds.sh build --test` (FitNesse, the flow step) is green; the 15 minute load test (16 users, `-Deds.load.pool=40`) ends
    with 0 FAILED and no loss which the reviewer can name against the baseline: the 15 minute run of 2026-12-10 recorded in R9-AUTHZ-1.md :160 (0 FAILED, 0 lines at ERROR); the numbers of both runs are reported and read by the reviewer, no percentage is set.
    The statistics test of criterion 4 also runs under eds-quarkus (Hibernate 7.4 with enhancement: R2 did not prove it there).
17. Documents (read by the reviewer; SECURITY.md never says that `eds_keys` or key rows are unsealed, so these are NEW sentences, not
    corrections): SECURITY.md (a) the sentence at :547 says the date AND the key rows are sealed, so one inserted row cannot keep a removed
    Trustee's Circle Secret in use; (b) the table (~:493-502) gets `eds_keys | id, circle_id, algorithm, status` and `eds_trustees` the two
    new columns; (c) "What a database writer can still do" (:532) names `eds_keys` in the replay, reseal-mode and deletion items; (d) the sentence of the paragraph "Not covered" (:510) which lists the wrapped Circle Secrets as not covered is changed: the previous wrapped
    secret of a Trustee (`previous_circle_key`) is covered, `circle_key` is not (bound by its AAD to the key id); (e) a new
    sentence on the availability trade-off: a forged key row fails the Circle lists of every Member of that Circle and of the
    Administrator's list, and the scalar counts of the status do not see it. RUNNING.md: "Sealed rows and repairs" (:726-768) names the
    table and the new Trustee columns in the list (:741-749) and the paragraph which says the wrapped keys are not covered gets the asymmetry; the log key of the two meanings; a retry after a repair waits up to an hour or a restart; the locks of the MasterKey job (accepted); the schema paragraph (:250) gets the second refusal; a forged or unsealed key
    row is FAILED in the MasterKey job, so `stale` stays above 0 and the job never flips: repair or delete the row, or use the reseal
    mode; the same for a development database whose trustees were sealed before the extension (made anew, or the reseal mode once, then check
    the Circles); the forged-extra-row amplification and the scalar counts. PLAN.md: :3781 table, :3789 (`eds_keys` leaves the unsealed
    list and the sentence that wrapped keys are not covered gets the same asymmetry), the `eds_keys` schema paragraph (:3489) and :1586 list `row_mac` as every other table does, the trustee paragraph (:3496-3501) the
    two covered columns. REQUIREMENTS.md :134: no change. FINDINGS.md: the row R9-CRYPTO-1 AND the detail section `#### R9-CRYPTO-1` (:538-545) leave; R5-CRYPTO-1's note (:201) loses
    R9-CRYPTO-1; R9-DOC-1 (b) (:1083) says 10 of 18 tables and drops `eds_keys`; the open question (:428) is struck. Check: a reviewer greps
    `eds_keys` in the documents.
18. No new code outside the list: no Optional in logic (the new code returns null for absent), no `@SuppressWarnings` and no `NOSONAR`
    (SonarQube analysis of the changed files has no new issue; `allowed-suppressions.txt` unchanged). Check: diff read; Sonar report.
19. The Trustee seal covers the previous key (the extension, "The Trustee seal" above): a writer who sets `eds_trustees.previous_key_id` to NULL, to
    another key, or changes `previous_circle_key`, during a rotation: the Trustee row fails its seal at the next load (the request which
    loads it answers INTEGRITY_ERROR, and `offer`'s handoff is never built from it). Test: `TrusteeSealTest.testTheRotationInProgressCannotBeCut`
    (SQL: null the previous key id mid-rotation -> a request of that Trustee and the job fail loudly, one failure on `table=eds_trustees`) and the
    same for `previous_circle_key`; each run with and without a `leave: remove` feature in the Circle (criterion 8b). Fails on the base (begin returns null, the rotation never resumes, nothing counted).
20. Every writer of the two Trustee columns takes the Circle first and reads the row anew; the honest paths keep every Trustee row sealed:
    `RotationManager.start` (:170-171), the end step (:410-411), `AbstractManager.grantCircleSecrets` (:1241-1242, a new row), `rewrapCircleSecrets`
    (:1260, a Member's key change) and `MasterKeyRotationManager.anewTrustee` (:534, which reseals after). Test: the existing rotation tests green, and
    `TrusteeSealTest.testEveryHonestWriterOfThePreviousKeyKeepsTheSeal` (a Trustee added during a rotation, a key change during a rotation, the
    end, the MasterKey replacement during a rotation: each row verifies after). R2 verified the lock rule for every writer:
    start (:170-171) and end (:410-411) after `findAndLockCircle`; add Trustee through `lockedOwnTrustee` and `confirmTrustee`; `inviteMember`
    (ProcessMemberManager :284-288); `rekeyAndRewrap` (:924) through `lockCircles` and `rowsWhichAreStillThere`; `alterTrustee`, `removeTrustee`
    and `alterSecret` through `holdTarget`; `anewTrustee` reseals; and neither `TrusteeEntity` nor `KeyEntity` is `@DynamicUpdate`, so a stale
    entity cannot raise a false alarm. The implementer reports any writer found later which does not, as a deviation. Fails on the base for the compile error only (the fields are not covered).
21. The reseal mode and the MasterKey replacement still work for `eds_trustees` with the longer seal (the reseal mode calls `reseal`; `anewTrustee` rewraps
    `previous_circle_key` and then reseals, covered by criterion 20's MasterKey-during-rotation case): tests
    `RowResealerTest`, `MasterKeyRotationTest` green unchanged; `data.sql` is regenerated (every Trustee seal changes: the clean break) and
    `GenerateTestData` seals the Trustee rows with the new fields. The existing tests which pin the Trustee seal change: `SealedEntitiesTest`
    :191 asserts the exact seal input `eds_trustees, 22, 7, 8, 9, "WRITE"` and comments that `previousKey` is "Not covered", and :396 has a similar
    `assertNotEquals`; and `SealedEntitiesTest.testNoStatementOfTheMainCodeWritesACoveredColumnOutsideTheEntity` (:55, :459) scans the main code:
    its table list and `COVERED_COLUMNS` gain `eds_keys` / `KeyEntity` (circle_id, algorithm, status) and `previous_key_id`, `previous_circle_key`,
    `previousKey`, `previousCircleKey`. Guards what must stay (the changed asserts are the red-then-green of the extension).

Size (information, not a limit)
 - Main: eds-schema.sql (+2 lines), KeyEntity (+45: interface, `sealFields`, callbacks, Javadoc), RotationManager.begin (+8: refresh, no-ACTIVE
   failure), RotationBean (+10: the handler with `retryLater`, the rethrow in `endStep`), RowSealListener (+8: the public method for a missing
   row), TrusteeEntity.sealFields (+2), RowResealer (+3), MasterKeyRotationManager.Table (+1), SchemaManager (+12: second probe), GenerateTestData
   (+8) and the regenerated `data.sql` and golden. About 100 lines of main code.
 - Tests: `KeySealTest` (~220), `AbstractKeySealTest` with the H2 and PostgreSQL classes (~160), `TrusteeSealTest` (~120), small additions to
   `KeyEntityTest`, `RowSealIdentityTest`, `RowSealAttackTest`, `RowResealerTest`, `MasterKeyRotationTest`, `SchemaManagerTest`,
   `SealedEntitiesTest`, one `@QuarkusTest` (~120). About 620 lines.
 - Documents: SECURITY.md, RUNNING.md, PLAN.md, FINDINGS.md (about 45 lines).
 - Time: 8 hours (tests 4, change 2, documents and regenerated files 1.5, the PostgreSQL run and one load test 0.5 plus waiting).
 - Order: (1) tests 1, 3, 3a2, 8, 8b, 19 red on the base; (2) entity, schema, Trustee fields, data generator; (3) begin and the handler; (4) reseal and
   MasterKey; (5) probe; (6) the documents; (7) suite, PostgreSQL, load test.

Open points (after R2)
 - Proven by R2 (H2, plain, Hibernate 6.6.40 and 7.4.9): `refresh` fires @PostLoad (also with PESSIMISTIC_WRITE); a query returning an entity in the
   context does not; `getId()` of the lazy proxy in @PostLoad loads nothing; no test loads a raw-inserted key row as an entity.
 - Not proven: the enhanced Hibernate 7.4 of the stone (the statistics test of criterion 4 under eds-quarkus decides); PostgreSQL (not run by the
   designer or R2); whether the add-Trustee and key-change requests hold the Circle lock (criterion 20).
 - For the owner: confirm the extension of the Trustee seal (it changes every Trustee seal; development databases are made anew) and the budget of 8 hours.

R2 record (2026-12-11; verdict "accepted once the named changes are made"; what changed)
 1. BLOCKING, `begin` was silent for a status ACTIVE->RETIRING and for a moved row (`findKey(ACTIVE)` returns no row, no @PostLoad): a Circle with no
    ACTIVE row is now an integrity failure; criteria 1, 3 rewritten, 3a2 added; L1 sentence corrected.
 2. Criterion 6 was false (`testCircleCannotChange` fails after the seal): rewritten as a poisoned-row test, Javadoc line added.
 3. Availability amplification (a failing job per request): `rotate` handles `RecordIntegrityException` with one line and `retryLater`; criterion 8 reworded.
 4. `endStep` hid a tampered row at DEBUG: rethrows `RecordIntegrityException`; criterion 8b.
 5. Trustee seal gap (previous key): included as an extension, section "The Trustee seal", criteria 19 to 21; flagged for the owner.
 6. Criteria and documents: 12 (says what it guards), 13 (line position), 14 (red by compile error, GenerateTestData comment), 15 (BigIdentityTest has its own
    enum, RowResealerTest :82, no RotationBeanTest), 16 (5 percent tolerance, quarkus statistics test), 17 (new sentences, PLAN.md :3489 and :1586, forged
    extra row, MasterKey job `stale`, scalar counts); line references updated (RowResealer :61-67).
 7. Budget set: 8 hours, 1 load test. The refresh in `begin` stays and is explained (transaction-scoped EntityManager in production; two selects per offer).

R2 record, second review (2026-12-11; verdict "accepted once the named changes are made": 1 blocking, 8 should, 7 notes; what changed)
 Verified by the reviewer: all writers of the previous key take the Circle lock and read anew (criterion 20 is now verified, listed there); no
 false alarm from stale entities; a RuntimeException in @PostLoad reaches the caller unwrapped, so `catch (RecordIntegrityException)` in `rotate`
 matches; criterion 6 holds.
 1. BLOCKING, `removeLeft` swallows the exception (and `endStep` is never reached): it rethrows `RecordIntegrityException`; criteria 8b and 19 run with
    and without a `leave: remove` feature; "What a bad seal does" and the criterion say why.
 2. `SealedEntitiesTest` :191, :396 and the scan test (:55, :459) change: named in criterion 21; criterion 14 points to it.
 3. The contradiction in "What the seal covers" (no new field of an existing table): rewritten; `RowSeal.FORMAT` stays 1 and says why.
 4. Documents: SECURITY.md :510, PLAN.md :3789, RUNNING.md list and paragraph, the asymmetry, the detail section of the finding: criterion 17.
 5. Test mechanics: unreferenced key rows; the deleted-row case needs the referencing rows removed first or is dropped (criteria 3a2, 4, 9).
 6. The new listener method: name, signature, alarm key, `SEALING`, test (section "The new method of the listener"); the two meanings of the logged key.
 7. Scope and the proof plan list: the files and the Trustee flows named; the proof plan has criteria 19, 3a2, 8, 8b.
 8. Why the extension stays in this ticket, and that it can be cut out whole; the owner's confirmation flagged.
 9. Probe order: chamber first; both tests assert their own text (criterion 13).
10. The locks of the MasterKey job: accepted, in RUNNING.md.
11. Criterion 8b: the red is the missing exception, reworded.
12. Criterion 12: the golden holds no comments.
13. Leftovers: the "Question 1" sentence, the order of 18, the "below/above", the `reseal` precision; the design choice of sealing the text of
    `previous_circle_key`.
14. Load test: the Trustee text in the cost paragraph; the baseline is the 2026-12-10 run of R9-AUTHZ-1.md :160, no percentage.
15. RUNNING.md: after a repair a retry waits up to an hour or a restart.

Owner decision 2026-12-12: the Trustee seal extension (criteria 19 to 21, commit 3912cb23) and the budget of 8 hours are confirmed; the extension stays.
