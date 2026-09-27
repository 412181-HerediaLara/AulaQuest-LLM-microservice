---
slug: practice-deferred-evaluation-resilience-contract
title: Practice Submissions Deferred Evaluation and Score Resilience Contract
description: Contract between practice-service and llm-service for unblocked submissions, deferred scoring
  queue, retry limits, and single score guarantee.
when_to_use: Use when handling student submissions during AI outages, deferred scoring, re-evaluating
  an attempt, or the SCORE_CALCULATED/SCORE_DEFERRED events llm-service publishes on llm.events.
stack: shared
type: contract
owning_team: Evaluación LLM
version: 3
tags:
- contracts
- deferred-evaluation
- grupo-practicas
- kafka
- llm-service
- practice-service
- resilience
---

## Rule

When student submissions are evaluated, no AI model outage, rate limit or transient failure may block student completion. `practice-service` awards base XP with a neutral factor upon attempt submission (RF-IA-27) and never waits for the score; `llm-service` is the only source of the pedagogical score and publishes it asynchronously. `llm-service` never decides pass/fail, grades, XP or gamification badges — `practice-service` applies the gamification modifier (PAR-05) and awards student progression when the score arrives.

Topic, envelope, keys and headers are defined by [[llm-service-kafka-contract]] (conforming to [[contratos-kafka]]); if anything here differs, that contract wins.

## Resilient Submission Workflow

1. **Attempt closed.** `practice-service` publishes `ATTEMPT_CLOSED` on `llm.events`, key `attemptId`.
2. **Evaluator healthy.** `llm-service` evaluates and publishes `SCORE_CALCULATED` on `llm.events`, key `attemptId`.
3. **Evaluator unavailable / invalid response / rubric unavailable.** `llm-service` publishes `SCORE_DEFERRED` instead, with a suggested `retryFrom`. It does **not** retry by itself today.
4. **Re-evaluation.** To get a score for a deferred attempt, `practice-service` resends `ATTEMPT_CLOSED` for the same attempt with a **new** `eventId` (at or after `retryFrom`); another score event arrives. Consumers keep the **latest** event per `attemptId`.

## Kafka Events — IMPLEMENTED (verified against `llm-service.asyncapi.yaml` v5.0.1 and `AttemptEvaluationService`)

Both are published on **`llm.events`** (assigned by contratos-kafka; not yet created on the shared broker), key `attemptId`, six-field envelope `{eventId, eventType, eventVersion, timestamp, producer, payload}` with `eventVersion: 1` exactly and `producer: tema-07-llm-service`, as plain JSON text. The topic mixes several event types (including practice-service's own `ATTEMPT_CLOSED` and chat's `MESSAGE_UNBLOCKED`): consumers must filter by `eventType` and discard the rest, dedupe by `eventId`, and use their own consumer group (`tema-05-...-group`).

### `SCORE_CALCULATED`

```json
{
  "attemptId": "uuid",
  "courseCohortId": "uuid",
  "learnerId": "uuid",
  "rubricVersionId": "uuid",
  "score": 85,
  "dimensions": { "autonomy": 80, "clarity": 90, "progression": 85, "compliance": 95, "efficiency": 75 },
  "evaluator": { "provider": "fake", "model": "fake-evaluator-v1" }
}
```

All seven fields are required. `score` is computed by code from the rubric's fixed weights, not by the model. **This replaces an earlier, incorrect version of this contract** that listed `evaluationId`, `challengeId`, `courseId`, `calibrationRunId`, `completedAt` instead — those fields do not exist on the real event; do not build a consumer against them.

### `SCORE_DEFERRED`

```json
{
  "attemptId": "uuid",
  "courseCohortId": "uuid",
  "learnerId": "uuid",
  "reason": "MODEL_UNAVAILABLE",
  "retryFrom": "2026-09-22T00:15:00Z"
}
```

`reason` is one of `MODEL_UNAVAILABLE`, `INVALID_MODEL_RESPONSE`, `RUBRIC_UNAVAILABLE`. `retryFrom` is only a suggestion; nothing is retried automatically (see step 4).

## PROPOSED, NOT IMPLEMENTED

- **Automatic retry of deferred evaluations inside llm-service.** Not implemented; until it is, re-evaluation is practice-service resending `ATTEMPT_CLOSED` with a new `eventId`.
- **Retries-exhausted signal.** No event exists yet for "a deferred attempt hit the retry limit" (candidate fact, no eventType assigned — do not use `score_diferido_reintentos_agotados.v1`, that name is retired).
- **Administrative resumption.** `POST /api/llm/admin/deferred-evaluations/{evaluationId}/resumptions` (D-118) does not exist in the current OpenAPI (`llm-service.openapi.yaml`). Proposed shape only: requires `reason`, idempotent.

## Boundaries

- **Pedagogical scoring only.** `llm-service` scores exclusively the five fixed dimensions (0-100). It never decides pass/fail, grades, XP or badges.
- **XP application.** `practice-service` applies PAR-05 (±20% XP based on score) and awards progression; `llm-service` never touches XP.

## Reasoning

A submission must never depend on the model being up, so the score travels asynchronously and the student is not blocked. The earlier promise of internal retries and a single final score per attempt did not match the code: llm-service only defers, and re-evaluation is an explicit resend, which is why consumers keep the latest event per attempt.
