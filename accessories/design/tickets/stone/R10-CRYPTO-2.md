# R10-CRYPTO-2: the chunk nonce and `(int) index` (L1 and L2)

Status: design note for L1 and L2 (DOD-LEVELS.md), written 2026-12-14 before any code. Nothing was changed in the tree.
Nothing was run when the note was written (the load test held the machine); the independent review has since run the nonce and header
experiments, see "Review R2" at the end; "What was not verified" records what was open before.

```
Ticket:     R10-CRYPTO-2   Scope: stone (jce.DataFormat), tests, one document line   Relevance: Info; on the evidence below, not a defect
Budget:     1 h working time, no load test (no change to limits, streams, HTTP or transactions)
Acceptance: the stone refuses what no writer can produce and accepts what the format says; the text which says "at most 2^32 - 1 chunks" stays true.
```

## L1: requirement

**The claim of the row.** `DataFormat.chunkNonce` does `buffer.putInt((int) index)` on a `long` index, "the reader accepts up
to 2^32-1 chunks", so the cast is unsafe; the recorded fix is to refuse `chunks > 0x7FFFFFFF` in the reader.

**What the code does (read, `eds-core/.../jce/DataFormat.java`).**
- Nonce = `prefix (7) | chunk index (4, big-endian) | last flag (1)`. The index field is four bytes, an unsigned counter.
  `putInt((int) index)` writes the low 32 bits of `index`, big-endian. For `index` in `[2^31, 2^32 - 1]` the `int` is
  negative, and its four bytes are exactly the unsigned big-endian encoding of `index` (`0x80000000` -> `80 00 00 00`;
  `0xFFFFFFFE` -> `FF FF FF FE`). So the cast changes nothing which reaches the nonce: it is correct over the whole range
  the format names, not only to 2^31. The cast loses information only at `index >= 2^32` (the bytes wrap and a nonce would
  repeat), and that range is refused already: `storedChunkCount` throws `CryptoException("The stored data has too many chunks.")`
  when `chunks > 0xFFFFFFFFL`, so the largest index a reader can ever use is `0xFFFFFFFF - 1`.
  The chunk count comes from the stored length (`storedChunkCount`, `DataFormat` ~270-283), not from the header (the header holds the
  version, the chunk size 16..16 MiB, the salt and the prefix), so a hostile header cannot claim a count. A count in
  `[2^31, 2^32 - 1]` needs a real stored value of at least 64 GiB at the smallest chunk size; the highest index in use is `0xFFFFFFFE`.
- The document says the same: PLAN.md Crypto section 4 (line ~1108) "At most 2^32 - 1 chunks", and the Javadoc of `DataFormat`
  "chunk index (4, big-endian)". The existing test `DataFormatTest.testImpossibleStoredLengths` pins both sides on purpose:
  `0xFFFF_FFFFL` chunks is accepted (`plaintextLength` returns `0xFFFF_FFFFL * chunk`) and `0x1_0000_0000L + 1` is refused with
  "The stored data has too many chunks." Its comment reads "More chunks than the 32 bit chunk counter of the nonce can number."
- The independent vector generator (`eds-core/src/test/resources/test-vectors/data-format-v1.py`) builds the nonce with
  `struct.pack(">I", i)`, an unsigned 32 bit field: the same bytes.
- Rune (chambers, `eds-quarkus/src/main/webui/src/e2e/convention.ts`): `chunkNonce(prefix, index: number, last)` is
  `concat(prefix, uint32(index), flag)` and `uint32` is `DataView.setUint32(0, value)`: unsigned, so the same bytes for the
  same index; there is no `int` cast in TypeScript (`setUint32` takes the value modulo 2^32, so it too repeats a nonce only at
  `index >= 2^32`). Rune's count (`convention.ts` ~609) has no 2^32 bound and `DataView.setUint32` wraps at 2^32; this is unreachable without more than
  2^48 bytes (a hostile stone would have to serve them): a comment, not a fix. Rune's reader has no chunk-count bound of its own and does not need one for this (see "Can a real
  object reach it"). The vectors `src/e2e/vectors.json` (chunk size 16) pin the nonce for the first few chunks only, the same
  as the Java properties file: no vector reaches an index of 2^31.
