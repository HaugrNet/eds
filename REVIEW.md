# EDS Security Review — REVIEW.md

**Reviewer:** Mistral Vibe (static review; no build or tests executed)
**Scope:** full project on `master`; re-review on `feature/refactor` (at `1a455e68`);
delta review of `1a455e68..da9e99a5` (2026-12-05, see §7);
delta review of `da9e99a5..a19ab4c1` — "Wave 1" (2026-12-06, see §9)
**Focus:** weaknesses to close, security-first, with quality and release-readiness as secondary lenses.

---

## 1. Method

Three rounds.

**Round 1 — `master`.** Six parallel security reviewers plus line-by-line review of the
crypto core (`Crypto`, `MasterKey`, `IVSalt`, `KeyAlgorithm`, `SettingManager`,
`AbstractManager`, data/key managers). Coverage: eds-core (managers, services, model/DAOs),
eds-quarkus + eds-api (REST surface, config, request objects), build/CI/container/client/docs.
The two worst findings were personally re-verified against the code before reporting.

**Round 2 — `feature/refactor`.** The branch ships its own review ledger
(`accessories/design/FINDINGS.md`; 7 prior review rounds, 158 open/accepted rows). Rather than
duplicating it, this review (a) re-verified each Round-1 finding against the current tree with
file:line evidence (commit messages not trusted), (b) reviewed the new code the ledger's rounds
postdate in part — the Go CLI (`eds-cli`, vendor excluded), web UI, stone script, and the changed
Java backend including the new crypto primitives (`ValueSeal`, `RowSeal`, `HybridKem`,
`MemberKeyPair`, `Nonce`) and the race-prone flows — and (c) cross-checked every verdict against
the ledger.

**Round 3 — the delta `1a455e68..da9e99a5` (12 commits, 67 files, +3916/−838).** Four parallel
deep reviewers, one per fix cluster, plus a personal verification of the DATA-1 lock-ordering
fix: (a) the two availability fixes (HTTP4-1 body pools `bb951ba0`, AVAIL-2 login-delay reorder
`00b80d9b`) — proven correct or broken; (b) the DATA-1 data-loss race fix (`9f7c74b4`) and the
manager/DAO/guard-test delta; (c) the round-8 hardening (`cce255e5`: entropy rule, JSON nesting
depth, docs); (d) an audit of the ledger itself, trying to prove `FINDINGS.md` wrong. Verdicts
cross-checked against ledger row ids throughout.

---

## 2. Round 1 — findings on `master` (12 tracked weaknesses)

| # | Finding | Where (master) | Severity |
|---|---|---|---|
| 1 | Unauthenticated SSRF: `MasterKeyManager` fetched `request.getUrl()` before verifying admin credentials; transport errors echoed to the client | `MasterKeyManager.java`, `CommonService.runRequest` | Critical |
| 2 | `findParent` never checked the folder belongs to the target circle on ADD/COPY/MOVE — data could be filed into another circle's tree | `ProcessDataManager.java:260-280` | High |
| 3 | Admin bootstrap takeover: first unauthenticated request created the SYSOP account with the caller's credential; no claim token, no unique constraint | `AbstractManager.verifyAccount`, `MasterKeyManager.findAdmin` | High |
| 4 | Plain HTTP enabled by default even with TLS configured; credentials in every request body | `application.properties` (`insecure-requests=enabled`) | High |
| 5 | GitHub Actions CI never ran the test suite (`-DskipTests`); CircleCI a legacy v2 config with stale-cache fallback | `.github/workflows/build.yml:39` | High |
| 6 | Default Master Key derived from the public string `"admin"` (`Constants.ADMIN_ACCOUNT`) and constant system salt when unconfigured — no warning, no lock | `MasterKey.java`, `StandardSetting.EDS_SALT` | High |
| 7 | All errors returned as HTTP 200 with raw exception text (JPA/SQL fragments to unauthenticated callers) | `CommonService.java:76-83`, `CommonDao.java:333-340` | High |
| 8 | No rate limiting / lockout / anti-enumeration; timing oracle on unknown accounts | all services via `verifyRequest` | High |
| 9 | Client-chosen session tokens without entropy check; unkeyed checksum lookup of deterministic ciphertext | `ProcessMemberManager.loginMember` | Medium |
| 10 | Mass assignment of `member.setMemberKey(request.getPublicKey())` with no validation, served to other members as the encryption target | `ProcessMemberManager.java:282-285, 393` | Medium |
| 11 | `Circle.toString()` printed the circle key despite a comment claiming exclusion | `eds-api/.../dtos/Circle.java` | Medium |
| 12 | eds-client ignored HTTP status codes (non-2xx deserialized into SUCCESS-defaulted responses), no timeouts | `GsonRestClient.java:86-88` | Medium |

Plus ~28 lower-severity findings (AES-CBC still selectable, RSA/PKCS1 padding, TOCTOU on all
name-uniqueness checks, dead `OriginFilter`, JSON-B vs Jackson contract drift, inert OpenAPI,
decorative OWASP dependency-check, credential-zeroing gaps, default-open enumeration, etc.).

---

## 3. Round 2 — status of the master findings on `feature/refactor`

