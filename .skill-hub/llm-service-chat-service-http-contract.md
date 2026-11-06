---
slug: llm-service-chat-service-http-contract
title: LLM Service and Chat Service HTTP Contract
description: 'HTTP contract between llm-service and chat/notifications: the synchronous moderation decision
  chat asks before publishing a suspicious candidate.'
when_to_use: 'Use when chat/notifications moderates a message with llm-service: POST /moderation/v1/decisions,
  service token, ALLOW BLOCK PENDING, severity, category, idempotency_key, dictionary candidates.'
stack: shared
type: contract
owning_team: Evaluación LLM
version: 6
tags:
- chat-service
- contracts
- gateway
- http
- idempotency
- llm-service
- moderation
- openapi
---

## Rule

This contract covers the **HTTP** relation between llm-service (Tema 07, provider) and chat/notifications (Tema 11, `notifications-service`). Events are in `llm-service-kafka-contract`. The attached OpenAPI (`llm-service-v1-moderacion.openapi.yaml` 4.0.1) is the exact shape; the full rules live in `docs/contracts/CONTRATO-MODERACION-LLM-CHAT.md` of tpi-llm. Where this text and the YAML differ, the YAML wins and the difference is a defect to report.

- **Chat owns** the dictionary, what the student sees, incidents, appeals, teacher review, evidence and alerts.
- **llm-service owns** one function: given a *candidate* message, say whether it may pass and how serious it is. It never decides what chat shows.
- Before publishing a candidate, chat asks llm-service **synchronously** and publishes **only on `ALLOW`**.

## Which messages reach llm-service

- Chat's dictionary (Layer 1) sends only `SUSPECT` messages (D-1). `ALLOWED` and `BLOCKED_LOCAL` never reach llm-service.
- **The dictionary is a high-recall filter, not a judge (D-8).** Common insults and frustration words ("boludo", "pelotudo", "mierda", "la puta madre", "lpm") are `SUSPECT`: in Rioplatense Spanish only the context tells a joke from an insult. Threat and harassment phrases without profanity (D-2), self-harm phrases and violent verbs with their conjugations are `SUSPECT` too. `BLOCKED_LOCAL` is a short list agreed with Tema 07: serious discrimination, explicit sexual content, spam and links, solution leaks, Base64 and evasion.
- **The Tema 07 corpus is the dictionary's acceptance test (D-9):** 0 harmful cases the dictionary lets through and 0 innocent cases blocked locally. Run `scripts/moderacion/medir_diccionario.py` from tpi-llm against a dump of `chat_moderation_dictionary`. Do not copy the corpus into the list: it measures, it is not the list.

## Identity