- Other `(int)` casts near it are not the nonce: `encrypt`/`decrypt` of `byte[]` (`(int)(index * chunkSize)`, `(int)(HEADER_BYTES + index * sealedChunk)`)
  work on a `byte[]`, which cannot hold 2^31 bytes, and are used for values, not for content. The streaming paths
  (`DataStreams.EncryptingStream`, `DecryptingStream`, `plan`) keep `long` for offsets and cast only the size of one chunk
  (at most 16 MiB + 16) and `skip` (less than one chunk).

**Can a real object reach 2^31 chunks (so that the row matters in practice)? No.**
- Writers: the stone always writes `DEFAULT_CHUNK_SIZE` = 65536 (`DataStreams` `encrypt`/`encryptingStream` overloads
  without a size; the sized overload is `static` package-visible "only for test vectors"); Rune writes `CHUNK_SIZE` = 65536
  (a `chunkSize` option exists "for the tests"). Tolk writes nothing of its own format (it goes through the stone, and
  through Rune's convention for chambers).
- The ceiling: `eds.stream.max.object.size`, at most `Settings.MAX_OBJECT_SIZE` = 1,048,576,000 bytes, checked in
  `UploadDataManager.perform` before the body is read (known length) and while it is read (unknown length). At 64 KiB that is
  16,000 chunks. Even at the smallest chunk size the reader accepts (16 bytes) it is 65.6 million chunks, 3 percent of 2^31.
  To reach 2^31 chunks of 16 bytes an object would need 32 GiB of plaintext; no writer makes chunks of that size, and the
  upload limit is a thirtieth of that.
- What is left is a stored value changed behind the stone's back (a database row). The attacker model of EDS (the
  administrator sees only ciphertext, and cannot forge) already covers it: every chunk is AES-GCM with the nonce and the
  AAD, so a stored object of a size no writer made fails at its first or its last chunk as damaged content. The
  `chunks > 0xFFFFFFFF` refusal is only the guard which keeps a wrap of the 32 bit counter (a repeated nonce) from being
  computed at all; it is not what protects the content.
- So the "reader accepts up to 2^32-1 chunks" is by design (it is the whole range of the counter), and 2^32-1 is not a
  practical size. Both halves of the row are theoretical.

**Invariants (must hold).** No format change: stored objects written today read as today, and Rune's chamber content
reads as today. A refusal does not name more than it does now. No nonce of an object is ever repeated under one key
(the counter never wraps: it is refused at 2^32 chunks and the key is new for every write).

**Tolerated failures.** None new.

**Why the recorded fix is not the format-neutral change it looks like.** Refusing `chunks > 0x7FFFFFFF` is a rule on
*readers*, and it refuses part of the range the format document and `testImpossibleStoredLengths` accept (indices 2^31 to
2^32 - 2 are valid today). It does not fail the "no writer produces it" test of a harmless refusal for the reason the row
gives (a wrong cast): the cast is right there. It would be a new, smaller limit of the format (2^31 - 1 chunks) which
PLAN.md, the Javadoc, the test and Rune's convention (which has no such limit) do not state: the two readers would then
differ on an object between 2^31 and 2^32 chunks. In practice no such object exists, so the change would be harmless and
pointless; but the reasoning "the cast overflows" is wrong, and a document or a test written on it would claim more than the
code does (pattern list: a text which claims more than the code does).

