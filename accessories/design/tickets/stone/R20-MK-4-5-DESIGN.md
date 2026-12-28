# R20-MK-4 and R20-MK-5: the table must not lead a stone back to a leaked MasterKey (design, L1 and L2)

Status: accepted in R2 with changes 1 to 6, worked in here; coded on `iteration/MK-45`. B and the locking still need the word of the owner.

Base `cc7766847`. **The design was read, not run.** Callers listed by CodeQL first (133 places). K1 is the leaked old key (version 1), K2 the new one (version 2).

**In short:** the start of a replacement gets a seal in the free `state_seal` of the `NEXT` row. That seal and the one of the take-over are made with **both** keys, so who has only the leaked one can make neither. No change of the schema, about 95 production lines.

## L1: the issue
- **R20-MK-5.** After a replacement he sets version 1 to `ACTIVE` and 2 to `NEXT`. A stone which still has both sources takes K1 as current at its next start, loads K2 beside it, and the job seals rows forged with K1 anew with K2.
- **R20-MK-4.** K1 is given as the *next* source by mistake. He puts in a version 3 with the salt and check value of K1; it is loaded before the used key is refused, and the job seals everything with K1.

| The attacker | Before | After |
|---|---|---|
| needs | to write the database, K1, the old source still on the stone, a restart | the same, and to load K1 *beside* K2 **also a copy of the sealed row from the time of the replacement** (a backup, a replica or the write-ahead log has it) |
| gets | K1 counts beside the real data, forged rows are blessed | without the copy: he stops the stone, or it runs on K1 **without** the real data |

**Stays open:** the kept copy, as no seal knows its age. The real cure stays step 6 of `RUNNING.md`: take the old source off every stone.

## L2: the change (B, recommended)
**One seal, two halves side by side:** 16 bytes with the older key and 16 with the newer, each over all the fields (at most 52 of 64 characters). Both must hold. The half of the loaded key is checked first, before the other source is stretched. The fields stay as they are.
1. `perform` seals the new row in its own transaction, with the material in its hand, as the new key is not installed yet.
2. The take-over **clears** that seal in its transaction (else setting the two states is enough again) and seals the older row with both keys. The retirement clears a seal of the start which is left on the current row (an older build does not clear it).
3. Every way in checks before it loads:

| Way a stone takes a key | After (today a fitting row is simply loaded) |
|---|---|
| Start with both sources (`loadNewer`) | the seal of `NEXT` does not hold: **locked**, the log says what to do |
| Unlock by request with a next key (`unlockWith`) | refused, stays locked |
| Next key given to an unlocked stone (`checkRunning`) | refused, nothing loaded or kept |
| The look of every minute, or a message (`refreshVersions`), row `NEXT` | not loaded, ERROR, counted; the stone goes on |
| The look, a newer row `ACTIVE` | switches, and **lets go of the old key at once** unless its row is sealed |
| Start or unlock where the *next* source fits the current row | refused if it is also the key of an older row, **whatever the state of that row**; `checkNext` counts older rows marked `NEXT` too |
| The older version (`loadOlder`) | as today, but sealed by both keys |
| One source, or unlock without a next key | as today: current key only, and a warning |
| Take-over between the two reads of an unlock by request | not loaded there; the look switches to it |
| The job | as today: only loaded versions; a running stone on K2 still heals the table |

**The look matters:** he can also *delete* row 2, let the stone start on K1 and put the row back. As `NEXT` it needs the seal; as `ACTIVE` the stone goes to K2 and drops K1, the right end.
**MK-4 is not closed whole:** if he deletes row 1 and puts in version 3 with the values of K1 as `ACTIVE`, a start or the look takes K1 as current, but **alone**: K2 is not loaded beside it, so the real rows are neither opened nor sealed with K1. The same end as the next one.
**What a deleted row 2 still gives:** a stone on K1, on which a forged Stone Administrator can even ask for a real replacement by K2. Its salt is new, so its keys are others: the real rows stay unreadable, nothing mixes. It is the known limit "The key check value" of `SECURITY.md`, which gets a sentence.

### The smaller changes
| | S: only the order | A: the five points of the review | **B** |
|---|---|---|---|
| What | a used next key is refused before anything is loaded | S, and a `NEXT` seal by the new key alone | both keys |
| MK-5 | open | closed but for a kept copy | the same |
| MK-4 | closed **until he deletes the row of version 1** | the same | K1 never beside K2; alone it can still be taken |
| Lines | 15 | 80 | 95 |

A gives nearly the same; B does not rest on rows the attacker can delete. B changes the seal of R18-MK-3, which is free only until the model is locked.

## Who could be locked out, and the way back in
| Case | Result and way in |
|---|---|
| Backup from before, during, or between take-over and retirement | as today, with the same sources: the seals are in the backup |
| Stone was off during the replacement | as today: both sources, or the new one alone once it is done |
| Replacement begun anew (row 2 removed by hand) | new row, new salt, new seal. What was sealed with the removed row is lost, as today |
| 1 `ACTIVE`, 2 `NEXT` set after the end | **new: locked**. By SQL 2 to `ACTIVE`, 1 to `RETIRED`. Looks like the next case: first count the rows sealed with version 1 (none: finished; a few may be forged ones; `RUNNING.md`) |
| Seal cleared while a replacement runs | **new: locked**. Put it back from a backup; without one there is no way, as when a salt is changed today |
| Database made before this change | no replacement under way: no effect. Under way: locked or the older version not loaded; end it with the older build first (development only, 2.0 is not released) |

Who writes the database can lock a stone at its start today already, with one row.

## Schema, documents, small rows
- **Schema:** stays; only the comment changes. Empty now means "not loaded" for `NEXT`, which after go-live would need a rule of its own.
- **Several builds:** every stone runs the same build before a replacement starts (`RUNNING.md`).
- **Left out:** a running stone which writes a missing seal of `NEXT` again. It keeps no salt, so a row whose salt was changed and whose seal was cleared would be sealed as it is, and the next start would go on with K1 instead of locking.
- **Documents:** `PLAN.md`, `SECURITY.md` (lines 581, 582, 698), `RUNNING.md` (step 6, the new locks).
- **R20-MK-12 falls out:** the look notes the loaded versions *before* it reads the rows (3 lines). **R18-MK-5** and **R19-MK-2** touch none of this code and stay.

## Tests (H2 and PostgreSQL 18, about 350 lines, a mutant for each check)
*Red first:* (1) MK-5 at a start and by request; put right by SQL it starts with K2. (2) MK-4 with version 3 `NEXT` and `ACTIVE`, with the row of version 1 there and deleted. (3) Row 2 deleted and put back, as `NEXT` and as `ACTIVE`. (4) Next key given to an unlocked stone. (5) The false alarm of MK-12.
*Guards:* (6) the seal: a known value, each field and each of the two keys; no text throws. (7) After the take-over the new row has no seal. (8) Genuine restarts and unlocks at `NEXT`, half-way and after the take-over; a second stone which missed the take-over. (9) A running stone heals itself. (10) A kept copy still passes, which pins the limit. `MasterKeyRotationIT` gets a restart at `NEXT`.

**Production lines, estimated:** `RowSeal` and `MasterKeySeal` 35, `MasterKeyManager` 45, `MasterKeyRotationManager` 10, `MasterKey` 5.

## Open
**Owner:** (1) B or A? Recommended: B. (2) Locked at the start, or on with K1 and a warning? Recommended: locked, or the stone serves the leaked key.
**Reviewer, least certain:** can dropping the old key at a switch by the look hit a genuine second stone; does the refusal by request tell something to a sender who is not authenticated yet (by then he has shown both keys).
