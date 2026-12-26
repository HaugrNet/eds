# R20-MK-6 and R20-MK-7: a stone never puts its own MasterKey and a stranger's together (design, L1 and L2)

Status: accepted by R2 with ten changes (`R20-MK-6-R2.md`), which are in this text; what was not taken in as written is under "The review". Read on `2ce148699`; the code is the same on `6cbbefba2`. One cause, one branch.
**Run** (H2, a copy, a prototype of the first form of this design, with a monitor): both faults and two of the further ways on the base, closed with the prototype. The form below, with the held key inside `Installed`, **was not run**. Not run either: PostgreSQL, a real stone, load, the full build.

In short: the next key a stone holds becomes a part of its installed keys, so whatever replaces or removes these takes it along. A version is added, and a next key kept, only beside the current key it was given with. A request gives `nextSecret` only together with `secret`. No change of the schema.

## L1: the issue
**The attacker** can write the database and reach `POST /masterKey`. He knows no MasterKey of this stone. S is a secret of his own, K the genuine current key, G the genuine next one.

**R20-MK-6.** He puts in a row version 2, `NEXT`, made from S, and a row of the Stone Administrator sealed with S. The stone is locked (he can lock it, `SECURITY.md` line 726). He sends `url` and `nextSecret` = S. The stone reads K itself (`readSecretWhileLocked`), and `unlockWith` loads version 2 with S before anybody is authenticated. The administrator's row opens with S. The job then seals everything anew with S.

**R20-MK-7.** The stone holds K and G. He puts in a row version 5, `ACTIVE`, made from S. The stone locks, but keeps G. He unlocks it with `secret` = S (R19-CRYPTO-1) and a row version 6, `NEXT`, with the values of G's row. `unlockWith` loads G from memory. The job seals his rows with G. (He needs a row of G: a replacement under way has one, or the forged administrator starts one, and the stone makes the row itself.)

**The cause.** The keys which work together in one stone come from two hands, and nothing asks whether they belong together.

**Must hold**
- I1. All keys of one unlock come from one hand: all from the request, or all from the stone's own configuration.
- I2. The next key which is held, and every version which is added, belong to the current key they were given beside. When that key goes, they go or are not added.
- I3. A refused request loads nothing and stretches nothing for the refused field.
- I4. Every documented procedure works as before, but for the way back after a self-lock in the middle of a replacement.
- I5. A look or a value which was read earlier locks only the key it was read with.

**Tolerated:** after a self-lock the operator gives the next key again, or restarts. R19-CRYPTO-1 stays: he can still unlock a locked stone with S alone. He then has only what he made with S.

## Do the three points close it?

| Point | Closes | Not enough because |
|---|---|---|
| 1. `nextSecret` is refused without `secret` | R20-MK-6. The only place where K comes in without the sender knowing it is the read of a source. Also the same with a claim (way 6) | - |
| 2. A lock forgets the held next key | R20-MK-7 as written | ways 1 to 4 and 7 below: G comes back, or never went |
| 3. `secret` is not tried on a row `NEXT` | a fault of its own, not one of the two rows: he copies the row of version 1 as version 2, `NEXT`. **No key is needed.** At the next unlock by request K fits both, and a "replacement" of K by K runs which nobody asked for: Sessions and invitations end, and the success is false. **Reproduced.** The start does not have it (`loadStored` gives the next source only) | - |

All three are right. Points 1 and 3 are taken as proposed. Point 2 needs more.

### Further ways to the same end

