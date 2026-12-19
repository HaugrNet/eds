# R13-JOBS-1a: a stop of the stone during a rotation marks a healthy object FAILED

Status: L1 (DOD-LEVELS.md). Drafted 2026-12-19. G1: owner default, to be confirmed.
Working paper; no gate applies to this file. Nothing was run to write it (documents only).

```
Ticket:        R13-JOBS-1a    Scope: stone     Relevance: fix (Medium by the checker's rating; false verdict on healthy data)
Why:           When the stone stops (a deployment, SIGTERM) while the rotation of a Circle Secret copies a large
               object, the interrupt of the stop is taken for damage: the object is marked FAILED, an ERROR "failed
               its check" is logged, and a FAILED object keeps the Circle's rotation from ending and from starting
               again (R15-DATA-1) until the object is read, replaced or deleted. The object is healthy.
Budget:        12 h working time or 5 attempts; one 15 minute load run per attempt (stream path)
Acceptance:    An object whose copy for a rotation is interrupted (the job thread is interrupted while it reads
               the source) is never marked FAILED, no "failed its check" ERROR is logged, the job ends as
               "interrupted" (one WARN, Circle freed), and the next job re-encrypts the object. A source which
               really is damaged is still marked FAILED.

L0 Baseline:    0c442ccf (before list B of BASELINE-0c442ccf.md applies); Sonnet 5.5   G0: to be met at the start of L3
L1 Requirement: see below                                                               G1: owner default, to be confirmed
```

## Issue to remove
Exactly one: claim 3 of the row `R13-JOBS-1` in `FINDINGS.md` ("the rotation takes any non-database IO failure of the
source for damage and marks the object FAILED for good"). The check (`R13-JOBS-1-CHECK.md`, claim 3) found it partly
true; by reading again, in this worktree (path:line of the baseline):
- database failures are told from damage (`ContentCopier.copyFailed`, `stream/ContentCopier.java:187-199`): true, no change;
- the one false positive is the interrupt: `Reader.Chunks.take()` (`:346-361`) throws `InterruptedIOException`, which `copyFailed` makes
  `INTEGRITY_ERROR` (`:198`), which `RotationBean.damaged` (`RotationBean.java:377-380`) takes for damage, so `reencryptOne` (`:354-374`) runs `markFailed`.
- "for good" is too strong: a fetch of the object whose checksum then passes sets it to OK (`FetchDataManager.java:309-329`), and a replacement does too;
  the sanity run does not (it takes OK rows only). Until then the Circle's rotation cannot end.
The row text of R13-JOBS-1 is Low; the checker rates this claim Medium; the owner confirms the rating (open question 2).

**Check which fails on the baseline and passes on the branch:** `CircleRotationTest` (H2): a rotation of a Circle with one large
object (`eds.data.max.inline.size` below its size, a `ConnectionSource` for the reader whose `open()` waits on a latch) whose job thread is
interrupted once the reader has been asked for its connection; afterwards the object's `SanityStatus` is not FAILED, the log has no
ERROR, the Circle is free and the next job ends the rotation. Today: FAILED and an ERROR. The interrupt is injected by the `ConnectionSource`
lambda itself (no helper thread). The pool path (two workers) is covered by reasoning and by unit tests of `ContentCopier.copyFailed` and of `RotationBean.stopping`
(a two-object test would run two workers on one `EntityManager`: not thread-safe). A guard on the streamed path shows that damage is still marked.

## Invariants and tolerated failures
- A source which is damaged (a GCM failure, "The stored data ended at ...", a checksum which does not match) is marked FAILED exactly as today.
- A database failure is `DATABASE_ERROR` or `SERVICE_BUSY` as today, and is "tried again later", never marked.
- A stop during a rotation loses nothing: every step is one transaction, the next job continues from what is stored (unchanged).
- Tolerated: an interrupted copy of a request (COPY or MOVE of a large object) is answered `SERVICE_BUSY` (try again) instead of `INTEGRITY_ERROR`.
- Tolerated: the Circle is held back for an hour only as today for the `Interrupted` end (no hold-back: `Interrupted` frees the Circle, `rotate` `:143-146`).

## Affected
Stream path: `ContentCopier` (the streamed copy) and `RotationBean` (the rotation job). By the rule the 15 minute load test is a gate, although the
changed branch runs only on an interrupt. The load test (`eds-testing/.../load`) rotates a room every `eds.load.rotate.every` (default 20 min, the first
at once: `Administrator.rotateRoom`, `RealisticLoadTest`), with uploads up to 1 MiB (one in 50 up to 6 MiB), below the 10 MiB inline limit: so the load test runs
the rotation job and the in-memory copy, not the streamed copy, and never stops the stone. It shows that the rotation still works; it cannot show the fix.
Not affected: Rune, Tolk, schema, model, contract (the return code of a COPY or MOVE changes in the case of an interrupt only; `operations/data.md` and `openapi.json` stay unchanged; see the design).

## Open questions for the owner (asked now)
1. Is `SERVICE_BUSY` the right answer to a COPY or MOVE which is cut off by a stop? **Default: yes** (the client may try again; it is not damage).
2. Rating: Medium (the checker) or Low (the row)? **Default: Medium**; it changes the review level of the new findings (they must rate strictly lower).
3. The "reader thread died" IOException (`ContentCopier.java:351`) stays damage (a thread which died by an Error is not an observed case). **Default: leave it, row R13-JOBS-1a-2 (Info).**

## L2
Design: R13-JOBS-1a-DESIGN.md (option B). R2 approved with corrections (applied). Rating stays Medium. Size about 150 changed lines.
