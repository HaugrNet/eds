# R18-HTTP-5: what a body costs while it is parsed (check, L1)

2026-12-26, on `1d1720455` (the body code and the loading of pages are the same on `f4e9bb8b8`), PostgreSQL 18, Jackson 2.21.10, 16 cores. "Run" was measured, "calculated" was not run.

**Result: more than Low. Proposed: High**, as R20-HTTP-3 for the same outcome: without an account, and only a restart helps. The scale read literally gives Medium; the owner decides.

## What the code does

- The pools count received bytes: at 512 MB 8 (before the login), 32 (JSON) and 88 MiB (large); one source at most 2, 8 and 44. At 1 GB twice that. They grow with the heap, so more heap does not help.
- A body is parsed before the login is checked: every operation, also `setSecrets` (16 MiB), can be sent without an account.
- Nothing but the 200 workers limits how many are parsed at once. Body and request are held until the answer is out.
- The length of a text, the entries of a list and the tokens of a body have no limit. "At most 500 secrets" is checked after the parsing.

## The factor (run: real request classes; the mapper built as the stone's, with its `TextLimitCustomizer`)

Bytes of heap for each byte of text, the body itself included. Peak: the least heap in which it still works, 3 bodies of 16 MiB or 16 of 1 MiB at once.

| Shape | Held after | Peak |
|---|---|---|
| `secrets`: a list of empty objects | 10.4 | **9.6** (one alone 10.6) |
| `settings`: many short entries (1 MiB at most) | 11.4 to 14.0 | **14.3 to 15.6** |
| one long text, with one character outside Latin-1 | 3.0 | 6.0 (one alone 7.1) |
| one long text, ASCII | 2.0 | 4.6 (5.1) |
| `secrets`: small real ones | 3.2 | 3.7 |
| `data` in Base64; secrets of 64 KiB | 1.8; 2.0 | 2.0; 2.1 |
| a list of `null` | 1.8 | 2.1 |
| unknown fields: 900 deep, many, objects | 1.0 | 1.0 to 1.5 |

## The most at once (calculated)

| | 512 MB | 1 GB |
|---|---|---|
| Large pool, small objects (two sources) | 845 MB: **over** | 1,690 MB: **over** |
| The same, one source | 422 MB | 845 MB |
| JSON pool, short settings (four sources) | 499 MB: at the edge | 998 MB: at the edge |
| Large pool, long texts | 528 MB: at the edge | 1,056 MB: at the edge |

## On our stone, 512 MB (run, once each)

| Sent, without an account | Outcome |
|---|---|
| 1 and 2 bodies of 16 MiB, small objects | answered; heap to 262 and 510 MB |
| 3 (44 MiB, the share of one source) | answered; 8 full collections, 511 MB, others up to 0.41 s |
| **6 (88 MiB, two sources)** | **`OutOfMemoryError`, also in the thread which accepts connections.** In the 20 s after it no request was answered, the liveness check neither, although the heap was back at 28 MB. It did not stop on SIGTERM within 45 s and was killed |
| 6 long texts (88 MiB, two sources) | answered; 500 MB, no error, no margin |

A proxy does not shield the stone: the nginx example passes on bodies up to 17 MiB. An untrusted one makes all clients one source, which was survived without a margin.

## The smallest right fix: two lines, both needed

1. `TextLimitCustomizer`: `.maxTokenCount(10_000)`. Ends the small-object shapes. The largest legitimate `setSecrets` has about 3,000 tokens; a settings request may still have about 5,000 entries.
2. `BodyGate.budget`: an **eighth** of the heap, not a quarter. At 512 MB 4, 16 and 44 MiB; one source still sends two bodies of 16 MiB. All pools full of long texts: 64 x 6 = 384 MB (calculated).

**Run with both, 512 MB:** the whole large pool of small objects: 400 in 0.1 s, heap to 109 MB; of long texts: answered, 273 MB; 500 secrets of 32,000 characters: read; others at most 0.04 s. An earlier trial of the fix is void: bodies were refused with 503 and none was parsed.

**Left, Low:** below 512 MB the floor of two large bodies decides (256 MB: 42 x 6 = 252 MB, calculated). Many small bodies just under the token limit: up to about 0.8 MB each, 200 at once, 160 MB (calculated).

**Costs:** at 512 MB two or three full inline uploads at once in the whole stone instead of five; more are told 503.