| # | Weakness | Verdict on `feature/refactor` |
|---|---|---|
| 1 | SSRF ordering / error sanitization | **FIXED** — credential check and `checkPermitted` precede any request-named source read; https-only at public addresses unless `EDS_MASTERKEY_PRIVATE_SOURCES=true`; rate/semaphore-limited, deadline; constant generic error answers, timed out |
| 2 | `findParent` circle check | **FIXED** — throws `ILLEGAL_ACTION` "The folder belongs to another Circle" on all of ADD/COPY/MOVE |
| 3 | Admin bootstrap takeover | **FIXED** — claim only via `Action.LOGIN` + claim code (random 128-bit, in memory); unknown names answered with dummy PBKDF2; ledger R6-BBOX-14 (operator-set claim code only length-checked) Accepted |
| 4 | Plain HTTP default | **FIXED** — blank setting + certificate ⇒ redirect; 308/426 filter before all routes; HSTS; `EDS_INSECURE_REQUESTS=disabled` closes the plain port. Residual: `eds.sh` still publishes 8080 (redirect/426-only under TLS) |
| 5 | CI tests | **FIXED** — `mvn -B -ntp -Psbom install` runs unit tests + FitNesse; `-DskipTests` only for the stone-only container packaging |
| 6 | Default MasterKey / salt | **FIXED** — no fallback secret: stone starts **locked** without a configured source; salts 32 random bytes; entropy verification on new MasterKeys |
| 7 | HTTP 200 + raw errors | **PARTLY FIXED** — raw exception leak fixed (reference-only `UnexpectedError` messages, details in log); the legacy JSON API still answers HTTP 200 for all outcomes by design; new streaming/resource endpoints map real HTTP statuses |
| 8 | Login defenses | **FIXED** — progressive per-name/per-source delay on by default, dummy PBKDF2 for unknown names, PBKDF2 semaphore, uniform MasterKey errors; hard lockout exists but is opt-in (`eds.auth.max.failed.attempts=0`) |
| 9 | Session tokens | **FIXED** — server-generated 32-byte SecureRandom tokens; HMAC-under-MasterKey lookup; HKDF-derived session keys, double-wrapped |
| 10 | publicKey mass assignment | **FIXED** (by design) — length (32 KiB) + charset whitelist; admin CREATE no longer sets it; the wrapping key `eds_members.public_key` is always server-generated and row-sealed. No semantic key parse — consistent with its documented opaque-E2E role |
| 11 | `Circle.toString` | **FIXED** — only id/name/added |
| 12 | eds-client | **FIXED** — module replaced by Go `eds-cli`: 60 s JSON timeouts, context-based transfer timeouts, status-code mapping to errors, redirect policy checks, plain-http refused unless explicit |

**11 of 12 fixed; 1 partly fixed by design.**

---

## 4. Round 2 — new findings on `feature/refactor`

No new critical or high weakness found. All below are Low/Info; ledger cross-check noted.

### Java backend

- **N-1 (Low, documented residual):** the public-address check of an `https:` MasterKey source
  does not pin the DNS answer — resolve-then-connect allows DNS rebinding in principle; JVM DNS
  caching closes the window in practice. Matches the documented known limit (R6-CRYPTO-7).
  `MasterKey.java:1004-1050`.
- **N-2 (Low, latent):** `MasterKey.unlockIf` publishes the trial key set wholesale
  (`installed.set(tried)`) instead of merging — benign today (locked-stone path only), a
  transient-divergence footgun for any future second unlock path. `MasterKey.java:356-383`.
  *Not in the ledger.*
- **N-3 (Low, hardening):** one Trustee with an unparsable stored public key would abort the
  whole Circle Secret rotation with no per-Trustee isolation or alarm. No reachable path today
  (`eds_members.public_key` is server-generated and row-sealed); a persistent-availability hazard
  if the row-seal threat (R5-CRYPTO-1, Open) ever materializes. `RotationManager.java:157-172`,
  `MemberKeyPair.fromArmored` (null not covered by its catch). *Not in the ledger.*
- **N-4 (Info):** per-source limits silently degrade to "no source" when the request context is
  inactive (`SourceFilter.current() == null` → `BodyGate` allows, `LoginDelay` unkeyed). Not
  reachable today; future async consumers would silently lose source attribution.
- **N-5 (Info, deliberate):** PWA CSP allows `connect-src https:` (multi-stone status screen) —
  documented choice, noting so it is not mistaken for an accident.

### Go CLI / stone script / web UI

- **N-6 (Low):** Tolk sends passphrases, session tokens and frames through the environment's HTTP
  proxy for plain-http stones (`client.New()` uses `DefaultTransport`; `ws.dial` likewise) — the
  effective network path is invisible to the user. Ledger T2-1 (Open). `client.go:66-69`,
  `ws.go:202-250`.
- **N-7 (Low):** an exposed `TOLK_PASSPHRASE_FILE` is warned about, then read anyway — strictly
  more sensitive than the MasterKey file, which the backend refuses. Ledger AUTHZ4-9 (Open,
  owner decision). `access.go:105-138`.
- **N-8 (Low, new — add a ledger row):** the stone script posts claim code, admin passphrase and
  the raw MasterKey over plain HTTP to a non-loopback `STONE_BIND` with no warning when TLS is
  off — the one operation carrying the root secret skips the (otherwise excellent) pinning path.
  `stone:232, 150-164, 1845-1850`. *Not in the ledger.*
