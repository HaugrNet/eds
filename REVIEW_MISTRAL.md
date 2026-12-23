# Deep Review — EDS (Encrypted Data Share)

- **Reviewed:** `/home/kim/projects/review/mistral/eds` at commit `218f5efe`, branch `feature/refactor`, version `2.0-SNAPSHOT` (last commit 2026-12-14)
- **Scope:** all four Maven modules (`eds-api`, `eds-core`, `eds-quarkus`, `eds-testing`), the Go CLI `eds-cli` (Tolk), the root `eds.sh`, CI configs, build hygiene, and documentation consistency — ~173,000 lines of Java plus ~15,800 lines of Go
- **Method:** four parallel deep-review passes (crypto/auth primitives; domain logic and rotation; REST/quarkus layer; CLI/tests/CI/docs), each deduplicated against the project's own eight prior review rounds (`accessories/design/FINDINGS.md`, `SECURITY.md` "Known limits", `accessories/design/tickets/`). The report below contains **only new findings**; known open rows are cross-referenced where they touch a new one.

---

## Executive summary

EDS is an unusually well-engineered project. Nine review rounds in, the defect density in the security-critical core is remarkably low: the crypto constructions (double-wrapped keys, HKDF-derived subkeys with context-binding AADs, HMAC row sealing) are sound, authorization is re-confirmed under row locks on every write path, bearer credentials never touch the database in the clear, and the resource/DoS controls are layered without deadlocks. The Go CLI is exemplary in its local-file hardening, terminal-injection defenses and TLS policy. Documentation is honest to an unusual degree — known limits are stated rather than hidden.

**This review found no High-severity issues.** The findings are: one Medium (an operator-triggered availability bug where a live setting change permanently bricks inline-content requests until restart), a cluster of Low issues in the API contract layer (an invalid OpenAPI document, a JSON-B/Jackson mismatch resting on coincidences), CI gaps (Tolk never built in CI, a dead OWASP dependency-check, a stale CircleCI pipeline behind the README badge), and a handful of one-line consistency fixes. None blocks 2.0; the Medium is worth fixing before release.

| Severity | Count | Highlights |
|---|---|---|
| High | 0 | — |
| Medium | 1 | Live setting change vs frozen body-gate budget → permanent 503s |
| Low | ~20 | Contract validity, CI hardening, timing-uniformity edge, CLI session hygiene |
| Info | ~8 | Hardening nits, dead config, consistency |

---

## Project snapshot

- **What it is:** "PGP for the Cloud" — a small server ("stone") storing content encrypted per Circle, with a four-role model (System / Stone / administrator / Circle Administrator) and an explicit threat model (`accessories/design/SECURITY.md`). Since 2016; 2,193 commits; releases up to 1.2.0; 2.0 in development.
- **Stack:** Java 25, Jakarta EE 11, Jersey 4 REST, Hibernate (6.6 test / 7.4 via Quarkus BOM), Quarkus 3.40, PostgreSQL in production / H2 for tests, JUnit 5, and a Go CLI. Post-quantum key agreement (ML-KEM-1024 + P-384 hybrid). SBOM (CycloneDX) + Grype gates in CI.
- **Architecture:** `eds-api` (contract + `openapi.json`, enforced by a contract test) → `eds-core` (crypto, managers, persistence, sockets, rotation) → `eds-quarkus` (REST/deployment) → `eds-testing` (FitNesse + integration/load harnesses); `eds-cli` (Go) consumes the same contract.
- **Governance:** `accessories/design/` holds a rigorous design corpus (PLAN, SECURITY, REQUIREMENTS, FEATURES, RUNE, TOLK, E2E, STATUS) and an open-findings ledger (`FINDINGS.md`) with a severity taxonomy and "known limits" discipline. Requirements state the documents must suffice to rebuild the stone.

---

## Findings

### Medium

**M-1 — Raising `eds.data.max.inline.size` at runtime bricks every inline-content request with permanent 503s until restart**
`eds-quarkus/src/main/java/net/haugr/eds/quarkus/BodyReceiver.java:139`, `eds-quarkus/.../BodyLimit.java`, `eds-core/.../services/BodyCounter.java:112`, `eds-core/.../managers/SettingManager.java:385`

