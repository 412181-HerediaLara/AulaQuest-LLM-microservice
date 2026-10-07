# G03 — Decision schema with severity, idempotency and append-only

- **ID:** MOD-H02 · **Epic:** EP-08 · Integrated moderation (Taiga #340)
- **Split:** Chachagua 12 h (2 tasks) · Disca 6 h (1 task) · **Estimate:** 18 h
- **Sprint:** S1 · **Depends on:** MOD-H01
- **Type:** internal task (enabler) · **Priority:** Must
- ⚠️ **The V44 migration needs explicit approval before any SQL is written.**
- **Rationale ("why"):** `EP-08-DEFINICION-FINAL` (2026-09-24 definition, kept outside the repo) §7 · MOD-H02

## Description

- **As:** the `llm-service` team
- **I want:** to store every decision with its severity so it cannot be edited or duplicated by retries, while a
  `PENDING` can still be replaced by its final decision
- **So that:** any decision can be audited exactly as it was taken, and a notifications retry always gets the current answer

## Notes

- **No text (E-7):** the decision stores severity, provider, latency and `decision_id`, never the student's text or chat history.
- **Ready for plan B:** the migration also creates the evidence columns (`candidate_text`, `retention_until`), left empty.
- The final decision of a `PENDING` is a **new row** with `supersedes_id`; the key returns the latest one (H-8e).
- Proposed migrations: **V44** (schema) and **V45** (MOD-H06 queue). The repo goes up to V43 (`V43__evaluation_presets`, from develop).

## Acceptance criteria

- [ ] **CA1:** the decision stores `severity`, `classifier_used`, `latency_ms` and `decision_id`; never the candidate text or chat history.
- [ ] **CA2:** unique index on `idempotency_key` + `supersedes_id`: a retry does not create a new row.
- [ ] **CA3 (must fail):** an `UPDATE` on a decision is impossible from the repository.
- [ ] **CA4 (must fail):** a decision stored with candidate text fails the test (evidence columns stay empty in S1).
- [ ] **CA5:** the decision survives a restart.
- [ ] **CA6:** a final decision that replaces a `PENDING` is inserted as a new row with `supersedes_id`, and the lookup by key returns it.

## BDD

- **Sc. 1 — Retry.** *Given* a decision with key `msg-101-v1`, *when* the same request arrives, *then* the same decision is returned and the row count does not change.
- **Sc. 2 — Replacing PENDING.** *Given* a `PENDING` decision for `msg-102`, *when* the queue re-moderates it as `BLOCK MEDIA`, *then* there are two rows, the second with `supersedes_id` pointing to the first, and a retry with the key returns `BLOCK MEDIA`.
- **Sc. 3 — Edit (must fail).** *Given* a stored decision, *when* someone tries to change it, *then* the service offers no way to do it.

## Tasks

[`../../tareas/ep-08/mod-h02.md`](../../tareas/ep-08/mod-h02.md)
