# R13-CHAMBERS-3: review of the design (R2)

Read on `2407260fb`, 2026-12-26; nothing was run, so the design's figures and its "red on the base" are taken as reported. **Result: passed with the changes 1 to 7.**

## What holds

- **The attack is closed.** Every caller of `unwrapCircleKey`, `decryptExternalKey` and `extractCircleKey` works on one named Circle (a copy: two). Left: `rewrapCircleSecrets` (the Member's own act, with the passphrase) and R13-CHAMBERS-2.
- **The callers are complete.** Only `adoptInvitation` reads a secret from a list; `myTrustees` and Tolk's `Rooms` read none.
- **No writer takes a null from the list for "no secret".** `repair` and `changeKey` get their members from `GET /circles/{id}/trustees` only, `isUnfinished` asks with a `circleId`, `finishChamber` has the key in memory.
- **Rights are unchanged.** A Stone Administrator outside the Circle has no own row and gets no secret.
- **One commit** is right; Rune first is safe with both stones, if it must be cut.

## Changes

1. **Medium. In Rune a failed fetch looks like "no secret".** `fetchTrustees` answers a failure with HTTP 200 and a return code, and `ownTrustee` does not look at it: `open()` then says `waiting` ("it comes from an administrator"), also for `CRYPTO_ERROR`. Today such a secret breaks the room list too, which is seen; after the change the wrong text is the Member's only sign. No key is lost. **Fix** in `ownTrustee`: 200 gives the row, 403 and 404 none (`viewing` needs that), all else is thrown. `adoptInvitation` uses it too.
2. **Medium. The list which fails is fixed here,** not in a row of its own: "never loses the key in silence" is this design's invariant, in the same function. But 403 and 404 mean no Circles, as in `myTrustees`: a person whose Circle was taken off the invitation gets 403, and as an error their acceptance could never end.
3. **Medium. Criterion 8 can pass without the check.** `drop` (`shims.ts`) throws by itself, and the list and the own row have the same path, so the first fault hits the list. Use `answer` with HTTP 200 and return code 591 (not 503, which Rune repeats): (a) the list fails, red on the base; (b) the own row fails, which needs "skip the first n" in the seam; (c) opening a chamber whose own row fails is an error, not `waiting`, red on the base. `accept` in `user.ts` must keep its `AcceptProgress`, else the second try sends the used token.
4. **Low. Criterion 3 must show that damage is still told:** the fetch of the Circle with the broken secret answers `CRYPTO_ERROR`, not `secret` null.
5. **Low. A trap in `perform`:** the local `trustees` hides the field of that name; taken by mistake, the row of the *other* Member decides who sees the secret. Rename the local one. New criterion in `SecretsTest`, green before and after: `circleId` with another's `memberId`, as administrator (secret), plain Member (null), Stone Administrator outside the Circle (null).
6. **Low. Documents missing in the list:** `PLAN.md` 2638 (start of a due rotation, twin of `RUNNING.md` 871); `E2E.md` 87 (what a list leaves out); `RUNE.md` 242 (the steps tried again: the room key too).
7. **Low. Order:** R19-AUTH-2 is missing. Its branch contains R19-ROT-3; both touch `CircleRotationTest` and `PLAN.md`: merge them first. R19-MK-1 (`-1b`) does not touch `FetchTrusteeManager`, but `CircleRotationTest`: any order. R20-MEMBER-1: none. R18-HTTP-1: after this one is better.

## Criteria and size

1, 2, 5, 6, 7, 9 and 10 approved; 4 too, with the persistence context cleared before each count; 3 and 8 with the changes above. 1 to 4 fail on the base for the right reason (read). 7 guards the pair of stone and Rune and is green on the base. The changes add about 15 lines to Rune and 40 to tests: production stays near 125.

## Questions for the owner

None. The ruling covers a list by `memberId` too: remove the question from the paper.

## Not checked

No test, trial or CodeQL query was run (callers searched by text); PostgreSQL; the designer's trial code; a Rune page left open while its stone is updated (the pair "new stone, old Rune"; 2.0 is not live).