| # | Way | Open today | After points 1 to 3 | With this design |
|---|---|---|---|---|
| 1 | **A start of a replacement which commits late.** `perform` has read G. He keeps the insert waiting with a lock in the database. The stone locks at its look, and he unlocks it with S. The commit comes, and `loadStarted` adds the version made from G beside S | **yes, reproduced** | **open** | closed |
| 2 | **A look at the database which takes long.** `refreshVersions` copies G, then stretches it for each row `NEXT`; he adds rows, each up to 10,000,000 iterations. Another look (`peers.onGap`, he cuts the connection) locks the stone, he unlocks it with S, and the first look adds G. PostgreSQL only | yes, read | **open** | closed |
| 3 | **An unlock which overtakes.** His request began while the stone was locked. The administrator unlocks it with K and G. His trial has version 5, is newer, and replaces the keys (`unlockIf`); G stays held. The next look loads G beside S | **yes, reproduced** at `unlockIf` | **open** | closed |
| 4 | **The next key is kept late.** `keepGivenNext` runs after the unlock. A lock and an unlock with S in between: G is held beside S | yes, read | **open** | closed |
| 5 | R20-MK-2: the same place, in the moment of the take-over | yes, known | open | **closed as well** |
| 6 | A database with all accounts deleted: the locked stone reads the URL of the claimer, which may name the stone's own file. Needs the claim code | in theory | closed by 1 | closed |
| 7 | **A start which waited for the database** (found by R2; PostgreSQL). `DatabaseStartup` sets `STARTED` (173) before `loadMasterKey` (176) and serves HTTP by then. He holds the lock of the setup, which has no timeout (`CommonDao` 615). The start waits with K and G in hand. He unlocks the stone with S and gives S2 as its next key. He puts the row of K back and lets go. `install` (`MasterKey` 399) sets K and leaves S2; `acceptNext` forgets it only after `loadOthers`. A look in between loads S2 beside K: the end of R20-MK-6 | yes, read | **open** | closed |

Ways 1 to 4 and 7 are narrow, but he has the means to widen 1, 2 and 7: a lock in the database, and rows with many iterations. **So whatever changes the current key must decide about the held one in the same step.**

### What was asked, and is no way

| Case | Answer from the code |
|---|---|
| An unlocked stone with `nextSecret` | Needs the genuine administrator. `authenticateAdministrator` comes first, and the row opens only with a key which is loaded. An ordinary Member can't step up: `stoneAdministrator()` goes by a sealed mark and role |
| A restart with `EDS_MASTERKEY_NEXT_URL`, before HTTP is served | Both keys come from the operator. S fits neither, so a row of S is not loaded. What is left needs a key this EDS used: R20-MK-4, R20-MK-5 |
| A replacement started by a forged administrator | He is one only on a stone with S. With this design that stone holds no G, so he replaces S by another key of his own. Rows sealed with K don't open there; the job counts them and does not take over |
| "Old and new", take-over while down | The new key is the current one, and nothing else is loaded. If the old one came from the source, point 1 refuses it. Today such a request with `secret` loads the *held* key too; that goes |
| Several versions `ACTIVE` or `RETIRED` | An older version is never loaded. A newer `ACTIVE` one is loaded only with the next key, as `NEXT` is |
| The job takes the highest `NEXT` | It needs that version loaded, else `NO_KEY`. A row of S above G stops the replacement (denial of service, known) |
| `EDS_RESEAL_ON_START` | Loads no other key. It blesses changed rows, as documented |
| A second stone | The state is per stone, and no key goes over the channel. The same rules hold in each |
| Sealed settings | Checked with the loaded keys, so they follow. No setting names a key or a source |

## L2: the solution

| Variant | For and against |
|---|---|
| A. The three points alone | About 40 lines of production code. Leaves ways 1 to 5 and 7 |
| B1. The held key beside the installed ones, kept together by a monitor (the first form of this design) | Sound only if *every* method which changes the keys remembers the held one. `install` was forgotten: way 7 |
| **B2. The held key is a part of the record `Installed`** (R2) | **Chosen.** The record is replaced as one already. A new record has no next key unless somebody carries it over, so a mistake loses a key and never keeps one. No monitor, no order of reading, fewer lines |
| C. A proof in the row `NEXT` | No replacement for B: on a stone with S which holds G, the stone itself would make the proof. A second wall, for R20-MK-5; see the last section |

### Does B2 hold for a stone which is locked?
A locked stone has no record, so it holds no next key. That is right only if no locked stone needs one. **What a stone holds which starts locked with `EDS_MASTERKEY_NEXT_URL` set:**

| The start (`loadAtStartup`, 154) | Today | With B2 |
|---|---|---|
| No `EDS_MASTERKEY_URL` | The next source is **not even read** (158): nothing | same |
| The current source can't be read | It is read first and throws (165): nothing | same |
| Neither source fits, or the newest version is marked `RETIRED` | `loadStored` answers false before `acceptNext` (217, 232): both wiped, nothing | same |
| Accounts, but no row of a MasterKey | `lock()`, both wiped: nothing | same |
| It fails after the key is installed (`loadOthers`, `acceptNext`) | `lock()` in the `catch` (186). Held, if `acceptNext` was done | nothing |
| The settings fail their seal | `lock()` in `ManagementBean` (350): **held** | nothing |
| The first setup is rolled back | `lockIfInstalled`: **held** | nothing |

