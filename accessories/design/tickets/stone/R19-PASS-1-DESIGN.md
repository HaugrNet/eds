# R19-PASS-1: the estimate of a passphrase takes many seconds for a chosen input (L1 and L2)

Code read and run at `8a71cf5b`, in a `git archive` copy (JDK 25.0.5.1, Go 1.26.8, 16 processors, `nice -n 19`, other work beside it). Times of Java are CPU time of the thread; those of Go are clock time. "What was run" is at the end.

## The fault, checked
The row is right about the cause and too low about the cost. All inputs have 512 symbols in random case.

| Input | Stone today | Stone after | Tolk today | Tolk after |
|---|---|---|---|---|
| `a` | 7.2 s | 37 ms | 7.4 s | 50 ms |
| `r`, `t` in turn | 11.3 s | 44 ms | 11.7 s | 115 ms |
| `d`, `f` in turn (keys which touch) | 11.3 s | 45 ms | | |
| **`d`, `f` in turn, and three separators which occur twice** (`-_-_..`) | **20.8 s** | 70 ms | 21.2 s | 157 ms |
| `r`, `t` in random order | 0.34 s | 12 ms | | |
| 512 random letters | 15 ms | 14 ms | | |

- The row has 11 to 15 s and also 0.35 s for `r` and `t`: both are right. In turn, every part repeats; in random order, only short parts do.
- Separators double the cost: the secret is rated again without them, and three rare ones leave nearly the whole of it each time.
- `PLAN.md` says "the worst input of 512 symbols takes about 60 ms". That is wrong today.

**Cause.** `View.variation(from, length)` is asked for every length at every position, by up to seven patterns, and each call adds up to 256 binomials, each a loop of up to 256 steps. That is up to n⁴ steps for one view, and a secret is rated in up to 16 views. The result depends on **two numbers only**: the length, and how many symbols differ from their plain form (or do not, if those are fewer).

**Who reaches it (read).** Whoever sets a passphrase: a Member (new account, change, new keys), the holder of an invitation or of a recovery code, the claimer of a new stone; and the MasterKey source, when it is text. A refused passphrase leaves the invitation as it was, so its holder can ask again.

## Requirement
1. **The estimate costs at most about one derivation of a passphrase at the default setting** (210,000 iterations: 0.21 to 0.33 s here) **for every input which was tried, and it is bounded for each stone by the writes at once** (R2, finding C: at most 4 for a Member and 24 with the default pool). *Measured worst after the change: 0.10 to 0.15 s.* Two limits of this: the number of iterations is a setting (100,000 to 5,000,000), and at 100,000 a derivation (0.12 s) costs a little less than the worst estimate; and a request whose passphrase is refused ends before the derivation, so the estimate is then what it costs. **The bound of the tests is 2 s for each input, of the CPU time of the thread in Java, which a busy machine does not move, and of clock time in Go:** more than ten times the worst found, so a busy machine does not fail it, and a third or less of what the unchanged code needs. It is the bound of the two neighbouring tests as well.
2. Every estimate is the same double as today, and every verdict is the same.
3. The stone and Tolk still rate alike.
4. Nothing of a secret is kept by what is added.

*Tolerated:* 537 KB of memory for each stone, and about 25 to 35 ms once.

## Options
- **A. Accept and document.** Rejected: 20 s of a core for one small request.
- **B. One table for the process, by length and number (chosen, the simplest).** All 65,536 values are computed once, by the same steps in the same order. It holds no secret, needs no lock and no clearing. New surface: one constant. Undone by reverting the commit.
- **C. A table for each view (the row).** Rejected. The values do not depend on the view, so each view would compute the same again: a full table takes 22 ms, and an estimate has five or six views of nearly full size, so over 0.1 s more for each request. Each table has 0.5 MB, for each request at the same time. It gains nothing over B.
- **D. B, and the two loops which are left** (a table of log2 of the lengths; the repeats a key to the side in quadratic time). Tried: the worst falls from about 0.15 to 0.04 s, with the same estimates on the 60 inputs tried. Rejected: about 25 lines more in each language, for a requirement which B meets.
- **E. A lower cap than 512, or a faster formula (`lgamma`).** Rejected: both change estimates.

