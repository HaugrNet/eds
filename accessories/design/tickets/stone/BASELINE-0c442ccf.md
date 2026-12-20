# Baseline 0c442ccf (2026-12-18)

Source: fresh baseline ordered by the owner (2026-12-17). Working paper.
Model: Sonnet 5.5 (claude-sonnet-5-5). Baseline reviewer: subagent adce8d7b (read-only, by reading, ran no test).
Environment: GOTOOLCHAIN=go1.26.12 (the machine's Go 1.26.8 fails the Grype gate on Tolk); podman storage path repaired.

## Tests (tree clean at 0c442ccf)
- eds.sh build --test --no-sonar --sbom: green (Maven 15m, stone alone 7m, flow 401 checks, SBOM, Grype: no High/Critical).
- -Pit install: 4232 tests, 0 failed, 0 errors, 9 skipped (8 H2 variants skipped on "database does not lock the
  parent row of a foreign key" / 1 NameFormsTest without -Dconfusables); EdsStoneTest 3/3 in its own run.
- Sonar: quality gate OK; new violations 0; new coverage 96.2 (rule 98, gate 95: information for the owner);
  duplication on new code 0.57; no degradation against sonar-baseline.prev.json.
- Load (15 min, information only): 16 users pool 40: 2,830,845 requests, 783 expected, 0 FAILED; realistic
  10 users: 28,138 requests, 771 expected, 0 FAILED.

## Before list (B) from the baseline review (none High/Medium; green light with conditions)
1. Low: IdCaseFilter:66 `getBaseUri()` is unguarded like :62; a fix of :62 alone still gives 500 for an upper-case id path.
2. Low (suspicion): other bad Host values may also make getRequestUri() throw.
3. Info: MasterKeyManager.checkStoneAdministrator (1103-1111) answers 401 on purpose before authentication (does not reveal who the Stone Administrator is); must NOT become 403.
4. Low: MasterKeyRotationManager.perform:161-164 answers 401 for a Session/recovery credential; requirePassphrase elsewhere answers 400.
5. Info: deleteMember with an own id by a non-Stone-Administrator gets 405.
6. Low: ProcessDataManager:221 nameUsed(name) fires for metadata_unique_name_key too (two texts, same code).
7. Low (suspicion): CommonDao.saveChecked/flushChecked/refusal pass no constraint name; MediaManager:243-245 has the same pattern; UPDATE at :221 can only hit metadata_parent_fk.
8. Info: SettingManager.perform wipes the credential late for a read request.
9. Info: IdCaseFilter lower-cases every UUID-shaped segment, also on non-API paths (documented).
Already rows: R15-HTTP-1, R15-AUTH-3, R15-DATA-2.
