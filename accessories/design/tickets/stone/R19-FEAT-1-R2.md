# R19-FEAT-1: review of the design (R2)

Reviewed: `R19-FEAT-1-DESIGN.md` against the code at `e1b553f58`. Reviewer: not the designer. Date: 2026-12-25.

**Verdict: accepted with changes 1 to 6.** The cause is right and complete, the solution is sound, and it needs no lock, no schema and no change of the contract. The changes are a simpler form, sharper tests, and a stale version number.

## What was run, and what was read
In a copy of `e1b553f58`, tests by name, H2 and PostgreSQL 18, with a trial of the change in the form of change 1.

| Trial | Result |
|---|---|
| Nine tests (the cases 1 to 6 of the design, 3 as three tests, and a forged declaration) on the unchanged code | 8 red, 1 green (case 6, the guard), the same on H2 and PostgreSQL. All red for the right reason: "expected 4 but was 1", an add answered 200 where 403, 406 or 413 is due, entries deleted by the listing |
| Kind decided again under the lock, declaration **not** refreshed (H2) | the same 8 red. Fault 2 of the design is therefore proven, and the row's "about 85% sure" is settled |
| Both, as designed | all green, H2 and PostgreSQL |
| The declaration held shared instead (`PESSIMISTIC_READ`) | case 6 red on H2 and PostgreSQL: the guard works |
| The same with Hibernate 7.4.17, the version of the stone (tests of `eds-core` otherwise use 6.6.40) | change: whole class green on both databases. Unchanged code: the same 8 red (H2) |
| Features, leavers, rotation, seals, authorization, write limit and lock order tests, lock guard and early return guard, with the change | three runs of about 550 tests: two green, **one with one failure**, see below |

**The one failure:** `RotationLockOrderH2Test.testAnAddWithDataIsNotRolledBackByTheEntryWriteOfTheSameMember`, "Timeout trying to lock table EDS_TRUSTEES". The full run of another branch was working on the machine at the time. That class ran six times with the change (this one failure) and five times without (none); the test alone ran five and three times, all green. The cause is **not proven**. By reading it is not this change: the data write is refused after 3 s of waiting for the Trustee row, and it starts to wait only when the entry write stands at its content row, which is after the new SELECT. The counts are too few to prove that. By rule 10 the coordinator should give it a row (unproven, older or not is open), or the next occurrence in a gate is taken for a fault of this branch.

**Read only:** everything on the MasterKey, on several stones and on the clients. **Not run:** anything of `eds-quarkus`, FitNesse, load.

## The cause
All lines read again; `FeatureManager`, `FeatureDao` and the two entities are unchanged since `7bff66d33`, the commit of the design.
- `addEntry` takes the kind in line 408, locks in 423, and uses the old kind in 425 to 436 (`about`, `keep: member`) and 460 (prune).
- `stillWritable` (749 to 758) and `pruneExpired` (1069 to 1098) refresh the Circle's feature alone. The declaration stays the cached one.
- **All readers of a declaration in `src/main`:** `FeatureManager`, `FeatureFolder` (through `FeatureManager.expiry`, reads only) and `RotationManager.leavingKinds`. The table of the design is complete. The data requests refuse every write of an entry (`FeatureFolder.refuseIf`), so no other way in exists.
- `removeLeft` is right already: each batch is a transaction of its own, and it reads the features after the lock.

## The solution, path by path
| Path | Finding |
|---|---|
| Order of the writes of a Circle | Each writer reads after the one before it has committed, so never an older declaration than that one. I1 and I2 hold at `READ COMMITTED` |
| `REPEATABLE READ` set by an operator | not covered, as for every "lock, then read" of the stone; `PLAN.md` says so already |
| Feature removed and put again, or withdrawn and offered again, while the write waits | another row of the Circle's feature: refused before the refresh. The row of the feature can't go while a Circle has it (foreign key) |
| H2 | a plain read does not wait for a writer; run |
| MasterKey under replacement | the job changes the seal, not the text; the refresh checks the seal as every load does. No new kind of failure, one row more which is read |
| Rotation of the Circle Secret | not touched: `circleSecret(trustee, early)` stays after the check |
| Early checks by the old declaration | an add which the **new** one would allow can still be refused before the lock, as if asked a moment earlier. Right |
| Listing | the prune follows the new declaration; the page still hides what the old `age` hid. Nothing is lost, the next listing shows it (run) |

**Contract and clients:** no change. The one text which changes (a demoted Member whose add waits) is one which Rune and Tolk know already (`messages.json`, for the activity of the calendar) and which `PLAN.md` lists.

