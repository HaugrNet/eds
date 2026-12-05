# EDS Security Review — REVIEW.md

**Reviewer:** Mistral Vibe (static review; no build or tests executed)
**Scope:** full project on `master`, then re-review on `feature/refactor` (at `1a455e68`)
**Focus:** weaknesses to close, security-first, with quality and release-readiness as secondary lenses.

---

## 1. Method

Two rounds.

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

---

## 7. Limitations of this review

- Static review only — no build, tests, or load tests were executed by the reviewer.
- Vendored Go dependencies (`eds-cli/vendor/`) excluded by design.
- FitNesse pages, built web assets, and the full ~497k-line diff were sampled, with
  security-relevant paths read in depth.
- The 4-hour load test noted in FINDINGS.md was not reproduced.
