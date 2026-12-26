# R19-AUTH-2: review of the design (R2)

**Result: passed with three numbered changes** (texts and order; the code as designed). Read on `61df385b`; the designer's patch applies to it.
**Run** (H2 and PostgreSQL 18, own copy of `61df385b`): on the base both late requests are answered 200 and replace the owner's key; with the change 406, and the owner's key stays; with the passphrase 200 on both trees.

## Checked
- **The reread gives the committed row:** `dao.refresh` after the lock reads every column anew; the entity is managed, unchanged before, and `vault` is not lazy. The decision uses `getVault()` alone of the row.
- **The second question asks no more than the first,** and comes before the first setter, so a refusal changes nothing.
- **Other writers of key and vault** (text search, as the design's list): only `updateMember` and `processInvitation`, which locks, reads anew and checks the token again. Recovery by code, new keys, role, invalidation: proof by the action, row read under the lock, both fields left alone. A Member is written whole, but no writer uses a row it read before the lock. **None has the same fault.**
- **A passphrase changed meanwhile:** no hole. `lockAndRereadMember` compares salt, algorithms and the stone's keys; the answer is `AUTHENTICATION_WARNING`, before the new line.
- **Two devices at once:** Rune sends key and vault in one request and throws on the refusal before it stores the account key or shows a recovery key; `ensureKeys` and the dialog load again at the next try, find the keys and ask for the recovery key. Good enough.
- **Time, failed logins:** not counted, not delayed; the place and the wait are those of any small change with a Session.
- The other options are refused rightly.

## Changes
1. **(Info) Criteria 1 and 2** assert key, vault and the text of the refusal ("replace or remove the public key or the vault"), as `VERIFICATION_WARNING` has other causes; the trial compares only the key and the code. **With this the criteria are approved:** 1 and 2 fail on the base for the right reason (a request which waited before the first question would be refused there too), 4 keeps the new line from asking too much.
2. **(Info) The order.** `R20-MEMBER-1-DESIGN.md`, "Other tickets", puts this one after itself: correct that table; its refusal inside `lockAndRereadMember` then comes before the new question. **R19-MK-1 changes the lock this fix stands on** (`lockMemberIfThere`), so by lane rule 1 never beside it, though the lines differ. This one first. R18-MK-3: no overlap.
3. **(Info) A limit to name, not to close here:** `updateMember` looks at the answer of `lockAndRereadMember` for a passphrase only. A Session's request which waited while a new passphrase ended all Sessions still goes on: an avatar, or the *first* key and vault. It gains nothing over the same request a moment earlier, and "once a vault is committed" holds. A row for the coordinator to decide.

**Size, contract, documents** right. **No shared branch with R19-ROT-3:** one finding, one branch (rule 1 of every fix); the owner's exception is for trivial Low and Info rows. Both add to one test class: one after the other.

**Not checked:** the full suite, load, Rune in a browser, the CodeQL lists themselves, PostgreSQL 16 and 17.