- **N-9 (Low):** decrypted staged files and paused downloads survive a self-ended session
  (OPFS residue on shared devices). Ledger WEB-1 (Open, owner decision). `session.ts:140-150`.
- **N-10 (Low):** session token in `sessionStorage`; other stones' status keys in `localStorage`.
  Ledger WEB-3 (Open). `session.ts:21-34`.
- **N-11 (Low, Accepted):** Tolk's parsers/estimator diverge from the stone and Rune (iCalendar
  `at` parsing, RRULE semantics, strength estimator Unicode tables) — accepted as tooling, but
  both are new code on this branch. Ledger AUTHZ4-6, F4-3, F4-4.

### Verified clean (attacked, no finding)

- Go CLI: TLS (no `InsecureSkipVerify` anywhere; ≥TLS 1.2 to proxies; redirect policy chain),
  command injection (no shell interpolation), path traversal in transfers (`safefile.Name` on all
  member-chosen names; O_EXCL/no-follow/size-bounded), secrets never in logs/terminal
  (`clean.Walk` scrubbing, 0600 config), stone-script certificate pin re-attacked and sound
  (public-key pin, `..`-segment check correct incl. trailing, single pinned request channel).
- Web UI: XSS (all member text via text-only `h()`; the four `innerHTML` uses are compile-time
  SVG constants; dynamic `href`/`src` are blob:/validated), same-origin-only API base path, no
  SPA fallback shadowing the API, no open redirect in the plain→HTTPS redirect.
- Java: lock ordering (Members→Circles, re-reads under the lock) verified on both sides of the
  first-choice vs add-trustee race; per-value HKDF subkeys with AAD binding; constant-time
  row-seal verify; custom PBKDF2 in `MasterKey.stretch` verified against RFC 8018; IP range
  tables complete; DownloadGrant flow (token re-checks membership, keyId+ETag binding, dies with
  the Session row) clean.

---

## 5. Remaining open items (per `FINDINGS.md`, re-verified)

- **Critical: 0. High: 4, all availability, all "Fix if cheap":**
  `AVAIL-1` (slow-reading downloads starve the DB pool), `R2-HTTP-1` (slow uploads take every
  connection), `HTTP4-1` (anonymous request-body heap exhaustion → 503 for minutes),
  `HTTP4-2` (32 body places held by ~3 one-byte bodies/s behind an untrusted proxy).
- Medium: 36 rows (16 Open / 15 Partly / 5 Accepted) — notably `AUTH-2` (lock-out abuse),
  `AUTH-4` (session alone suffices for destructive ops), `AUTH-7` (open registration),
  `ACCESS-1` (ADMIN-role power breadth), `R5-CRYPTO-1` class (DB-writer vs row seals).
- Low: 77 rows; Info: 41 rows. Many Accepted under the small-groups lens.
- Supply chain: R5-BBOX-6 — grype on the Go CLI reports 75 advisories (10 Critical, 45 High),
  all stdlib go1.26.8, fixed in 1.26.9; one `toolchain` line + Go SBOM in the scan gate closes it.

---

## 6. Release-readiness assessment

**The security core is release-quality.** Every master finding that could let an outsider, a
server admin, or a database reader read plaintext, take over an account, or cross a circle
boundary is closed, and the closures are well built (claim-code bootstrap, keyed session lookup,
locked-by-default startup, sealed rows, disciplined lock ordering). A fresh adversarial pass over
the changed code found no new High.

**Not yet a production release, for three reasons:**

1. The four remaining High findings are availability, not confidentiality — one anonymous client
   can degrade the stone for minutes. Fix or explicitly accept them in the ledger before
   declaring the High class done.
2. The shipped client binaries carry a known stdlib advisory backlog (R5-BBOX-6). One toolchain
   line fixes it — do this before cutting binaries.
3. Behavioral verification: the green run was at e6ba8505; later commits touched the
   MasterKey-source and first-choice flows, and the 4-hour load test is explicitly not part of
   the verification. Run it on the final commit.

Cheap pre-release polish: N-8 (warn before clear-text masterkey post), N-9 (wire
`forgetDownloads` into `sessionEnded`), and record N-2/N-3/N-8 as new ledger rows.

*(Sections 2–7 record the state at `1a455e68`. The release assessment above is superseded by
§7.9 for the state at `da9e99a5`, and by §9.6 for the state at `a19ab4c1`.)*

---

## 7. Round 3 — review of the delta `1a455e68..da9e99a5` (2026-12-05)

The delta's 12 commits close two of the four High findings (HTTP4-1, AVAIL-2), fix a data-loss
race (DATA-1), and land the round-8 hardening (entropy rule, JSON nesting depth) with guard
tests. All four fix clusters were reviewed for correctness and for new weaknesses they introduce;
the ledger itself was audited as the adversary.

### 7.1 DATA-1 — data-loss race fix (`9f7c74b4`): CLOSED