So a stone which *starts* locked holds nothing already today. The three lines which change are locks *after* the key was installed, which is R20-MK-7. **B2 holds for every case.** The operator unlocks such a stone with `secret` and `nextSecret`, or restarts it once the source can be read.

**One case stays as it is today:** the administrator unlocks with K and G while a start waits for the database (way 7 without an attacker). The start then installs K anew and takes the next key of its own source, or none. Today `acceptNext` drops his G in the same way (354). He gives it again.

### The change
In `eds-core/src/main/java/net/haugr/eds/core/`, if not said otherwise; lines of `2ce148699`.

**`jce/MasterKey.java`**

| Lines | Change |
|---|---|
| 223 `Material` | `wipe()`, moved here from `MasterKeyManager` (415-420), as `MasterKeyRotationManager` needs it too |
| 263-281 `Installed` | a fifth part, `NextSecret next`. The short constructor sets it to null |
| new `NextSecret` | small final class with the array: `copy()`, `is(secret)` and `wipe()`, all `synchronized` on it. After `wipe()`, `copy()` gives null and `is` false. So there is never a half zeroed copy; today a reader can get one, and a start of a replacement would make its row from it |
| 290 | the field `nextSecret` goes |
| 399 `install` | no next key in the new record. What was replaced is wiped |
| 425-444 `unlockIf` | a trial never has a next key. If it replaces what is installed, that one's is wiped |
| 477-482 `addVersion` | third parameter `beside`, the check value of the current key. Adds only if that is still current, in the same update; answers whether it did. The old signature goes, so the compiler finds every caller. Carries the next key over |
| 493-497 `writeNewer`, 563-582 `retire` | carry it over |
| 542-553 `switchTo` | the look whether the version is loaded goes **into** the update. Today it looks at one state and changes another: a lock and an unlock in between leave a current version without a key, and the next use is a `NullPointerException`. To a newer version it drops the next key, else it carries it over |
| 674-679 `setNextSecret` | nothing in production calls it any more. It stays for the tests (41 places), says so as `setNewerDelayMillis` does, and does nothing on a locked stone |
| 689-706 `keepNextSecret` | second parameter `beside`; one update of `installed`; answers `HELD`, `ANOTHER` or `KEY_CHANGED`. The loop goes |
| 713-726 `getNextSecret`, `hasNextSecret` | `getNextSecret(beside)`: a copy, or null if another key is current. The key and what is held are thus of one moment, whatever the caller reads first |
| 731-745 `lock`, `lockIfInstalled` | nothing to remember; wipe what was taken out. `lockIfInstalled` answers whether it locked |
| 839-902 `open`, `unavailable`, `lacksNewer` | take the `Installed` the value was read with, and lock only while its key is current and holds no next one, on the trial or the stone, whichever this thread works with |

Whoever takes a record out wipes its next key **after** the update, from what `getAndUpdate` gives back, never inside the lambda, which may run twice.

```java
public Kept keepNextSecret(final byte[] secret, final String beside) {
    final NextSecret mine = new NextSecret(secret);
    final Installed before = installed.getAndUpdate(keys -> (isCurrent(keys, beside) && (keys.next() == null)) ? keys.withNext(mine) : keys);
    final Kept kept;
    if (!isCurrent(before, beside)) {
        kept = Kept.KEY_CHANGED;
    } else if ((before.next() == null) || before.next().is(secret)) {
        kept = Kept.HELD;
    } else {
        kept = Kept.ANOTHER;
    }
    if ((kept != Kept.HELD) || (before.next() != null)) {
        mine.wipe();
    }

    return kept;
}

public void switchTo(final int version) {
    current();
    final Installed before = keys().getAndUpdate(keys -> isLoaded(keys, version) ? keys.switchedTo(version) : keys);
    if (!isLoaded(before, version)) {
        throw new CryptoException("The MasterKey version " + version + " is not loaded.");
    }
    if (version > before.current()) {
        wipe(before.next());
    }
}
```

**`jce/RowSeal.java`** 258-260: `verify` gives the `Installed` it read to `lacksNewer` and `unavailable`. (R2 names only `unavailable`; this is its second caller.)

**`managers/MasterKeyManager.java`**