## The change
**Java, `EntropyVerifier`** (about +28, -16 lines)
1. `private static final double[][] VARIATION_BITS = buildVariationBits();`
2. `buildVariationBits()`: for each length from 0 to `MAX_ANALYZED_SYMBOLS` an array of `length / 2 + 1` places; `variants` starts at 0.0, and for k = 1, 2, … `variants += binomial(length, k)` and `bits[length][k] = log2(variants)`. Place 0 is never read (a count of 0 is answered before).
3. `binomial` moves, unchanged, from `View` to the outer class.
4. In `variation`, the loop becomes `bits = VARIATION_BITS[length][Math.min(count, length - count)]`. The other two branches stay.

**Go, `internal/strength/strength.go`** (about +18, -5 lines): the same as `var mixedBits = sync.OnceValue(func() [][]float64 { … })`, with `maxAnalysed`. It is made when it is first asked for, not at the start, as Tolk is started for every command and only `tolk init` needs it.

**No index can be out of range:** a view has at most 512 symbols, as all of them are made from the first one, which is cut; the smaller of the two counts is at most half of the length.

## Equality
- **By construction:** today's sum for k + 1 is today's sum for k and one more term, so a running sum has the same bits. `variation` is the only thing which changes, and what it can be asked for is finite.
- **Every one of the 65,536 values was compared with the old formula, bit by bit: no difference**, in Java and in Go. This alone settles it on this platform.
- **Whole results, old against new class in one JVM:** 363,000 random and hostile inputs (307,793 of up to 40 bytes or symbols, 49,118 of up to 130, 6,081 of up to 700; mixed case, look-alikes, leetspeak, dense scripts, separators, binary; with and without context), each as a passphrase and as a MasterKey source: bits and violations identical.
- *Assumed:* on another platform `Math.log` gives the same value for the same argument whether the code is interpreted or compiled. The code of today rests on that too.

## What is left after the change
Two loops stay above the rest. A search over about 1,000 built inputs (blocks of keys, periods, separators at either end, three seeds) found nothing much worse; it gave up to 0.18 s with three searches at once.

| Loop | Order | Worst input | Time after |
|---|---|---|---|
| `addShiftedRepeats` | **cubic**, small constant (at most about 6 million steps for each keyboard) | 253 `d`, 253 `f`, separators | **0.10 to 0.15 s, the worst of all** |
| `relax` with log2 of the length, in repeats, sequences, walks | quadratic | `d`, `f` in turn, separators | 0.07 to 0.09 s |
| `longestRepeats` | quadratic | any | inside every figure above |
| Keyboard rows | linear (a row is short) | rows in mixed case | 28 ms |
| Words and leetspeak | linear times the longest word | `password`, `p4ssw0rd` in random case; 75 `a` as the account name | 26 ms; 45 ms |
| Binary data | quadratic, no `variation` cost | 0xFF and three separators | 68 ms; as a source 23 ms |
| `binomial` | only while the table is made | | once |

A text of 60,000 letters costs 48 ms: the cap holds.

**Memory:** the table has 536,600 bytes, once for each process, however many requests there are. One estimate allocates up to 6.8 MB of short-lived arrays, and holds little of it at a time. The change adds nothing to that.

## The estimate in `processInvitation`, under the lock of the account
It matters no longer. The same transaction derives the new passphrase under the same lock (`rekeyAndSetPassphrase`), which takes 0.33 s here; the estimate adds 0.15 s at the very worst, and a few ms for a passphrase of ordinary length. The row held is that of an account nobody can use yet. Moving it would touch the order of the answers (weak passphrase, used token, expired invitation) and the write slot, and would leave the longer derivation where it is. **Not part of this change.**

