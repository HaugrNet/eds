# R20-LIB-4: the database libraries

Step A2 of `UPGRADE-PLAN.md`, approved by the owner. Rows R20-LIB-4 (the PostgreSQL driver), R9-OPS-3 (one Hibernate for the
tests of `eds-core` and the jar) and R20-LIB-10 (SLF4J and JUnit at the version of the BOM, and in the check).

## What changes

Looked up on Maven Central on 2026-12-25; no pre-release is taken.

| Library | Before | After | Latest release |
|---|---|---|---|
| PostgreSQL driver | 42.7.14 | 42.7.15 | the same |
| Hibernate in the jar | 7.4.17 | 7.4.18 | the same (8.0.0 has only candidates) |
| Hibernate in the tests of `eds-core` | 6.6.40 | 7.4.18, the same property | the same |
| H2, with `quarkus.datasource.h2.db-version` | 2.5.252 | **2.5.252, it stays**, see below | 2.6.260 |
| Yasson (tests of `eds-core`) | 3.0.4 | 3.0.7, in the group `org.eclipse.yasson`; the old group ends at 3.0.5 | the same (3.1.0 has only milestones) |
| SLF4J API | 2.0.17 | 2.0.18, the version of the BOM | 2.0.20, with step A4 |
| JUnit in `eds-quarkus` | 6.1.3 | 6.1.3, which is the version of the BOM; new in the check | the same |
| JBoss Logging, Byte Buddy (tests of `eds-core`) | 3.6.1, 1.18.3 | 3.6.3, 1.18.14: what Hibernate 7.4.18 (Byte Buddy) and its hibernate-models 1.1.2 (JBoss Logging) ask for and what the jar has | - |

- **H2 2.6.260 was tried and is not taken.** Five tests of `eds-core` which delete a Circle with content were red (`RotationLockOrderH2Test` three,
  `AuthorizationRaceH2Test` two): the cascade from the Circle removes a folder and what is in it, and H2 refuses the folder because of the foreign key
  `metadata_parent_fk` of a row which the same cascade removes. The same with plain JDBC and two tables: a parent and one child are refused by 2.6.260 and
  deleted by 2.5.252. 2.5.252 is what the BOM names. It is only the test database, but it is in the jar.
- **One property**, `version.hibernate-core`, also for `hibernate-graalvm` and `hibernate-jcache`, which the extension of Quarkus brings.
  `version.hibernate-core.quarkus` goes.
- **The check** of the versions (`maven-enforcer-plugin`, `eds-quarkus`) also compares `slf4j-api` and `junit-jupiter-engine`. `slf4j-api` gets
  the scope `compile` in `eds-quarkus`: it is in the jar, and the check leaves out `provided`.
- **Tests:** `FakeEntityManager` and `FakeQuery` get the methods of JPA 3.2. Four test classes use the successors of two methods of the
  `SessionBuilder` which Hibernate 7 deprecates.
- JUnit 5.13.1 of `eds-api` and `eds-core` stays: 6 is a new major version and belongs to step A4.
- **One thing an operator can see:** driver 42.7.15 refuses a connection whose URL has no `sslmode` and another value than `true`, `false`
  or nothing for `ssl` (tried: `ssl=require`, `ssl=verify-full`, SQL state 08001). Before, such a URL connected without a promise of TLS. We document `sslmode`; `RUNNING.md` says it.
- **No production code.** The compiled classes of `eds-core` are byte for byte the same against 6.6.40 and against 7.4.18.

## What depends on each library

| Library | Depends on it |
|---|---|
| Driver | both jars (our pin wins over the BOM); `PostgresPeers` (`getNotifications`), `EncryptedDataStore`; every PostgreSQL test |
| Hibernate | both jars; the Quarkus extension, which is built on inner classes of 7.4.17; the ten sealed entities, the DAOs, `WriteLimit`, `ConflictFailures` (class names and SQL states) |
| H2 | both jars (test stone only); the dialect, through `db-version`; the unit tests |
| SLF4J | both jars; Logback 1.5.30 in the tests of `eds-core` |
| Yasson | tests of `eds-core` only |