**Size:** 2 lines of production, about 10 of Javadoc (`BodyGate`, `BodyReceiver`, `TextLimitCustomizer`); tests about 60 (`BodyGateTest`: both tables and the budget); documents about 15: `SECURITY.md` ("The size of a request", all numbers), `RUNNING.md` (the pools; with 64 MiB inline 2 GiB of heap, not 1), `PLAN.md`, `overview.md` with `openapi.json`. The load test is a gate. No overlap with R18-HTTP-1, except `openapi.json`.

**Criteria**
1. A list of 10,000 empty objects in `setSecrets`, and 6,000 settings: 400 with the EDS answer. Fails on the base.
2. 500 secrets and the largest inline content are read (stays).
3. `BodyGateTest`: the pools at 256, 512, 1024 and 2048 MB; one source always has room for two large bodies.
4. By hand, 512 MB: the pool full of small objects, then of long texts: no `OutOfMemoryError`, `version` answered.

## Trial d of R18-HTTP-1: 30 pages of 16 MiB at once, one account, 1 GB (run, once each)

One page is 21 MB of JSON. New stone for each row but the third, which follows the second.

| Clients | Heap, most after a collection | Outcome |
|---|---|---|
| 30 which read | 992 of 1,024 MB | all 30 whole in 2.1 s; others up to 0.75 s |
| 4 which do not read | 194 MB; held while unread 128 MB | all begun |
| 30 which do not read | 983 MB; held while unread **761 MB** | all begun; others up to 0.75 s; 9 full collections, one of them asked for by the trial |

- **The stone survives,** no `OutOfMemoryError`, others are answered all the time. By the rule of that design no row of its own.
- **But without a margin.** An unread page holds 24.5 MB, and it keeps no connection of the database: the pool limits the loading, not what is held. About 40 unread pages of one account fill 1 GB (calculated, not run, as the trial was limited to 30). That is the outcome of **R18-HTTP-1**, and belongs there: more than Low until its ticket 2 is in.
- **Recovery:** 40 MB after the unread ones left. After the 30 which **read**, 691 MB were still held 20 s later. Idle workers which keep their last answer would explain it (as in R20-HTTP-3); no heap dump was made.

**The smallest right fix is in ticket 2 already, but its place must be taken BEFORE the content is loaded.** As designed (after it), 12 held pages (294 MB) and 30 which load (about 32 MB each) come to about 1,250 MB: over 1 GB (calculated). Taken before: 12 x 41 = 490 MB. The stored length can be asked first (the sum in `ENTRY_PAGE`), so small pages take no place. The same for the inline content of `fetchData` (10 MiB, read only). No new budget is needed.

## Not checked

The 512 MB outage a second time; the floods at 1 GB; the JSON pool on a stone; all pools at once; other limits of the stone used up beside them (the unsent frames of the sockets); a real nginx; more than 30 pages; pages at 512 MB; what holds the 691 MB; the test suite and the load test with the fix.

## Trials on the final code (2026-12-26, criterion 4)

Final: an eighth of the heap, 10,000 tokens, names of at most 768 bytes, and `Constants.lowerId` leaves texts alone which are longer than an ID. A stone of its own with 512 MB, PostgreSQL 18, no account, each trial run once. "Peak" is the most before a collection, garbage included. "Others" are `/version`, `/features` with a Session and liveness, every 0.25 s.

| | Base | Final |
|---|---|---|
| Names of 49,990 bytes, one after the other, one source | after 2,360: 253 MB held; at 2,950: 456 `OutOfMemoryError`, 277 MB held for good | 400; 29 MB |
| 24,000 names of 768 bytes | not run | 31 to 39 MB held (28 at rest) |
| JSON pool full of short settings | peak 511 MB, no failure | 400; peak 99 MB |
| Large pool full of small objects | see above: the stone ended | 400; peak 184 MB |
| Large pool full of long texts | see above: 500 MB | peak 383 MB |
| Large pool full of long texts in an ID | 2 `OutOfMemoryError`, one body refused for it | peak 227 MB (452 before `lowerId` was changed) |
| **All three pools full at once, five times:** long texts, and texts in an ID | not run | peak 506 and 509 MB, no failure, others at most 0.6 s |

**Left:** the last row has little to spare. Part of it is what new workers keep of their first request (175 to 189 MB were still held 20 s after the last time, 28 at rest): a finding of its own, with its cure tried.
