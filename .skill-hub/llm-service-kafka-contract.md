---
slug: llm-service-kafka-contract
title: LLM Service Kafka contract
description: Canonical payloads, keys and event types of llm-service Kafka events on llm.events, conforming
  to the notifications team's contratos-kafka v3.
when_to_use: 'Use when consuming llm-service scores or moderation events, or publishing ATTEMPT_CLOSED,
  over Kafka on llm.events: payloads, keys, eventVersion, filtering by eventType.'
stack: shared
type: contract
owning_team: Evaluación LLM
version: 9
tags:
- asyncapi
- calibration
- contracts
- evaluator
- events
- kafka
- llm-service
- microservices
- moderation
- practice-service
---

## Rule

Use the attached AsyncAPI document (v5.0.1) as the canonical contract for the **payloads, keys and event types** of the Kafka events llm-service publishes and consumes. The platform rules — one topic per domain, envelope, broker governance — come from the notifications team's [[contratos-kafka]] (v3; its rules for `llm.events` are unchanged since v2), and this contract conforms to them: the LLM domain owns `llm.events`, every event uses the six-field envelope `eventId`, `eventType`, `eventVersion` (exactly `1`), `timestamp`, `producer`, `payload` as plain JSON text, and event types are UPPER_SNAKE_CASE in English. The example LLM payloads in contratos-kafka §4.2 are illustrative and do not match; the payloads below and in the attachment are the real ones. Each `operations` entry carries `x-implementation-status` (`implemented` or `proposed`) and each channel carries `x-topic-status` (`available` or `assigned`).

## Topic and broker status

| Topic | What travels | Key | Broker status |
|---|---|---|---|
| `llm.events` | `ATTEMPT_CLOSED` (practice-service → llm-service), `SCORE_CALCULATED`, `SCORE_DEFERRED`, `MESSAGE_UNBLOCKED` (llm-service → consumers) | aggregate id: `attemptId` for attempts and scores, `messageId` for `MESSAGE_UNBLOCKED` | **assigned** by contratos-kafka, not yet created in `tpi-system-compose/event-bus/init-topics.sh` |
| `courses.events`, `administration.events` | `COURSE_ARCHIVED`, `MODEL_CHANGED` (proposed consumption) | producer-defined | available |

Until `llm.events` exists, nothing flows on the shared broker (topic auto-creation is disabled); the flow is verified only against an embedded broker. `llm.events` mixes event types, so **every consumer filters by `eventType`** and discards the rest. llm-service does exactly that: it consumes only `ATTEMPT_CLOSED` and ignores its own events without reserving them. The official DLT is `llm.events.DLT`; llm-service does not publish there — its rejected input goes to its `event_dead_letter` table.

## Breaking change from v7

- One topic: `llm.events` replaces `practice.events`, `llm.evaluation.results` and `llm.moderation.events`. practice-service publishes `ATTEMPT_CLOSED` to `llm.events` and reads scores from it.
- `eventVersion: 1` is back in the envelope (body only, not a header) and must be exactly `1`.
- Keys: scores use `attemptId` (was `courseCohortId`); `MESSAGE_UNBLOCKED` uses `messageId` (was `courseId`). Order is guaranteed per attempt.
- `producer` is `tema-07-llm-service` (was `llm-service`); llm-service's consumer group is `tema-07-llm-service-group` (was `llm-service`).
- Payloads do not change.

## Test bot first, real model later

Today the llm-service evaluator is a **test bot** (`fake`): there is no real AI model behind it, the scores are arbitrary (between 55 and 95) and `evaluator` says `fake` and `fake-evaluator-v1`, but the events have the real shape. Its purpose is to let practice-service test the **connection**: publishing `ATTEMPT_CLOSED`, reading the score, duplicates, rejected events and deferred scores. Once that is verified, llm-service switches to the real model without a redeploy and without any change on the practice-service side.

- **What stays the same.** Topic, `eventType`, `eventVersion`, keys, payload fields and types.
- **What changes.** The score values, `evaluator.provider` and `evaluator.model` (treat them as opaque text), how long an evaluation takes, and how often `SCORE_DEFERRED` appears.
- **What the bot does not validate.** The quality of the scores and of the per-dimension breakdown, and the real evaluation time.

## Attempt evaluation (practice-service)

Publish a closed attempt as one event and read the score later from the same topic: nobody waits for the evaluation in the same call. llm-service never grants XP, so forward the score to the challenges engine yourself.

