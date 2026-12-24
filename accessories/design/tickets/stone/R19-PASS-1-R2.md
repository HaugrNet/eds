# R19-PASS-1: review R2 of the design

Reviewer: not the author. Code read at `f589edb0` (the estimate is the same as at `8a71cf5b`). Experiments in a `git archive` copy: the old and the new class side by side in one JVM (JDK 25.0.5.1), and the port in Go 1.26.8, both changed by me from the text of the design.

## Verdict: accepted, with five numbered changes
The chosen change (B, one table for the process) is right, and it is the simplest one. No fault was found in it. The changes concern the vectors, two claims of the text, and the overlaps. No new review round is needed; R3 checks that they are in the text and in the tests.

1. **Name the eight vectors, and choose them so that they reach the table.** The design gives only "40 to 512 letters in random case". The three inputs of test (a) and everything like them **do not depend on the table at all** (finding A). Take parts of eight or more different letters, repeated, in random case: for example `mzkqpwvn` at 40, 100, 200, 300, 400 and 512 symbols, `password` at 300, and `correcthorsebatterystaple` at 512. Add to the proof plan and to criterion 5: "each band of the smaller count (1 to 20, 21 to 64, 65 to 128, 129 to 199, 200 to 256) changes at least one vector when it is moved by 0.01 or by 3 bits (run once, not in the repository)".
2. **Correct requirement 1 and its reason.** (i) "A request which sets a passphrase pays for that anyway" is wrong for a refused one: the estimate comes first, a refusal ends the request before the new derivation, and with an invitation there is no other derivation (`invitationMatches` makes two HMACs). (ii) The derivation is a setting, 100,000 to 5,000,000. At 100,000 it cost 0.12 s here and the worst estimate 0.15 s, so "no input costs more" holds for the default (0.21 s), not for every setting. Write: "at most about one derivation at the default setting, and bounded for each stone by the writes at once (finding C)".
3. **The same in the text for `PLAN.md` and `SECURITY.md`:** "of the derivation at the default iterations", not "of the derivation".
4. **R19-MK-1 is an overlap, not "no overlap".** Its own design says so (line 78: the estimate runs while a swept Member row is held, "This ticket is coded after it"). Two designs which say the opposite must not both stand. The order (R19-PASS-1 first) is right and stays.
5. **Name R19-PASS-2 as an overlap.** It changes `addShiftedRepeats` / `shiftedLength` in the same class, the same Go file and the same vectors, and it changes estimates, which would break criteria 4 and 5. It comes after this ticket.

## Findings with evidence

**A. The vectors (change 1; run).** I moved bands of the table by 0.01 and by 3 bits and looked for a change of the final estimate of 0.0001 or more, the tolerance of both suites.

| Repeated part, random case | 40 | 100 | 200 | 300 | 400 | 512 |
|---|---|---|---|---|---|---|
| `a`; `rt`; `-df` | none | none | none | none | none | none |
| `qwer` | 1+ | 1+ | 1+, 21+ | 1+, 21+ | 21+ | 1+, 21+ |
| `mzkqpwvn` | 1+ | 21+ | 21+ | 21+, 65+ | 65+ | 129+ |
| `correcthorsebatterystaple` | 1+ | 1+, 21+ | 1+, 65+ | 1+ to 129+ | 1+, 129+ | 1+, 200+ |

(The numbers are the first count of each band the estimate depends on.) With three or fewer different letters all of them are left out as separators, and that estimate wins. So `a` × 512 in random case is 18.70 bits whatever the table holds. This is no fault of the table, but vectors made from the slow inputs would be green with a wrong one.

**B. The table is a pure function of its two numbers, and no index leaves it (read, and run).**
- `variation` reads `varied`, `original[from]` and `folded[from]` for the first two branches, and only `length` and the count for the third. The third is reached only with 1 <= count < length, so the smaller count is between 1 and `length / 2`, and the length is at least 2. Lengths 0 and 1 never reach it. At 512 the largest index is 256, which exists.
- Every view is made from the first one, which `rate` cuts to 512: `without`, `stream` and `saidOnce` only drop symbols, and `ofPlaces` has at most `all.size()` places. `fold` maps one code point to one, so folding never lengthens a view. Surrogates are no UTF-8, so such input is binary; there `folded` is a copy of `original`, every count is 0, and the table is not asked.
- All callers pass a part inside the view (`len` comes from a match which ends at the end of the view).

