# R17-DATA-1: a damaged object found by an inline fetch never reaches the sanity report

Status: L1 (DOD-LEVELS.md). Drafted 2026-12-20. G1: owner default, to be confirmed.
Working paper; no gate applies to this file.

```
Ticket:        R17-DATA-1     Scope: stone     Relevance: Low (the delay is bounded by one sanity interval)
Why:           /q/health/group/sanity is DOWN while any Data Object is marked failed (RUNNING.md). An inline fetch
               (and a rotation) which marks an object FAILED does not tell the sanity report, and a stream which
               later reads the same row does not either (FAILED over FAILED is refused), so the group stays UP until
               the next sanity run recounts.
Budget:        12 h working time or 5 attempts
Acceptance:    Every change into FAILED (stream, inline fetch, rotation) is added to SanityReport.failedTotal once;
               a second finder of the same damage adds nothing.

L0 Baseline:    feature/refactor 2e740a9b; Sonnet 5.5     G0: met
L1 Requirement: see below                                  G1: owner default, to be confirmed
```

## Issue to remove
Exactly one: `R17-DATA-1` in `FINDINGS.md`. `FetchDataManager.readSmallDataObject` ignores the answer of
`dao.updateSanityStatusIfFree`; only `ShareBean.streamContent` calls `SanityReport.contentFailed()`.

**Check which fails on the baseline and passes on the branch:** `ShareBeanDownloadTest.testDamageFoundByAnInlineFetchIsCountedOnceBeforeAStream`
(H2): an inline fetch of a damaged object marks it FAILED; `SanityReport.current().failedTotal()` must be one higher
(baseline: unchanged), and stays one higher after a second fetch and a stream of the same object. Also
`testDamageFoundByAStreamIsCountedOnceBeforeAnInlineFetch` (the other order, passes on the baseline too, guards the duplicate rule) and the
extended `CircleRotationTest.testAnObjectWhichFailsItsCheckHoldsTheRotationBack` (rotation, fails on the baseline).

## Invariants and tolerated failures
- No answer, return code or contract text changes; the duplicate guard (FAILED over FAILED refused) stays.
- Tolerated: a mark taken back (an inline fetch of sound content, a replacement) is taken off the count at the next sanity run only; the group
  stays DOWN until then (a false alarm, bounded by one interval, on the safe side).
- Tolerated: a transaction which rolls back after the count (inline fetch only) leaves the count one too high until the next run.

## Affected
`SanityReport` (public method), `FetchDataManager`, `RotationBean`, `RotationManager`, `RotationDao`, `DataEntity` (one named query),
`ShareBeanDownloadTest`, `CircleRotationTest`, `PLAN.md`, `RUNNING.md`. Not affected: `SanityHealthCheck`, the contract, `openapi.json`.

## Open questions for the owner
1. Shall a mark taken back lower the count at once? **Default: no**, the next run recounts (see the design).

## L2
Design: R17-DATA-1-DESIGN.md (option B). R2 review: open.   G2: open.
## L3
Baseline 2e740a9b; branch iteration/r17-data-1.
