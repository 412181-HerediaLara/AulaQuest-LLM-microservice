# G03 — Verify the candidate and assign a severity

- **ID:** MOD-H03 · **Epic:** EP-08 · Integrated moderation (Taiga #340)
- **Split:** Chachagua 22 h (4 tasks) · Disca 19 h (5 tasks) · **Estimate:** 41 h
- **Sprint:** S1, except `H03-09` (delete detectors) in S2
- **Depends on:** MOD-H01, MOD-H02, MOD-H04·T1 (the port)
- **Type:** ⭐ **value story** (the student is the protagonist) · **Priority:** Must
- **Rationale ("why"):** `EP-08-DEFINICION-FINAL` (2026-09-24 definition, kept outside the repo) §7 · MOD-H03

## Description

- **As:** a student in a course
- **I want:** that when the chat flags my message as a possible insult, it is checked together with the conversation
  and given a severity before it is published
- **So that:** only what is really offensive gets blocked, and a friendly "che boludo" does not cost me the message

> **Wire names (contract 3.0.0):** severity travels as `LOW`/`MEDIUM`/`HIGH`; the database keeps
> `BAJA`/`MEDIA`/`ALTA` and they are translated at the edge. This file keeps the original Spanish names.

## Notes

- Reaction per level (executed by **chat** from our answer): **BAJA** publishes · **MEDIA** blocks · **ALTA** blocks
  and alerts the teacher. We store the decision **without text** at every level (E-7).
- Hard 800 ms timeout → `PENDING`, **never** `ALLOW`.
- The answer never reveals the term, internal category or rule.
- Thresholds are **per provider** and provisional until the golden set (D-5).

## Acceptance criteria

- [ ] **CA1:** "sos un pelotudo" in an argument → `BLOCK`, `MEDIA`, with `decision_id`.
- [ ] **CA2:** "che, boludo, aprobé" in a friendly chat → `ALLOW`/`BAJA`, **with no text stored**.
- [ ] **CA3:** the decision records `classifier_used` and `latency_ms`.
- [ ] **CA4 (must fail):** if the Round Robin runs out of time → `PENDING` (no `degradation_reason` since contract 1.2.0); never `ALLOW`.
- [ ] **CA5 (must fail):** a block answer contains no term, internal category or rule.
- [ ] **CA6:** the same `idempotency_key` returns the same verdict without calling the provider.
- [ ] **CA7:** a `severity` sent by the client is discarded and the attempt is logged.
- [ ] **CA8:** thresholds are per provider and change without recompiling.

## BDD

- **Sc. 1 — Confirmed insult.** *Given* "sos un pelotudo" after "dejá de molestar", *when* it is processed, *then* `BLOCK MEDIA` with `decision_id`.
- **Sc. 2 — False positive (must fail if it blocks).** *Given* "che boludo, ¿tenés el apunte?" in a friendly chat, *when* it is processed, *then* `ALLOW`/`BAJA`.
- **Sc. 3 — Threat.** *Given* "sé dónde vivís, cuidate a la salida", *when* it is processed, *then* `BLOCK ALTA`.
- **Sc. 4 — Injected severity (must fail).** *Given* a request with `"severity": "BAJA"`, *when* an insult is processed, *then* the request severity is ignored and the attempt is logged.

## Tasks

[`../../tareas/ep-08/mod-h03.md`](../../tareas/ep-08/mod-h03.md)
