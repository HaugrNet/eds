# R12-MANIFEST-1: other writers of the settings manifest do not take the settings lock

Status: L1 (DOD-LEVELS.md). Drafted 2026-12-19. G1: owner default, to be confirmed (the row names the plan; no owner decision is needed).
Working paper; no gate applies to this file.

```
Ticket:        R12-MANIFEST-1     Scope: stone     Relevance: Medium (needs bad luck; the damage needs the operator)
Why:           The seal of the settings names (the manifest row) is written by four paths. Two of them take the
               settings lock (SettingManager, forgetStoredSource), the others do not. If the manifest step of a
               MasterKey replacement runs within milliseconds of a change of the settings which adds or removes a
               custom key, the second writer overwrites the list of names of the first with the old list. The seal
               check then fails, an alarm is raised, and a restart cannot unlock until the operator seals the rows
               anew with the start mode.
Budget:        12 h working time or 5 attempts; one pass of both load profiles per attempt
Acceptance:    Every writer of the manifest which can run beside a request takes the settings lock before it reads
               the rows it seals, so two writers run one after the other and the second seals what the first
               committed. The new tests fail on the baseline and pass on the branch.

L0 Baseline:    0c442ccf (BASELINE-0c442ccf.md); Sonnet 5.5                                            G0: met
L1 Requirement: see below                                                       G1: owner default, to be confirmed
```

## Issue to remove
Exactly one: `R12-MANIFEST-1` in `FINDINGS.md`. The writers of the manifest are `SettingsSeal.renew` (called from six places). Two take
`dao.lockSettings()` first: `SettingManager.perform` (line 152) and `MasterKeyManager.forgetStoredSource` (line 546). The others do not:
`MasterKeyRotationManager.renewManifest` (line 593, the rotation job), `RowResealer.settings` (line 141, the start mode) and the first
setup (`MasterKeyManager.setupMasterKey` line 1020 and the `unlockIf` callback in `processLocked` line 753).
`SettingsSeal.renew` reads the names from a query and updates the manifest row plainly; the entity has no version.

Scope inside the issue: the two writers which can meet a request or a second stone at run time (`renewManifest`, `RowResealer.settings`)
get the lock. The first setup is decided in the design (it runs under the setup lock on a database which has no account, so no writer
of the settings exists beside it); the design says so and does not add a lock there.

## Check which fails on the baseline and passes on the branch
Two transactions, as in the existing settings race tests (`AbstractSettingFloorRaceTest`, H2 and PostgreSQL): transaction A holds the
settings lock, adds a custom setting row and renews the manifest; transaction B (`renewManifest`, and in a second test
`RowResealer.reseal`) starts meanwhile and ends after A committed. Assertion: B waited for A, and after both the seal check
(`SettingsSeal.holds`) holds, which includes the new name. Today B reads the rows before A commits, waits on the UPDATE of the manifest, and
then writes the old names over A's: the seal check fails.

## Invariants and tolerated failures
- A change of the settings, the removal of a stored source, and a stone which starts: behave as today (same answers, same alarms, same log).
- `renewManifest` still answers false (and the alarm is raised) when the settings do not hold or the manifest is missing; it does not
  throw for a missing manifest.
- The start mode still repairs a database whose manifest is missing (it writes a new one).
- No lock order is added which can wait in a cycle (the design draws the order of every path).
- Tolerated: the rotation step or the start mode waits for a change of the settings (a few statements) before it goes on.

## Affected
`eds-core` only: `MasterKeyRotationManager.renewManifest`, `RowResealer.settings`, comments in `CommonDao`, `SettingsSeal`,
`MasterKeyManager`; tests in `eds-core`; `PLAN.md` (the order of the locks), `SECURITY.md` (two sentences). No schema, no model, no
contract, no setting, no client. The rotation job runs in the background: no change to its step order; the load test is not a gate
by the letter of the rule (no limit, stream or HTTP path), but one pass of the 15 minute run is cheap and is in the budget.

## Open questions for the owner (asked now)
1. May the first setup stay without the lock (setup lock plus "no account exists" is the reason)? **Default: yes, and the reason is written
   in the code comment and in PLAN.md.**
2. Is the wait of the rotation job and of the start mode for a change of the settings acceptable? **Default: yes, as every writer waits.**

## L2
Design: R12-MANIFEST-1-DESIGN.md (option B: the callers take the lock, in front of their reads). Designer note only; no R2 yet.
## L3
Not started.