`ProcessDataManager` now takes content rows → object row (`SELECT … FOR UPDATE`,
`CommonDao.lockMetadata`) → stored-bytes rows in a fixed order on both delete and move;
`CommonDao.delete` locks the metadata row before reading `storedLengthOfObject` and skips the
byte subtraction when the row is already gone. Attacked in both directions
(delete-while-first-upload, upload-while-delete) plus copy, folder delete, circle-delete cascade,
sanity/sanitizer reads and storage-ceiling accounting: the race is closed on every reachable
path, and byte sums stay consistent. The one residual (a deadlock window the database resolves
with a 503 and a successful retry) is documented in PLAN.md by the fix commit itself. The new
`AbstractRotationLockOrderTest` asserts state (`SUM_OF_PARTS_OF_CIRCLE == STORED_BYTES_OF_CIRCLE`)
with real concurrent transactions on H2 and PostgreSQL — it fails without the fix and would fail
on a deadlock.

### 7.2 HTTP4-1 — body pools (`bb951ba0`): CLOSED, one new Medium

Pool classification cannot be straddled or upgraded (class from a method+normalized-path table,
`BodyLimit.classOf`, always erring toward the smallest class); accounting is leak-free (release
on every exit path, hard error on over-give); filter order verified against Quarkus 3.40.1.1
(SourceFilter 2500 → ApiHeaders 1500 → BodyLimit 1000 → pre-matching BodyReceiver), so
`BodyGate.start(null)` is unreachable in production; class isolation is test-guarded.

**F-NEW-1 (Medium): the PRE_AUTH pool is anonymously and cheaply exhaustible, so a flood can
still answer every login with 503.** The pool (heap/4/16 ≈ 8 MiB ≈ 128 concurrent 64 KiB bodies
on 512 MB) has no per-source share, and the pre-matching `BodyReceiver` receives the body of
*any* `/api` request before routing — ~128 slow connections keep it full and every real login
fails `gate.take`. This contradicts the closing facet at `FINDINGS.md:1169` ("The login is out
of it (its own pool)"): the login's own pool is the attack surface. The fix direction is the
same as HTTP4-2's (per-source shares on the pre-auth class); one fix closes both rows.

**F-NEW-2 (Low): the 130 s large-body cap cuts legal bodies at the stone's own minimum pace**
(16 MiB at the documented 32 KiB/s minimum needs 512 s; the cap answers 408 after ~4.2 MiB) —
re-opens R5-HTTP-9 for exactly the largest legal inline bodies. Fix: cap = `max(130,
limit/pace + grace)` or document the pace requirement.

**F-NEW-3 (Low, ledger correction):** the R8-HTTP-6/R5-HTTP-7 CORS facet is half right —
`BodyLimit` 413/411 refusals (Vert.x layer) do lack CORS headers, but `BodyReceiver` 408/503 go
through the global abort chain and *do* get them on Quarkus 3.40.1.1. One empirical curl with an
`Origin:` header against a 408 before amending the row.

### 7.3 AVAIL-2 — login-delay reorder (`00b80d9b`): CLOSED

No refusal and no wait before the passphrase check on any of the four failure sites; waits run
in `finally` with no PBKDF2 place, no DB connection and no lock held (test-verified by acquiring
a place on another thread during the sleep); the account lock cannot be extended by continued
guessing; the per-source key cannot be spoofed by default (untrusted `X-Forwarded-For` never
read; trusted-proxy parsing fail-closed). The pacing residual is correctly accepted as AVAIL-2R.

**F-NEW-4 (Low): the ≤5 s delay sleep holds a request worker thread** (≤64 stone-wide) — safe
on Quarkus defaults, a stall vector only against a lowered `quarkus.thread-pool.max-threads`.
Add to AVAIL-2R's residual list, or run the wait on a scheduler instead of the request thread.

### 7.4 Round-8 hardening (`cce255e5`): the rule was fixed, not just the doc

R8-CRYPTO-1: sorted binary MasterKey sources are now rated at the sorted-key space
(log2(2·C(n+255,n))); all documented figures independently re-computed and exact; every gaming
attempt (restricted alphabets, block sorting, constant bytes, truncation, UTF-8 armour) either
cannot pass, is caught by another rule, or is an explicitly documented limit with measured
numbers in RUNNING.md. JSON nesting depth (`JsonFactories.readObject`) converts Parsson's
too-deep throw to `JsonException` at all five untrusted parse points; the sixth
(`Peers.java:528`) is safe by construction. The openapi.json regeneration changed descriptions
only (six endpoints spot-checked against the resources). The stone script's 11-line diff is
prose only; the certificate pin is untouched.

**F-NEW-5 (owner-accepted design decision): a 28-byte all-distinct sorted MasterKey source is
accepted at a claimed 129.1 bits but has ~123.8 real bits** (strictly-increasing space
C(256,28)). The owner rules this a deliberate waiver: the 128-bit floor is already high, and a
~5-bit waiver on exactly this case — with the documentation as it stands — is the intended
design. Recorded here as Accepted, not open.

### 7.5 Guard tests: strong

`AbstractRotationLockOrderTest` (real concurrent transactions, blocking detected not slept,
state assertions), `ClaimCodeTest`, `FirstChoiceKeysTest` (cryptographic end-to-end), the
`AuthenticationDelayTest` additions (fixed clock, recorded sleeps, derivation counts) and
`ManagementBeanMasterKeyTest` additions (secret wiped on every path; no place held while
sleeping) would all fail if their named guarantees broke. Two softenings: **F-NEW-6 (Low)** the
order test's PostgreSQL leg locks with `FOR NO KEY UPDATE` (`LockSql.java:74/77`) while
production takes plain `FOR UPDATE` (`CommonDao.java:258`) — no KEY SHARE deadlock is currently
reachable that it would miss, but the guard tests a slightly weaker invariant; and the
plain-`RuntimeException` branch of `JsonFactories` (see F-NEW-7) is untested.

### 7.6 Remaining minor findings

- **F-NEW-7 (Low):** `JsonFactories.readObject` mislabels every plain `RuntimeException` as
  "nested too deeply" (fail-closed; misdiagnosis only). Narrow the match or document the breadth.
- **F-NEW-8 (Info):** `CommonDao.delete`'s "row gone" branch is unreachable on the data path
  (`lockObject` already throws); comment-only.
- **F-NEW-9 (Info):** `Peers.java:528` builds its JSON reader directly instead of via
  `JsonFactories.readObject`; safe today, cheap consistency fix.

### 7.7 Ledger audit (FINDINGS.md @ da9e99a5)

Counts fully consistent (recounted by script: 175 rows; Critical 0; High 3). All six sampled
round-8 rows verified real with defensible classifications; the two re-opened rows and three
regressions are genuinely closed at HEAD; the REV-N3/N4/N8 rows added from this review match the
code. Three corrections:

1. **R2-HTTP-1 (High): the fixed-part claim is wrong at HEAD** — "the upload no longer holds a
   connection while its body arrives" is contradicted by `UploadDataManager`'s own Javadoc and
   by the ledger's R8-HTTP-5 line. The residual (no `lock_timeout`; waiting requests each pin a
   pooled connection) is real. Reword the status to "the upload runs in its own bounded
   transaction and takes a stream place; it still holds one DB connection, its worker and the
   content-row locks while the body arrives."