- **Containers:** none names one of these; they take the jar. **SBOM:** made from the build, so it follows; that it leaves H2 out is R20-LIB-7. That it
  listed Hibernate 6.6.40 should end with the one property (reasoned; the SBOM is made in the gates).
- **Documents:** `PLAN.md` names versions in the table of the choices, in "S1: Storage access" and at the reactor order. `RUNNING.md` names no version.
- Callers and writers: no production method, field or table is touched, so there is no list of CodeQL. The fakes are
  called by tests only.

## What Hibernate 7.4 does differently from 6.6.40

Read in the migration guides of 7.0 to 7.4. The stone has run on 7.4 all along: only the tests move. **No test of `eds-core` was red because of
Hibernate** (3,467 tests, on PostgreSQL 18 and H2).

| Difference | Here |
|---|---|
| JPA 3.2 in place of 3.1: new methods of `EntityManager` and `Query` | the two fakes |
| `statementInspector(StatementInspector)` and `connectionHandlingMode` deprecated | replaced in four test classes |
| Native queries give `java.time` in place of `java.sql` types | no test looks at the type of such a value |
| `refresh` and `lock` of a detached entity are refused | neither the code nor a test does it, or it would have failed |
| Failures of the database are told apart better; `LockAcquisitionException` now is a `PessimisticLockException`; a timeout which rolled the transaction back is a `PersistenceException` | `ConflictFailures` reads names and SQL states of the whole chain of causes |
| H2: `SKIP LOCKED`, `NOWAIT` and `WAIT` are now used | the job of the MasterKey asks H2 for `FOR UPDATE SKIP LOCKED` too (the statement was read in a run); the comment of a test said otherwise. `PLAN.md` still does: R20-DOC-4 |
| `getSingleResult` no longer folds equal rows into one | no test met it |
| 7.4.17 to 7.4.18: two classes, a fetch of nested to-one parents and the dirty check of `@Version` | the stone has no `@Version` |

## Options

1. **Accept and document.** The driver keeps published faults, and the tests keep proving another Hibernate than the one we ship. Rejected.
2. **Only the driver.** Smallest, closes one row of three. Rejected: the lock and seal tests should prove the driver together with the shipped Hibernate.
3. **Chosen: all of A2.** One gate instead of three. New surface: none in locks, answers, settings or schema.

## Criteria

1. Both jars hold driver 42.7.15, Hibernate 7.4.18.Final, H2 2.5.252 and SLF4J 2.0.18. Proof: the classes in `eds-rune.jar` and
   `eds-stone.jar` compared by checksum with the published libraries.
2. `eds-core` is tested on the Hibernate, Byte Buddy, JBoss Logging and JPA API which the jar has. Proof: the dependency tree against the jar.
3. The build fails when one of Netty, Vert.x, Jackson, Hibernate, H2, the driver, SLF4J or JUnit is set lower. Proof: tried with each; on the base SLF4J 2.0.17 and JUnit 6.1.2 pass.
   A version which is lower than ours but equal to the BOM passes, as the check is meant (Vert.x 4.5.36 passes, 4.5.35 fails).
4. No test is lost: the number by module and the skipped ones are those of before. Proof: compared by class.
5. The lock, race and seal tests are green on PostgreSQL 16 and 18.
6. No production code and no contract changes. Proof: the diff; the class files compared; `OpenApiContractTest`.
7. The advisories of the driver are **not** tried; the update is the answer.

## Way back

Revert the commits. No data, schema, setting or contract changes, so an older stone reads the same database. The driver and
Hibernate can each be set back alone, but not below the BOM (the check), so not Hibernate below 7.4.17.

## Documents which must say this

- `PLAN.md`, the table of the choices: one Hibernate, 7.4.18; the check has SLF4J and JUnit.
- `PLAN.md`, "S1: Storage access" and the reactor order: the driver is 42.7.15 and never older than in the BOM.
- `RUNNING.md`, the database on another host: `sslmode`, not `ssl`.
- `UPGRADE-PLAN.md`: chapter 7, row 1, SLF4J and JUnit are in the check; chapters 1 and 3, why H2 stays.
