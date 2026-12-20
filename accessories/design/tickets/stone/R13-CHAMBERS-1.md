# R13-CHAMBERS-1: a list of Circles costs one unwrap per chamber of the Member

Status: L1 (DOD-LEVELS.md). Drafted 2026-12-20. G1 given by the owner 2026-12-20: option A (the shared value only in the answer for one Circle, not in a list). The owner REJECTED option B: no cap of any kind on the number of Circles or chambers per Member (a setup with one trusted administrator who is added to every Circle for backup must keep working).
Working paper; no gate applies to this file.

```
Ticket:        R13-CHAMBERS-1   Scope: stone   Relevance: Medium (a hostile Member can make a victim's every list cost seconds of CPU)
Why:           A Member's list of Circles, and the answer for their own account, open the Circle Secret of every chamber
               they are a Trustee of, to give back its shared value (one hybrid-KEM unwrap per chamber, about 1-2 ms each).
               addTrustee needs no consent of the target, so a hostile Member can add a victim to about 1,000 chambers in
               about a minute; every list of the victim, and every login of Rune (which reads the own account), then costs
               about 1-2 s of CPU and holds one database connection (estimate, not measured). For small groups of trusted
               people it is unlikely; for a stone with a hostile Member it is a cheap way to slow one account down.
Budget:        12 h working time or 5 attempts; one pass of both load profiles per attempt (the list is a hot read)
Acceptance:    A list of Circles, and the Circles in the answer about a Member, unwrap no Circle Secret: their work does not
               grow with the number of chambers by an unwrap. The shared value of a chamber is read with the single-Circle
               fetch (one unwrap, as today). No cap on Circles or chambers is introduced.

L0 Baseline:    feature/refactor d8d74055 (task text: "use feature/refactor where the brief says 0c442ccf"); before list B of BASELINE-0c442ccf.md applies
L1 Requirement: see below                                                                    G1: owner, 2026-12-20 (option A; option B rejected)
```

## Issue to remove
Exactly one: `R13-CHAMBERS-1` in `FINDINGS.md`: the unwrap per chamber in the list answers (`AbstractManager.decryptExternalKey`, line 1738, which calls
`unwrapCircleKey`, line 1214). Callers which pay it for a list: `FetchCircleManager` lines 76 and 89 (and the helper at 144), `FetchMemberManager`
line 195 (own account and the shared Circles of another Member). The single-Circle fetch keeps its one unwrap.

**Check which fails on the baseline and passes on the branch:** a test with several chambers of one Member whose rotation is due. The unwrap of
a Circle whose rotation is due leaves an offer (`CircleRotations.offer`, called from `unwrapCircleKey`, `AbstractManager.java:1216`), which the test reads
with `CircleRotations.pending(id)`: after a list, and after a fetch of the own account, no chamber has an offer and every `circleKey` is null (baseline: every
chamber has an offer and a value); after the fetch of one Circle (`circleId` in the request) that Circle has its offer and the value, and no other. This is a count of unwraps
(one offer per unwrapped Circle), not a timing.

## Invariants and tolerated failures
- The single-Circle fetch gives the shared value to a Trustee exactly as the list does today (same value, same IDENTIFICATION_WARNING text for a Circle the Member may not see).
- Who sees which Circle does not change (administrators and `eds.show.all.circles` see all; others their own).
- `chamber`, `secretRotated`, `rotationDue` and `rotation` stay in the list as today.
- The stone administrator, who is no Trustee, still gets no value (as today).
- Tolerated: a rotation which is due for a chamber starts at the next request which unwraps its secret (a fetch of the Circle, a read or a write of its content), no longer also at a list.

## Affected
Callers: Rune (reads the value only with `getCircleById`; from the list only `chamber`, plus a second signal which is then always empty; no change needed),
Tolk (reads the list only as a second signal to the flag; no change needed), scripts, FitNesse (two expected strings), tests (about ten read the value from the list), the contract
(`FetchCircleRequest` gets an optional plain `circleId`; the text of `Circle.circleKey`), documents (E2E.md, SECURITY.md none, TOLK.md, RUNE.md, RUNNING.md,
operation texts `circles.md`, `members.md`). Not affected: the other stone, schema, storage format, peers, sockets, streams. Contract change before go-live (REQUIREMENTS.md:418: "finalised, not locked"): no migration; the owner decides (G1 given).
**Rune and Tolk read the field from the list: see the design, "STOP point", for what that means (it does not stop this option).**

## Open questions for the owner (asked now)
1. The answer to `POST /circles/fetchCircles` with a `circleId` is the one Circle (the same rule as `GET /circles/{circleId}`). **Default: yes.**
2. The Circles in the answer about a Member (`fetchMembers` with a `memberId`, own account too) carry no shared value either (same cost, same hostile scenario). **Default: yes, in this ticket.**
3. Rune and Tolk code stay unchanged (their reading of the value from the list becomes a dead second signal; Tolk's fresh read of the row, Rune's `open` still see it). **Default: unchanged now; a clean-up is a Tolk/Rune ticket after the Stone is closed.**
4. Size about 320 lines, over the stop trigger of 300. **Default: accept (quality over speed)**; the only cut is the FitNesse fixture class and table (about -20).
5. `circleId` is a plain request field (not `CircleIdRequest`), so `eds.show.all.circles` keeps working; a malformed id in `GET /circles/{circleId}` is now VERIFICATION_WARNING instead of 404. **Default: accept.**
6. A residual cost proportional to the number of Circles (the loading of the Member's Trustee rows, see the design) becomes a new FINDINGS row (R13-CHAMBERS-2, Low, also applies to the single fetch), not part of this ticket. Not closed either: the own-memberships list (`fetchTrustees`) unwraps once per Circle with a secret in the Member's row, any kind of Circle: new row R13-CHAMBERS-3, Medium. **Default: row, not widened.**

## L2 (2026-12-20)
Design: R13-CHAMBERS-1-DESIGN.md (option A with a real single-Circle path: optional `circleId` in `FetchCircleRequest`).
Designer: subagent (Sonnet 5.5); R2 reviewer: to be assigned.   G2: open.
## L3
Baseline d8d74055; branch iteration/r13-chambers-1. Implementer: to be assigned.
