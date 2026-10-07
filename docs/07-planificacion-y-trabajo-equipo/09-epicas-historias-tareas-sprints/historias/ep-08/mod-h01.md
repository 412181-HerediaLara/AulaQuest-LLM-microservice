# G03 — Moderation contract with notifications (candidate + context + severity)

> **Status:** v1.2.0 was the first draft; the contract now in force is the single one with chat, **3.0.0**
> (`docs/contracts/CONTRATO-MODERACION-LLM-CHAT.md`). The acceptance criteria below are the original ones.

> **Wire names (contract 3.0.0):** severity travels as `LOW`/`MEDIUM`/`HIGH`; the database keeps
> `BAJA`/`MEDIA`/`ALTA` and they are translated at the edge. This file keeps the original Spanish names.

- **ID:** MOD-H01 · **Epic:** EP-08 · Integrated moderation (Taiga #340)
- **Split:** Disca 17 h (4 tasks) · Chachagua 22 h (5 tasks) · **Estimate:** 39 h
- **Sprint:** S1 contract as our own draft (OpenAPI, mock, DTOs, mock event, routes) · S2 signing, CI check, real connection
- **Depends on:** nothing (first link) · **Evolves:** LLM-S11-H01 (built)
- **Type:** internal task (enabler) · **Priority:** Must
- **Requirement / contract:** RF-CHT-09 · `llm-service-v1-moderacion.openapi.yaml` 1.1.0 → 1.2.0
- **Rationale ("why"):** `EP-08-DEFINICION-FINAL` (2026-09-24 definition, kept outside the repo) §7 · MOD-H01

## Description

- **As:** the `llm-service` team, together with the notifications/chat team
- **I want:** to agree on, version and publish the contract through which notifications sends us a candidate with its
  context and gets back a verdict with severity, either right away or later (deferred) after an outage
- **So that:** both teams build in parallel against a fixed interface, with no guessing about who owns the dictionary
  or how a delayed verdict is delivered

## Notes

- Notifications/chat owns the dictionary; we never receive or query it.
- Synchronous call (ADR-003), idempotent by `idempotency_key`, 800 ms internal timeout.
- `context` positions `-2`, `-1`, `+1`; **`+1` is optional** (gap H-3).
- `PENDING` → the final verdict arrives later as an event (gap H-4).
- Service principal with scope `moderation:decide`; no identity → `401`.
- Route: `POST /api/llm/moderation/v1/decisions`. The short `/api/llm/moderador` alias is not created.
- Draft addendum: [`EP-08-moderation-context-severity.md`](../../../../contracts/adendas/EP-08-moderation-context-severity.md).

## Acceptance criteria

- [ ] **CA1:** the OpenAPI is versioned `1.2.0`, linked from the addendum, with a one-command mock.
- [ ] **CA2:** the request has `candidate` and `context` (`-2`, `-1`, optional `+1`); the response has `decision` (`ALLOW`/`BLOCK`/`PENDING`) and `severity` (`BAJA`/`MEDIA`/`ALTA`/`null`).
- [ ] **CA3:** the mock answers the four cases: `ALLOW`, `BLOCK MEDIA`, `BLOCK ALTA` and `PENDING`.
- [ ] **CA4 (must fail):** a request without `idempotency_key` → `400` with Problem Details.
- [ ] **CA5 (must fail):** a YAML change without an updated addendum fails CI.
- [ ] **CA6:** the contract defines `MODERATION_DECISION_RESOLVED` with `message_id`, `decision`, `severity`, `decision_id`.
- [ ] **CA7:** the addendum states that the notifications trigger list includes threat/harassment phrases without insults.
- [ ] **CA8:** no moderation route lives outside `/api/llm/moderation/v1/**`.

## BDD

- **Sc. 1 — Immediate verdict.** *Given* the mock is up, *when* notifications sends a candidate with context `[-2, -1]`, *then* it gets `200` with `decision: BLOCK`, `severity: MEDIA`.
- **Sc. 2 — No key (must fail).** *Given* the current contract, *when* a request arrives without `idempotency_key`, *then* it answers `400 validation_error`.
- **Sc. 3 — Deferred verdict.** *Given* a candidate that got `PENDING`, *when* the service re-moderates it, *then* notifications receives `MODERATION_DECISION_RESOLVED` with the same `message_id`.
- **Sc. 4 — Change without addendum (must fail).** *Given* the versioned YAML, *when* someone edits it without updating the addendum, *then* CI fails.

## Tasks

[`../../tareas/ep-08/mod-h01.md`](../../tareas/ep-08/mod-h01.md)
