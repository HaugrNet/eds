# EDS backend review, 15 December 2026

Reviewed `c378fe73` against the findings at `c659d488` and the intervening backend changes. The [open register](FINDINGS.md#backend--stone) remains the source of current status.

**Backend sequencing.** The owner [parked R11-AUTH-2](FINDINGS.md#parked) for a separate fix after all other backend issues are resolved. The proposed fix requires no API or model changes, so client work can begin while the final backend fix is underway.

**Review result.** No new backend issue surfaced. R11-AUTH-2 remains open at Medium severity because a rare overlap during MasterKey replacement can undo a successful invitation acceptance.

## Invitation acceptance during MasterKey replacement

The nine H2 invitation race tests passed. They cover reissuing invitations, a different writer from the MasterKey flip. All 57 ordinary MasterKey rotation tests also passed.

I added a temporary synchronization point to the H2 fixture in a separate copy. To repeat the test using `MasterKeyRotationTest`:

1. Create the pending guest with `populate()`, start replacement and commit the setup. Commit each job step separately and clear the persistence context between steps.
2. Pause `flip` after it selects the pending guest and before it sets the expiry. On a separate thread and EntityManager, accept the invitation through `ManagementBean.processMember` and commit. Clear that context and verify the guest's private key field no longer contains the invitation marker.
3. Resume the flip and let the job finish. Read the same guest again in a fresh context. The marker returned. Counting unexpired invitations would miss this failure because the flip also expired the row.
4. Repeat with `lockMemberIfThere`, a refresh and a check of the marker before changing the row. The guest stayed accepted. This temporary change tested the proposed fix only. The checkout still has the original implementation.

For the permanent test, also verify login with the accepted passphrase and access to the invited Circle. Keep the existing check that genuinely pending invitations expire.

## Closures confirmed

These rows had already left the open register. Each group below has supporting code and regression coverage in this run.

| IDs | Evidence |
|---|---|
| R11-DATA-1 | Metadata patches lock and refresh the object. H2 tests preserved a concurrent rename, folder move and Name Key. |
| R11-DATA-2 | Two concurrent first uploads with `If-None-Match: *` stored one version and refused the other. The guarantee requires the header. |
| AUTH-8, R9-AUTHZ-3 | Refusal tests checked the total derivation count for unknown, locked and lower-cost accounts. Login delay tests covered the upper bound. |
| R10-AUTH-2, R10-TEST-2 | Reissue locks and refreshes the expired invitation. Recovery tests selected the correct session even with an earlier one present. |
| R9-AUTHZ-2 / R10-AUTH-3 | Status key creation and withdrawal require the Stone Administrator. Duplicate label handling remains separate under R11-STATUS-1. |
| R9-FEAT-1 | Concurrent creates admitted exactly seven folders, three Circles or four feature folders at their respective ceilings. |
| R9-FEAT-3, R9-FEAT-4, R10-FEAT-1 | Data requests respect entry age. Replacement uses the supplied reference, stale adds after feature recreation are refused and reserved feature names are rejected. |
| R9-CRYPTO-2, R9-CRYPTO-3, R9-CRYPTO-4 | Failed rotations back off from 30 to 300 seconds. Startup distinguishes an empty database from existing accounts or Circles. The initial replacement wait and writer delay are both 90 seconds. |
| R10-DATA-1, R10-HTTP-4 | A request caught by account rekeying gets a busy response. Upload rollback uses a fixed message. |

## Other open work

- **R11-HTTP-1** reproduced at the gate. On a 512 MiB heap the original gate gave one source 44 MiB. A single 45 MiB reservation failed even with the whole pool idle. A gate initialized for the larger limit accepted it. Test a live increase with an in-flight request so its reservation is still accounted for.
- **R9-HTTP-2** still applies to the shared stream limit. **R9-HTTP-10** still has unguarded timer submissions in `SocketHub` at lines 382, 395 and 1441.
- **R10-TEST-1** stays open. H2 results cannot settle the intermittent PostgreSQL failure. The separate Circle ID ranges in `c378fe73` need a loaded PostgreSQL run. The two-stone and concurrent HTTP login reports also remain open.

## Verification limits

Java 25 and offline Maven with `-Dstone` ran in clean temporary exports. The counts exclude the diagnostic probes.

| Scope | Passed | Skipped | Errors |
|---|---:|---:|---:|
| API | 605 | 1 | 0 |
| Core, default test execution | 2,822 | 33 | 16 |
| Selected Quarkus tests | 118 | 0 | 0 |

No ordinary assertion failed. The sandbox denied socket operations in `ManagementBeanMasterKeyTest` (8), `MasterKeySourceTest` (6), `TlsThirteenSocketsTest` (1) and `TrustedProxiesTest` (1). Maven stopped the first build at core. A separate run passed the seven core time-zone tests and the selected Quarkus tests, including body limits, transport configuration and error mapping. Live HTTP, PostgreSQL and multi-stone behavior remain unverified here.
