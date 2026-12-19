# R15-DATA-2: a deleted Data Type or Circle is answered "The folder is gone"

Status: L1 (DOD-LEVELS.md). Drafted 2026-12-17. G1 given by the owner 2026-12-17: the defaults below stand.
Working paper; no gate applies to this file.

```
Ticket:        R15-DATA-2     Scope: stone     Relevance: fix if cheap (Low)
Why:           When an Administrator deletes a Data Type (or a Circle is deleted) at the moment a Member adds,
               copies or moves a file of that type, the Member is told "The folder is gone, it was deleted
               meanwhile". The folder is fine; the answer sends the Member looking for the wrong thing.
Budget:        12 h working time or 5 attempts; one pass of both load profiles per attempt
Acceptance:    A foreign-key violation on the write is answered by what is gone: the folder only for the
               parent folder; a Data Type or Circle which is gone has its own true answer.

L0 Baseline:    0c442ccf, fresh baseline 2026-12-18 (BASELINE-0c442ccf.md); Sonnet 5.5, reviewer subagent adce8d7b   G0: met
L1 Requirement: see below                                                                              G1: owner, 2026-12-17 (defaults stand)
```

## Issue to remove
Exactly one: `R15-DATA-2` in `FINDINGS.md`. `ProcessDataManager.createMetadata` (~550-565) passes one
supplier for every foreign-key violation of `CommonDao.saveChecked`, and it answers `NO_FOLDER`
(IDENTIFICATION_WARNING). The row `eds_metadata` has three foreign keys (`eds-schema.sql` 556-558):
`metadata_circle_fk`, `metadata_parent_fk`, `metadata_datatype_fk`. Only `metadata_parent_fk` means "the
folder is gone". Reproduced in R15 on two stones (3 of 48 adds).
Another use of the same text: `ProcessDataManager` ~221 (`flushChecked` for a rename); to be checked in L2
whether that path can hit a different key.

**Check which fails on the baseline and passes on the branch:** with the Data Type deleted between the
check and the write (a race test as in `AbstractNameRaceTest`, or a seam which deletes it before the
flush), ADD, COPY and MOVE answer a refusal which names the Data Type, not the folder; with the folder
deleted meanwhile, the answer is still "folder is gone". Today both answer "folder is gone".

## Invariants and tolerated failures
- No data is lost or written half: the refused request writes nothing (the transaction rolls back as now).
- The unique-name refusal (`NAME_TAKEN`) is unchanged.
- Tolerated: a race answer which is one of two true ones when two things are gone at once.

## Affected
Callers: ADD, COPY, MOVE of a Data Object; Rune and Tolk read the text and the return code only as an
IDENTIFICATION_WARNING (to grep in L2). The answer text for the Data Type case is **new**: a new string in
the contract's operation texts if they list answers (generated `openapi.json`), otherwise none. `CommonDao`
`saveChecked` / `refusal` may need to pass the constraint name (a small change in the DAO signature; the
design decides between that and a re-read after the violation, which the row names as the other option).
Not affected: schema, model, the other stone.

## Open questions for the owner
1. What should the Member be told when the Data Type is gone, and with which return code?
   **Default if no answer: same code (IDENTIFICATION_WARNING), text "The Data Type was deleted meanwhile." and for the Circle "The Circle was deleted meanwhile."**
2. Is a new answer text a contract change which needs your word? Default: it is a text, not a code; no.
