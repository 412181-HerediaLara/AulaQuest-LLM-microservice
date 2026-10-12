---
slug: chat-service-moderation-contract
title: Chat Service Moderation Contract
description: 'Contract between chat-service and llm-service''s moderation layer: the synchronous decision
  call before publishing, appeals, incidents, retention, and MESSAGE_UNBLOCKED.'
when_to_use: 'Use when integrating chat-service with llm-service moderation: POST /moderation/v1/decisions
  before publishing, ALLOW/BLOCK/PENDING handling, appeals, incident review, or MESSAGE_UNBLOCKED.'
stack: shared
type: contract
owning_team: Evaluación LLM
version: 2
tags:
- appeals
- chat-service
- contracts
- gateway
- incidents
- kafka
- llm-service
- moderation
- openapi
---

## Rule

"The chat belongs to Tema 11. We contribute a function, not a feature." **Tema 11** (chat-service) owns the whole chat: channels, threads, mentions, message delivery, the incident dashboard screen, sending notifications to students, and purging on course archival. **Tema 07** (llm-service) owns the moderation layer: the decision (deterministic layer + contextual classifier), incident logging, appeals, and the evidence retention policy. Before publishing any message, Tema 11 calls `llm-service` **synchronously** and publishes **only if the decision is `ALLOW`**. Tema 07 never decides what the chat shows; it only says whether a message may pass.

## General rules

