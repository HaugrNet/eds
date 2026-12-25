# R20-LIB-5 — design review R2

Reviewer: a fresh agent which took no part in the design. Model: claude-opus-4-8.
Date: 2026-12-25. Reviewed: `R20-LIB-5-DESIGN.md`, rows R20-LIB-1..-7 and R18-HTTP-1,-2,-4
of `FINDINGS.md`, `UPGRADE-PLAN.md` (A1), `DOD-LEVELS.md` (R2, G2, the rules of every fix).
Code: `git archive iteration/R20-LIB-1` (tip `e34892e1`), built and run in an isolated copy.
Probe scripts kept in `.claude/scratch/lib-5/` (`start-stone.sh`, `probe_a.py`, `probe_b.py`).

## Verdict

**Accepted with the changes listed below.** The version set is right, the overrides land cleanly
(one version each, no mix, nothing left on the old release), and the format-string fault is real on
the base and gone on the new stone. But two things the design rests on did not hold when tried:

1. **The check as designed fails on a clean, correct build.** `requireUpperBoundDeps` with the
   Jackson parts in `<includes>` fails even with the correct pins, because
   `resteasy-reactive-jackson:3.40.2.1` declares `jackson-databind:2.22.2` in its own POM, above our
   2.21.10. The rule compares against the highest *transitively declared* version, not against the
   BOM — so it is the wrong tool for the Jackson pin. Netty and Vert.x are fine.
2. **Probe B does not reproduce R20-LIB-6 on the base.** On the old stone the endless upgrade body is
   accepted and discarded; the heap stays flat. The "before" never shows the fault, so acceptance
   criterion 2 cannot be met for B and the High rating of R20-LIB-6 is unproven — exactly the case the
   design's own probe note anticipated ("If 'before' does not show it, R20-LIB-6 is rated again").

Neither is a reason to drop the ticket; both are fixable at L2 before G2.

## Probes — old stone vs. new stone

Both stones built with `-Dstone ... package -DskipTests`, run on the loopback, `-Xmx512m`,
`-XX:MaxDirectMemorySize=128m`. Plain 28520/28530, TLS 28521/28531, management 28522/28532.

| Probe | Old stone (4.1.140 / 4.5.36 / 2.21.8) | New stone (4.1.142 / 4.5.38 / 2.21.10) | Real / fixed |
|---|---|---|---|
| **A1** `:%s`, plain 8080 | GOAWAY error 9 `Error decoding headers: Format specifier '%s'`, connection closed | RST_STREAM error 1, stream only; PING still answered, connection lives | real → fixed |
| **A1** over TLS (ALPN h2) | same GOAWAY, connection closed | same RST_STREAM, PING answered | real → fixed |
| **A1** on management 9000 | same GOAWAY, connection closed | same RST_STREAM, PING answered | real → fixed |
| **A2** `:%10000000%`, 5 frames/conn | first frame ~97 ms, GC concurrent-mark cycles run during the probe (allocation happens) | 1–3 ms per frame, no GC triggered | real → fixed |
| **B** h2c upgrade, window 0, 64–128 MB chunked, paths `/api/v1/x;y`, `/api/v1/authenticated`, `/does-not-exist` | body "all taken", but **heap flat**: committed ~106 MB, used ~30 MB, live `byte[]` ~8.6 MB unchanged before/held/closed; server answers `101 Switching Protocols` then h2 frames | identical: heap flat | **not reproduced** on either |

Startup on the new versions is clean: both databases UP, health UP, no new WARN/ERROR (the two WARNs
— test certificate near expiry, JPA `unsupported-properties` — are present on the old stone too).

## The overrides (acceptance criterion 1)

Read from both uber-jars (`META-INF/io.netty.versions.properties`, the Jackson and Vert.x
`pom.properties`, `META-INF/vertx/.../version`):

- New jar: Netty **4.1.142.Final** on all 28 artifacts; Jackson core/databind/annotations and the four
  datatype/module parts **2.21.10** (annotations is `2.21`, its normal scheme); the six `io.vertx`
  parts **4.5.38**. No `4.1.140`, `4.5.36/.37`, `2.21.8` anywhere. No `netty 4.2`, `vertx 5.x`,
  `jackson 2.22/2.23` leaked (the `5.5.0` in the jar is `quarkus-http`, unrelated).
- Old jar: the pre-upgrade set, for comparison.
- No two versions mixed; the `io.netty:netty-bom` + `jackson-bom` imports and the six single Vert.x
  entries, placed before the Quarkus BOM import, resolve as intended.

Criterion 1 **met** for the shipped jar. `dependency:tree` and the deployment class path were not
diffed line by line (reasoned: the overrides are in `dependencyManagement`, so the deployment
artifacts follow the same versions).

## The check (acceptance criterion 3) — tried

Added the design's `maven-enforcer-plugin` 3.7.0, phase `validate`, `requireUpperBoundDeps`,
`excludedScopes` = `provided` only, and varied the `<includes>`:

| includes | correct pins | `-Dversion.netty=4.1.139.Final` | `-Dversion.vertx=4.5.35` |
|---|---|---|---|
| Netty + Vert.x + Hibernate/H2/driver | **PASS** (exit 0) | **FAIL** (`netty-codec-http`, `-http2`) | **FAIL** (`vertx-core`, `vertx-web`) |
| + jackson-databind / jackson-core | **FAIL on a clean build** | — | — |

The Jackson failure report: `jackson-databind:2.21.10 ... (version managed from 2.22.2)` via
`resteasy-reactive-jackson:3.40.2.1`. So for Jackson the rule can never be satisfied in this tree —
the Quarkus artifact asks for 2.22.2 regardless of our pin (the BOM then manages it down to 2.21.8;
we take it to 2.21.10). The design's statement that the rule "compares the resolved version with the
one each library of the Quarkus BOM asks for" is **wrong**: it compares against the highest declared
transitive version. H2 and the driver (test scope) are checked and pass with `excludedScopes=provided`,
as the design intends.

Criterion 3 is **met for Netty, Vert.x and the DB pins**, **not met for Jackson** as written.

## Changes required before G2

**C1 — the check must not include the Jackson artifacts.** In "The change, file by file", the
`<includes>` must list only Hibernate, H2, the PostgreSQL driver and the Netty and Vert.x parts —
**not** `jackson-databind`/`jackson-core`. Strike "and Jackson" from "the Netty, Vert.x and Jackson
parts in the JAR" and add a sentence: *"The Jackson parts are not in the check: `requireUpperBoundDeps`
compares against the highest transitively declared version, and a Quarkus artifact
(`resteasy-reactive-jackson`) declares a Jackson newer than its own BOM manages, so the rule fails on
a correct build. The Jackson pin is guarded otherwise."* Then decide the "otherwise": either accept
that the Jackson pin has no automated guard (a manual note in `PLAN.md`), or add a small guard that
does work (a test that reads the shipped `jackson-core` version and fails below a floor). This also
narrows R20-LIB-2: as designed it closes the drift guard for Netty, Vert.x and the DB pins, not for
Jackson. This is an owner-visible point.

**C2 — R20-LIB-6 must be re-proven or re-rated.** Probe B does not fail on the base, so it cannot be
the failing case acceptance criterion 2 names, and the High rating is unproven. Before G2, either
(a) supply a corrected reproduction that actually grows the old stone's heap (and show it gone on the
new one), or (b) re-rate R20-LIB-6 to what the evidence supports — at most a reasoned/provisional item,
and note that HTTP/1.1-only (R18-HTTP-4) and the nginx front already remove the clear-text h2c path.
Amend acceptance criterion 2 so it does not require "B fails on the base" while B does not.

**C3 — reword R20-LIB-5 to the measured behaviour.** "a header of about 15 bytes costs about 100 MB
of heap" was not observed: a bare `%s` triggers GOAWAY and closes the connection; a width specifier
drives per-frame allocation (tens of MB, reclaimed by GC), repeatable per connection. The fault is
real and anonymous, before any filter, on the plain, TLS **and management** ports — keep High on that
basis, but state the measured effect, not the 100 MB figure.

## What is sound (no change)

- Option 4 over 0–3; the version set (latest finals, ahead of the BOM); no Vert.x BOM, six single
  entries; BOM import order; `-Xmx` not touched.
- The "what else changes" analysis matches the jars: no two-version mix, no removed method reached.
- Size, undo, the documents list, the HTTP/1.1-only split into its own ticket.

## What was run vs. read

- **Run:** built old and new stone; probes A1 (plain/TLS/mgmt), A2, B (three paths, up to 128 MB) on
  both; jar version extraction on both; the enforcer with correct and lowered pins and with/without
  the Jackson includes; both stones started and health-checked on the new versions.
- **Read only / reasoned:** `openapi.json` and client byte-identity (criterion 5); the SBOM and Grype
  (criterion 6); the KeyUpdate CVE (needs its own TLS client; closed by version).
- **Not completed:** the narrow HTTP/TLS/socket/body `@QuarkusTest` suite on the new versions — the
  isolated copy cannot run those classes without `install`, which would collide with the live
  R20-LIB-1 gate's shared local repository. This "stays green" check belongs to L3/L4 on the full
  gate, where the implementer runs it. The gate state file was checked before every build and start.

## What became of the changes (added after the review, not by the reviewer)

- **C1:** the observation is confirmed by a build, the reason in part. `resteasy-reactive-jackson` 3.40.2.1 asks for `jackson-databind` 2.22.2, not in its own POM but
  through its parent, which imports `jackson-bom` 2.22.2. Only `jackson-databind` is affected. `jackson-core` takes its version from the same property and passes, so it stands
  for Jackson in the check, and no other guard is needed.
- **C2 and C3:** decided by the coordinator: the published faults are not rebuilt, the probes leave the proof plan and the criteria, and the ratings stay as the projects of the
  libraries gave them, by reading.
- **Not seen by the design or this review:** the JAR with Rune also holds `vertx-web-client`, brought by Quinoa, which the six single entries left on 4.5.36. It is the seventh entry.
