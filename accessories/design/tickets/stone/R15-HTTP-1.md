# R15-HTTP-1: a request without a Host header is answered 500

Status: L1 (DOD-LEVELS.md). Drafted 2026-12-17. G1 given by the owner 2026-12-17: the defaults below stand.
Working paper; no gate applies to this file.

```
Ticket:        R15-HTTP-1     Scope: stone     Relevance: fix if cheap (Low)
Why:           A client which sends HTTP/1.0 without a Host header (a probe, an old tool, a scanner) gets a 500
               and the log gets an ERROR with a stack trace. Nothing is lost, but a refusal of the client's
               own fault is reported as a fault of the stone, and an operator reading the log is misled.
Budget:        12 h working time or 5 attempts; one pass of both load profiles per attempt
Acceptance:    A request without a Host header is answered by the stone with a client error or is handled as
               any other request; never 500; no ERROR and no stack trace in the log for it.

L0 Baseline:    0c442ccf, fresh baseline 2026-12-18 (BASELINE-0c442ccf.md); Sonnet 5.5, reviewer subagent adce8d7b   G0: met
L1 Requirement: see below                                                                              G1: owner, 2026-12-17 (defaults stand)
```

## Issue to remove
Exactly one: `R15-HTTP-1` in `FINDINGS.md`. `IdCaseFilter` (`eds-core/.../services/IdCaseFilter.java`, line 62)
calls `request.getUriInfo().getRequestUri()` unguarded; without a Host header that call throws and the
request ends as 500.

From the baseline review (must be in the design): `getBaseUri()` at line 66 is as unguarded as line 62, so the guard must cover both, and the test must use a path with an upper-case id as well as one without; other bad Host values (illegal characters) may give the same 500 and are to be probed.

**Check which fails on the baseline and passes on the branch:** a test which sends an HTTP/1.0 request without
Host to an API path of a running stone (or the filter with a request context which refuses `getRequestUri()`)
and asserts: status is not 500, the body is an EDS answer or a plain client error, and no ERROR line is
logged. Today: 500 and an ERROR with a stack trace (reproduced in R15).

## Invariants and tolerated failures
- Every request which carries a valid Session or credential and a Host header is answered exactly as today
  (the filter changes nothing for it, byte for byte: the same lower-casing of ids in path and query).
- A request is either done or refused as a whole; a refused request writes nothing.
- Tolerated: the request without Host is refused with 400 (as HTTP/1.1 without Host already is).

## Affected
The filter runs before routing on every request (`@PreMatching`): the hot path of every call, so no new
work for the normal case. No contract change if the answer is the 400 which HTTP/1.1 already gets; if the
request is instead served, no contract change either. Not affected: the other stone, Rune, Tolk, scripts,
schema, model. Documents: none expected (`overview.md` need not say it); the design decides.

## Open questions for the owner (asked now)
1. Is 400 (refuse) acceptable, or must an HTTP/1.0 client without Host be served? **Default if no answer:
   refuse with 400, like HTTP/1.1.**
2. May the test start a stone with a raw socket (a plain Java socket sending the bytes)? Default: yes.

## L2 (2026-12-18)
Design: R15-HTTP-1-DESIGN.md, option C (new `HostGuard` route filter in eds-quarkus, priority 2600, `authority() == null` -> `fail(400)`; IdCaseFilter untouched).
Designer: subagent a0da3bf1; R2 reviewer: subagent a528b7c6 (Sonnet 5.5): corrections applied, APPROVED 2026-12-18.   G2: met.
## L3
Baseline 0c442ccf; branch iteration/r15-http-1. Implementer: see below.