| Lines | Change |
|---|---|
| 97-104 | one text more: `KEY_CHANGED` |
| 175-179, 1100-1108 `setupMasterKey` | answers the check value, for `acceptNext` |
| 215-247 `loadStored` | gives `material.kcv()` to `loadOthers` and `acceptNext` |
| 276-292 `loadOthers`, 305-318 `loadWith` | parameter `beside`. **The caller gives the check value of the material in his hand; it is never read from the stone where he knows it.** Material which does not fit or is not added is wiped. "The key changed meanwhile" has a log line of its own, so the operator is not sent after a source he has |
| 353-371 `acceptNext` | `keepNextSecret(nextSource, beside)`; the line which forgets goes, `install` has done it |
| 441-482 `refreshVersions` | the check value once, then `getNextSecret(beside)`. Line 470: `lockIfInstalled(beside)`; the ERROR only if it locked. The copy is wiped in a `finally` |
| 844-868 `unlockStored` | `keepGivenNext(given, material.kcv())`; no further early return |
| 875-901 `unlockWith` | `loadOthers(version, material.kcv(), given)`: neither the `secret` (point 3) nor a held key |
| 928-985 `checkGivenNext`, `checkRunning`, `keepGivenNext` | `beside`; a key which changed is `KEY_CHANGED`; what is not added is wiped |
| 1028-1075 `processUnlocked`, `confirmSource`, `isTheMasterKey` | the check value once, compared with, and passed on |

**`managers/MasterKeyRotationManager.java`:** `perform` (165) takes the check value, then `getNextSecret(beside)`, and keeps the check value beside `started` (132). `loadStarted` (217-230) adds with it; if it is not added, the material is wiped and a WARN says that the current key changed.

**`eds-api`, `MasterKeyRequest.validate`** (229-236): one branch more. `nextSecret` with a `url` is an error of the field `nextSecret`: "The next MasterKey is given together with the secret of the current one, not with a URL." `performWith` validates first (644), so this is before the claim code, a read, a stretch, or a place for a passphrase, and does not depend on the state of the stone.

**The answers**
- `nextSecret` with `url`: `VERIFICATION_WARNING` (406), always.
- The key changed meanwhile: `ILLEGAL_ACTION` (405), "The MasterKey of this stone changed meanwhile: the next MasterKey was not kept, send the request again." The unlock itself may be done.
- `ANOTHER_NEXT` may now come after the unlock when another request unlocked the stone meanwhile with another next key: a trial does not see what the stone holds. The same as in "two requests at once" today.
- `unavailable` (898): "Restart it with the sources of both, while the replacement runs (EDS_MASTERKEY_URL and EDS_MASTERKEY_NEXT_URL), or with the new one alone after it, or give both with the MasterKey request."

**The alternative for `url`** (the first form of this design, if the owner wants to keep it): only a *locked* stone refuses `nextSecret` with `url`, in `performWith` at 656, with 405 and a text of its own; an unlocked stone goes on taking it, as the administrator is authenticated there. It is as safe. It costs a branch in the locked path, an answer which depends on the state of the stone, and a second rule in every document, for something no client sends.

### Impact map

| | |
|---|---|
| What sets the installed keys | `install`, `unlockIf`, `addVersion`, `writeNewer`, `switchTo`, `retire`, `lock`, `lockIfInstalled`, `unavailable`, `keepNextSecret`: all in `MasterKey`, all above |
| Callers of `addVersion` | `loadWith` (start, look, unlock), `checkRunning`, `loadStarted`; 5 test classes |
| Callers of `lock` | `loadAtStartup` (174, 186), `ManagementBean.loadMasterKey` (350). `refreshVersions` and `unavailable` lock by the key they looked at. **None needs the held key afterwards** |
| Callers of `switchTo` | `refreshVersions`, `MasterKeyRotationBean.Told.flipped`. Its exception is as today |
| Held key | written by `acceptNext`, `keepGivenNext`; read by `refreshVersions`, `checkGivenNext`, `perform`, `unavailable` |
| Locks | none new; `NextSecret` is synchronized on itself, and calls nothing. No lock of the database, no new order |
| Transactions | none changed. If `loadStarted` does not add, the row `NEXT` stays, and the replacement goes on when the stone has both keys |
| H2, PostgreSQL | the logic is the same; ways 1, 2 and 7 need real waits |
| Several stones | per stone, no difference |
| Schema, settings, fields, return codes | none |
| Contract | `nextSecret` with `url` is refused; texts |
| Clients | **None sends `nextSecret`**: searched in Rune, Tolk, `eds.sh`, `stone`. FitNesse (page `API`) and `MasterKeyRotationIT` send it, with `secret`. No client changes |