The claim (`claimStone`) and the first setup (`newMasterKey`) also rate under a lock, with a derivation after it; the same holds.

## The path
- **Changed:** `EntropyVerifier.variation` and its table; in Tolk `strength.variation`.
- **Callers inside:** `addRepeats`, `addSequences`, `addInterleavedSequences`, `addKeyboardPatterns`, `addKeyboardWalks`, `addShiftedRepeats`, `addWords`.
- **Callers outside:** `AbstractManager.verifyPassphrase` (from `newAccount`, `recoverAccount`, and `ProcessMemberManager.updateMember`, `rekeyMember`, `processInvitation`) and `verifyEntropy` (from `MasterKeyManager.checkNext`, `readClaimersSource`, `newMasterKey`). In Tolk: `strength.Check` in `tolk init`.
- **Callees:** `binomial`, `log2`.
- **Locks, tables, settings, contract, schema, answers, Rune:** none changed. H2, PostgreSQL and several stones make no difference. **State:** one constant, never written after the class is loaded.
- **Documents:** `PLAN.md` *5. Passwords and EntropyVerifier*, `SECURITY.md` "The floor".

**Other lanes:**
- **R19-MK-1: an overlap, it is coded after this ticket.** Its own design says so: the estimate runs while the row of a Member which its job sweeps is held. In the code the two do not meet: it changes `WantedRow`, two holds of `CommonDao`, `MasterKeyRotationManager`, `MasterKeyRotationJob`, and Javadoc in `AbstractManager`. None of them calls the estimate (`MasterKeyRotationManager` searched), and the estimate calls none of them. The estimate is not in a lock order; a shorter one only ends the hold of an invitation's row earlier, which its job tolerates either way. This ticket does not edit `AbstractManager`. Both edit `PLAN.md` and `SECURITY.md`, in other sections.
- **R19-PASS-2: an overlap, it comes after this ticket.** It changes `addShiftedRepeats` and `shiftedLength` in the same class, the same Go file and the same vectors, and it changes estimates, which would break criteria 4 and 5 here.
- **R20-HTTP-2: no overlap as its row stands.** It bounds `accountName` in `Authentication.validate`, which neither calls the estimate nor is called by it. The names which reach the estimate as context are the stored name and the new name, which have their own bound. `LoginDelay` is not on this path. **It becomes an overlap if its design changes `MasterKeyManager.checkNext`, `newMasterKey`, `readClaimersSource` or the recovery there, or takes in R20-CRYPTO-1**, as the `newCredential` of a MasterKey request goes to `recoverAccount` and so to the estimate. Its design was not there to be read when this was written: the coordinator compares it before both are coded.

## Siblings
- Tolk's port: the same fault, closed by the same change.
- No other code in the main sources of the stone uses `binomial` or a sum of this kind (searched for `Math.log`). The order of the other loops is in the table above.
- **Found on the way, not part of this ticket (a row for the coordinator):** the product documents name every pattern of the estimate but not every price, so the estimate can not be rebuilt from them to the same bits. The class text and the 100 or so vectors carry it. This ticket writes down the one price it touches.

