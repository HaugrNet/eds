# Start, unlock and settings: one step for key and settings (L1, L2)

Base 6f57ba26d, amended after R2. Read in the code; no test was written or run. T1 closes R20-MK-11 and R20-MK-14, T2 closes R20-MK-1 and R20-MK-13. R20-MK-8 is not cured: it needs the key of a transaction at each seal, a second mechanism. The start's parts of R13-SETTINGS-2 are not decided (below).

## Fields, writers, callers (CodeQL, base, main code)

| Field | Writers changed | Writers not affected |
|---|---|---|
| Installed key | `install`, `unlockIf`, `switchTo` (they set a current key) | `lock`, `lockIfInstalled`, `unavailable` (take it out); `addVersion`, `writeNewer`, `retire`, `keepNextSecret`, `setNextSecret` (beside the same key) |
| Known versions | | `install`, `addVersion`, `setKnownVersions`: also by a trial which loses, but it is the list of the table, which the look of each minute writes too |
| Tried key | `unlockIf` | |
| `eds.is.ready` | `loadMasterKey`, `adoptSettingsOrFail`, `checkedSettings`, `initializeSettings` (from an unchecked row of that name) | `StartupBean.startup`, `checkDatabase`, `attempt`, `waitForDatabase` (the database) |
| Settings in memory | `initializeSettings`, `forgetStoredSource`, `publish` for `adoptStored` | `publish` for `perform` and `reload` (a checked stone, in order) |
| Start state, claim gate | | `attempt`, `waitForDatabase`; `armClaim`, `consume` |

| Method | Callers (all changed or removed, unless noted) |
|---|---|
| `loadMasterKey`; `loadAtStartup` | `attempt` (not changed); `loadMasterKey` |
| `adoptStored` | `adoptSettings`, from `loadMasterKey` and `adoptSettingsOrFail` |
| `adoptSettingsOrFail` | `processLocked`, `unlockWith` |
| `unlockIf` | `processLocked`, `unlockStored` twice |
| `install` | `loadStored`, `setupMasterKey`; afterwards tests only |
| `lock` | `loadMasterKey`, `loadAtStartup` twice; afterwards none |
| `lockIfInstalled` | undo of a first setup; `refreshVersions` (not changed) |
| `isReady` | `throwIfSystemIsNotReady`, `EDSHealthCheck` (not changed) |

## The rule

**A key is tried on its own thread, the rows are checked with it, and settings and key are published in one step, only if the trial wins.** Requests use this trial (`unlockIf`) already; the start moves onto it, so this is no new mechanism for a Low.

- **I1** An installed key means: the memory holds rows checked with it.
- **I2** A trial which loses changes neither settings nor ready.
- **I3** Nothing takes out a request's key without a line which says why.

## The states

| Event | Today | Should be |
|---|---|---|
| Database checked, stone locked | ready; unchecked rows in memory | same, without a row `eds.is.ready` |
| Checked, unlocked by a request | unchecked rows replace checked ones | nothing published |
| Request wins | settings, then key; an older key still serves | old key out, settings, key |
| Request loses to the same key | its settings are published | nothing published; success |
| Request loses to another key | the same, "unlocked" | nothing published; refused, rolled back |
| Request's settings fail | not ready, also a running stone | not ready only if locked |
| Start: no source, or not the stored key | a request's key stays | same |
| Start: source unreadable | locks, also a request's key | locks nothing; ERROR |
| Start: key fits | key first, settings later | one step |
| Start: a request gave the same key | replaced | request's key and settings stay; INFO |
| Start: a request gave another key | replaced | replaced; WARN |
| Start: settings fail, or one is sealed with a newer key it lacks | locks, also a request's key; not ready | nothing installed; not ready only if locked; ERROR |
| Start: exception before the key is tried | locked, ready | same |
| Start: exception while it is tried | open, unchecked, ready; or locked, not ready | nothing installed; not ready if locked; the exception goes on |
| Start: commit fails | first setup: key out, no line; else open | after a win which wrote (first setup, `EDS_RESEAL_ON_START`): key out, not ready, WARN; else the key stays |

After "not ready" only a restart helps, as today. Two rare cases are ready today and will not be: a damaged row of a newer version, and a failed commit of a first setup. One rule for all is worth that.

## T1: R20-MK-11, R20-MK-14 (lines: 100 production, 170 tests, 30 documents)

- `unlockIf` gets a `Runnable publish`. Under one private monitor, taken before that of the settings, never after: does the trial win? Then it takes an older key out, runs `publish`, installs. `install` and `switchTo` take the monitor; readers don't. If `publish` throws, the stone is locked.
- If it loses and the current key is another one, `unlockIf` throws `ILLEGAL_ACTION`: "This stone got another MasterKey meanwhile; nothing was changed." The request rolls back.
- `whileLocked(Runnable)` runs under the monitor if no key is installed. A failed seal sets not ready in it.
- `adoptStored` takes its number under the lock of the settings row, as today, and returns the publication. The lock lasts until the commit, so the order stays.
- `forgetStoredSource` leaves the memory alone; the publication drops that name already.

