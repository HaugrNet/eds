# R13-CHAMBERS-3: the list of memberships comes without the secrets (design, L1 and L2)

Read and run on `2407260fb`; amended with the changes 1 to 7 of its review (`R13-CHAMBERS-3-R2.md`). **Decided (owner, 2026-12-25):** the list carries no secrets; a secret comes only with the fetch of one Circle; no cap on Circles.

## L1: the issue

An administrator of many Circles adds a Member to each, with a secret in the Member's row; nobody asks the Member. From then on the list of the Member's own memberships, which Rune and Tolk ask for at every room list, unwraps one Circle Secret for each of these Circles.

**Run** (H2, a Session, administrator `member1`, victim `member5`; CPU time of the request):

| Request | Circles | Base | With the change |
|---|---|---|---|
| The list | 100 | 270 ms, 106 statements | 12 ms, 105 |
| The list | 1,000 | **2,450 ms**, 1,006 | **27 ms**, 1,005 |
| One Circle, own row | 1,000 | 28 ms, **1,007** | 8 ms, **6** |

So it is 2.4 ms for each Circle. One statement for each Circle is left in the list: that is R13-CHAMBERS-2, now measured, and stays its own row.

Two corrections of the row: there is no `GET /trustees`, only `POST /trustees/fetchTrustees`; and a list by `memberId` alone unwraps in the same way (2,420 ms).

**A second fault goes with it (run):** one secret which can't be opened makes the whole list fail, and with it Rune's room list.

**Must hold.** Who reads a secret stays as it is: its Member, and the administrators of the Circle. A new Member who accepts a link never loses the key of the chamber in silence.

## The rule

`secret` is filled in only if the request names a `circleId`. Every answer over several Circles has `secret: null`: no ID, the own `memberId`, and an administrator asking about another Member.

**One request gives the secret, and it exists:** `fetchTrustees` with `circleId` and `memberId` (one row), or with `circleId` alone (all Trustees; an administrator gets all secrets, for one unwrap). `GET /circles/{circleId}/trustees` is the second form.

**A Circle whose key is being rotated:** the list says nothing about it (`GET /circles` has `rotation`). The fetch of one Circle uses the current key, as today; the rotation seals the secrets anew in the step which changes the key. The list no longer hands a secret to a rotation which is due; the first fetch of the Circle does.

## Options

| Option | Judgement |
|---|---|
| Accept and document; a cap | Ruled out by the owner |
| **`secret` null without a `circleId`** | **Chosen.** As `circleKey` in the list of Circles. Nothing new in the contract |
| The same, with a flag "there is a secret" | Refused: no client shows it or needs it |
| A new `GET /circles/{id}/trustees/{id}` | Refused: the POST form does it |
| Secrets kept unwrapped between requests | Refused: opened keys in memory |

## The change

**The stone:** `FetchTrusteeManager` only. The map of the own rows of all Circles goes. With a `circleId` the own row is the one which the authentication has found (the field `trustees`; the local list of that name in `perform` gets another one, so that the row of the other Member is never taken for the own), and the Circle Secret is unwrapped once, if there is a secret to open. So the single fetch, now the only way to a secret, no longer costs a statement for each Circle.

**Rune: one place reads a secret from the list,** `adoptInvitation` (`e2e/rooms.ts`). It takes over the key of a chamber after a link was accepted. It must ask for the own row of each Circle. **A failed read is never taken for "none":** `fetchTrustees` answers a failure with HTTP 200 and a return code, so 200 gives the rows, 403 and 404 none (a person whose Circle was taken off the invitation; the state `viewing`), and all else is thrown. That holds for the list and the own row in `adoptInvitation`, and for the own row in `open`, which today says `waiting` ("it comes from an administrator") for a secret which can't be opened. **Run**, both versions of the function against an imitated stone:

| Rune | Stone | Result |
|---|---|---|
| old | new | Nothing stored, **no error**. The invite secret is forgotten; `repair` leaves out a secret of an invitation, so the Member has no key |
| new | old, new | Key stored |
| new | new, the fetch fails | Error; the page goes on with this step |

**Tolk** reads no secret at all: the unused field `Secret` goes, the comment of `MyTrustees` says why, and the imitated stone answers null in the list.

**Requests of a client**

| Act | Today | After |
|---|---|---|
| Room list | 1 | 1 |
| Open a chamber (`open`) | 2: the Circle, the own row | the same |
| Open n chambers, also as the target of a move or copy; nothing in Rune opens all at once | 2n | the same |
| Members, repair, change of the key | 1 list of the Circle | the same |
| Accept a link (a new account is in one Circle) | 2 reads | 3 |

Rune keeps no offline copy of memberships: its service worker leaves out `api/`.

## Callers and writers (CodeQL, database of `2407260fb` with the tests)

| Entry | Account |
|---|---|
| `ManagementBean.fetchTrustees`: `TrusteeService.fetch`, `CircleService.getCircleTrustees` | The rule; the second always has a `circleId` |
| `Trustee.setSecret`: `FetchTrusteeManager` | Changed |
| `Trustee.getSecret`: tests only (6 classes) | All ask with a `circleId`; none changes |
| `unwrapCircleKey` in `FetchTrusteeManager`, `openTrusteeSecret` | Changed; the two calls in `RotationManager` are not affected |
| `unwrapCircleKey`, all others: data, media, features, trustees, invitations, `fetchOneCircle` | One named Circle for each request (two for a copy) |
| `rewrapCircleSecrets` (`rekeyAndRewrap`) | One for each Circle, as it must: the Member makes new keys, with the passphrase |
| Writers of the secret: create, add, alter, set, accept, rotation | Not affected |

