# R19-DATA-5 and R19-FEAT-7: figures and ratings (level L1)

Measured 2026-12-26 to 2026-12-28 on trial stones of our own: PostgreSQL 18 in a container, one stone at a time, plain HTTP on the
same host, pool of 30, inline limit of 10 MiB. "Held" is the most heap after a collection of garbage. Three stones were used:
`7d60c3b2a` (before the places for large content), `ef5b01498` (R18-HTTP-1, ticket 2, not final) and `f06c807f6` (ticket 2, final).

| Row | Rating | Why | Accept as a documented limit? |
|---|---|---|---|
| R19-DATA-5, the fetches | was Medium, cured by the places for large content | One Member with READ could end the stone at 512 MB; with the places it held in every run. | Not needed |
| R19-DATA-5, the copies (what is left) | Low | At 512 MB up to 7 copies failed and the stone recovered each time; at 1 GB nothing failed. | Yes, with "at least 1 GB for several Members", which RUNNING.md says already |
| R19-FEAT-7 | Low | Connections are closed with 1013, all were back after 1.0 to 1.1 s, and by reading Rune reads its list again: nothing is lost. | Yes |
| R21-FEAT-3 (found here) | Medium | An entry with 5,000 others about it can't be removed at once, and each try costs up to 60 s. | No, the cure is small |

## Fetches of 10 MiB (`POST /data/fetchData`)

Before, `7d60c3b2a`, one Member with READ. One load holds about 44 MB.

| Heap | At once (runs) | Whole | Result |
|---|---|---|---|
| 512 MB | 10 (1) | 10 | 511 MB held, no error |
| 512 MB | 20 and 30 (2 each) | 9 to 10 | `OutOfMemoryError` in all 4, recovered |
| 512 MB | 60 (2) | 9, 10 | error in both; in one the accepting thread died and nothing was answered any more |
| 512 MB | 200 (2) | 4, 10 | error in both; in one the API port refused connections while liveness said 200 |
| 1 GB | 30 (1) | 30 | 990 MB held |
| 1 GB | 60 and 200 (2 each) | 20 to 37 | error in all 4, recovered |

After, `f06c807f6`, 512 MB. No `OutOfMemoryError`, nothing failed, the accepting thread alive in every run.

| Clients | Whole / busy | Held | Direct buffers, most sampled | Slowest login / version |
|---|---|---|---|---|
| 1 Member, 20 at once (2 runs) | 1 / 19 each | 163, 161 MB | 8 MB | 0.62 / 0.02 s |
| 1 Member, 60 (2 runs) | 1 / 59 each | 208, 182 MB | 8 MB | 0.85 / 0.21 s |
| 1 Member, 200 (2 runs) | 1 / 199 each | 202, 201 MB | 9 MB | 1.83 / 0.52 s |
| 1 Member, 60, half don't read (1 run) | 0 / 59, one held unread for 40 s | 186 MB | 8 MB | 0.56 / 0.03 s |
| 4 Members with 20 each, all read, 60 s (1 run) | 588 / 4471 | 389 MB | 84 MB | 1.29 / 0.05 s |
| 4 Members with 20 each, half don't read, 120 s (1 run) | 5 / 9119, 9 held unread for 40 s | 348 MB | 21 MB | 1.47 / 0.12 s |

- `ef5b01498` gave the same picture in 8 runs with one Member: at most 219 MB held.
- **Turns:** with everybody reading the 4 Members got 146, 146, 157 and 139 answers, none waited longer than 2.7 s. With half not
  reading the readers got 0, 1, 0 and 4 in 123 s.
- **A place has a time (`StreamLimit.overtime`), confirmed from outside in one run:** 3 Members with one client each which read nothing
  and stayed. A fourth Member asked every second: busy until 222 s (expected: about 220 s), then a whole answer in 0.5 s, and the
  second one 0.9 s later. At 222 s the stone had closed the connection of the oldest stalled client on its side (FIN-WAIT-1); those of
  the other two were still established when the run ended at 240 s.
- **Direct buffers:** the bytes of the one unread answer were not seen there, and it was not looked where they lie.
- **Memory beside the heap:** the process held up to 1,159 MB with a heap of 512 MB (4 Members, all reading; memory tracking of the JVM on).

## Copies and moves of 10 MiB, `7d60c3b2a`

