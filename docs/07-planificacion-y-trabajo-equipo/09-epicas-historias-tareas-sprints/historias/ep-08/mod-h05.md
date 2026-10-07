# G03 — Corpus, golden set and calibration of the moderator

- **ID:** MOD-H05 · **Epic:** EP-08 · Integrated moderation (Taiga #340)
- **Split:** Disca 36 h (7 tasks; `H05-08` in S2) · Chachagua 4 h (1 task: second annotation) · **Estimate:** 40 h (incl. 8 h spike)
- **Sprint:** S1 · **Depends on:** SPIKE-EP08-01, MOD-H03, MOD-H04
- **Type:** internal task (quality evidence) · **Priority:** Must
- **Spike:** [`spike-ep08-01-moderation-corpus.md`](../../../../06-operacion-calidad-y-pruebas/spike-ep08-01-moderation-corpus.md)
- **Rationale ("why"):** `EP-08-DEFINICION-FINAL` (2026-09-24 definition, kept outside the repo) §2.8 and §7 · MOD-H05

> **Wire names (contract 3.0.0):** severity travels as `LOW`/`MEDIUM`/`HIGH`; the database keeps
> `BAJA`/`MEDIA`/`ALTA` and they are translated at the edge. This file keeps the original Spanish names.

## Description

- **As:** the `llm-service` team
- **I want:** a hand-labeled corpus split into a **calibration set** (to pick thresholds) and a **golden set** of 100
  messages (to measure), plus a test that measures **each** classifier in the rotation
- **So that:** we can show with evidence that the moderator is right before exposing it to students, and decide with
  data which providers join the rotation and with which thresholds

## Notes

- KPI: ≥ 90 % recall on MEDIA/ALTA **per provider**, and **zero** Rioplatense false positives blocked.
- **Split (D-8):** calibration set and golden set with **no overlap** (not even near-identical variants) and the same mix.
- **Agreement:** the report also shows how often providers give the same severity.
- **Recorded responses of real providers** (not stubs): CI runs against them without network or API keys (H-7).
- Synthetic or anonymized messages only, never real students.

## Acceptance criteria

- [ ] **CA1:** 100 versioned messages with expected category and severity.
- [ ] **CA2:** the report gives recall **per provider and per severity**; a provider < 90 % on MEDIA/ALTA does not join the rotation.
- [ ] **CA3 (must fail):** ≥ 10 Rioplatense false positives, none of them blocked.
- [ ] **CA4:** every third-party list or dataset has its license and attribution recorded (`THIRD_PARTY_NOTICES.md`).
- [ ] **CA5 (must fail):** "cálculo"/"concentración" are classified BAJA/ALLOW.
- [ ] **CA6 (S2):** teacher reversals **sent by chat** join the **calibration set** as `expected_block=false` (the golden set only in a new version).
- [ ] **CA7:** the CI gate runs against recorded responses of real providers, with no network or API keys.
- [ ] **CA8:** ≥ 10 threats or harassment cases **without** offensive words.
- [ ] **CA9 (must fail):** a message present in both the calibration set and the golden set fails the CI gate.
- [ ] **CA10:** each provider's thresholds come from the calibration set and live in configuration, with the report that justifies them.

## BDD

- **Sc. 1 — Run.** *Given* the set and the recordings, *when* CI runs, *then* each provider in rotation scores ≥ 90 % on MEDIA/ALTA.
- **Sc. 2 — Regression (must fail).** *Given* an omni threshold changed so its recall drops to 85 %, *when* CI runs, *then* it fails and lists the misclassified cases.
- **Sc. 3 — Reversal.** *Given* a teacher reversal received from chat, *when* the calibration set is regenerated, *then* the case is there as `expected_block=false` and **not** in the golden set.
- **Sc. 4 — Leak between sets (must fail).** *Given* a case copied from the calibration set to the golden set, *when* CI runs, *then* it fails and names the repeated case.

## Tasks

[`../../tareas/ep-08/mod-h05.md`](../../tareas/ep-08/mod-h05.md)