- **Bus.** `event-bus:29092` (env var `KAFKA_BOOTSTRAP`). llm-service consumes with group `tema-07-llm-service-group`; practice-service uses its **own** group (`tema-05-...-group`).
- **Envelope in the body**, plain JSON text (`StringSerializer`), exactly six fields. `eventId` and `eventType` are repeated as headers so consumers can filter without parsing. No `__TypeId__` header.
- **Correlation headers are mandatory.** Every message requires the headers `eventId`, `eventType`, `traceparent` (a valid W3C Trace Context) and `X-Request-Id`. The last two carry end-to-end correlation and never go in the `payload`.
- **`ATTEMPT_CLOSED` payload.** `attemptId`, `courseCohortId`, `learnerId`, `transcript` (the whole conversation as an array of `{role, content}`). Key `attemptId`. One event per closed attempt, published through an outbox; reuse the same `eventId` when a send is retried.
- **`SCORE_CALCULATED` payload.** `attemptId`, `courseCohortId`, `learnerId`, `rubricVersionId`, `score` (0-100, weighted by code, not by the model), `dimensions` (`autonomy`, `clarity`, `progression`, `compliance`, `efficiency`), `evaluator` (`provider`, `model`, opaque text).
- **`SCORE_DEFERRED` payload.** `attemptId`, `courseCohortId`, `learnerId`, `reason` (`MODEL_UNAVAILABLE`, `INVALID_MODEL_RESPONSE`, `RUBRIC_UNAVAILABLE`), `retryFrom`. llm-service does **not** retry deferred scores by itself: to re-evaluate, resend `ATTEMPT_CLOSED` with a **new** `eventId`; another score event arrives.
- **Consumers.** Consume the raw JSON body (or `EventEnvelope<?>`), keep only `SCORE_CALCULATED` / `SCORE_DEFERRED`, dedupe by `eventId`, keep the latest event per `attemptId`.
- **`timestamp` is contractually text**, ISO-8601 UTC, e.g. `"2026-09-19T23:53:00Z"`. A numeric `Instant` from a default serializer is not accepted. llm-service does not validate the `timestamp` of `ATTEMPT_CLOSED` yet; that is a known gap, not a relaxation.
- **Bad input.** A repeated `eventId` is ignored. An `ATTEMPT_CLOSED` (or an event with no `eventType`) with malformed JSON, a missing or non-UUID `eventId`, an `eventVersion` other than `1`, non-UUID ids in the payload or a `transcript` that is not an array is rejected into `event_dead_letter`, producing no score, without blocking the partition. Rejecting a missing/invalid `timestamp`, `producer`, `traceparent` or `X-Request-Id` is still pending a code fix.
- **Evolution.** Additive changes only; consumers ignore unknown fields. The platform accepts only `eventVersion: 1`, so an incompatible change is agreed with the notifications team first.

The step-by-step build and test guide for practice-service is [[building-the-practice-service-tutor-client-and-score-consumer]].

## Chat moderation (chat-service)

Implemented. llm-service publishes `MESSAGE_UNBLOCKED` on `llm.events` (key `messageId`) when a teacher reverses a message block: payload `messageId`, `incidentId`, `courseId`, `userId`, `resolvedBy`, `resolution`, optional `resolutionReason`. `JAILBREAK_INCIDENT_DETECTED` is defined but not implemented — no payload agreed. The full chat integration is [[chat-service-moderation-contract]].

## Proposed alerts toward the notifications team (not owned by llm-service)

Documented as **PROPOSED, not implemented**:

- `LLM_BUDGET_ALERT` — proposed payload `percentage`, `threshold`, `remainingUsd`, `monthlyCapUsd`, `date`. Requested by the Backoffice team.
- `CALIBRATION_SUSPENDED` — listed by contratos-kafka for `llm.events`; payload not agreed yet. Open question: whether it replaces `ALERTA_DESVIACION_IA` / `CALIBRATION_OUT_OF_TOLERANCE`.

## Reasoning

contratos-kafka, from the team that governs the broker, sets one topic per business domain and assigns `llm.events` to the LLM domain, with `practice.events` and `llm.evaluation.results` listed as aliases migrating to it. Following it avoids a third naming scheme on the bus. The domain owner still defines its payloads: practice-service and chat-service already integrate against these fields, and the contratos-kafka examples lack what they need (`attemptId`, `courseCohortId`, the per-dimension breakdown), so this contract keeps them and says so explicitly. Keys follow the aggregate-id rule, which preserves per-attempt ordering — the only order consumers rely on. Idempotent consumers, the outbox and the correlation headers go beyond the standard without contradicting it. Verified with `./mvnw verify` on Java 21 against an embedded broker: the envelope has six fields with `eventVersion: 1` and `producer` `tema-07-llm-service`, `MESSAGE_UNBLOCKED` goes out on `llm.events` keyed by `messageId`, and an `ATTEMPT_CLOSED` on `llm.events` is evaluated and its `SCORE_CALCULATED` comes back on the same topic keyed by `attemptId`. Open points with the notifications team: creating `llm.events` / `llm.events.DLT`, and confirming that practice-service publishes `ATTEMPT_CLOSED` there.