**The path of the ticket** (lanes, rule 1): `MasterKey`, `RowSeal.verify`, `MasterKeyManager`, `MasterKeyRotationManager` (`perform`, `loadStarted`), the job, which relies on the loaded versions, `MasterKeyRequest`, the contract and the documents of the MasterKey.

### Does it break a procedure?

| Procedure | |
|---|---|
| Replace with both sources (`RUNNING.md` steps 1 to 6), `rotate`, `finish` | no change; no lock is part of it |
| Without a file on the server (lines 753-772) | says `secret` and `nextSecret` already. No change |
| `masterkey load`, no replacement under way | no change |
| `masterkey load` in the middle of a replacement, on a stone which started without a source | no change: it sends `secret` alone, which is not enough today either (R20-MK-9) |
| `url` without `nextSecret` | no change |
| The look of every minute, also after a take-over | a running stone keeps its held key until the take-over |
| A failed try, wrong passphrase or wrong secret | leaves the held key of a stone which another request unlocked |
| Two stones, the second sees the take-over of the first | it switches at its look and does not lock, as today |
| **A stone with both sources which locked itself in the middle of a replacement** | **changes:** today `secret` or `url` alone brings it back with the held key. After: both keys by request, or a restart with both sources |
| `url` with `nextSecret` | refused; no document tells anybody to do it but `SECURITY.md` 546 in half a sentence |

**How often does a stone with both sources lock itself?** A stone which holds the right next key does not lock for a newer version (`unavailable`, `refreshVersions`). What is left: the settings failed their seal at the start, or the table was changed. Both need the operator anyway.

**What he does after a self-lock:** with sources on the server, `eds.sh restart --masterkey` or `stone restart`: the stone reads both again. Without: the MasterKey request with `secret` and `nextSecret`.

**`secret` or `url` alone is no way back, and must be said so.** Once the job has sealed rows, the stone locks itself *again* at the first value of the new version, as it holds no next key; or the unlock fails, if the administrator's row is of the new version. So `masterkey load` of both scripts does not bring such a stone back.

**Can the stone read its next source again by itself?** Safely only when it reads its own current source too, for a request with `url`. That is what a restart does. Not chosen: a second read for a sender who is not authenticated, and it would not help the scripts, which send the `secret`. For a request which gives a `secret` it must never be done: that is R20-MK-7 again.

## Proof
### What was run
With the first form (monitor, and the refusal in the locked path). In a copy, `eds-core`, H2. The attacker's rows were made by sealing the test data with S, which stands for rows he forges.

| Test | Base | With the prototype |
|---|---|---|
| `url` and `nextSecret` = S, row 2 `NEXT` of S | 200, loaded 1 and 2, the job ends `DONE`, **current version 2, his** | 405, locked, nothing loaded; `url` alone then unlocks |
| Lock with G held, `secret` = S, row 6 `NEXT` of G | 200, loaded 5 and 6, the job ends `DONE` with version 6 | held key gone, loaded 5 only |
| Start of a replacement, lock, S installed, then the commit | loaded 2 and 5 | loaded 5 |
| A newer trial replaces the keys | held key stays | gone |
| Copy of row 1 as version 2 `NEXT`, `secret` = K | loaded 1 and 2 | loaded 1 |

Then 1,052 tests of `eds-core` around the MasterKey, the seals and the races: 6 failures, 38 skipped (they need PostgreSQL). One failure is of the prototype (`NoEarlyReturnTest`, named above). Five are `SealedTimeZoneTest`, which the build runs in a JVM with a time zone of its own and my selection of tests did not; not looked at further. The old tests needed only the new parameters.

### Tests to write

