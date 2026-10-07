# G03 — Round Robin of free classifiers for moderation

- **ID:** MOD-H04 · **Epic:** EP-08 · Integrated moderation (Taiga #340)
- **Split:** Disca 20 h (3 tasks, 8 h Could) · Chachagua 15 h (3 tasks) · **Estimate:** 35 h (27 h Must + 8 h Could)
- **Sprint:** S1 phase 1 · S2 phase 2 (Could) · **Depends on:** MOD-H01
- **Type:** internal task (enabler) · **Priority:** Must (phase 1) · Could (phase 2)
- **Rationale ("why"):** `EP-08-DEFINICION-FINAL` (2026-09-24 definition, kept outside the repo) §7 · MOD-H04

## Description

- **As:** the `llm-service` team
- **I want:** to spread verifications across several free classifiers in turns, skipping to the next one when a
  provider fails and never calling the ones that are down
- **So that:** free quotas add up at zero cost and one provider going down does not stop moderation

## Notes

- Phase 1: **omni + Llama-Guard (Groq)**. Phase 2 (Perspective, RoBERTuito) only if D-6 approves and the golden set enables them.
- Every call goes through the **M1 AI Gateway** (ADR-001); credentials never reach the logs.
- Common result: `score 0..1`, `flagged`, `category`, `provider`.
- A provider joins the rotation **only** if it passed the golden set (MOD-H05·CA2).
- 300 ms per attempt and an 800 ms total limit leave room for **2 attempts**.

## Acceptance criteria

- [ ] **CA1:** with **n** healthy providers each gets 1/n of the calls (phase 1: 50/50).
- [ ] **CA2:** if the provider on turn fails or takes > 300 ms, the next one is tried and the decision completes.
- [ ] **CA3:** a provider with an open breaker gets no calls and the rest keep going.
- [ ] **CA4 (must fail):** with every breaker open, **zero** outgoing calls.
- [ ] **CA5 (must fail):** logs and answers never contain an API key or the text sent to the provider.
- [ ] **CA6:** the router makes at most 2 attempts per decision.

## BDD

- **Sc. 1 — Rotation.** *Given* 2 healthy providers, *when* 8 verifications are processed, *then* each gets 4.
- **Sc. 2 — Failover.** *Given* the provider on turn takes 500 ms, *when* a verification runs, *then* the other one answers within 800 ms.
- **Sc. 3 — Everything down (must fail).** *Given* every breaker open, *when* a verification arrives, *then* no HTTP call goes out and the result is `PENDING`.

## Tasks

[`../../tareas/ep-08/mod-h04.md`](../../tareas/ep-08/mod-h04.md)
