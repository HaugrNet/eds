# R15-DATA-2: a deleted Data Type or Circle is answered "The folder is gone"

Status: L1 (DOD-LEVELS.md). Drafted 2026-12-17, redrafted 2026-12-19 with the design (R15-DATA-2-DESIGN.md). Working paper; no gate applies to this file.

```
Ticket:        R15-DATA-2     Scope: stone     Relevance: fix if cheap (Low)
Why:           When an Administrator deletes a Data Type, or a Circle is deleted, at the moment a Member adds (or
               copies, or moves) a file, the Member is told "The folder is gone, it was deleted meanwhile". The
               folder is fine; the answer sends the Member looking for the wrong thing.
Budget:        12 h working time or 5 attempts; one pass of both load profiles per attempt
Acceptance:    A foreign-key violation on the write of a Data Object is answered by what is gone: "The folder is
               gone" only for the folder; the Data Type and the Circle each have their own true answer.

L0 Baseline:    0c442ccf (plus the merged R15-HTTP-1, 7c3176a6); Sonnet 5.5                                    G0: met
L1 Requirement: see below                                         G1: owner default, to be confirmed (owner 2026-12-17: the defaults below stand)
```

## Issue to remove
Exactly one: `R15-DATA-2` in `FINDINGS.md`. `ProcessDataManager.createMetadata` (line 550-565) gives one refusal for every foreign-key violation of
`CommonDao.saveChecked`, and it is NO_FOLDER (IDENTIFICATION_WARNING). The row `eds_metadata` has three foreign keys (`eds-schema.sql` 556-558):
`metadata_circle_fk`, `metadata_parent_fk`, `metadata_datatype_fk`. Only `metadata_parent_fk` means "the folder is gone". Reproduced in R15 on two
stones (3 of 48 adds).

**Check which fails on the baseline and passes on the branch** (on PostgreSQL, where an insert waits for a parent row which a second connection
is deleting, as `AbstractNameRaceTest` makes its races): ADD of a file of a Data Type which another connection deletes, not yet committed, is
answered "The Data Type was deleted meanwhile."; ADD, COPY and MOVE into a Circle which is deleted meanwhile are answered "The Circle was deleted
meanwhile."; the existing folder test still answers "The folder is gone, it was deleted meanwhile." (now with the text asserted). On H2, which
makes no such wait, the same three answers are proved at the DAO (a real row deleted in the same transaction, then `saveCheckedByConstraint`).
Today all of them answer "The folder is gone".

## Invariants and tolerated failures
- The refused request writes nothing (the transaction rolls back as now); the return code stays IDENTIFICATION_WARNING.
- NAME_TAKEN (unique constraint) and every other caller of `saveChecked` / `flushChecked` are unchanged.
- Tolerated: when two things are gone at once the database names one of them; any of the two true answers is right.

## Affected
ADD, COPY, MOVE (all go through `createMetadata`); two new answer texts in the operation texts of `addData`, `copyData`, `moveData`
(generated `openapi.json`). By grep, Rune, Tolk and the scripts do not match the text of NO_FOLDER (only the code). No schema, no model, no other stone.
Not affected: UPDATE (`ProcessDataManager` line 221 can only meet `metadata_parent_fk`), the thumbnail write in `MediaManager`.

## Open questions for the owner
1. What is the Member told when the Data Type or the Circle is gone? **Default: IDENTIFICATION_WARNING (as now), "The Data Type was deleted meanwhile." and "The Circle was deleted meanwhile."**
2. Is a new text a contract change which needs your word? Default: no, it is a text, not a code.