`BodyGate.forHeap(Runtime.getRuntime().maxMemory(), BodyClass.LARGE.limit(settings))` freezes the gate's LARGE pool and per-source share with the **startup** value, while `BodyLimit` and `BodyCounter` evaluate `limit(settings)` **per request** — and `SettingManager` explicitly allows the Stone Administrator to raise `eds.data.max.inline.size` (up to 64 MiB, default 10 MiB) live. Example: on a 512 MB heap the LARGE pool is ≈88 MB with a ≈44 MB per-source share; after raising the setting to 64 MiB the live limit (~90.6 MB) exceeds both, so *every* `addData`/`updateData`/`setSecrets`/feature-entry request with inline content is refused with `SERVICE_BUSY` (503, "try again shortly") — a message inviting retries that can never succeed until restart, with nothing logged explaining the disagreement. Lowering the value has the mirrored effect of silently keeping the old, larger budgets.

*Verified in this review:* the constructor-freeze vs per-request re-evaluation mechanism is confirmed in the code.

**Fix:** rebuild or clamp the `BodyGate` when the setting changes (the `AtomicReference<BodyGate>` in `BodyReceiver` is already a swap point), derive the gate's LARGE share from the live limit per request, or declare the setting restart-only and enforce that; also correct the misleading busy text. This is operator-triggered, not attacker-triggered — but it is the one finding here worth fixing before 2.0.

### Low — eds-core (crypto, auth, streaming)

**C-1 — First-setup MasterKey failures bypass the documented uniform-failure delay.** `managers/MasterKeyManager.java` (~736–742, ~1004–1010, ~637–650). The javadoc of `readSecretWhileLocked` promises that on an unclaimed stone *whatever fails is answered as a wrong secret after a fixed delay*. In the first-setup branch, `newMasterKey` calls `verifyEntropy` directly: it throws synchronously, with no `waitOutTheFailure` and likely a different return code. The leak is limited (entropy-too-low reveals nothing about a secret an attacker holds, and unclaimed stones are gated by the claim code), but it contradicts the stated timing-uniformity invariant. Route the weak-secret failure through the same wipe → `waitOutTheFailure` → `INVALID_CREDENTIALS` path as the source-read paths.

**C-2 — Expired/revoked stream places are reaped without revoking their streams.** `stream/StreamLimit.java` (~248–296, ~90–100). The expiry sweep `removeIf` drops an expired `Place` without setting `revoked()`, so the download/upload holding it keeps running unaccounted until its next DB access or write deadline. Between expiry and failure, concurrent streams can briefly exceed `eds.stream.max.downloads` and fair-share decisions use stale counts. Bounded by the write deadline, rate floor and transaction timeout. Fix: call `place.revoke()` before removing, so the stream ends at its next `enter()`.

**C-3 (Info) — Pre-auth Stone-Administrator name compared with early-exit `String.equals`.** `MasterKeyManager.java:1090-1094`. Not constant time; in practice drowned out by the deliberate PBKDF2 spend and failed-attempt counting on the same path. Optional: compare via `MessageDigest.isEqual` over the folded UTF-8 bytes, as the code already does for KCVs.

**C-4 (Info) — Content CSP allows inline styles.** `stream/ContentPolicy.java:33` has `style-src 'unsafe-inline'`. The served media types are a strict allowlist forced through `sandbox`; nothing needs inline styles. `style-src 'none'` is free hardening.

**C-5 (Info) — Write-limit backstop frees slots of transactions that are still live, and `Token.extend` has no ceiling.** `stream/WriteLimit.java` (~315–328). Deliberate backstop, documented; a transaction that indefinitely extends its own deadline can hold a DB connection while uncounted. Optional: cap how far `extend` may push `limit` relative to the transaction timeout.

### Low — eds-core (domain logic, rotation, status)

**D-1 — `StatusManager.createKey` skips the `saveChecked` pattern: a lost label-uniqueness race surfaces as a misleading 503.** `managers/StatusManager.java:202,211`; `model/CommonDao.java:258`; `ConflictFailures.java:61`. Every other creator in the codebase uses `dao.saveChecked(entity, …)` to convert the DB unique-constraint loss into a clean conflict answer; `createKey` pre-checks then saves plain. Two concurrent `createKey` calls with the same label let one transaction die on the constraint; `StatusBean` catches only `EDSException`, so `ConflictFailures` maps SQLState 23505 to `SERVICE_BUSY` (503, "try again shortly") — semantically wrong, since a retry deterministically fails with `IDENTIFICATION_WARNING`. ADMIN-only endpoint, no data exposure. Fix: one line, matching the established pattern.