**C. The worst case (run, CPU time of the thread).** My search: 4,000 built inputs (blocks, periods, words, separators at either end, letters which are on no keyboard) and hill climbing from three seeds (350 steps each). Worst: **0.15 s** (`2` or a Hangul or Cyrillic block, with separators; 0.13 s for the design's own kind). No class worse than the design's was found.
- *The cubic loop:* its cost is the sum of the matched lengths over pairs of places. One shift of a key can not chain (a chain needs keys which go on rising, and a row is at most 12 long), so two blocks of half the length are the worst: about n³/24, 5.6 million steps for each of three keyboards at n = 512. That agrees with the design's 6 million. **Acceptable**, as n is capped. The missing guard of R19-PASS-2 (`-1` matches after a run of `1`) gives the same order: 0.11 s.
- *A context of 75 letters `a`* (the worst account name), twice: 41 ms.
- *At once:* 16 estimates of a worst input on 16 processors: 0.27 s wall, 0.22 s CPU at most each.
- *The bound for the stone (read):* the estimate runs after `enterWrite`, so a Member has at most 4 at once and the stone at most 24 with the default pool of 30. A holder of an invitation holds the row lock too, so theirs run one after the other: one core at most. The claim and the MasterKey request are not counted, but need the claim code, the MasterKey or the recovery code of the Stone Administrator. A hostile Member can still keep up to 4 cores busy without pause, as with any write; what the change removes is that one request holds a core, a connection and a row for up to 21 s.

**D. Bit equality (run).**
- All 65,536 values of my table equal the old formula, bit by bit, in Java and in Go. 20,000 inputs, each rated both ways: old and new class identical.
- The table has the same bits when it is made by the interpreter only, by C1 only, without tiered compilation and with `-Xcomp`. That closes the design's assumption about interpreted and compiled code, for this platform.
- `Math.log` differs from `StrictMath.log` in 60 of the 65,536 values, so platforms may differ in the last bit. That is so today; the class must keep `Math.log`, as the design does.
- Go for arm64 (compiled, not run): fused multiply-add is used in one expression only, the price of a keyboard walk (`strength.go:581`), the same with and without the change. The sum of binomials is not fused: each term ends in a division.
- So nothing is less portable than today. One table in place of many calls makes a stone, if anything, more uniform. The vectors compare to 0.0001, which hides a last bit in either language.

**E. One table for the process (run and read).** 25 to 27 ms to make it in Java, 95 ms by the interpreter alone; the first load of the class (blocklist, Unicode data, table) is 85 to 120 ms. It is made in the class initializer, which the JVM does once and under its own lock; it reads no other static field, so the order of the fields does not matter, and it can not throw. After that it is only read. `AbstractManager` holds a verifier in a static field, so it is made with the first manager, not with the first passphrase. No native image is built. In Go `sync.OnceValue` is safe, and only `tolk init` asks for it.

**F. The tests.**
- (a) fails on the unchanged code for the right reason: 5.9, 12.4 and 21.1 s for the first call of each input (run), all from the loop.
- *Stability (run):* cold JVM 0.13 to 0.16 s for a call; with the JaCoCo agent 0.08 to 0.12 s; interpreter only 1.05 s; **eight JVMs with JaCoCo on two processors at the lowest priority: 1.1 to 1.4 s.** So 2 s holds even there, but "more than tenfold" is true of a free machine only. Sound as it is. *Advice, not a condition:* bound the CPU time of the thread instead (`ThreadMXBean`), which a busy machine does not move.
- `assertTimeout` and not the preemptive form: right, for the reason given.
- (c) "written by the unchanged code" can be checked: add the first four columns, run the update on the base commit, and the diff must show eight new lines and nothing else. The update rewrites the whole file and asserts nothing, so the run after it, without the property, is the test. The old lines stay byte for byte if the estimate is unchanged.

**G. Is there something simpler?** No. A table for each view (the row) costs more and gains nothing. A cache for each pair needs a lock. A smaller cap changes estimates. D (the two loops which are left) is rightly left out.

**H. Acceptance criteria.** 1 to 4 and 6 to 8 can be checked as written and cover the requirement. 5 is approved with change 1, 8 with change 3. A search finds "60 ms" for the estimate only in `PLAN.md` (line 1206). The price of the differing symbols, as the design words it for `PLAN.md`, is what the code does. Rune has no estimate of its own and is not affected; no other client is.

## Overlap
- **R20-HTTP-2: no overlap, both may run at once.** It changes `Authentication.validate` and Javadoc of `LoginDelay` (its design, and the changed files in its worktree). `validate` neither calls the estimate nor is called by it. The one value which could join them is the account name, which the estimate takes as context: it comes from the database, from the new name of the request (a bound of its own), or at a claim from the `accountName` of the request, and `claimStone` checks that itself (`isValidAccountName`) before `newAccount`. So the estimate gets the same values with and without that change. No table, lock, setting or test class is shared. Both edit `PLAN.md` and `SECURITY.md`, in other sections (lines 352 and 4002 against 1206; 232 against 138). What they share is that some requests run the one and later the other, through methods neither changes. **It becomes an overlap** if either takes in R20-CRYPTO-1, or touches `verifyRequest`, `claimStone` or the claim. Its R2 came to the same answer.
- **R19-MK-1:** an overlap, comes later (change 4). **R19-PASS-2:** an overlap, comes later (change 5).

## The documents and the prices (point 7): true, and not there already
Read: `PLAN.md` 5., `SECURITY.md` "The floor" to "The blocklist as built", `TOLK.md`; searched: all design documents for pool, log2, leetspeak and the constants. The documents name every pattern, and give four prices: a dense letter (10 bits), a byte of a machine (8 bits), a word (log2 of the number of terms) and a symbol of binary data. The rest is only in the code. R10-DOC-1 says that nobody has tried to rebuild the stone, and R9-DOC-2 that the documents were not compared line by line; neither names this. Row for the coordinator (severity Low: a gap in the documents, nobody gains anything from it, but the documents must suffice to rebuild the stone):

> | R20-DOC-3 | Low | The product documents do not suffice to rebuild the estimate of a passphrase: `PLAN.md` (*5. Passwords and EntropyVerifier*) and `SECURITY.md` ("The floor") name its patterns but not most of their prices. Missing: the pools of a literal (26, 26, 10, 33, 32); the prices of a repeat, a sequence, two sequences taking turns, a keyboard row, a walk and a part repeated a key to the side, with their shortest lengths; one bit each for leetspeak and for a word read backwards, and the table of leetspeak; the rows and the keyboards themselves; the price of the places of the separators (4 bits, a distance of at most 16) and which symbols count as the most regular; the choice of the number of streams; the share of different values (0.7) below which the bytes of a machine lose their 8 bits. They are only in the Javadoc and the code of `EntropyVerifier` and in Tolk's port; the vectors show a difference but do not say the rule. Read, not run. Found in the design of R19-PASS-1, confirmed by its review. | A table of the patterns in `PLAN.md` 5.: shortest length, price, constants; or name the two data files, the lists in the class and the vectors as part of the specification. After R19-PASS-1 and R19-PASS-2. Part of R10-DOC-1. | |

## What was run, what was only read
**Run:** the comparisons of D (Java and Go), the times of C, E and F, the sensitivity of the vectors (A), Tolk's existing vector test with the change (green), four worst inputs in Go (0.05 to 0.18 s), and the derivation with PBKDF2-HMAC-SHA512 at 100,000 (0.12 s) and 210,000 iterations (0.21 s). All with `nice -n 19` except the runs of the table under other compilers; other work ran beside it.
**Only read:** the callers, the locks, the count of the writes, the documents, both other designs. **Not run:** Maven and the Java test classes with the change, a stone, a database, Sonar, the full suite, another processor architecture (arm64 was compiled only). The design's four faults, its 363,000 inputs and its table of times "today" were not repeated, but for the three inputs of (a).