| Test | What | Fails on |
|---|---|---|
| `MasterKeyOneHandTest`, new, H2 | **(a) R20-MK-6 as a whole run, first of all and on the base:** the administrator's row changed in place, with a passphrase of the attacker and sealed with S, all else genuine; through `ManagementBean` and the job to `DONE`. A setting and a Trustee are sealed with S at the end. The rating High rests on it | base. With the change: 406, and the same for `secret` = S |
| | (b) `nextSecret` with `url`: 406, no stretch and no read (`derivations()`, `startUnauthenticatedRead` still free), locked, unlocked and before the claim | base |
| | (c) R20-MK-7 to the end of the job, for each lock: the look, `unavailable`, `lock`, `lockIfInstalled`. The ordinary side: a stone with G which sees the take-over of another switches and does not lock | base; the ordinary side guards |
| | (d) way 1; (e) way 3; (f) the copied row of point 3 | base (seen) |
| | (g) way 2: a `MasterKeyEntity` of the test, given by a DAO of the test, changes the key in `getKdfSalt()`, which lies between the copy and the add | base |
| | (h) way 4 and (i) R20-MK-2: at `keepNextSecret` with an old check value: `KEY_CHANGED`, nothing held | the old method takes it |
| | (k) a lock within a trial, a failed trial, and `unavailable` within a trial leave the stone and its held key; the last one ends the trial | a trial which carries or asks for the held key |
| | (m) `install` with a key held beside another: nothing held | base |
| | (p) after a self-lock in the middle: `secret` alone is refused or locks again; both keys bring it to `DONE` | the first part: base |
| | (q) a look, and a value, read with K do not lock a stone which has another key by now, nor take its next key | base |
| `MasterKeyVersionsTest`, more | (o) `switchTo` a version which is gone: `CryptoException`, the keys as they were. `addVersion` with another check value: nothing added, the known versions as they were, the material zero. The three answers of `keepNextSecret`. `copy()` after `wipe()` is null. `addVersion`, `writeNewer`, `retire` carry the next key over | base, or the part taken out |
| `MasterKeyRequestTest` | `testTheNextSecretGoesWithTheUrlAndNotAlone` turned around: refused on its field | base |
| `PostgresMasterKeyNextSecretTest`, more | way 1 with real transactions: S alone is loaded, the row `NEXT` is there | base |
| | (n) way 7 with the real waits: the setup lock held, unlock with S and S2, the start goes on: K (and G) loaded, S2 not | base |
| `MasterKeyRotationIT`, more (real stone, PostgreSQL) | both sources, a replacement half done, a row `ACTIVE` by SQL locks the stone, the row is removed. `url` with a foreign `nextSecret`: 406. Both keys: unlocked, the replacement ends. The same by a restart | base (first part) |

"Seen" was with the first form. All others are read, and must be seen to fail before they count.

**Regression, green before and after:** `MasterKeyNextSecretTest` (criteria 2 to 11), `MasterKeyNextSecretStretchTest`, `MasterKeyRotationTest`, `MasterKeyRotationStartCommitTest`, `MasterKeyRotationIT`, the FitNesse page `API`, the flow tests. Where a test sets a next key on a *locked* stone, it must be turned: that state does not exist any more. Which do was not checked by a run.
**Each part taken out once must turn a test red:** the check in `addVersion` (d, g) and `keepNextSecret` (h, i); the next key carried over by `install` (m, n), `unlockIf` (e), `switchTo` (i, `MasterKeyVersionsTest`); not carried over by `addVersion`, `writeNewer`, `retire`; the check value in `refreshVersions` and `unavailable` (q); the branch in `validate` (a, b); point 3 (f).

## Acceptance criteria
1. Whoever knows no MasterKey can't get a stone to load a key of his beside the genuine one, way 7 included (a, c, d, e, g, h, m, n).
2. `nextSecret` with `url` is answered 406 on its field, before a read, a stretch, a place for a passphrase or the claim code, whatever the state of the stone (b).
3. After every way a stone locks or gets another current key it holds no next key which was given beside another; a try which ends takes nothing from the stone (c, k, m).
4. A version is added, and a next key kept, only beside the current key it was given with (d, g, h, i).
5. The secret given as the current one is never tried on a row `NEXT` (f).
6. A stone which locked itself in the middle of a replacement comes back with both keys by request, or by a restart with both sources, and the replacement ends (p, IT).
7. No other procedure changes (regression, FitNesse, flow tests).
8. No secret in a log line or an answer; every secret which goes is wiped, also the derived keys of a version which was not added (o).
9. No change of the schema, of a field, of a setting or of a return code.
10. The documents below say it.
11. A look, or a value which was read before, locks only the key it was read with (q).

With the alternative for `url`: 2 reads "405 on a locked stone, before a read, a stretch or a place for a passphrase", and 7 adds "an unlocked stone takes it as before".

## Documents which must say this
**`accessories/design/SECURITY.md`**