**D-2 (Info, needs verification) — `CircleRotations.offer` leaks the RUNNING entry and the claim if the runner is not installed.** `rotation/CircleRotations.java:131-140`; `eds-quarkus/.../RotationRunner.java:64,98`. If `RUNNER.get()` is null (before `StartupEvent` or after `ShutdownEvent` with in-flight requests), the in-memory marker and claim are never released, silently blocking that Circle's rotation until restart. No reachable production path was constructed; a defensive cleanup around the null-runner branch would make the invariant airtight.

### Low / Info — eds-api & eds-quarkus (contract, REST layer)

**A-1 — The served contract uses lowercase `4xx`/`5xx` response keys, which are not valid OpenAPI 3.0.** `eds-api/src/main/resources/openapi.json:2214,2303` (+82 `4xx`, +41 `5xx` keys), from annotations like `MemberService.java:299,322`. OpenAPI 3.0.3 allows only 3-digit codes or `default`; the lowercase form matches neither 3.0 nor the 3.1 uppercase convention. Strict validators reject the document and some generators silently drop the keys, so generated clients have no model for the error body every endpoint actually answers with. Fix: emit concrete codes or `default` (or move to 3.1 with uppercase ranges), keeping the contract test in step.

**A-2 — eds-api models are annotated for JSON-B, but the server runs Jackson; the wire format rests on coincidences and an adapter that is never registered.** `eds-quarkus/pom.xml:86` (`quarkus-rest-jackson`) vs `eds-api/.../ByteArrayAdapter.java` (a `JsonbAdapter` no server code registers) and ubiquitous `@JsonbProperty`/`@JsonbDateFormat`/`@JsonbNillable`. Base64 of `byte[]` works only because Jackson's default coincides with the adapter's behaviour, and every `@JsonbProperty` name coincides with the bean property name. Any future switch to a JSON-B runtime, or a Java client built on eds-api with plain Yasson, silently changes `credential`/`data` to JSON number arrays. The contract test guards the OpenAPI text, not the mapper behaviour. Fix: commit to Jackson (drop the JSON-B annotations, or add a round-trip test against the real mapper), or switch to JSON-B and register the adapter.

**A-3 — An HTTP/2 body fully buffered before the pre-matching filter bypasses `BodyGate` accounting entirely.** `eds-quarkus/.../BodyReceiver.java` (~230, `hasBody` returns false when `request.isEnded()`). The bytes are held outside the "quarter of the heap" invariant and per-source shares are not charged. Bounded (body already arrived; `BodyCounter` still caps size at read time) — a leak of the accounting invariant, not a size bypass. Fix: take and give back the actual size synchronously in the `isEnded` case.

**A-4 — `EDS_DB_URL` is read from a narrower set of configuration sources than the other EDS settings.** `eds-quarkus/.../DatabaseSelection.java:103-106` reads only system property and environment, while `TlsKeySelection`/`PlainHttpSelection`/`SecureTransport` read the whole `Config` (including `.env`, which their javadoc advertises). A stone started with `EDS_DB_URL` in `.env` refuses to start with "No database is configured" — indistinguishable from a lost variable. Fix: read it through `Config` like the others, or document the difference explicitly.

### Low — CI, build hygiene, supply chain

**CI-1 — GitHub workflow runs without a `permissions:` block (it is present but commented out) and pins actions to mutable tags.** `.github/workflows/build.yml:8-9,20,96,130`. The job gets the repo's default GITHUB_TOKEN permissions; with legacy "read and write" defaults, a build executing arbitrary Maven plugin code holds a write-scoped token. All actions (`checkout@v4`, `setup-java@v4`, `sbom-action@v0`, `scan-action@v6`, `upload-artifact@v4`) are pinned to major tags, not SHAs. Fix: uncomment `permissions: contents: read`, pin to SHAs.

**CI-2 — OWASP Dependency-Check is configured but never runs anywhere.** `pom.xml:148,364-376`. pluginManagement never executes a plugin; no module declares it and neither CI system nor `eds.sh` invokes it. The only software-composition analysis that actually runs is Grype-over-SBOM. Fix: declare it in a periodic/nightly job, or delete the dead config so it doesn't imply a control that doesn't exist.

**CI-3 — The CircleCI pipeline is stale, weaker than the GitHub pipeline, and runs the tests twice.** `.circleci/config.yml:24-32`. Step 1 already runs the full lifecycle including tests; step 2 (`mvn test`) repeats surefire. It has none of the SBOM/Grype gates, no Tolk build, an unpinned base image, and a wildcard fallback cache key — yet the README badge (README.md:5) advertises exactly this weakest pipeline. Fix: run the lifecycle once with the SBOM profile, align the gates, or retire the badge in favour of the GitHub workflow.