## The changes
### 1. A simpler form: one file, one helper
`stillWritable` and `pruneExpired` hold the same six lines (confirm the Trustee, find the feature, compare the ID, refresh). One private helper in `FeatureManager` replaces both, and `FeatureDao` needs no new method: `dao.refresh` exists.
```java
private void readAnew(final TrusteeEntity trustee, final CircleFeatureEntity circleFeature) {
    confirmTrustee(trustee, TrustLevel.READ);
    final String feature = circleFeature.getFeature().getName();
    // A feature which was removed and put again is another row, however it is named: not the one this request read.
    final CircleFeatureEntity found = dao.findCircleFeature(trustee.getCircle(), feature);
    throwConditionalException((found == null) || !Objects.equals(found.getId(), circleFeature.getId()),
            ReturnCode.IDENTIFICATION_WARNING, featureNamed(feature) + NOT_SWITCHED_ON);
    dao.refresh(circleFeature);
    dao.refresh(circleFeature.getFeature());
}
```
`stillWritable` is then `readAnew` and `writable`; `pruneExpired` calls `readAnew`. A later writer can't forget the second refresh. `addable` and `refuseTooLarge` stay as designed. This is what was run: 39 lines added, 22 removed.

### 2. Test 3 needs a second Member
The owner of the Circle is an Administrator and passes every level. The case "level raised" needs a Trustee with `WRITE` and a new level `ADMIN`; with the owner it can't fail. The three cases are three tests or three features, each with its own assertion that nothing is stored.

### 3. Test 4 needs an entry for each case
On the unchanged code the waiting close **succeeds**, and the later cases then answer 405 because the entry is closed: red or green for the wrong reason. One entry for each of change, close, size and removal, and the message is compared too ("Nobody may ..." against "The entry is closed.").

### 4. A test for the seal
The design refuses a column query because the refresh checks the seal; nothing tests it. New test: while the add waits, the text in `eds_features` is changed by SQL without a new seal; the add is refused (592) and stores nothing. Red on the unchanged code (200), green with the change. New criterion 10: "A declaration which was changed in the database while a write waited is refused by its seal."

### 5. A test for the demoted Member
Criterion 8 names an "existing test" for a removed Member and case 3 for a demoted one, but case 3 raises the level of the kind and demotes nobody. Add: a Member lowered to `READ` while its add of a `WRITE` kind waits is answered 403 with the text which names the level. It pins the one text which changes. (Not run.)

### 6. Stale in the paper
- Hibernate of the stone is 7.4.17, not 7.4.9; "Compare again", third point, is answered by the trial.
- `kind dropped: 406` and the other codes are right.
- The line in `PLAN.md` for the table is that of "`FeatureManager` add, change, remove, close an entry". The listing which deletes has no line of its own there; name it in the same one.

## The acceptance criteria
1 to 7 and 9 approved: 1 to 6 are tests which were seen red (1 to 5) or guard (6); 7 and 9 are read in the diff. 8 with change 5. 10 is new (change 4). Together they cover I1 to I3.

## Size
One production file, about 60 changed lines (39 added, 22 removed); tests about 220; documents about 10. **About 290, just under the trigger of 300.** If the tests grow past it, ask the owner; do not cut the tests.

## Overlap and order
| Ticket | Overlap |
|---|---|
| R20-MK-6 (branch) | none in files. It changes how the key of a seal is looked up, not what is sealed |
| R19-SOCKET-2 (branch) | none in code (`SocketHub`, `UnsentBudget`). Both edit `FEATURES.md` and `PLAN.md`, in other sections |
| R18-MK-3, R13-JOBS-1e | none |
| **R19-MK-1** (branch) | **yes, by the rule of the lanes:** it changes `holdTrusteeIfThere`, which every entry write calls just before the new read. No file in common, and neither needs the other |
| **R20-MEMBER-1** | **yes:** it adds a check to `confirmTrustee`, called by the new helper. It is planned after R19-MK-1 and R18-MK-3 |
| R19-FEAT-2 to -6, R18-FEAT-2, R20-FEAT-1 | the same class: after this one |

**When:** not beside R19-MK-1 and not beside R20-MEMBER-1. The design wants to come after R19-MK-1; the code gives no reason for that order. If R19-MK-1 is not being coded when a lane is free, this one can go **first**: it is smaller, rated higher, and loses data today. Otherwise right after it, and before R20-MEMBER-1. A change to the order needs only the coordinator.

## For the owner
1. **High or Medium?** I recommend **Medium**: the loss is real and proven, on both databases, but it needs the Stone Administrator to replace a declaration in the moment in which a write waits for its Circle. With Medium, a new finding of Medium fails the deep review; with High it would pass.
2. The tolerated limit (a write which has its turn ends by the old rules) is decided already.