| Line | |
|---|---|
| 522 "looked at only as far as the unlock needs" | add: "It is taken only together with `secret`. With `url` a locked stone reads its own source, so the sender has not shown that he knows the MasterKey, and a key of his would work beside the genuine one: refused (406) before anything is read." |
| 545 "Who and how" | `masterkey load` sends the current key only; both keys need a client of `POST /masterKey` |
| 546 "beside the `secret` or `url`" | "beside the `secret`, never beside a `url`"; the 406 to the refusals named there; "(`MasterKey.keepNextSecret`, a compare-and-set)" becomes "in one step with the check of the current key" |
| 547 "Memory" | "gone at a restart, at the take-over **and whenever the stone locks**. It belongs to the current key it was given beside: if that changes while a request or a look at the database runs, it is not kept and no version is loaded with it." `MasterKey.setNextSecret` is no longer what wipes it |
| 548 "Before the authentication" | "(a caller who knows the MasterKey already)" is wrong today and true afterwards; add why: `secret` matched. "The `secret` itself is not tried on a row `NEXT`." |
| 551 "two requests at once" | add the refusal when the key changed meanwhile |
| 553 "Stones which were not ready" | what the operator does after a self-lock: both sources or both keys; the current one alone locks again |
| 560 | the new tests |
| 726 "can lock every stone" | the held next key goes with the lock, and is given again |
| 662 "a denial of service, not an escalation" | belongs to R19-CRYPTO-1, **not here**. After this ticket its text is true if it says "with a key which opens nothing *that exists*" |

Line 525 needs no change. Lines 663 to 671 are about other seals.

**`RUNNING.md`**
- 678-680 (a request with a `url`): "never with a `nextSecret`: send the `secret`."
- 753-756: `masterkey load` gives the current key only; for both, a request by hand.
- 757-758: "gone at a restart, at the take-over, and when the stone locks itself."
- 765-769 (step 2): "restarts **or locks itself**"; the current secret alone is not enough.
- 774-777: the self-lock in the middle of a replacement: a stone with sources is restarted with **both**, one without gets both keys by request. "With the current key alone (`masterkey load`) it refuses, or locks itself again at the first value of the new version."

**`accessories/design/PLAN.md`:** 565 ("and optionally, with `secret`, `nextSecret`"), 578 ("only with `secret`"), 4227 and 4299 (what forgets the key), 4273-4284 (the self-lock), and the rule I2 with its reason under "The request": the next key is a part of the installed keys. `REQUIREMENTS.md` 142 needs no change.

**Contract:** `master-key.md` 4 (`VERIFICATION_WARNING`: with `url`), 5 (`ILLEGAL_ACTION`: the key changed), 15 (the table: "only with `secret`"), 38, 64-75, 77-83; `MasterKeyRequest`, the class Javadoc (50-53) and the description of `nextSecret` (89-96); then `openapi.json` made anew.

**Javadoc:** `install`, `unlockIf`, `unlockStored`, `unlockWith`: what is loaded, what stays, what goes.

## Size
Estimates; nothing of this form is written yet.

| | Production | Tests | Documents and contract | Together |
|---|---|---|---|---|
| **B2, chosen** | about 130 | about 420, of them about 35 old lines with a new parameter | about 55 | **about 605** |
| A, the three points | about 40 | 220 | 45 | about 305 |

Above 300 lines, so the owner is asked. Two thirds are tests; the change of R2 made the production code smaller (150 before) and the tests more (380 before).

## R19-MK-1 and the other tickets
**R19-MK-1** (`iteration/R19-MK-1`, coded in part) changes `MasterKeyRotationManager` in the sweep and the count (from line 277 on), `MasterKeyRotationJob` and `CommonDao`. It does not touch `MasterKey`, `MasterKeyManager`, `perform` or `loadStarted`.
- Shared files: `MasterKeyRotationManager` (other places; the fields at 129-133 lie near its new constants at 76), `RUNNING.md` (its change at 729, ours from 753), `SECURITY.md` (its change at 555, ours up to 560: neighbours, look at the merge), `PLAN.md`.
- Its tests set the held key with `setNextSecret` while the stone is unlocked. That goes on working.
- Its design needs no change: the job reads the loaded versions, never the held key.
- **Order: this one first. R19-MK-1 begins after its merge,** not beside it (lanes, rule 1): the same file and documents, and its job relies on what changes here. It then takes the line in before its coding goes on.