**CI-4 — Tolk (eds-cli) is never built, tested, or scanned in CI.** `build.yml` has no Go job; neither CI system runs `go vet`/`go test`/`govulncheck` over ~15,800 lines of Go with a vendored dependency tree. Those gates exist only in the manual `./eds.sh` path. A contributor without Go never exercises any of it. Fix when the ops/CI freeze (FINDINGS R9-OPS-1/2) lifts: add a Go job to `build.yml`.

**CI-5 (Info) — Dead config entries in the root pom.** `dependencyManagement` still manages `net.haugr:eds-rest`, an artifact no module produces anymore (`pom.xml:196-201`); surefire's `<threadCount>10</threadCount>` is dead next to `<parallel>none</parallel>` (`pom.xml:436-437`). Delete both. Also, `distributionManagement` targets the sunset `oss.sonatype.org` with the deprecated `nexus-staging-maven-plugin` (`pom.xml:52-64`) — confirming known row R9-OPS-5.

### Low / Info — eds-cli (Tolk, Go)

**T-1 — The agent serializes all commands behind one lock held across outbound logins.** `eds-cli/internal/agent/agent.go:142-143,164-216`. `Server.answer` takes `s.mu` for the whole request, and the `session` op performs the stone login inside that lock with a 60 s timeout. One unreachable stone blocks every other command's agent request — including the `ping` used for startup detection — so a dead stone can make concurrent `tolk` invocations time out or misreport agent state. Fix: keep the lock for state access only; perform the login outside it.

**T-2 — Superseded session tokens are never logged out.** `internal/service/stone.go:189-197`, `internal/service/access.go:289-304`, `internal/agent/agent.go:285-296`. On 401-renewal and agent re-login the old token is silently overwritten without a logout; the losing goroutine in a double-create race also discards a fresh token. Orphaned sessions linger until expiry and count against `eds.session.max.per.member` (default 10), so heavy renewal can evict the member's other devices' sessions. Fix: best-effort `Logout(ctx, old)` before overwriting. (Distinct from known row R9-TOLK-5, which is about sessions outliving `tolk logout`.)

**T-3 — Pre-seeded Node tarball for the Rune build is never checksum-verified (needs verification).** `eds.sh:676-685`. Once `node-vX-linux-<arch>.tar.gz` sits in Quinoa's cache, any later build trusts it (`[[ -s … ]] && return 0`) without re-validating against the official `SHASUMS256.txt`; the filesystem becomes the integrity boundary for the component that builds/serves Rune. Verify whether Quinoa checksums a pre-seeded hit; if not, check the archive before `mv .part → name`.

**T-4 (Info) — `tolk cp` applies neither the download size limit nor the announced-length check that `get` has.** `internal/commands/transfer.go:630-689`. Memory-safe (never buffered), but a lying stone can stream unbounded bytes. Wrap with `safefile.Bound` for symmetry.

**T-5 (Info) — `fanOut` head-of-line blocking across simultaneous room sends.** `internal/commands/transfer.go:566-575`. Unbuffered pipes + sequential writes mean one stalled upload blocks delivery to all other rooms until cancellation. No corruption; per-writer buffering or bounded per-upload goroutines would fix it.

### Low / Info — testing & docs

**X-1 — Test-stone claim code is passed on the command line.** `eds-testing/src/test/java/.../load/TestStone.java:186`, `.../fitnesse/FitNesseSuiteIT.java:92`. The one-time claim code is world-readable in `ps`/`/proc` for the whole startup window on shared build hosts, compounding known row R9-OPS-4 (test stones listen on all interfaces). The environment-variable fix R9-OPS-4 prescribes removes both halves.

**X-2 (Info) — Administrator credential duplicated across two sources of truth.** `eds-testing/src/main/java/.../ControlEds.java:62` vs `eds-testing/FitNesseRoot/EDS/Setup.wiki:17` — each side comments that they "must match"; nothing enforces it.

**X-3 (Info) — Test-harness credential strings that collide with session aliases are reinterpreted.** `EDSRequest.java:100-106` checks stored session names before treating the string as a passphrase; a colliding passphrase silently authenticates as the session. Require an explicit marker.

**X-4 (Info) — README badge advertises the weakest pipeline** (see CI-3).

---

## Coverage gaps (security-critical areas without automated tests)