## Proof plan
- **(a) `EntropyVerifierTest.testTheLongestTextInRandomCaseIsFast`** (new; three inputs: `a`, `rt`, `df` with `-_-_..`, each cut to `MAX_ANALYZED_SYMBOLS`; the case from the existing seeded `randomBytes`, so no new suppression): as a passphrase and as a MasterKey source, each within 2 s of CPU time of the thread (`ThreadMXBean`, advice of R2). No preemptive timeout, as the loop can not be interrupted and would go on beside the next tests. *Run:* on the unchanged code it fails, after 9.3, 11.7 and 21.6 s for the first call alone; with the change it takes 0.2 to 0.4 s for both calls.
- **(b) `TestTheLongestTextInRandomCaseIsFast`** in Tolk, the same bound. *Run:* 11.7, 21.2 and 21.2 s before; the whole package takes 0.8 s after.
- **(c) Eight new lines in `entropy-vectors.txt`**, parts of eight or more different letters, repeated and in random case: `mzkqpwvn` at 40, 100, 200, 300, 400 and 512 symbols, `password` at 300 and `correcthorsebatterystaple` at 512. (The inputs of (a) do not depend on the table: with three or fewer different letters all of them are left out as separators, and that estimate wins.) Each band of the smaller count (1 to 20, 21 to 64, 65 to 128, 129 to 199, 200 to 256) changes at least one vector when it is moved by 0.01 or by 3 bits (run once, not in the repository). Their bits are **written by the unchanged code** (`-Deds.vectors.update=true`) and then not touched. Both test suites check them. They guard the values: a table which is wrong for more than 20 differing symbols passes all of today's vectors and `EntropyVerifierTest`, and fails with the new lines (run). Wrong starts, a wrong sum and a wrong place are caught by today's vectors already (run, four faults).
- **(d) Once, by the implementer and by R4, not in the repository:** all 65,536 values against the old formula, and old against new class on random inputs, as above.

*Not flaky:* all inputs are fixed, and the margin is more than tenfold. *Can not be tested:* that no input is worse than those found.

## Acceptance criteria
1. The three inputs of (a) are rated within 2 s each, as a passphrase and as a MasterKey source; the test fails on the unchanged code (a).
2. The same in Tolk (b).
3. All 65,536 values of the table are bit for bit those of the old formula, in Java and in Go (d).
4. Old and new class give the same bits and violations for at least 100,000 random inputs of up to 130 symbols and 1,000 of up to 700, both ways of rating (d).
5. The old lines of `entropy-vectors.txt` are unchanged; the new ones were written by the unchanged code, and both suites pass on them (c, `git diff`). Each band of the smaller count (1 to 20, 21 to 64, 65 to 128, 129 to 199, 200 to 256) changes at least one vector when it is moved by 0.01 or by 3 bits (run once, not in the repository).
6. The table is made once for each process, holds nothing of a secret, and in Tolk only when it is first asked for (read).
7. No caller of the estimate, no answer, setting, contract or schema is changed (`git diff`).
8. The documents below say it, and no document gives 60 ms any more (search).

## Documents which must say this
- `PLAN.md`, *5. Passwords and EntropyVerifier*: in place of "the worst input of 512 symbols takes about 60 ms": the worst input found takes about 0.15 s, less than the derivation of a passphrase at the default iterations; the price of the symbols of a part which differ from their plain form (0 if none does; 1 bit if all do, or only the first; else log2 of the sum of C(length, k) for k from 1 to the number of those which differ, or of the others, if fewer); it is read from one table for the process, summed from k = 1 upwards.
- `SECURITY.md`, "The floor", at the 512 symbols: the cap and that table keep the cost of the estimate below that of the derivation at the default iterations for every input which was tried, so a chosen passphrase does not hold a core for seconds.
- The Javadoc of `variation` and of the table; the comments of the Go port. `TOLK.md` and `RUNNING.md`: nothing.

## Size
2 production files, about 46 lines added and 21 removed; 2 test classes, about 45 lines; 10 lines of vectors; 2 documents, about 8 lines.

## What was run, and what was only read
**Run:** all times and comparisons above; the change as described, in the copy, with `EntropyVerifierTest`, `EntropyVectorsTest` and `NoEarlyReturnTest` (216 tests, green) by `mvn -o test`; the Go packages `internal/strength` and `internal/commands` (green); tests (a) and (b) on the unchanged code (red). **Only read:** the callers, the locks and the reach over HTTP; the four writes of a Member are taken from the row. **Not run:** a stone, a database, the full suite, Sonar, another platform.

## Questions for the owner
None.