- Always through the API Gateway: `POST /api/llm/moderation/v1/decisions`. No direct calls to llm-service.
- Chat requests its **own** `client_credentials` token from Users and sends it as `Authorization: Bearer`. The client is **`notifications-service`** and the scope is **`llm.moderation.decide`**, audience `llm-service`; both are provisioned in tpi-system-compose 1.33.18.
- The token request to `POST {gateway}/api/users/public/auth/token` is **JSON in snake_case**: `{"client_id", "client_secret", "grant_type": "client_credentials", "scope": "llm.moderation.decide", "audience": "llm-service"}` (Users' `ClientCredentialsRequest`). A form body gets `415`; camelCase keys get `400 client_id: must not be blank`. The response is `access_token`, `token_type`, `expires_in`.
- The Gateway turns the token into `X-Principal-Type: service`, `X-Service-Id: notifications-service`, `X-Service-Scopes: llm.moderation.decide`; caller-made `X-*` headers are dropped. llm-service authorizes **by scope**, not by service id. Missing identity or scope: `401`.
- Send `traceparent` and `X-Request-Id`; llm-service propagates them to logs and events.

## Request (`snake_case`)

| Field | Required | Rule |
|---|---|---|
| `idempotency_key` | yes | 1-255. **The chat `message_id`.** Same key = same current decision without calling a provider again. Same key with another `candidate` = `422 idempotency_key_reused`. An edited message is a new message with a new id |
| `course_cohort_id` | yes* | ≤ 255. Platform partition key. *Omitted **only** in staff 1:1 chats, which have no course. Never `""` |
| `sender_id` | yes | ≤ 255. Pseudonymous id of the real sender. Never substitute another id |
| `candidate` | yes | 1-4096. The **raw** text as typed, not the normalized one |
| `context` | no | Up to 3 items, positions `-2`, `-1` (sent if they exist) and an optional `1`, never repeated. Each has `position`, `sender_id`, `text` (1-512) |

Chat never sends a severity, the matched term, the normalized text or a role.

## Response `200`

`decision`, `severity`, `category`, `decision_id`, `classifier_used`, `latency_ms`. Only these combinations exist:

| `decision` | `severity` | `category` | What chat does |
|---|---|---|---|
| `ALLOW` | `LOW` | `null` | Publish. `LOW` never blocks |
| `BLOCK` | `MEDIUM` | not null | Do not publish; generic notice to the sender; incident `OPEN`; the student may appeal in chat |
| `BLOCK` | `HIGH` | not null | Same, and **chat alerts the teacher and ADMINs** |
| `PENDING` | `null` | `null` | Do not publish; show "under review"; wait for `MODERATION_DECISION_RESOLVED` or `_EXPIRED` |

`category` is one of `OFFENSIVE`, `HARASSMENT`, `THREAT`, `SEXUAL`, `VIOLENCE`, `SELF_HARM`, `OTHER`, for teachers and ADMINs only. `decision_id` is always present, is not an incident and may change between `PENDING` and the final verdict: correlate by `idempotency_key`. `classifier_used` is opaque text (today `llama-guard`, which is gpt-oss-safeguard-20b, or `omni-moderation`); never branch on it. No reasoning, confidence or matched term is ever returned.

## Times

| What | Value | Who |
|---|---|---|
| Routing | `PRIORITY`: the safeguard model decides first; omni answers only if it fails or its breaker is open | llm-service |
| Each provider | 1.8 s | llm-service |
| Total cut | **2.1 s**, then `PENDING` | llm-service |
| Chat HTTP timeout | **2.5 s** (never below llm-service's cut, or everything ends `PENDING`) | chat |
| Chat retries | same key, up to 3 times in ≤ 10 s on timeout, `5xx` or `429`; then wait for the event | chat |
| Re-moderation queue | up to 5 retries, expires at **24 h** → `MODERATION_DECISION_EXPIRED` | llm-service |
| Chat's pending hold | **more than 24 h** (e.g. 25 h), or a late `RESOLVED` is lost | chat |

Chat persists the message as `PENDING` **before** calling: the event may arrive before the HTTP response. A provider that is down is not an error: llm-service answers `PENDING`.

## Errors (RFC 7807 with `error` and `request_id`)

| Status | When | Chat does |
|---|---|---|
| `400` `validation_error` | Invalid request | Chat bug: treat as `PENDING`, log it, do not retry the same request |
| `401` | No identity or no `llm.moderation.decide` scope | Renew the token and retry once; otherwise treat as `PENDING` |
| `422` `idempotency_key_reused` | Same key, another candidate | Chat bug: use a new `message_id` |
| `5xx`, `429`, timeout | Infrastructure failure | Treat as `PENDING` and retry with the same key |

## Removed

`DELETE /moderation/v1/decisions/{message_id}`, `MESSAGE_UNBLOCKED`, appeals, incidents and retention routes (they belong to chat); request fields `course_id`, `sender_role`; severities `BAJA/MEDIA/ALTA` on the wire; the 800 ms cut; scope `moderation:decide`; client `chat-service`.

## Reasoning

The decision is synchronous and blocking on purpose: a message must never reach other students without passing here first. When a candidate cannot be verified the answer is `PENDING`, never an automatic `ALLOW`. The dictionary only decides who is worth asking; the context-aware verdict is llm-service's, which is why the dictionary must send it everything doubtful.
