# R20-LIB-1: review of the design (R2)

**Verdict: accepted with the five changes below.** The versions, the pins and the test are right. None of the changes touches the solution.

## Changes

1. **The driver: the text on 42.7.15 is wrong** ("low and medium, need a hostile database"). 42.7.15 (2026-11-23) mends three advisories rated
   **High** which 42.7.14 still has:
   - CVE-2026-134843: an unchecked exception in the middle of a request leaves a half-written message on the connection, and bytes of an uploaded value can
     then run as SQL. Known triggers: a stream without a length which is sent again, or a stream which throws. The one `setBinaryStream` of the stone
     (`EncryptedDataStore` 433) gives a length and a stream over a byte array, so **no known trigger is reached** (read, not tried).
   - CVE-2026-134844: catalog queries can run objects of another database role. Needs such a role with rights in the database of the stone.
   - CVE-2026-134845: `ssl=` with another value than `true`, a `service`, or a second `setUrl()`. `RUNNING.md` documents `sslmode=verify-full`, which is not named.

   Correct the text and list a ticket of its own: driver 42.7.15, which `version.postgresql` alone decides. Not in this ticket (requirement 2: one release).
2. **Criterion 5a, new:** the PostgreSQL tests of eds-core also run at the gate with `-Dversion.hibernate-core=7.4.17.Final`, on the final commit. The gates run them on
   6.6.40 only. `PostgresLockModeTest` proves `FOR NO KEY UPDATE`, but on 6.6.40, and no test of eds-quarkus takes a lock on PostgreSQL. R19-MK-1 needs the same run.
3. **Criterion 7:** the PostgreSQL stone is also started on a database which 3.40.1.1 wrote, logs in, reads and writes; then 3.40.1.1 again on the same
   database, as "Undo" claims it. I ran this once (below); the gate repeats it on the final jar.
4. **Vulnerabilities, add:** CVE-2026-133442 (Hibernate, High, mended in 7.4.17; `json_*` functions on MySQL and MariaDB, not used) and CVE-2026-107912
   (`quarkus-vertx-http`, High, mended since 3.40.1.2; needs `quarkus.management.auth.enabled`, which the stone does not set although it has the management port).
5. **If 3.40.2.1 is chosen:** `version.quarkus`, criteria 2 and 9 and the documents name it, and the full gates run on it. So far only the test of fault B and the
   probes did. `.grype.yaml` line 18 names 3.40.1.2 today, which criterion 9 does not list.

## Answers

1. **Versions.** Complete: no other module, script, CI file, container file or generated client names one. The BOMs of 3.40.2 and 3.40.2.1 differ in the version of
   Quarkus only. I read the versions out of jars I built: before 3.40.1.1, 4.5.35, 4.1.139, 7.4.9, 2.4.240, 42.7.13; after 3.40.2, 4.5.36, 4.1.140, 7.4.17, 2.5.252, 42.7.14.
2. **Hibernate, H2, driver.** In the diff of 7.4.9 to 7.4.17 nothing changes locks, flush order, listeners, `@DynamicUpdate` or eager loading for what the stone uses.
   - **Run:** the built stones on PostgreSQL 18 with every statement logged. The old and the new stone, doing the same work, sent the same 95 different
     statements, `FOR NO KEY UPDATE` and `FOR SHARE` in the same numbers. `SKIP LOCKED` was not in this run; the trial of the design has it on 7.4.17.
   - **Run:** old, new, old stone on one database: login, sealed rows and content were read each time, no new WARN or ERROR.
   - **H2:** the release notes name no change of the file format; the trial of the design opened a file both ways. `RUNNING.md` 2160 names "a development H2 file" only to say
     that it is made anew. The stone selects H2 in memory only.
3. **3.40.2.1: recommended.** Both advisories are confirmed by Quarkus: critical, 3.40.0 to 3.40.2 (and 3.40.1.1), mended in 3.40.2.1. They need
   `quarkus.http.auth.permission` with a permit rule limited to methods, or the Keycloak enforcer. The stone has neither, no security extension, no rule in the
   properties, and no `quarkus.management.auth`. So it is not affected, and the new refusal of 3.40.2.1 sits in a handler the stone does not install. It is still the better target:
   one small change, no second update of the deepest layer, no critical entry in a scan later. Grype (database of 2026-12-25) does not know these advisories yet, nor those of 42.7.15.
4. **The test.** Right, and stable here:

   | Code | Result |
   |---|---|
   | 3.40.1.1 | fails, 8 threads, 4 of 4 |
   | 3.40.2 | passes, 4 of 4 |
   | 3.40.1.1 **without** the unfinished request | passes: it fails for fault B only |
   | 3.40.1.1 with the filter of R18-HTTP-2 (prototype) | still fails |
   | 3.40.2 with that filter | passes |
   | 3.40.2 with four other test classes of slow and closed connections | passes |
5. **Criteria and documents.** Enough with the changes above. eds-testing, the two stones, the image, TLS and the load are left to the gates; that is right, as
   criteria 5, 7 and 10 name them, but the **container image** is in no criterion: build it and wait for its health check (add to 7).

## Only read

The sources and notes of the libraries, the advisories, the results of the full suites (from the logs of the design). HTTP/2, TLS and the WebSocket were not tried again.