2. **HTTP4-2 (High): "renewable 10 s grace" is stale** — the grace is not renewable; the attack
   arithmetic holds via renewed bodies (~3.2/s). Wording only.
3. **Bookkeeping:** R6-CRYPTO-10's Overview ID cell does not fold in "REV-N2" (the match lives
   only in the Method bullet); HTTP4-1-N1 (F-NEW-1) weakens the closing statement of both
   HTTP4-1 and the HTTP4-2 facet and should become a facet of one of them.

### 7.8 New findings this round (summary)

| ID | Severity | Finding | Ledger action |
|---|---|---|---|
| F-NEW-1 | **Medium** | Anonymous PRE_AUTH-pool exhaustion still 503s all logins | New facet of HTTP4-2 (or of HTTP4-1's residual) |
| F-NEW-2 | Low | 130 s cap vs 32 KiB/s minimum pace cuts legal 16 MiB bodies | Fold into R5-HTTP-9 |
| F-NEW-3 | Low | CORS facet half right (BodyReceiver answers *do* carry ACAO) | Correct R8-HTTP-6 after an empirical check |
| F-NEW-4 | Low | Delay sleep holds worker threads | Append to AVAIL-2R |
| F-NEW-5 | Accepted | 28-byte all-distinct sorted source ~5 bits under the bar | Owner decision: deliberate waiver of the 128-bit floor for this case (2026-12-05) |
| F-NEW-6 | Low | Guard test's PG lock weaker than production | One-line align or new interleaving case |
| F-NEW-7 | Low | `JsonFactories` mislabels plain RuntimeExceptions | Narrow or document |
| F-NEW-8/9 | Info | Unreachable branch comment; `Peers` sixth parse point | Optional tidy-ups |

### 7.9 Release-readiness update (supersedes §6)

With HTTP4-1 and AVAIL-2 closed, the High class is three availability rows
(AVAIL-1, R2-HTTP-1, HTTP4-2) — now effectively one question: per-source shares on the
body/stream places (F-NEW-1 is HTTP4-2's last facet). All four fixes in this delta are real,
correctly built and honestly documented. The release gates reduce to:

1. Close or explicitly accept the three High rows plus F-NEW-1 (one fix direction covers
   HTTP4-2 and F-NEW-1).
2. Go toolchain bump for the shipped client binaries (R5-BBOX-6, stdlib 1.26.8 advisories).
3. The 4-hour load test on the final commit (still not part of the verification).
4. Ledger corrections (§7.7) so the record matches the code.

### 7.10 Round-3 limitations

Same as §8, plus: the CORS verdict on `BodyReceiver` refusals is static analysis of the
Quarkus 3.40.1.1 interceptor chain, not an empirical curl; the pool-exhaustion arithmetic
(F-NEW-1) is derived from the code's constants, not reproduced under load.

---

## 8. Limitations of this review

- Static review only — no build, tests, or load tests were executed by the reviewer.
- Vendored Go dependencies (`eds-cli/vendor/`) excluded by design.
- FitNesse pages, built web assets, and the full ~497k-line diff were sampled, with
  security-relevant paths read in depth.
- The 4-hour load test noted in FINDINGS.md was not reproduced.

---

## 9. Round 4 — review of the delta `da9e99a5..a19ab4c1` — "Wave 1" (2026-12-06)

The delta is 28 commits, 140 files (+6682/−770): the DATA-5 identity migration, the REV3-6
lock alignment, and eleven functional increments (PBKDF2 parameters sealed and bounded; TLS 1.3
only with 384-bit groups; the `eds_metadata` row seal; algorithm-tagged content checksums;
case-insensitive ids; NFKC passphrase normalisation; the hardened `/version`; the
departed-author removal rule; the closed-child removal refusal; per-chain invitation limits),
plus the reverse-proxy documentation, a Sonar cleanup, a consequence review and eight
ledger-maintenance commits.

### 9.1 Method

Four parallel deep reviewers, one per cluster — (a) identities and metadata integrity,
(b) cryptography and TLS, (c) authorization and feature logic, (d) ledger, docs, stone script
and client — each attacking the full diff of its commits with file:line evidence. The findings
below were cross-checked between clusters (two duplicates merged) and the four riskiest claims
were personally re-verified against the code at `a19ab4c1`: the dead-root invitation lock
fallback (`ProcessMemberManager.java:344-349` — the Javadoc admits it), the silent `reseal`
give-up vs the alarmed read path (`EntrySeals.java:115-167`), the two-int → bigint advisory-lock
form change (`git show 89f1862a`: `pg_try_advisory_lock(?, ?)`/`objsubid = 2` replaced by
`pg_try_advisory_lock(?)`/`objsubid = 1` — distinct lock spaces), and the R5-BBOX-6 status
(still Accepted).

### 9.2 Verdicts per increment — all genuinely closed, no Critical, no High, no Medium

- **DATA-5 (89f1862a), CLOSED.** All 38 identity columns BIGINT (catalog-asserted on H2 and
  PostgreSQL incl. sequences, `SchemaIdentityTypesTest`); no narrowing `intValue()` left on an
  identity path; the claim lock is one bigint key `kind << 56 | id` with enforced bounds, no
  collision with the setup/schema lock constants; `PostgresClaims` holder identification
  (`objsubid = 1`) proven on real PostgreSQL by an intruder test; `BigIdentityTest` runs whole
  flows above 2³².
- **REV3-6 (95024025), CLOSED.** `LockSql.LOCK_METADATA` is now byte-identical to
  `CommonDao.lockMetadata`; the guard tests the stronger, exact production mode. The ledger row
  is honestly kept Open until the PostgreSQL leg runs with `-Pit`.
- **Increment 2 (5dacb3db), CLOSED.** `pbe_algorithm`/`pbe_iterations` are sealed columns; the
  load callback refuses an unsealed or insane row before any derivation; SQL tamper tests prove
  the downgrade impossible; the unknown-name dummy derivation admits only verified rows and
  detaches failures; strict seal grammar (version spelling, canonical Base64, constant-time
  compare) kills malleability; iteration floor 100 000 enforced at the settings boundary,
  ceiling before every stretch.
- **Increment 3 (066ba0e9), CLOSED.** TLS 1.3-only with `TLS_AES_256_GCM_SHA384` and
  groups `SecP384r1MLKEM1024,secp384r1` proven by live-socket tests (TLS 1.2, x25519-only,
  P-256-only, AES-128 and ChaCha20 refused; a default client is served — browsers negotiate
  classical P-384, so Rune keeps working; the PQ gap is ledger R8-HTTP-9, Accepted). Legacy
  certificate keys stop the start; the MasterKey https source forces TLS 1.3 on every socket;
  Tolk applies the same baseline to JSON, content and WebSocket clients (incl. through a CONNECT
  tunnel) with no `InsecureSkipVerify` and the plain-http refusal intact; the stone script
  funnels all API traffic through a `--tlsv1.3` pinned `apiPost`, certificate-pin path
  behaviour-preserving.
- **Increment 4 (ff748543), CLOSED.** The `eds_metadata` row seal binds id, external id, Circle,
  parent and type; verification is on **read** (`@PostLoad`), not only on reseal; SQL-level
  move/retype/relabel/transplant attacks all refuse; rotation rewrap never blesses a bad row and
  walks in `SKIP_LOCKED` batches that do not block requests; the REV4-1 not-covered list is
  honest against the code.
- **Increment 5 (340491e0), CLOSED.** The checksum tag (`SHA-512:<Base64>`) is verified by its
  own algorithm, never the setting; every malformed shape fails closed (592/FAILED); the
  class Javadoc correctly scopes it as no security control (GCM tags decide), so non-constant-time
  comparison is acceptable.
- **Increment 6 (fc5c8e65), CLOSED.** `lowerId` is `Locale.ROOT`; ids validate after lowering
  (UUID-shaped), so no collision path; the `@PreMatching` filter covers path and query, and
  unlowerable encodings fail closed (404); no incoming id setter was missed.
- **Increment 7 (70dbc6f0), CLOSED.** Strict UTF-8 (REPORT, no replacement character) → NFKC →
  PBKDF2, one funnel for every human-secret path; recovery code, claim code and MasterKey
  correctly skip normalisation (they are not PBKDF2 inputs); wiping improved.
- **INPUT-10 (bd227413, 64616632), CLOSED.** Anonymous `/version` answers version +
  `persistent` (owner's choice B, recorded); `database`/`storageCeiling` need a valid Session,
  enforced server-side at the single call site; the fail-open branch leaks nothing (anonymous
  answer on any failure, DEBUG only).
- **R5-FEAT-4 (b504dbdb), CLOSED for the shipped part** (ledger keeps the row Partly honestly).
  Only `AuthorizationException` is caught, the Circle row is locked before the trustee read, and
  rotation normally re-tags authors.
- **R6-FEAT-3 (ce1897f7), CLOSED.** `refuseClosedBelow` walks exactly the traversal `remove()`
  walks, inside the Circle-locked transaction, before the first delete — no TOCTOU.
- **AUTH-7 (bfe5dc95), CLOSED.** The chain is flat (`invitedBy = chainRoot()` at invitation
  time): one query, no recursion, no cycles; count+insert serialise under a pessimistic lock on
  the root taken before the Circle lock; accept-own-invitation, expired-takeover, deleted-account
  and demotion paths all hold.
- **Sonar cleanup (d0f2bf16) and consequence review (480c95cf), CLOSED.** Every hunk diffed for
  semantics: no loosened assertion, no exception-to-log, no changed security constant; the
  consequence review fixed real inconsistencies (e.g. the `TrusteeSecret` constructor id
  lowering) and declares honestly what it did not verify.
- **Proxy documentation (517b5a31), CLOSED.** Every checked number and semantic matches the code
  (25 % share, 32 bodies, 8 waiting sockets, 8/32/88 MiB pools, 10/60/130 s, MAX_HOPS 32, /64
  IPv6 key, once-per-start warning, the `local` warning); no recommended setup silently weakens
  security.

### 9.3 New findings this round

No Critical, High or Medium. Seven Low (R4-1 … R4-7) and the rest Info; none is recorded in
`FINDINGS.md` yet.

| ID | Severity | Finding | Evidence |
|---|---|---|---|
| R4-1 | Low | **Dead-root invitation chain race:** when the chain root's account is deleted, `lockTheChain` falls back to the requester's own row, so two chain members hold different locks and can both pass the count before either inserts — the 20-pending/10-per-hour limits can be exceeded transiently (count-then-act under different locks; the Javadoc admits the fallback) | `ProcessMemberManager.java:344-349, 355-373`; `CommonDao.java:448-456` |
| R4-2 | Low | **Stale owner tag after a failed reseal:** `EntrySeals.reseal` returns false with **no alarm** when an entry's author opens with neither the from- nor the to-secret (the read path `openAuthor` raises `RowSealAlarm.failed`); such an entry keeps a pre-rotation tag matching no Trustee, so `authorHasLeft` is true and a Circle Administrator may remove a **present** author's entry despite `remove: [author]`. Requires a rotation anomaly (interrupted batch, damaged seal) | `EntrySeals.java:153-167` vs `:115-131`; `FeatureManager.java:829-851` |
| R4-3 | Low | **No runtime schema check:** a version-4 database with pre-DATA-5 INTEGER id columns starts silently (`found == current` accepted, no column-width inspection); the failure is fail-visible (error on an id > 2³¹), not corruption, and RUNNING.md:1663 says "drop it" — but neither code nor ledger records the residual | `SchemaMigrations.java:52`; `SchemaManager.java:278-281` |
| R4-4 | Low | **Rolling-upgrade claim gap:** before 89f1862a stones claimed with the two-int advisory form (`pg_try_advisory_lock(?, ?)`, `objsubid = 2`), after it with the bigint form (`objsubid = 1`) — distinct PostgreSQL lock spaces, so during a mixed restart old and new stones can each hold "the same" claim and transiently double-run the rotation/sanity/masterkey job (duplicated work, not corruption) | `git show 89f1862a` on `PostgresClaims.java` |
| R4-5 | Low | **Ledger summary tables stale:** `FINDINGS.md:76-83` and `:91-98` claim 175 rows (Medium 36 / Low 87 / Info 49); the actual overview at `a19ab4c1` is **169** (Medium 33 / Low 86 / Info 47) — drift introduced by the wave's eight row-removal commits. High class unchanged and correct: 0 Critical, 3 High (HTTP4-2 Open; AVAIL-1, R2-HTTP-1 Partly) | recount by script |
| R4-6 | Low | **REV3-10 inventory materially wrong:** the row names ~8 `@SuppressWarnings`; reality is 39 in main code across 26 files (16 × `java:S3437` in eds-api alone, not 3) plus 53 in test code — the row's classification (Open, Fix if cheap) is right, its content is not actionable as written | `FINDINGS.md:325, 1904-1911` |
| R4-7 | Low | **F-NEW-3 not applied:** the R8-HTTP-6 CORS facet still says `BodyReceiver` 408/503 lack CORS headers (Round 3 showed this half-wrong); d685dc70's "the empirical check is open" lives only in the commit message, not the file | `FINDINGS.md` R8-HTTP-6 |
| R4-8 | Info | `CommonDao.findMemberOfHighestPasswordCost` runs under `RowSealListener.withoutCheck`; today every loaded row is re-verified manually, but a future eager association inside that window would load unchecked. Worth a ledger note | `CommonDao.java:1160-1241` |
| R4-9 | Info | `stoneAdministrator` is computed from the request-start entity before `confirmAdministratorRole` refreshes it: a member demoted mid-request passes unlimited for that one request | `ProcessMemberManager.java:256, 261-291` |
| R4-10 | Info | `refuseClosedBelow` doubles the subtree traversal while holding the Circle row lock — same class as the removal walk itself, but a longer hold on large trees | `FeatureManager.java:522-528, 778-787` |
| R4-11 | Info | `eds_members.invited_by` is unindexed (two full-table counts per invitation, negligible at plausible sizes); the unsealed `invited_by`/`invited_at` accounting is the already-recorded accepted trade-off | `eds-schema.sql:216-221` |
| R4-12 | Info | Bookkeeping: `FINDINGS.md:624` still says `eds_metadata`'s parent/circle/type are unsealed (stale since ff748543); REV4-1 omits the fourth seal-bypassing projection `DataDao.findCircleIdOfData` (read-only, chat-hub addressing) | `DataDao.java:543-551` |
| R4-13 | Info | REV-N8's line references drifted after 480c95cf (`apiPost` now `stone:234-240`, masterkey post `:1926-1977`); the row itself is honest and open | `FINDINGS.md:1867-1876` |
| R4-14 | Info | The "Backend: fix if cheap" prose still lists closed rows (DATA-5, NEW-2) without annotation | `FINDINGS.md:117-119` |

**Round-3 findings disposition:** F-NEW-1 recorded as a facet of HTTP4-2 (Open, corrected
arithmetic); F-NEW-2 recorded as a facet of R5-HTTP-9 with the owner's pace decision; F-NEW-4
already in AVAIL-2R; F-NEW-5 the owner's recorded waiver; F-NEW-6 fixed by 95024025 (row honestly
Open pending the `-Pit` run); F-NEW-7/8/9 recorded Open; the R2-HTTP-1 and HTTP4-2 stale wordings
corrected. Only F-NEW-3 was left unapplied (R4-7).

### 9.4 The two migration behaviours (deliberate, on the record — restate in the release notes)

1. **Untagged content checksums:** a database made before increment 5 answers `FAILED` (592) on
   every inline read of existing content; streaming downloads stay available (GCM tags only).
   "No migration (clean break)" is stated in the commit and `PLAN.md:1200-1203`.
2. **Member PBKDF2 seals:** a database made before increment 2 fails every member seal (two new
   sealed columns change the MAC input). Same declared pre-2.0 clean break (`RUNNING.md:1659`,
   `SECURITY.md:550`).

Both are owner decisions consistent with the "databases from before 2.0 are created anew"
policy; they are availability/hazards of *upgrading*, not weaknesses of a fresh 2.0 install —
but they must be prominent in the release notes.

### 9.5 Attacked and clean (highlights)

Claim-key space separation and the `objsubid = 1` holder identification (proven on real
PostgreSQL); metadata-seal read-path attacks (move, retype, external-id swap, seal transplant,
association and query loads); iteration downgrade via SQL, via the dummy-derivation path and via
the settings boundary; TLS downgrade on all three surfaces (stone listener, MasterKey source,
Tolk JSON/content/WebSocket incl. CONNECT tunnels); certificate-bucket detection and legacy-key
start failure; checksum verification bypass in ten malformed shapes; NFKC/UTF-8 cross-path
consistency; invitation quota laundering (accept-own, takeover, deleted accounts, stale admin
flag); the closed-child check vs concurrent close; `/version` fail-open information leakage;
`IdCaseFilter` Unicode and encoding edges; the stone certificate pin after the refactor; the
proxy documentation's every number.

### 9.6 Release-readiness update (supersedes §7.9 for `a19ab4c1`)

Wave 1 adds **no** new Critical/High/Medium weakness; every increment does what it claims and is
well built. The release picture is unchanged in substance and sharper in detail:

1. **High class:** still exactly the body/stream availability question — HTTP4-2 (Open, now with
   the F-NEW-1 PRE_AUTH facet) plus AVAIL-1 and R2-HTTP-1 (Partly). One fix direction (per-source
   byte shares) covers the class.
2. **Go toolchain bump** for the shipped client binaries (R5-BBOX-6: stdlib go1.26.8, 75
   advisories incl. 10 Critical; one `toolchain go1.26.9` line + a Go SBOM scan gate — still
   Accepted, still cheap, still required before cutting binaries).
3. **Verification currency:** the green run predates this delta; run the suite (and when the
   PostgreSQL leg is wired, the `-Pit` run that closes REV3-6) and the 4-hour load test on the
   final commit.
4. **Ledger hygiene before release:** enter R4-1 … R4-7, fix the stale summary tables (R4-5), the
   REV3-10 inventory (R4-6) and the R8-HTTP-6 CORS facet (R4-7).
5. **Release notes must state the two clean-break migration behaviours (§9.4).**

Cheap hardening, none blocking: alarm on `EntrySeals.reseal` give-up (R4-2, one line), re-root or
self-row-count the dead-root chain (R4-1), a schema-width check at startup (R4-3).

### 9.7 Round-4 limitations

Static review only — no build, tests or load tests were executed by the reviewer (the intruder
and live-TLS test *results* cited are the project's own). The ledger recount was done by script
over the overview table. Vendored Go dependencies excluded by design. The R4-1/R4-4 race windows
are reasoned from the code's lock semantics, not reproduced under load.