**Affected parties.**
- The stone: `DataFormat` only. Readers of `chunkNonce`/`storedChunkCount`: download (`DownloadDataManager`,
  `ContentDownload`, `DataStreams.plan`, `DecryptingStream`), thumbnails and `FetchDataManager`/`ContentSizes` (size from the stored
  length via `plaintextLength`), copy/move (`ContentCopier` reads through `DataStreams.decrypting...` and writes through
  `encryptingStream`), rotation (`RotationManager` re-seals through the same two classes). All go through the same two
  functions, so any change would be made in one place.
- The other stone on the same database: the same code, the same format; no schema, no state; unaffected by any option.
- Rune: has its own implementation (convention.ts, above); not affected; no change proposed.
- Tolk and the Go client and its contract test: they never parse the format (opaque stored bytes, sizes from headers of
  the stone); not affected. FitNesse: no fixture reads the nonce.
- Documents which must suffice to rebuild the stone: PLAN.md section 4 already states 4 byte big-endian index and "at most
  2^32 - 1 chunks"; this is enough to build a reader and a writer which agree with the code. SECURITY.md: no line on it
  today.
- Schema, seal, contract: none touched by any option, so no owner decision of the model-freeze kind is needed.

**Open owner questions.** None which are policy. (Whether to lower the limit to 2^31 - 1 would be a format rule and so the
owner's; it is not recommended, see L2.)

## L2: options

| | What it changes | Cost / new surface | Verdict |
|---|---|---|---|
| A. Accept and document (no logic change) | A comment on `chunkNonce` stating that the cast writes the low 32 bits, which is the unsigned encoding, and that `storedChunkCount` refuses more than 2^32 - 1 chunks; one test of the nonce bytes at the edges; row closed as "not a defect" | 0 lines of logic, about 6 lines of comment, one small test; no new error, setting, state, answer, contract or generated file | **Chosen** |
| B. The recorded fix: refuse `chunks > 0x7FFFFFFF` in the reader | `storedChunkCount`: new constant 0x7FFFFFFF; text of the refusal unchanged | Contradicts `testImpossibleStoredLengths` (which must then be rewritten and asserts the opposite), PLAN.md (2^32 - 1), and makes Java narrower than Rune. Refuses indices which are valid. Solves nothing: the cast is correct at those indices | Rejected |
| C. Remove the cast's look: write the index as `(int) (index & 0xFFFFFFFFL)` or `Math.toIntExact`-free `Integer.toUnsignedLong` round trip | One line in `chunkNonce` | Same bytes, so no behaviour change; but a change of crypto code for the way it reads, with no failing case; `Math.toIntExact` would be wrong (it throws above 2^31 - 1, which is the very range which is valid) | Rejected (the comment of A carries the same information with no code change) |
| D. A writer check too (refuse to seal chunk number 2^32 - 1 or more) | `EncryptingStream` | The unknown-length writer (`EncryptingStream.fillToTheEnd`) has no chunk counter cap of its own and is bounded only by the upload limit; that is why a writer check is not chosen: the size limit makes it unreachable (16,000 chunks at the stone's chunk size); unreachable code needs a test which must fake the chunk size; it is a mechanism for something which is a limit | Rejected |

**Chosen: A.** Reasons: the claim of the row is false on the evidence above (the encoding is correct for the whole counter);
the limit it would add is smaller than the documented format and than Rune's; the objects it concerns cannot be produced by
a writer or by the upload limit; and the code that matters (the 2^32 wrap) is already refused and tested. What was missing
is the proof that the high indices encode right, which is cheap and is what would have prevented the question.

**New surface of A:** none (no settings, locks, state, answers, texts, schema, contract, generated files). A new test in
`DataFormatTest`; a comment in `DataFormat`. **Undo:** delete the comment and the test.

**What stays unchanged:** the format (header, nonce layout, AAD, key derivation), `storedChunkCount` and its refusal text
(`CryptoException`, `ReturnCode.CRYPTO_ERROR`; the message does not leak: it names no object and no key, only the
counted condition, as for the existing `truncated` and `Invalid chunk size` messages), Rune's convention.

**Format question, answered.** A changes no byte of any stored object and no rule of reading or writing; it adds a
comment and a test. The row's own fix (B) would be a (tiny) reader-side narrowing of a documented range, not nothing,
which is a further reason against it. If the owner wants the narrowing anyway it is a one-line change plus the rewrite of
`testImpossibleStoredLengths` and PLAN.md line 1108, and Rune would need the same bound (`count` in `contentReader`), so as not
to leave the two readers different; I do not recommend it.

## Proof plan

There is no failing case on the unchanged code: the claimed defect does not exist. That is itself the finding, and the
proof is a guard which passes on the unchanged code and would fail on any change of the encoding (for example B with the
wrong replacement, a switch to `putInt(Math.toIntExact(index))`, or a signed encoding):

1. A nonce test in `DataFormatTest` (package-private `chunkNonce` is visible): for indices `0`, `1`, `0x7FFFFFFFL`,
   `0x80000000L`, `0xFFFFFFFEL` (and `0xFFFFFFFFL`), with a fixed prefix and both `last` flags, the 12 bytes equal the
   hand written big-endian unsigned layout (`prefix | 80 00 00 00 | flag`). A second assertion: the nonces of
   `0x7FFFFFFF`, `0x80000000`, `0xFFFFFFFE` are pairwise different, and `Nonce.of` is not constructed from a negative
   value anywhere. A third assertion documents the wrap: `chunkNonce` for index `0x100000000` equals the one for `0` (or a comment says
   so), so that the reader's refusal of `>= 2^32` chunks is visible as what prevents the wrap. This test passes now (reasoned; to be run in the isolated worktree after the load test).
2. The existing `testImpossibleStoredLengths` stays as it is (it pins 2^32 - 1 accepted and 2^32 + 1 refused). It is the
   test which would FAIL if option B were applied, so it is the evidence in the review that B contradicts the code.
3. Cross-check against an independent implementation: compute with Python `struct.pack(">I", 0x80000000)` the expected
   bytes in the test as literals (written by hand from the spec, not computed by the code under test). No change to the
   vector files (they are test data: if a vector at a high index were wanted it would be regenerated by
   `data-format-v1.py`, never merged by hand; not proposed, since a vector with 2^31 chunks of 16 bytes is 64 GiB).
4. Must stay green: `DataFormatTest`, `DataStreamsTest`, `ContentDownloadTest`, `ContentCopierTest`, and Rune's
   `vectors.json` test (unchanged).

Cannot be a test: that no real object reaches 2^31 chunks. That follows from `Settings.MAX_OBJECT_SIZE` and the writers'
chunk size; it is checked by reading the two constants and by criterion 4 (the arithmetic is written in the comment).
A test which seals 2^32 chunks is not run (hours and memory); the guard of the wrap is the existing refusal test on stored
lengths, which needs no data.

## Acceptance criteria

1. `DataFormat.chunkNonce` for indices `0x7FFFFFFFL`, `0x80000000L` and `0xFFFFFFFEL`, with `last` false and true, gives
   `prefix | 7F FF FF FF | f`, `prefix | 80 00 00 00 | f`, `prefix | FF FF FF FE | f` (literals in the test).
   Test: `DataFormatTest` (a new method). Passes on the unchanged code and guards the encoding; it fails if the index were
   written signed, saturated or taken through `Math.toIntExact`.
2. The three nonces of criterion 1 are pairwise different, and differ in the flag byte for `last`. Same test. The same test asserts that
   `chunkNonce` for index `0x100000000` equals the one for `0` (documenting that the reader's refusal of `>= 2^32` chunks is what prevents
   the wrap), or says so in a comment. Criterion 1 passes on the base by design.
3. `DataFormatTest.testImpossibleStoredLengths` is unchanged and green: a stored length of `0xFFFFFFFF` chunks is
   accepted by `plaintextLength`, `0x1_0000_0000 + 1` chunks is refused with "The stored data has too many chunks."
   (guards: the limit stays 2^32 - 1, the refusal text stays). Checked by reading the diff: this test is not edited.
4. No byte of format changes: `DataFormatTest` vector tests (`data-format-v1.properties`) and Rune's `vectors.json` test are
   green without change to either file (`git diff` on both files is empty).
5. `DataFormat.storedChunkCount` is not changed: no diff in its logic, constant or message (so the reader still accepts up
   to 2^32 - 1 chunks and Rune and the stone agree). Checked by diff.
6. The comment on `chunkNonce` says: the cast writes the low 32 bits, which is the unsigned big-endian encoding; the counter
   cannot wrap because readers refuse more than 2^32 - 1 chunks (`storedChunkCount`) and writers are bounded by the upload
   limit. A reviewer reads it against the code (a text which cannot be a test).
7. PLAN.md line ~1108 ("At most 2^32 - 1 chunks") is unchanged and is true of the code; no new document line is needed.
   Checked by reading (one sentence on the writer's ceiling may be added to SECURITY.md only if the owner wants the row
   recorded there; not required).
8. The row R10-CRYPTO-2 leaves FINDINGS.md at close with the reason "no defect: the cast writes the unsigned 32 bit counter;
   2^32 - 1 chunks is the documented limit; unreachable by the upload limit", not as an accepted limit (nothing is
   accepted: nothing is lost). Checked at L5.
9. No Java.util.Optional, no new setting, no schema, contract, openapi.json or generated file change; `git diff --stat`
   lists only `DataFormat.java` (comment), `DataFormatTest.java` (test) and (at L5) FINDINGS.md.
10. Full build and the Sonar gate on the final tree (rules 1 to 4 of the twelve rules), as for any ticket.

## Size

`DataFormat.java`: about 6 lines of comment; `DataFormatTest.java`: about 25 lines (one test). No other file. Estimate 1 h
including the review; no load test needed. Needs PostgreSQL: no. Browser: no. Two stones: no. Rune's `vectors.json` test is
run only as a "stays green" check (node), no change.

## What was not verified (as written; resolved by "Review R2")

- Nothing was executed. The nonce bytes for indices above 2^31 are reasoned from `ByteBuffer.putInt` taking the four bytes
  of the `int` in big-endian order (the low 32 bits of the `long`); the first step of L3 is to write the test and run it
  against the unchanged `DataFormat` in the isolated worktree (`mvn -o -pl eds-api,eds-core -am test -Dtest=DataFormatTest
  -Dsurefire.failIfNoSpecifiedTests=false`), which confirms criterion 1 on the base.
- Rune's `uint32` equivalence is read, not run; a one-line TypeScript check (`new DataView(...).setUint32(0, 0x80000000)` ->
  `80 00 00 00`) is the confirmation, and Rune has no test at those indices (none is proposed: Rune has no `int` cast).
- The tamper case (a database row with an impossible size) was reasoned from AES-GCM, not run.

## Review R2

The independent review ran what this note had only reasoned, so the caveat "Nothing was run" is resolved. The nonce bytes for the indices
0, 1, 0x7FFFFFFF, 0x80000000, 0xFFFFFFFE and 0xFFFFFFFF are all distinct, and those for 0x100000000 and 0x100000001 equal the ones
for 0 and 1. The header lengths were run too: 0x7fffffff, 0x80000000 and 0xffffffff chunks are accepted at chunk size 16, and
0x100000000 chunks and above are refused with "The stored data has too many chunks." Criterion 1 passes on the base by design (a guard,
not a failing case). The review changed the note as follows: the chunk count is stated to come from the stored length and not from the
header, so a hostile header cannot claim one; the guard test also pins the wrap at 0x100000000; Rune's missing 2^32 bound is recorded as a
comment, not a fix; and the unknown-length writer without its own chunk cap is named as the reason option D is not chosen.
