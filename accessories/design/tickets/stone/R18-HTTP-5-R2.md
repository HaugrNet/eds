# R18-HTTP-5: review of the design (R2)

2026-12-26, page `R18-HTTP-5-L1.md`, code `7d60c3b2a`, official sources of Jackson 2.21.10 and Quarkus 3.40.2.1. Model Claude Opus 5.6, a fresh agent. Read and calculated only: nothing was run, so the measurements of the L1 page were not repeated.

**Result: passed with changes 1 to 5** (6 is advice). The two lines are right and both are needed. One hole of the same kind stays open with them (finding 1), and one more line in the same builder closes it.

## Findings

**1. High, same outcome, not closed by the design: names of fields are kept for good, over all requests.** Read, not run.
- Jackson keeps every name it has not seen before, also of unknown fields, in one table of the `JsonFactory`. When the parser closes, the names go back to it (`UTF8StreamJsonParser._releaseBuffers`, `ByteQuadsCanonicalizer.mergeChild`), whatever the request is answered. The table is emptied only past 6,000 names (`MAX_ENTRIES_FOR_REUSE`), and a name may have 50,000 bytes (`DEFAULT_MAX_NAME_LEN`).
- One such name costs about 100 KB (its bytes in `_hashArea`, and the text). 6,000 of them: about 600 MB, with no request under way.
- Each new long name also copies the whole table (`_verifySharing`, `_appendLongName`), so the peak is about twice what is held. Calculated: about 120 MB of names, sent one after the other, fill a stone with 512 MB. No account, one source, any pace; a login body (64 KiB) holds one such name. The budget does not see it, as the bodies are gone, and 10,000 tokens do not stop it: 16 MiB hold 335 such names, 670 tokens.
- The row "unknown fields 1.0 to 1.5" of the L1 page does not show this: it is about one body, not about what stays.
- **Fix:** `.maxNameLength(768)` in the same builder. The longest legitimate name is the key of a setting (256 characters, at most 768 bytes of UTF-8); every field of a request is far shorter. Left: at most about 9 MB. A longer name is then a 400.
- Not chosen: `CANONICALIZE_FIELD_NAMES` off. No table at all, but another parser class reads every request.

**2. Medium, the change breaks a test the page does not name.** `EdsBodyReceiverTest.smallGate()` is made for 256 MiB. With an eighth its large pool is 32 MiB, not 44, so `testASourceHoldsTwoLargeBodiesAtASmallHeap` fails at "The pool has room". **Fix:** make `smallGate()` for 512 MiB, which gives the same 4/16/44, and correct the comments (they also stand in two tests).

**3. Medium, documents: a raised inline limit goes around the eighth.** The large pool is always at least two bodies. At 64 MiB inline a body is 86.3 MiB and the pool 172.7 MiB, whatever the heap.
- At 512 MB one long text alone needs about 613 MB (7.1 times); at 1 GB two need 1,036 MB. One source, no account. `RUNNING.md` recommends 1 GiB for this today.
- The pools stay within an eighth only up to these inline limits: **512 MB: 15 MiB; 1 GB: 32 MiB; 2 GB: 64 MiB.** The default (10 MiB) needs about 384 MB.
- **Fix:** put this table into `RUNNING.md`, and say that less than 512 MB is not recommended. No minimum is documented now, but 128 and 256 MB are listed as if they were fine.

**4. Low, the price is told too low at 512 MB.** One source may hold 32 of the 44 MiB. The 12 left are too few for anybody else's inline upload above about 8 MiB. Today 44 are left. So one source can keep everybody's large inline uploads at 503. At 256 MB one source holds the whole large pool (32 of 32). From 1 GB on it is half, as now. **Fix:** say so in `SECURITY.md`; accept.

**5. Low, the criteria.**
- 1: name the RPC form (`/trustees/setSecrets`, `/settings`), status 400 and the text "The request could not be answered: Bad Request.". On the base the RPC form answers 200 with a return code, so the test fails there, as it must. The REST form without a Session would not show it as clearly.
- Add: exactly 10,000 tokens are read and 10,001 refused (on the injected mapper); a name of 768 bytes is read and one of 769 refused; a setting key of 256 three-byte characters is read.
- 2: the 500 secrets with every other field of the request set, so that the margin is pinned.
- 3: add 4096 MB, and the shares.
- 4: add many bodies with long unknown names, one after the other; the heap after a collection does not grow.

**6. Advice: tie the number to the contract.** `20 * Constants.MAX_SECRETS_PER_REQUEST` is 10,000 and moves with it. 5,000 would do as well (the largest request has 3,027) and takes about 50 MB off the worst case at 512 MB, but leaves a margin of 1.65 instead of 3.3. I would keep 10,000.

## 1. Are 10,000 tokens enough: yes

Each `{`, `}`, `[`, `]`, name and value is one token.

| Request | Tokens at most |
|---|---|
| **`setSecrets`, 500 secrets** (6 each), all 11 other fields | **3,027: margin 3.3** |
| `settings`: 46 standard ones, all at once | about 105; there is room for about 4,990 |
| every other request class (Members, Circles, Data, entries, recovery, MasterKey, sanity, status keys) | under 40: flat, no list or map |

- The declaration of a feature, the settings of a Member and the content of an entry are **texts**: one token each. A declaration sent as an object is refused already (400).
- Only `ProcessTrusteeRequest.secrets` and `SettingRequest.settings` can grow. Settings of one's own have no limit in number, so about 4,990 in one request is a new limit. It belongs in the contract (`overview.md`).
- Rune sends one secret for each member with a key, in one request, so the 500 bind first. Tolk sends no secrets and only the settings which change.