One copy holds about 18 MB, one move about 20 MB. A Member has 4 at once, the stone 24; the others are answered 503.

| Heap | Load, 15 s | Failed | `OutOfMemoryError` | Held | Slowest login |
|---|---|---|---|---|---|
| 512 MB | 24 at once by 6 Members (2 runs) | 1, 2 | 0, 1 | 511 MB | 2.1 s |
| 512 MB | the same and 6 inline uploads (2 runs) | 7, 4 | 2, 3 | 511 MB | 9.8 s |
| 1 GB | 24 at once (2 runs) | 0 | 0 | 939, 779 MB | 1.4 s |
| 1 GB | the same and 6 inline uploads (2 runs) | 0 | 0 | 981, 965 MB | 1.9 s |

The stone recovered each time. Calculated only: at an inline limit of 64 MiB 118 MB for a copy, 2.8 GB for 24.

**Smallest cure (by reading, not tried):** copies above about 1 MiB take the existing streamed way, by a threshold of their own: two
places in `ProcessDataManager`, one in `RotationManager`. Its price: a streamed copy counts two write slots, so a Member has 2 at once.

## REMOVED frames, `ef5b01498`, 512 MB, clients which read as Rune does, one run each

| Act | Joined | Answer | Closed with 1013 | Frames before the close |
|---|---|---|---|---|
| Prune of 5,000 | 1 | 2.1 s | 1 of 1 | 382 |
| Prune of 10,000 | 1 | 5.2 s | 1 of 1 | 660 |
| Prune of 10,000 | 10 | 5.0 s | 10 of 10 | 992 to 1,360 |
| Prune of 10,000 | 100 | 9.1 s | 10 of 100 | 5,368 to 5,980 |
| Ticket with 300 links | 1 | 0.5 s | none | |
| Ticket with 3,000 links, link of 10 Mbit/s | 1 | 39.4 s | none | |
| Ticket with 5,000 links | 1, 10, 100, and 1 at 10 Mbit/s | 503 after 60 s | nothing removed | |
| Ticket with 10,000 links | 1, 10, 100, and 1 at 10 Mbit/s | 503 after 60 s | nothing removed | |

No `OutOfMemoryError`, 152 MB held at most. `7d60c3b2a` behaved the same way for the prunes. So the senders do not keep up: past 4,096 frames a
connection is closed even if its client reads. In honest use a Member adds at most about 720 track points a day (by the declaration), so a
prune gets there only after a long pause or with many Members.

**Smallest cure (by reading, not designed):** past a count, one frame "list again" for the whole act instead of one for each entry. It changes
the contract of the socket, and Rune and Tolk have to know it; a guess is 40 to 60 lines in the stone.

**The 60 s of the trees** are not the frames: `FeatureManager.refuseClosedBelow` asks once for each entry, and Hibernate checks all loaded
entries before each query. Cure: level by level with `findEntriesAboutAny`, about 10 to 15 lines, not tried. After it, trees reach the
4,096 frames as prunes do.

## The budget of unsent characters (`UnsentBudget`), 512 MB: not measured

- The only figure is from a first trial on `7d60c3b2a`: one Member with two connections which read nothing held 62.8 of 134.2 million characters,
  with 94.9 MB of living objects. Two and four Members, the full budget and characters outside Latin-1 have no figures.
- The 12 runs on `f06c807f6` are void: the stone had closed the connections before anything was sent to them.
- **Why:** the trace shows a close with 1013, "The stone lost contact with the other stones", within 4 s after joining, on `7d60c3b2a` as well.
  By reading: the stone says hello to the other stones before the MasterKey is loaded, which fails; the first tick (`Peers.tick`) says it
  again and closes all connections made until then. So a client which connects in the first seconds after a start is closed once.
  The clients of the frame runs, which joined later after a start, were not closed so.
- To measure it, the script has to wait for the first tick after each start before it connects.

## Faults of the runs

- The first repeat of 60 fetches with half not reading gave the place to a reader; it was repeated with those which don't read asking first.
- The first copies lost sources to the moves, and the first frames ran on `7d60c3b2a`; both were repeated.

## Not checked

TLS and a proxy in front, H2, other inline limits than 10 MiB, more than one stone on a database, fetches by several Members at 1 GB, copies
on `f06c807f6`, what other writers of the room get while a removal runs for 60 s, and what a real browser does after 1013 (by reading only).
