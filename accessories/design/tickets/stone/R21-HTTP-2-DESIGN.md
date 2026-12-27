# R21-HTTP-2: a worker keeps its first request and answer (design, L2)

2026-12-26. Medium. On the branch of R18-HTTP-5, reviewed and gated with it, before ticket 2 of R18-HTTP-1. It belongs to this branch: "No part of the pool is lost" (`SECURITY.md`) holds only with it. Where a body is given back by the `Cleaner` (its request ended without the callback), a worker which was made for this very request would keep it, and the `Cleaner` would never see it as free; the third case of `EdsLeftBodyTest` is about that.

**The issue.** After 30 pages of 16 MiB were sent and read, a stone still held 567 to 694 MB (1 and 1.5 GB heap, 28 at rest).

**The holder** (Flight Recorder with paths to the roots, after a full collection): a variable on the stack of `executor-thread-N` > `EnhancedQueueExecutor$Task` > `QuarkusResteasyReactiveRequestContext.result` > `EntryResponse` > the contents. `ThreadBody.run` of JBoss Threads (3.9.2, the same in 3.12.0) runs the first task of a new thread and then its loop in one method, so its variable `initial` keeps this task until the thread ends, 30 s after its last work. Quarkus makes one thread at the start and the others when they are needed, each with a task. What a thread does later is not kept.

**The cure.** All threads are made at the start, without a task, and none ends: `quarkus.thread-pool.max-threads=200`, and `core-threads=${quarkus.thread-pool.max-threads}`. No code. 200 is what Quarkus takes by itself up to 25 processors (8 for each above); the places of the streams and of the waiting requests are chosen for it.

Not taken: a shorter keep-alive (it only shortens the time); a filter which empties the context at the end (it would have to know the inside of RESTEasy, for each field); an own executor.

## Figures (each trial once, a stone of its own, PostgreSQL 18)

| | Without | With |
|---|---|---|
| 1 GB, 30 pages at once, held after a full collection | 567 MB | 40 MB |
| 1 GB, three bursts of 30 pages: answered 500 for lack of memory | 2, 27 and 22 | none |
| the same, held 20 s after each | 618 MB | 41 to 42 MB |
| 1 GB, 12 rounds of 7 pages, 40 small requests beside them | 231 to 233 MB, from round 3 on | 40 to 41 MB |
| 512 MB, no account, JSON pool full of short settings, held 20 s later (before R18-HTTP-5) | 251 MB | 32 MB |
| 512 MB, no account, all pools full five times (after R18-HTTP-5), held 20 s later | 175 to 189 MB | 45 to 47 MB; at most 507 MB while they are full, no failure, others answered within 0.12 s |

It did not add up over time in any trial: 60 pages one after the other held 30 MB, 15 waves of large bodies without an account 36 MB. The bound by calculation is one request and answer for each of 200 threads, which is more than the heap. So: Medium, one flood leaves up to half of the heap taken, which makes the next one fail.

**What it costs** (512 MB, three starts each, in turn): 

| | Without | With |
|---|---|---|
| Until it answers | 7.7, 9.2 and 10.2 s | 6.7, 10.2 and 10.2 s |
| Memory of the process, 10 s later | 376, 386 and 379 MB | 384, 396 and 396 MB |
| The same after a full collection | 299, 387 and 375 MB | 385, 397 and 396 MB |
| Threads | 68 | 265 |

The time of the start does not show it; about 10 to 20 MB of the process do.

**What an operator can break** (tried): 

| Set | Workers after the start |
|---|---|
| `max-threads` alone to 60 or 300 | 60, 300: right |
| `QUARKUS_THREAD_POOL_MAX_THREADS=70`, or 80 in a file beside the jar | 70, 80: right |
| `core-threads` to 100 beside `max-threads` 60 | 60: right |
| **`core-threads` to 1** | **3: the others are made for requests, the fault is back** |

 The stone does not check it; `RUNNING.md` says it at the setting.

## Acceptance criteria

1. A stone which has just started has 200 workers. *Red without the settings: 2.*
2. 40 requests at once, each with a worker of its own: after their answers nothing holds an answer or a body (weak references, a full collection). *Red: 76 of 80 held.*
3. The number made at the start follows the maximum (the file of the settings). *Red.*
4. By hand: the figures above on the final jar; the cost of the start.

**Limit.** A thread which ends by an error of the pool itself would be replaced by one with a first task. Not seen.

**Undo:** the two settings.