## 2. How Jackson refuses

- **While parsing**, at token 10,001: `ParserMinimalBase._updateToken`, in every branch of `UTF8StreamJsonParser` and also for skipped unknown fields. The objects made until then are garbage at once.
- **400 with the EDS body, not 500.** The exception comes bare or wrapped as `JsonMappingException`; `ServerJacksonMessageBodyReader` of 3.40.2.1 turns both into a `WebApplicationException` 400, and `FailureMapper` gives it the EDS body (406, fixed text).
- **Nothing of the content is logged.** The message holds the two numbers. The path in a wrapped exception can hold a key which the client sent, but `FailureMapper` logs no `WebApplicationException`.
- **Which readers:** only the mapper of Quarkus, with one shared factory. The OpenAPI library makes its own mapper. There is no REST client and no JSON column. JSON-P (Parsson) reads declarations, settings of Members, frames of the socket and messages of the other stones: not touched by this limit, but bounded by their own lengths (16 KiB, 4 KiB, 256 KiB for a frame).
- The defaults for depth (1,000) and numbers (1,000 digits) stay, as the builder starts from them.

## 3. An eighth of the heap

MiB, default inline limit. "Uploads" are full inline uploads of 10 MiB (13.4 MiB each) at once.

| Heap | Pools before | Pools now | One source now | Uploads, stone: before, now | Uploads, one source: before, now |
|---|---|---|---|---|---|
| 256 MB | 4/16/44 | 2/8/32 | 0.5/2/32 | 3, 2 | 2, 2 |
| 512 MB | 8/32/88 | 4/16/44 | 1/4/32 | 6, 3 | 3, 2 |
| 1 GB | 16/64/176 | 8/32/88 | 2/8/44 | 13, 6 | 6, 3 |
| 2 GB | 32/128/352 | 16/64/176 | 4/16/88 | 26, 13 | 13, 6 |
| 4 GB | 64/256/704 | 32/128/352 | 8/32/176 | 52, 26 | 26, 13 |

- **Newly told 503:** the third full inline upload of a group behind an untrusted proxy at 512 MB, and finding 4. 500 real secrets (about 1 MB by estimate) are not affected. Rune uploads files as a stream, which has no part in this.
- An untrusted proxy: half the bytes now keep the logins of the group busy (1 MiB at 512 MB, not 2). The numbers in `SECURITY.md` and `RUNNING.md` change with it.
- **The inline limit of 64 MiB** stays possible at every heap, as the floor is two bodies; safe only from 2 GB (finding 3).
- **What counts on a quarter:** `BodyGateTest` (three tests), `EdsBodyReceiverTest` (finding 2), the Javadoc of `BodyGate` and `BodyReceiver`, `RUNNING.md` (about 418 to 435 and 2396), `SECURITY.md` (378 to 399), `PLAN.md` (`BodyReceiver`), `overview.md` with `openapi.json`. The load test does not: its inline contents are at most 64 KiB.

## 4. Is the bound right now (calculated)

| Shape, with the token limit | Factor |
|---|---|
| Long text, one character outside Latin-1 | 6.0 to 7.1 (measured in L1) |
| The same in an ID field, which `Constants.lowerId` copies once more | about 9: **not measured** |
| Bodies just below the token limit | 15, but at most about 0.8 MB each, and the 200 workers bound how many |
| Names of fields | not bounded: finding 1; with its fix about 4 |
| Deep nesting; a number of 16 MiB | below 3: refused at 1,000 levels; the number at its end |

| All pools full of long texts (6 times) | 256 MB | 512 MB | 1 GB | 2 GB and more |
|---|---|---|---|---|
| All sources | 252 MB: **full** | 384 MB, 75% | 768 MB, 75% | 75% |
| One source | 207 MB, 81% | 222 MB, 43% | 324 MB, 32% | 32% |

- **From one source the stone is now safe from 512 MB on.** That is the attack of the row.
- **Left, Low (provisional):** at 512 MB from four sources or more, long texts in the large pool and 200 bodies just below the token limit beside them: about 484 MB, with the 28 MB of an idle stone the whole heap. All must be at their peak in the same moment.
- **Left, with an account, Low (provisional):** the unsent frames of the sockets may hold 128 Mi characters at 512 MB (128 to 256 MB of heap). Together with full pools that is over the heap. The budgets are not counted together. A row of its own; not for this ticket.
- Pages which are not read (24.5 MB each) are in no budget: R18-HTTP-1.

## 5. Another way

- **The login before the body is parsed:** the better end, but not now. The RPC forms carry the credential in the body. The REST forms have it in the header and could be checked first, but the RPC forms stay open beside them. `SECURITY.md` names it for 2.1.
- **A limit per operation:** the number of tokens could be 40 for all but two operations, and the length of a text 64 KiB for all but `data` and the content of an entry. That would end the long texts too, but needs several mappers. For 2.1.
- **A factor by content type:** does not help. All is JSON, and the shape is known only after the parsing.
- **The proposal is the simplest which works.** With `maxNameLength` it is three values.

## Not checked

Nothing was run: finding 1 on a stone (its numbers are calculated from the source), the factor 9 of the ID fields, the measurements of the L1 page. The heap which `maxMemory` tells under a collector other than G1 (it may be a little less than `-Xmx`). The wire code of the generated clients. How a stone behaves with more than 200 workers (over 25 cores).
