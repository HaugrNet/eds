# R19-ROT-3: review of the design (R2)

**Result: passed with five numbered changes** (texts, criteria, order; the code as designed). Read on `61df385b`; the designer's patch applies to it.
**Run** (H2 and PostgreSQL 18, own copy of `61df385b`): on the base the newcomer has `RETIRING / none`, cannot read, `fetchTrustees` fails, and `end` fails once an Administrator set the secret; with the change `ACTIVE / RETIRING`, all three answered, `DONE`. The two other orders are refused with a stale `InvitationEntity` on both trees, no deadlock. `CircleRotationTest` 61, 0 failed, on both.

## The orders
S = `RotationManager.start` with the change, A = `processInvitation`, which inserts its Trustee at once and deletes the grant in its last flush.

| Order | What happens |
|---|---|
| A flushed, S deletes | S waits. A commits: 0 rows for S, and the read of the Trustees is a new statement and snapshot, with no Trustee in the context before: both secrets |
| A committed before | The same, without a wait |
| A read its grant, S deletes first | A deletes 0 rows, Hibernate fails it, all of A is undone, the token stays |
| A reads the grant before and its key after S committed | `RETIRING`: A drops the grant, 0 rows, the same refusal |
| S is rolled back while A waits | A goes on, the key is still `ACTIVE` |

- **New grant or Trustee after the delete:** none. `inviteLocked`, `addTrustee`, `addToCircle` need the lock of the Circle and read their own Trustee anew under it; `createCircle` has a new Circle. Nothing else makes one; there is no restore. The lists are complete (text search).
- **Taking over, the end:** not touched. **Seals:** the bulk delete reads no grant; the new Trustee is sealed in A's flush, its secret with the key which S retires.
- **Locks of the databases:** A's key shares of Circle and key pass the locks of S; S changes `key_id`, not `member_id`, so it asks nothing of the Member row.
- The other options are refused rightly.

## Changes
1. **(Low, document) The sentence for "The order of the locks" is wrong.** Not only the acceptance deletes grants without the lock of their Circle: so do the renewal of an expired invitation (it holds the *new* Circle), the hourly removal and the deletion of an invited account. Write: "Grants are deleted under the lock of their Circle by the start of a rotation, a removal, a demotion, a leaving and the delete of the Circle; under the row of the invited account alone by its acceptance, renewal, removal and deletion. The start holds them while it takes the Trustee rows, so whoever waits for a grant without the lock of its Circle holds no Trustee row of that Circle which others see."
2. **(Low) Damage which is there already is not mentioned.** Add to the design and the closing text of R18-ROT-2: the next `end` repairs such a Trustee, unless an Administrator set its secret meanwhile. Then the secret is set to empty, or the Member sets it again, or the Trustee is removed, and the next try ends (the first was run on the base: `DONE`; the others read). No code.
3. **(Info) The warning which R18-ROT-2 asks for:** `RotationBean.endStep` logs every failure of the end at DEBUG only. Not this ticket; keep it as an Info row, or it is lost when R18-ROT-2 closes.
4. **(Info) Criteria.** 3 and 4: `isConflict` is true for a deadlock and a lock timeout as well. Assert the stale row (`StaleStateException` or JPA's `OptimisticLockException`), that the start commits, and in 4 too that the token works again. 2: assert the read, the list, the new secret and the end; the trial only prints them. **With this the criteria are approved:** 1 and 2 fail on the base for the right reason, 3 to 5 guard what the change rests on.
5. **(Info) Not "either order" with R19-MK-1 and R20-MEMBER-1:** both change this path (the lock of the account, the holds of Trustee rows, the loop over the grants), so by lane rule 1 never beside it. This one first. R18-MK-3: no overlap.

**To name under "Locks", no change of code:** on H2 only, three can wait in a ring: a move from Circle 1 to 2, an invitation into 2 by the same Member over an expired one into 1, and the start in 1. One is rolled back and busy. On PostgreSQL the holds are shared: no ring. Read, not run.

**Size and contract** right. The three rows have one cause and close together. **No shared branch with R19-AUTH-2:** one finding, one branch (rule 1 of every fix); the owner's exception is for trivial Low and Info rows. Both add to one test class: one after the other.

**Not checked:** the full suite, load, several stones by a run, the CodeQL lists themselves, PostgreSQL 16 and 17.