| Ticket | |
|---|---|
| R20-MK-2 | closed by criterion 4 and test (i). Its row goes in the same commit, if the owner agrees that one branch closes three rows |
| R20-MK-4 | open: a used key given with the right `secret`, or as the next source, is still loaded before it is checked. Same lines (`unlockWith`, `loadStored`), so not beside this one |
| R20-MK-5, R18-MK-3 | after this one. R18-MK-3 rewrites `loadOthers` and `unlockWith`: see the last section |
| R19-CRYPTO-1 | open and Low, now without the exceptions its row names |
| R20-MK-1 | open; its remedy (lock when the settings were not adopted) then forgets the held key too |
| R20-MK-3 | not touched |
| R20-MK-8 | a row of its own. A transaction which is open while the stone goes from one key to another can seal a forged row with the genuine key. **This ticket does not close that;** its criterion 1 speaks of keys, not of rows |
| R20-MK-9 | a row of its own: the scripts can't send `nextSecret`. Here only the wrong texts are corrected |

## Risks, in order
1. A caller of `addVersion` or `keepNextSecret` which reads the check value from the stone though he has the material in hand. The compiler finds the callers, not a wrong value. R3 looks at each.
2. A next key lost because a method does not carry it over. Safe, but a replacement would stand still; the mutations above show it.
3. An operator who unlocks with `secret` alone after a self-lock. The log and the documents say it.

## The review
Changes 1, 3, 4, 7, 8, 9 and 10 are taken in as written; 2 is the chosen form. Two were taken in with a correction from the code:
- **Change 5** says "no new code but the argument", with `lockIfInstalled` for both. That fits `refreshVersions`. `unavailable` may run within a trial, and `lockIfInstalled` works on the keys of the stone only (`MasterKey` 743-745); used there, a trial would not end. So `unavailable` makes its own update on the keys of the thread. It also has a second caller, `RowSeal.verify` (258-260).
- **Change 6** wants both ERROR lines to say "with both, while the replacement runs". Right for `unavailable` (898). **Not for `refreshVersions`** (471-472): it is reached only when the *current* version of the database is newer than the stone's (464), so the take-over is done, and the new source as `EDS_MASTERKEY_URL` alone is right, as `RUNNING.md` says. That line stays.

## For the owner
1. **The size:** about 605 lines, or 305 which leave six ways open. Recommended: the larger one.
2. **`nextSecret` with a `url`: refuse it always** (406)? Recommended: yes; one rule, no client sends it, the contract is still open. The alternative is above.
3. **R20-MK-2 closed in the same branch?** Recommended: yes, it is the same line.
4. **The ratings** High and Medium: confirmed by R2, still yours.

## For the designer of R18-MK-3
What the review asks of that design before it is coded:
1. **The seal covers the check value of the other row too:** `fieldsOf(row, other version, other check value)`, after the other version. The Javadoc of the format names it. Not strictly needed once a seal of `NEXT` is made with both keys, but it costs one line now and a change of the format later.
2. **In `flip` that check value comes from the key in memory** (a new `MasterKey.getKcv(version)`), never from the table; `vouches` uses `getKcv()` of the current key. Else a changed row is sealed into it, and the older version is never loaded.
3. **The format for `NEXT` is fixed now, in words only:** state `NEXT`, an inner MAC with the key of the row, an outer MAC over it with the current key, the number in the text that of the row; it fits in 64 characters. It is checked **before** `addVersion`, and `RowSeal` needs a method which takes material. Coded in R20-MK-5.
4. **`loadNewer`, `loadOlder` and `unlockWith` as they are after this ticket:** no `rawSecret` and no held key among the secrets, `beside` passed on.

Its tests (d) and (o) then cover the new field. Its rules 1 to 4 stay.

## Correction after the second look of R2 (binding for the code)

- `refreshVersions` reads the key check value of the installed key **before it reads the rows** (before line 445), and hands that value on to `getNextSecret(beside)` and to the lock. Read after the rows, a slow look with old rows could lock a key which was installed meanwhile (I5, criterion 11). Test (q) changes the key while the rows are being read.
- `loadStarted` also wipes the material when `addVersion` throws on a locked stone. `isCurrent` and `isLoaded` answer false when no key is installed.

## After R3 and R4
- Criterion 8 holds for the keys of a try too: `unlockIf` wipes a try which is not installed, and `forgetStarted` the version of a start which failed or was rolled back. **Deviation:** a version which a try loaded beside its key before the try locked itself is not wiped, as the lock takes it out of reach; `SECURITY.md` says so.
- The PostgreSQL tests wait until the session waits for the lock, not for a time.