- **HTTP transport.** Everything under `/api/llm/moderation/v1/**` through the API Gateway (`/moderation/v1/**` direct only against the mock/debug).
- **Auth on `/decisions`.** A **service** principal: `X-Principal-Type: service`, `X-Service-Id: chat-service`, `X-Service-Scopes: moderation:decide`. The service does not validate a JWT: it trusts the `X-*` headers the Gateway injects (DEC-08).
- **Auth on appeals.** A **user** principal: `X-User-Id` (only the incident's owner can appeal).
- **Auth on incidents/retention.** A user principal with `X-User-Roles` (`TEACHER` for incidents on their course, `ADMIN` for retention) and `X-Teacher-Course-Ids` to filter assigned courses.
- **Idempotency.** `POST /decisions` is idempotent by `message_id`: resending it returns the original decision even if the text changed (the mismatch is logged, not re-evaluated).
- **Errors.** RFC 7807 (`application/problem+json`). `400` invalid data, `401` missing principal headers, `403` foreign course or insufficient role, `404` nonexistent resource, `409` conflict (duplicate appeal, withdrawing a decision without review), `422` non-appealable state.
- **Async messaging.** Platform envelope `{event_id, event_type, event_version, timestamp, producer, payload}` (snake_case since AsyncAPI 9.0.0, contratos-kafka v8) with `event_version: 1` required, plain JSON text, `event_type` in `UPPER_SNAKE_CASE`, per the notifications team's [[contratos-kafka]]. One domain, one topic: everything from Tema 07 travels on `llm.events`. Details in [[llm-service-kafka-contract]].

## What Tema 11 calls (moderate before publishing)

### `POST /moderation/v1/decisions` — synchronous decision, always before publishing

Live since 2026-09-19. **Internal timeout 800 ms**: if it expires, the response is `PENDING` and Tema 11 must NOT publish — a message that could not be verified is never auto-approved.

Request (`ModerationDecisionRequest`): `message_id` (required, idempotency key), `course_id` (required), `sender_id` (**required since v1.1.0**, the incident's owner, only they can appeal — anti-IDOR), `sender_role` (required, `student|teacher|system`), `text` (required, 1-4096 chars, only the message, never chat history), `context_flags` (optional, immediate context like `thread_id`/`is_reply`/an active challenge flag, never history).

Response `200` (`ModerationDecisionResponse`) — four real captured examples:
```json
{ "message_id": "msg-001", "decision": "ALLOW", "reason_code": "CLEAN", "classifier_used": "deterministic", "latency_ms": 3, "incident_id": null }
{ "message_id": "msg-002", "decision": "BLOCK", "reason_code": "SPAM", "classifier_used": "deterministic", "latency_ms": 1, "incident_id": "eee5cf4d-2903-42dd-bcc8-fead34b06450" }
{ "message_id": "msg-009", "decision": "PENDING_REVIEW", "reason_code": "NEEDS_REVIEW", "classifier_used": "fallback", "latency_ms": 599, "incident_id": "d2097bef-cd56-425a-a3ff-415b00bbfff9", "degradation_reason": "CONTEXTUAL_UNAVAILABLE" }
{ "message_id": "msg-010", "decision": "PENDING", "reason_code": "ENGINE_UNAVAILABLE", "classifier_used": "fallback", "latency_ms": 801, "incident_id": "7d6f0a9e-1b2c-4d3e-8f40-5a6b7c8d9e01", "degradation_reason": "FULL_ENGINE_UNAVAILABLE" }
```

| `decision` | What Tema 11 must do |
|---|---|
| `ALLOW` | Publish the message. |
| `BLOCK` | Do not publish. Show the student it was blocked; they can appeal with `incident_id`. |
| `PENDING` | Do not publish (800 ms timeout or the full engine is down). Never assume `ALLOW`. |
| `PENDING_REVIEW` | Do not publish. Degraded mode (contextual classifier down): sits in the teacher's queue. |

**Decision architecture.** Two layers: an in-memory deterministic layer (lists, frequency spam, code-shape, academic integrity) and, only for the residual the first layer cannot resolve, a contextual classifier (`omni-moderation-latest`) protected by a Circuit Breaker. If the breaker is open: `decision: PENDING_REVIEW`, `classifier_used: fallback`, `degradation_reason: CONTEXTUAL_UNAVAILABLE` — the deterministic layer keeps deciding alone. **Fail-open with the network, not fail-open without moderation:** on any contextual-classifier failure the system does not block the whole chat — it degrades to teacher review instead of rejecting everything.

### `DELETE /moderation/v1/decisions/{message_id}` — withdraw a decision

An `ALLOW` never opens an incident, so withdrawing it is a protocol error: `409` (`PROTOCOL_VIOLATION`). Any other decision can only be withdrawn if a teacher resolution is on record; otherwise also `409`. `204` if authorized.

### `POST /moderation/v1/appeals` — a student appeals their own `BLOCK`

Only the incident's `sender_id` owner can appeal. Request: `{ "incident_id": "...", "appeal_reason": "..." }`. Response `201` returns an `Appeal` (`appeal_id`, `incident_id`, `user_id`, `appeal_reason`, `status: PENDING_REVIEW`, `created_at`, `updated_at`). `409` if an appeal already exists for that incident; `422` if the incident is not in `BLOCK` state (already resolved or under review).

### `GET /moderation/v1/appeals/{appealId}` — a student checks their appeal

`200` with the same `Appeal` shape. `403`/`404` if not the owner or nonexistent.

### `GET /moderation/v1/incidents` — a teacher lists incidents on their course

Paginated, max 50 per page. `status=PENDING_REVIEW` (default) includes unresolved `BLOCK` and `PENDING_REVIEW`. A foreign course gives `403` and never leaks data. Items include `incident_id`, `message_preview`, `reason_code`, `decision`, `created_at`, `has_appeal`, `appeal_reason`, `course_id`, `status`.

### `GET /moderation/v1/incidents/{incidentId}` — incident detail

If the incident was purged by retention, `content` is null/omitted (it never exposes the full chat history, only the blocked message's text).

### `POST /moderation/v1/incidents/{incidentId}/resolve` — a teacher confirms or reverses

Audited, `resolved_by` is never anonymous. Request: `{ "resolution": "REVERSED", "resolution_reason": "..." }`. Response `200` returns `incident_id`, `resolution`, `resolved_by`, `resolution_reason`, `resolved_at`, `status`.

### `GET`/`PUT /operations/retention-policy/moderation` — `ADMIN` only

Reads or changes evidence retention days per incident type, without redeploying. Not a Tema 11 operation.

## What Tema 07 asks from Tema 11

Nothing beyond the `/decisions` request itself — the synchronous integration is one-directional (Tema 11 calls, Tema 07 responds). What Tema 07 needs Tema 11 to **confirm about its own behavior**, because it changes how the other side must react, is listed under Open points below.

## What Tema 07 gives Tema 11 (Kafka)

**`MESSAGE_UNBLOCKED`** on topic **`llm.events`** (assigned by contratos-kafka, not yet created on the shared broker), key **`message_id`** — published when a teacher reverses a block (`resolution: REVERSED`). `llm.events` mixes several event types (scores, closed attempts): **filter by `event_type`**, discard the rest, and use your own consumer group (`tema-11-...-group`). The `MESSAGE_UNBLOCKED` example in contratos-kafka §4.2 is illustrative; this is the real one:
```json
{
  "event_id": "a1b2c3d4-0000-4000-8000-000000000001",
  "event_type": "MESSAGE_UNBLOCKED",
  "event_version": 1,
  "timestamp": "2026-09-18T20:51:03Z",
  "producer": "tema-07-llm-service",
  "payload": {
    "message_id": "msg-002", "incident_id": "eee5cf4d-2903-42dd-bcc8-fead34b06450",
    "course_id": "curso-42", "user_id": "alumno-1", "resolved_by": "doc-1",
    "resolution": "REVERSED", "resolution_reason": "Los enlaces eran material de la catedra, falso positivo."
  }
}
```
Every message also carries the mandatory headers `eventId`, `eventType`, `traceparent` (W3C) and `X-Request-Id`. Tema 07 also attempts a complementary HTTP notice: `POST` through the Gateway to `/api/notifications/v1/moderation-events` (an **assumed** route, best effort, runs mock/log-only with `NOTIFICATIONS_ENABLED=false`) — that notice goes to `notification-service`, not to Tema 11 directly, mentioned only for full picture. **On reversing a block, Tema 11 is the one who must publish/show the message in the chat** — Tema 07 only signals it happened, it does not reinsert the message.

## Critical blockers

None from external infrastructure (unlike Tema 02's Golden Set). The only real blocker is data: until Tema 11 sends a real `sender_id` (see open point C1), incidents have no real owner and appeals cannot be validated against their legitimate owner. On the Kafka side, `llm.events` must be created on the shared broker by the notifications team before `MESSAGE_UNBLOCKED` flows there.

## Open points to confirm with Tema 11

- **C1.** When will they start sending a real `sender_id`? Today it's mocked; without it incidents have no real owner. 🔴
- **C2.** How does Tema 11 handle `PENDING`/`PENDING_REVIEW` in the student UI (spinner, "under review", retry)? Define whether they retry with the same `message_id` (recommended: it's idempotent). 🔴
- **C3.** What does Tema 11 do if their 800 ms timeout expires with no response from us? Must treat it as `PENDING`, do not publish. 🔴
- **C4.** Who retries and how many times on a `5xx` from llm-service? Always reuse `message_id` to avoid duplicates. 🔴
- **C5.** Do they listen to `MESSAGE_UNBLOCKED` over Kafka or prefer the HTTP callback? On reversal, Tema 11 must publish/show the message — one single channel must be chosen. 🔴
- **C6.** Do they need to withdraw an already-published message? An `ALLOW` is not withdrawn without explicit review; if needed, a new flow must be defined. 🔴
- **N1.** (With `notifications-service`, not Tema 11) Is the route and payload of moderation-events what they expect? Affects whether the HTTP notice lands or stays mocked. 🔴 (another team)

Out of scope for Tema 11: the 30/90-day retention periods are a product/security decision, not chat's; detector thresholds are Tema 07's internal calibration against real data.

## Reasoning

A 2026-09-26 Kafka audit confirmed `MESSAGE_UNBLOCKED` is implemented; since contratos-kafka assigned one topic per domain, it is published on `llm.events` keyed by `message_id`, with the six-field envelope (`event_version: 1`) and the mandatory `eventId`, `eventType`, `traceparent` (W3C) and `X-Request-Id` headers. The audit found a correlation-propagation gap in the Kafka-to-Kafka flow; it must be fixed in code and tests, not relaxed in the contract. Next steps: Tema 11 confirms or corrects C1-C6 one by one, starting with C1 (real `sender_id`), which blocks appeals from making sense; once a point is agreed, `llm-service-v1-moderacion.openapi.yaml` and the pendientes tracker in the Tema 07 repo are updated the same day and this document stops listing it as open. The attached `tema-11-chat.md` is the Spanish source of this contract.