**No other list must follow:** Circles and the answer about a Member carry no value already; Trustees of a Circle and entries of a feature are of one Circle; the sockets unwrap nothing for their list of Circles.

By hand: FitNesse (all four tables of secrets), the load tests (`VirtualUser`), the script in `RUNNING.md`: all with a `circleId`.

## Acceptance criteria

In `CircleRotationTest`; 1 to 4 were **red on the base and green with the change**.
1. `testAListOfMembershipsUnwrapsNoCircleSecret`: three due Circles with a secret; no ID and the own `memberId`: all rows, every `secret` null, none offered to a rotation.
2. The same for an administrator who asks about another Member and administers these Circles.
3. A secret which can't be opened holds no list back; the secret of another Circle is still given, and the fetch of the damaged one answers `CRYPTO_ERROR`, not `secret` null.
4. The fetch of one Circle takes the same number of statements with three more Circles (the persistence context is cleared before each count).
5. Stays: the fetch of one Circle gives the secret and unwraps only that one.
6. Stay, unchanged: `SecretsTest` (who reads what; new in it, green before and after: `circleId` with the `memberId` of another, as administrator the secret, as plain Member and as Stone Administrator outside the Circle null), the seal, rotation and trustee tests (**run**, H2: 409 tests with 1 to 5, none failed); FitNesse.
7. Rune's flow, "an invitation by link into the chamber": green; red with the new stone and the old function.
8. Rune's flow, new, with answers of HTTP 200 and return code 591: (a) the list fails during the acceptance (red on the base), (b) the own row fails (the seam lets the first n requests pass): an error is told, and the next try with the same `AcceptProgress` stores the key; (c) opening a chamber whose own row fails is an error, not `waiting` (red on the base).
9. Tolk: its tests, with `TestClientMatchesContract`, stay green with the list as the stone gives it (**run**: green).
10. The contract changes in descriptions only (`OpenApiContractTest`).

## One commit, and the order

**The stone and Rune go in the same commit.** They ship in one jar, and the pair "new stone, old Rune" loses keys. If it must be cut: first Rune, which works with both stones, then the stone, Tolk and the documents.

| Other work | Overlap |
|---|---|
| R19-ROT-3, R19-AUTH-2 (its branch contains the first) | `CircleRotationTest` and `PLAN.md`; R19-ROT-3 also the secret of a Member who accepts: **merge them first** |
| R19-DATA-1, R19-DATA-3 | Only `openapi.json` (made anew, never merged), `PLAN.md`, `RUNNING.md` |
| R20-LIB-4, R19-SOCKET-2, R19-MK-1, R20-MEMBER-1 | No shared code (R19-MK-1 also touches `CircleRotationTest`: any order); text in the documents. Criterion 4 compares two counts, so a new Hibernate does not break it |
| R18-HTTP-1 | No shared code. This one first is better: the list gets smaller (a secret has up to 64 KB) |

## Documents which must say this

- `trustees.md` (`fetchTrustees`): no secret without a `circleId`, and why; so also in the contract
- `Trustee.secret` and `FetchTrusteeRequest` (`circleId` is optional): the `@Schema` texts; `Management.fetchTrustees`: Javadoc
- `E2E.md`: the table of values (line 55), what a list leaves out (87), the operations (166), the acceptance (269)
- `RUNE.md`: the steps of an acceptance which are tried again, the room key too (242)
- `PLAN.md`: the rights (531), the start of a due rotation (2638), the text on Trustees (2650)
- `RUNNING.md`: the start of a due rotation (871), the table of values (2793)
- `FINDINGS.md`: this row; the measurement and the smaller scope in R13-CHAMBERS-2

## Size

| | Lines changed |
|---|---|
| The stone | 67 in the manager (tried), about 12 of contract text |
| Rune | 27 (tried), about 15 for the failed reads |
| Tolk | about 4 |
| Tests | about 135 Java, 45 Rune, 5 Tolk |
| Documents | about 20 |

Production is about 125, below the 300. **Undo:** revert the commit; nothing stored changes.

## As built: what the design did not name

- One function reads the memberships in Rune, `fetchMemberships` (`e2e/rooms.ts`): 200 gives the rows, 403 and 404 none, all else is thrown. `myTrustees` and `isUnfinished` (`account.ts`) use it too; the second took a failed read for "not unfinished". It is told when the chamber is deleted; the chat pane, which asks whether to offer that, only leaves the offer out.
- `adoptInvitation` without the session or the keys (they ended between two tries) is an error; it returned in silence, and the page forgot the invite secret. After a failure of the keys or the room key the next try logs in again (`acceptInvitation`), so that an ended session does not make it fail for good.
- `watchKeys` (`app.ts`) keeps that a Member waits when a look fails, as `open` throws now; `tendChamber` answers `unread` for a chamber which could not be read, so also after a failed first look the chamber is shown anew when it is ready.
- The view of the members tells a room which can't be opened: `open` now throws where it said `waiting`, and the fingerprints would have been left out without a word.
- Size: 203 lines of production (added and removed, texts apart), against about 125 designed and 187 at which the work stops. The coordinator let it stand: the last 17 lines are for the first look at a chamber which fails, asked for by the review of the code.

## Not run at the design

PostgreSQL; the tests of `eds-quarkus`; Rune's flow and a browser (only the type check and the trial above); FitNesse; the load test.