1. **Tolk's 20 test packages never execute in CI** (CI-4) — the single largest gap; the hardening suite itself (`hardening_test.go`, `refuse_test.go`, `safefile`, `stonetls`) is excellent but only runs when a human builds locally.
2. **The MasterKey lifecycle of `eds.sh`** (`generate --next` / `rotate` / `finish` / `load`) has no automated test; eds.sh is only grep-inspected from eds-core. A broken rotation flow surfaces only in a manual drill.
3. **No CI run of `eds-testing`'s `-Pit`/`-Pload` profiles** — claim/rotation/recovery race coverage on PostgreSQL runs only when invoked manually (documented, but worth noting).
4. **Mapper behaviour is untested** (A-2): the contract test pins the OpenAPI text, not the actual JSON serialization.

---

## Strengths

The consistent picture across all four review passes — worth stating, because it is rare:

- **Crypto and key hygiene.** Sound layered constructions: ML-KEM-1024 + P-384 hybrid KEM, double-wrapped keys (passphrase inner, MasterKey outer), HKDF-derived subkeys with context-binding AADs, deterministic per-chunk nonces bound to the key version, HMAC row seals, 256-bit `SecureRandom` session tokens stored only as a MasterKey-keyed lookup hash. Secrets are wiped on every path; no secret material reaches logs anywhere in the core.
- **Authorization discipline.** The `confirmTrustee`/`confirmTrusteesAndWriteStoredBytes` pattern re-validates authorization and the exact Circle-Secret version under held row locks in one centralized lock ordering, closing rotate-while-write and demote-while-write windows that most systems get wrong.
- **Pre-auth MasterKey handling.** Single-flighted URL reads, no request-supplied host on a claimed stone, private-address blocking (model SSRF hygiene), timing-uniform failures on the locked paths (one gap found, C-1).
- **DoS controls.** Layered and fair: body-gate pool accounting where holding memory costs bandwidth, pace floors + deadlines, stream fair-share revocation, per-sender budgets — each with bounded timers.
- **The Go CLI.** Open-before-trust file handling (no TOCTOU), resume guarded by part-file + ETag sidecars, terminal-injection stripping of C0/C1/CSI/OSC/bidi/invisibles applied to every stone-supplied string, TLS 1.3-only with PQ curve preference, and the agent stripping `EDS_CLAIM_CODE`/`TOLK_ALLOW_HTTP` from its inherited environment.
- **Self-aware infrastructure.** FitNesse suites in every build, a contract test pinning the Go client to `openapi.json`, SBOM/Grype gates failing on High/Critical, claims provably collision-free by construction, and rotation machinery that fails toward MORE rather than silently re-wrapping.
- **Honest documentation.** SECURITY.md states "known limits" and "deliberately not defended" sections explicitly; the four-administrator model is precisely separated; the FINDINGS.md ledger makes review debt visible instead of buried.

---

## Recommendations, in priority order

1. **Fix M-1 before 2.0** — clamp/rebuild the `BodyGate` on setting change or make the setting restart-only (small, contained change in `eds-quarkus`).
2. **Cheap consistency fixes** (one-liners): D-1 (`saveChecked`), C-2 (revoke on expiry), A-1 (contract response codes), CI-1 (permissions + SHA pinning).
3. **Decide the contract story** (A-2): commit to Jackson and drop/round-trip-test the JSON-B annotations — this removes a silent landmine for every generated client.
4. **Batch the CI items into the parked ops pass** (CI-2, CI-3, CI-4, CI-5, X-1), which the project has already planned (FINDINGS R9-OPS-1/2) for when Tolk is finalized.
5. **Add a checksum check for the cached Node tarball** (T-3) after verifying Quinoa's behaviour.
6. **Fold the remaining Low/Info items** into FINDINGS.md using the project's existing ID conventions, so they stay governed like the eight prior rounds' findings.

## Relation to the project's own findings ledger

All known open rows in `accessories/design/FINDINGS.md` (including AUTH-8, HTTP4-2, R10-* and the parked ops/CI section) were treated as known and are not re-reported. New findings above cross-reference known rows only where they share a root cause (X-1 ↔ R9-OPS-4, T-2 ↔ R9-TOLK-5, CI-5 ↔ R9-OPS-5). Suggested new IDs continuing the project's convention: M-1 as `BODY-1`, A-1/A-2 as `CONTRACT-1/2`, D-1 as `R11-STATUS-1`, C-1 as `R11-AUTH-1`, C-2 as `R11-STREAM-1`, the CI rows as `R11-OPS-*`.