## T2: R20-MK-1, R20-MK-13 (150, 250, 40)

- `loadAtStartup` runs the other versions, the reseal, the settings and `forgetStoredSource` in the trial, and flushes at its end. The rows for the next key are read inside, so only the commit can fail afterwards.
- **The start loses only to the same key.** Else somebody who can write the database unlocks with his own key first, under any version number, and stays.
- An exception in the trial sets not ready in `whileLocked`. The undo is registered only after a win which wrote.
- `loadMasterKey` loses its lock, `loadAtStartup` its two.
- `StartupBean` publishes in `whileLocked`, without the row `eds.is.ready`.
- A first setup whose settings fail rolls back, as by request.
- `unavailable` says "it is locked" only of the stone, not of a key which is tried.

## Not taken over from R2

Change 2 lets the start also lose to a newer version which the table confirms. Not needed: the start holds the setup lock from its first read to its commit, and the take-over needs that lock (`MasterKeyRotationManager`, "flip"). So no genuine newer version can appear meanwhile, and a second read would give a database writer another chance. H2 has no such lock, but its stone never waits for a database, so no request comes before the end of its start. The rollback after a loss to another key (change 3) then has no case at the start.

## Refused

| Option | Why |
|---|---|
| Accept and document | The stone can open unchecked, without a line |
| Smaller T2, about 30 lines: don't replace the same key, take out only its own, publish only while locked | Closes both rows, but the stone is open and unchecked during the load, minutes with a reseal; two mechanisms stay |
| Lock before each try (948893580) | Undoes a person's unlock every 10 s |
| Adopt after the exception, else lock | The database just failed, so mostly a lock, also of a person's key |
| Install after the commit | Keeping the next key needs the installed key |

## Criteria

R: red on the base, for the reason given. G: guard. Seams: `EntityManager` proxy, fake transaction registry, a second thread which is joined; no waiting.

T1
1. R: another thread installs a key in the trial: the winner's memory stays. Base: the loser's.
2. R: the same, the loser's rows fail: still ready. Base: not ready.
3. R: lost to another key: refused, marked for rollback. Base: success. G: lost to the same: success.
4. G: `publish` runs once on a win, while others see a locked stone, also over an older key; else never.

T2
5. R: queries fail once the key is there: locked, not ready, memory unchanged. Base: open.
6. R: `startup()` on forged rows after an unlock: memory stays. Base: forged.
7. R: the same, with the unlock between the read of the rows and their publication (a plain "is it locked?" before the read would pass 6).
8. R: unlocked by request, source unreadable: unlocked. Base: locked.
9. R: while the settings are read another thread sees a locked stone. Base: unlocked.
10. R: a setting has a newer key which the start lacks: the request's key stays, no line says locked. Base: locked.
11. R: commit fails after a reseal: locked, WARN. Base: open. G: after a loss to the same key: the request's key stays.
12. R: first setup whose settings fail: marked for rollback. Base: not.
13. R: a row `eds.is.ready` = `false`, read before the key and then taken out: ready after the load. Base: not ready.
14. G: the start wins over another key of its version and of a higher one.

**Tests to change.** T1: `testATrialDoesNotOverwriteANewerVersionInstalledMeanwhile` (now refused). T2: `MasterKeyNextSecretStretchTest` (the start now wins), two first setups on test data (`ManagementBeanMasterKeyTest`, `MasterKeyRotationTest`: old setting rows must go), `PostgresMasterKeyNextSecretTest` (rows sealed back). `testAStartWhoseReadOfTheSettingsFails…` stays as it is.

## Documents

- `PLAN.md`: what a rollback undoes (146 to 156), "Loading", the settings manifest (3614 to 3632), "The settings".
- `RUNNING.md`: failed settings. `SECURITY.md`: "The settings".

## Order

R18-MK-6, R19-MK-1, R18-MK-3, R20-MK-5, then T1, T2. R20-MK-5 matters for T2: until then a database writer can name a configured old source current, and the start would replace a genuine unlock with it, as today.

## Not decided: trying again after a lost database (R13-SETTINGS-2)

**Without it** a restart cures every case. A connection lost during the start ends the application (first try), leaves it FAILED, or leaves it locked, mostly not ready, until somebody restarts it.

**The smallest right version,** about 110 lines of production, 180 tests, 45 documents:
- Only a lost connection (SQL state 08, or 57P01 to 57P03) is tried again, every 10 s, and only the part which failed. Anything else is an ERROR and ends the tries.
- While the load is tried again, health is UP with `masterKey: locked` and a new item which says so; a request can unlock. When the tries end without an answer: DOWN. This changes a promise of `SECURITY.md`.
- A load which answered is not repeated if the claim fails; the claim comes last.
- `prepare` asks the connection before it logs "create it anew".
- A good unlock makes a stone ready again whose settings had failed.

**Question for the owner: yes or no for 2.0?** I advise no, but the last two points are worth a small ticket (about 35 lines). No code is planned until then. With a yes: after R12-START-1b T1, whose criterion 8 must then be aligned.
