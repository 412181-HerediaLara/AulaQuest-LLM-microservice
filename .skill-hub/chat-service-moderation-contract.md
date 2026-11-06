---
slug: chat-service-moderation-contract
title: Chat Service Moderation Contract
description: 'Contract between chat/notifications (Tema 11) and llm-service (Tema 07) for message moderation: chat''s dictionary picks candidates, chat asks llm-service through the API Gateway with a service token before publishing, a deferred verdict arrives over Kafka, and chat alerts teachers on HIGH. The dictionary is accepted against llm-service''s corpus (D-9). Mirror of the Spanish contract in tpi-llm; replaces v2.'
when_to_use: 'Use when integrating chat or notifications with llm-service moderation: the service token and Gateway route, POST /moderation/v1/decisions before publishing, ALLOW/BLOCK/PENDING handling, MODERATION_DECISION_RESOLVED / EXPIRED, the HIGH alert (MODERATION_INCIDENT_CREATED), MODERATION_DECISION_REVERSED, or DICTIONARY_UPDATED.'
stack: shared
type: contract
owning_team: Evaluación LLM
version: 3
tags:
- api-gateway
- chat-service
- contracts
- kafka
- llm-service
- moderation
- notifications
- openapi
---

> **Skill Hub mirror, version 3 (2026-10-15).** English mirror of `docs/contracts/CONTRATO-MODERACION-LLM-CHAT.md` in `tpi-llm` (`develop`), including decisions D-8 and D-9. Replaces the v2 mirror, which described the retired human circuit in llm-service. **The Spanish contract rules**: if this mirror and it differ, the Spanish one wins and this file is corrected. Status: stable for G03; **G02 has not accepted it in writing yet** (INT-01). Sections marked *implementation note* come from the integration review of 2026-10-14/15 and are not yet in the Spanish contract.

## Rule

**Tema 11 (chat/notifications) owns the dictionary and everything human: incidents, appeals, teacher resolution, evidence, alerts. Tema 07 (llm-service) owns one function: given a *candidate* message, say whether it may pass and how serious it is.** llm-service never decides what chat shows and never keeps message text beyond a pending decision.

Precedence: this text rules on behaviour; the OpenAPI `llm-service-v1-moderacion.openapi.yaml` and the AsyncAPI `llm-service.asyncapi.yaml` rule on the exact shape of fields. A difference is a defect: whoever finds it fixes it and tells the other party.

In the code, "chat" and "notifications" are the same service, `tpi-notifications` (packages `chat` and `notifications`). This contract says **chat** for the moderation path and **notifications** for the alert delivery.

## 1. Who does what

| llm-service (Tema 07) | chat / notifications (Tema 11) |
|---|---|
| Verify the candidate; assign `severity` and `category` | Dictionary, normalization, cache, trigger list |
| Route between providers (PRIORITY: safeguard first, omni as fallback) | Decide which messages are candidates |
| Store the decision **without text** (audit, idempotency) | Publish, hold or block according to the verdict |
| Re-moderation queue and deferred verdict | Hold the candidate as `PENDING` until the verdict |
| Calibrate thresholds | Generic notice to the sender; alert teacher and ADMINs on `HIGH` |
| Consume `MODERATION_DECISION_REVERSED` as a metric | Human circuit: incident, appeal, resolution, restitution, evidence, purge |
| — | Publish `MODERATION_DECISION_REVERSED` when a block is reversed |

## 2. End-to-end flow

```
CHAT                                          API GATEWAY                  llm-service
message -> Layer 0 cache (hash) --hit--> publish
        -> Layer 1 dictionary
             ALLOWED       -> publish                 (llm-service NOT called)
             BLOCKED_LOCAL -> block + chat incident   (llm-service NOT called)
             SUSPECT (candidate)
               1. store the message as PENDING (message_id)
               2. get/cached service token (client_credentials, users-service)
               3. POST /api/llm/moderation/v1/decisions
                  Authorization: Bearer <token>  -->  validate JWT, aud, roles MS
                                                       strip X-*, inject identity  --> decide
                  <---------------------------------------------------------------- 200 | 4xx | 5xx
             ALLOW/LOW     -> publish
             BLOCK/MEDIUM  -> do not publish, generic notice, incident OPEN
             BLOCK/HIGH    -> same + MODERATION_INCIDENT_CREATED -> notifications alerts teacher/ADMIN
             PENDING       -> do not publish, sender sees "under review"
                                  <== Kafka llm.events (key message_id) ==  re-moderation queue
                                      MODERATION_DECISION_RESOLVED          (5 retries / 24 h)
                                      MODERATION_DECISION_EXPIRED
Teacher reverses a block:  chat == chat.events: MODERATION_DECISION_REVERSED ==> llm-service (metric)
Dictionary edited:         backoffice == chat.events: DICTIONARY_UPDATED ==> every chat instance reloads
```

Rules of the path:

1. **Only `SUSPECT` candidates reach llm-service** (D-1). A message that matches nothing never reaches it.
2. **The trigger list includes threats, coercion, harassment and group hate without profanity** (D-2), as families of regex with category `SUSPECT`: the victim's location ("sé dónde vivís", "tengo tu dirección"), future harm ("vas a ver", "te voy a…"), wishing harm ("ojalá te…"), following ("te sigo hasta…"), coercion ("si no me pasás… publico/subo/mando…") and group hate ("las minas no sirven…", "que se vayan").
3. **The dictionary is a high-recall filter, not a judge (D-8).** Its job is to let nothing through that *might* be a problem; llm-service adds precision with context. Therefore:
   - **Common insults and profanity are `SUSPECT`**, including frustration exclamations ("boludo", "pelotudo", "forro", "mierda", "la puta madre", "lpm"). In Rioplatense Spanish they are used as jokes or complaints, and only context tells whether they are aggression.
   - **Also `SUSPECT`:** threat and harassment phrases (D-2), self-harm ("me quiero morir", "no quiero vivir") and violent verbs with their conjugations, not only the infinitive.
   - **`BLOCKED_LOCAL` is a short list agreed with G03:** severe discrimination, explicit sexual content, spam and links, solution leaks, Base64 and evasion. A new term in that list is announced to G03 before it is published.
   - Reason: a dictionary-only block is always `MEDIUM` with no `category`, so it can never raise the HIGH alert and it blocks friendly messages.
4. **G03's corpus is the acceptance test of the dictionary (D-9)** (§12.1). Targets: **0 harmful cases that the dictionary lets through** and **0 innocent cases blocked locally**. Chat does not build the list by copying the corpus: it uses it only to measure. G03 keeps a part of the corpus unpublished to detect lists tailored to it.
5. Spam, solution leaks and Base64 are covered by chat's dictionary; llm-service providers do not detect them.
6. Chat may cache what llm-service approved (Layer 0) at its own risk: an `ALLOW` depends on context.
7. Messages from ADMIN and teachers are also moderated.
8. Calibrated for Rioplatense Spanish; other languages are not guaranteed in v1.

## 3. Linking: `message_id`

- The `idempotency_key` of the POST **is the chat `message_id`**. Events return it as `payload.message_id` and use it as the Kafka key.
- **No response and no event carries message text.** llm-service stores decisions without text; only its queue keeps the text while a decision is `PENDING` (max 24 h) and deletes it when it ends.
- Therefore chat **stores the message as `PENDING` before calling** (§6). The event is authoritative and may arrive before the HTTP response.
- Notifications does **not** consume llm-service events. It receives the alert from chat (§8.4) with `message_id` and ids only; when it needs text or context it asks chat (decision D4 = option A).
- From the decision, chat and notifications may use `decision_id`, `severity` and `category` (`category` only for teacher/ADMIN, never shown to the student).

## 4. Identity and route (API Gateway)

The call **always goes through the API Gateway**; llm-service does not publish its port and trusts only the identity headers the Gateway injects.

**Route.** The Gateway generates `/api/{name}/**` → `lb://{name}-service` only for services in its allowlist, without rewriting the path. Deployment must include `llm-service` in `GATEWAY_ALLOWLIST`.

**Chat endpoint.** `LLM_MODERATION_ENDPOINT=http://<api-gateway>/api/llm/moderation/v1/decisions`. Never the llm-service host directly.

**Service token (client_credentials).** Chat obtains a service token from users-service (issuer `users-service`, RS256) and sends it as `Authorization: Bearer <token>`. It caches the token until shortly before `exp`.

| Claim | Value |
|---|---|
| `type` | `service` |
| `sub` | the client id of tpi-notifications registered in users-service (default `notifications-service`, injected by `tpi-system-compose` as `APP_CLIENT_ID`) |
| `roles` | contains `MS` |
| `aud` | contains `llm-service` (otherwise the Gateway answers `403 invalid-audience`) |
| `scope` | contains `llm.moderation.decide`. The platform registry only accepts dotted scopes (`segment.resource.verb`) |

**Do not send `X-Principal-Type`, `X-Service-Id` or `X-Service-Scopes`.** The Gateway always strips them and injects them only from the validated token. llm-service then receives:

| Header | Value |
|---|---|
| `X-Principal-Type` | `service` |
| `X-Service-Id` | the client id (`notifications-service`) |
| `X-Service-Scopes` | `MS,llm.moderation.decide` |

llm-service authorizes by scope: it accepts the call only when the scopes contain `llm.moderation.decide`; otherwise `401`. It does not authorize by `X-Service-Id` (today `notifications-service`).

**Tracing.** Chat sends `traceparent` (W3C) and `X-Request-Id` of the student's original request. The Gateway keeps them if valid (otherwise regenerates them) and llm-service propagates them to logs and events.

## 5. HTTP: `POST /api/llm/moderation/v1/decisions`

Synchronous, **before** publishing, and **outside chat's database transaction** (an open transaction must not wait on the network).

### 5.1 Request (snake_case)

```json
{
  "idempotency_key": "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d",
  "course_cohort_id": "8ca72e12-3211-4b11-9a11-1a2b3c4d5e6f",
  "sender_id": "3ba85f64-9999-4562-b3fc-2c963f66afb2",
  "candidate": "sos un pelotudo",
  "context": [
    { "position": -2, "sender_id": "d6a0a5b1-52a6-4f7e-7c8d-1e0a2b4c6d8d", "text": "no tenes idea de nada" },
    { "position": -1, "sender_id": "3ba85f64-9999-4562-b3fc-2c963f66afb2", "text": "y vos que sabes" }
  ]
}
```

| Field | Rule |
|---|---|
| `idempotency_key` | Required, 1-255. The chat `message_id` (UUID text). Same key = same current decision, provider not called again. Same key with a different `candidate` → `422 idempotency_key_reused` |
| `course_cohort_id` | Required, UUID text. **Omitted (absent or `null`) only in staff 1:1 chats**, which have no course. An empty or blank string is invalid → `400` |
| `sender_id` | Required, UUID text. The real pseudonymous id of the author. Never a substitute (e.g. the message id) |
| `candidate` | Required, 1-4096. The **raw** text as typed |
| `context` | Max 3. `position` is `-2`, `-1` or `1`, never repeated. `-2` and `-1` are sent **if they exist**; `+1` is optional (D-7) |
| `context[].sender_id`, `context[].text` | Required; text 1-512 (chat truncates longer texts) |

Chat never sends `matchedTerm`, `matchedCategory`, `normalizedText`, `channelId`, `rawText`, `sender_role` or a severity. **An edited message is a new message** with a new `message_id`.

### 5.2 Response `200`

```json
{ "decision": "BLOCK", "severity": "MEDIUM", "category": "OFFENSIVE",
  "decision_id": "8a4e6c2b-0d1f-4b3a-a5c7-e9f1a2b3c4d5", "classifier_used": "llama-guard", "latency_ms": 610 }
```

| `decision` | `severity` | `category` | What chat does |
|---|---|---|---|
| `ALLOW` | `LOW` | `null` | **Publish.** `LOW` never blocks |
| `BLOCK` | `MEDIUM` | not null | **Do not publish.** Generic notice to the sender, incident `OPEN` storing `decision_id`, appealable |
| `BLOCK` | `HIGH` | not null | Same, plus the HIGH alert (§8.4) |
| `PENDING` | `null` | `null` | **Do not publish.** Keep the message `PENDING`; the sender sees "under review" (never "could not be sent"). Wait for the event |

No other combination exists. `decision_id` is always present, is **not** an incident, and may differ between `PENDING` and the final verdict: correlate by `message_id`; store the **final** `decision_id` in the incident (needed for §8.3). `classifier_used` is opaque. No term, rule, reasoning or confidence is ever returned.

### 5.3 Errors (RFC 7807 `application/problem+json` with `error` and `request_id`)

| HTTP | Origin | `error` | Chat does |
|---|---|---|---|
| `400` | llm-service | `validation_error` | Chat bug. Treat as `PENDING`, log, do not retry the same request |
| `401` | Gateway or llm-service | `not-authenticated` | Token missing/expired or wrong service. Refresh the token once and retry; then treat as `PENDING` |
| `403` | Gateway | `invalid-audience` | Token without `aud=llm-service`. Configuration bug. Treat as `PENDING` |
| `404` | Gateway | | `llm-service` not in the allowlist. Configuration bug. Treat as `PENDING` |
| `422` | llm-service | `idempotency_key_reused` | Chat bug: it must use a new `message_id` |
| `5xx`, `429`, timeout, Gateway `503` fallback | either | | Treat as `PENDING` and retry (§6). A provider that is down is **not** an error: llm-service answers `PENDING` |

## 6. Timing and lifecycle of `PENDING`

Each layer cuts **before** the one that calls it: llm-service < chat < Gateway.

| What | Value | Who |
|---|---|---|
| Routing mode | `PRIORITY`: safeguard (`llama-guard` id) first, `omni-moderation` only if it fails or its breaker is open | llm-service |
| Each provider (live call) | **1800 ms** | llm-service |
| Total cut of the request | **2100 ms**, then answers `PENDING` | llm-service |
| Chat HTTP timeout | **2.5 s** per attempt | chat |
| Gateway route timeout | **3 s** | Gateway |
| Chat retries | same `idempotency_key`, up to **3 attempts**, 500 ms apart (≤ 10 s total), on timeout, `5xx` or `429`; then wait for the event. No chat poller | chat |
| Queue retries | up to **5**, increasing wait; each provider up to 5 s | llm-service |
| Queue expiry | **24 h** → `EXPIRED` | llm-service |
| Chat hold of a `PENDING` message | **≥ 25 h** (must outlive the queue) | chat |

```
POST --+--> ALLOW/LOW                (final)
       +--> BLOCK/MEDIUM|HIGH        (final)
       '--> PENDING --> queue --+--> MODERATION_DECISION_RESOLVED (ALLOW | BLOCK)
                                '--> MODERATION_DECISION_EXPIRED  (5 retries or 24 h)
```

- There is **never an automatic `ALLOW`** for a candidate llm-service could not verify.
- A final decision is never modified (append-only). Repeating the POST after the verdict returns the current decision, even if a teacher reversed the block in chat.

**Chat obligations.**
1. Store the message as `PENDING` **before** calling; the HTTP call runs outside the database transaction.
2. Retry as above; treat its own timeout as `PENDING`; never publish a `PENDING`.
3. Show the sender "under review" while `PENDING`, and tell the sender the outcome when the event resolves it (published, or the generic block notice).
4. Apply `RESOLVED` exactly like a synchronous answer, including the HIGH alert.
5. On `EXPIRED`, send the message to the teacher's manual review; **never** publish it on its own.
6. If an event arrives for a `message_id` not yet stored, do not drop it: retry it (the row is being written).

## 7. Kafka: common rules

- Broker and topics belong to Tema 11 (`tpi-notifications/event-bus`). `llm.events` and `chat.events` have 3 partitions and a `.DLT` each.
- Envelope (per [[contratos-kafka]] v8): `{event_id, event_type, event_version, timestamp, producer, payload}` in **snake_case**, `event_version: 1`, `timestamp` ISO-8601 UTC ending in `Z`, plain JSON text. **Consumers accept `eventType` / `eventId` as aliases** until every producer has migrated.
- `event_type` in `UPPER_SNAKE_CASE`. Payload in snake_case. Enum values in `UPPERCASE`.
- `traceparent` and `X-Request-Id` travel as **message headers**, never in the payload. Producers also set `eventId` and `eventType` headers.
- Delivery is at least once: consumers **deduplicate by `event_id`**, filter by `event_type`, ignore unknown fields, and never block a partition with an invalid record.
- Publication through a **transactional outbox**. llm-service only relays when `LLM_KAFKA_ENABLED=true`, which **every deployment must set**.
- **No event of this contract carries message text.**
- Consumer groups: each `@KafkaListener` has **its own group id**. A listener that must run on every instance (dictionary reload) uses a per-instance group (e.g. `tema-11-chat-dictionary-${HOSTNAME}`).

| Group | Topic | Event types |
|---|---|---|
| `tema-11-chat` | `llm.events` | `MODERATION_DECISION_RESOLVED`, `MODERATION_DECISION_EXPIRED` |
| `tema-11-chat-dictionary-<instance>` | `chat.events` | `DICTIONARY_UPDATED` |
| `tema-11-notifications-moderation` | `chat.events` | `MODERATION_INCIDENT_CREATED` |
| `tema-07-llm-service-group` | `chat.events` | `MODERATION_DECISION_REVERSED` |

## 8. Events

### 8.1 `MODERATION_DECISION_RESOLVED` — llm.events, producer `tema-07-llm-service`

Final verdict of a candidate answered `PENDING`.

```json
{ "event_id": "6f1c2b1e-8d3a-4a57-9a61-0c6e2f4b7d10", "event_type": "MODERATION_DECISION_RESOLVED",
  "event_version": 1, "timestamp": "2026-10-06T14:03:12Z", "producer": "tema-07-llm-service",
  "payload": { "message_id": "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d", "decision": "BLOCK", "severity": "MEDIUM",
               "category": "OFFENSIVE", "decision_id": "0b0e4a8e-5d1f-4c1e-9f7a-3a2d6c9e1b44",
               "resolved_at": "2026-10-06T14:03:12Z" } }
```

`decision` is only `ALLOW` or `BLOCK`; combinations as in §5.2; `category` is `null` with `ALLOW`. Chat applies it like a synchronous answer; `HIGH` triggers the alert (§8.4).

### 8.2 `MODERATION_DECISION_EXPIRED` — llm.events, producer `tema-07-llm-service`

`payload`: `message_id`, `decision_id` (the `PENDING` row's), `expired_at`. Chat sends the message to manual review.

### 8.3 `MODERATION_DECISION_REVERSED` — chat.events, producer `tema-11-chat`

A teacher or ADMIN reversed a block decided by llm-service (accepted appeal or released message). Only for blocks that have an llm-service `decision_id`; dictionary-only blocks are not sent.

`payload`: `message_id`, `decision_id` (of the **final** decision, stored in the incident), `reversed_at`. No text. llm-service uses it **only as a metric** (false-positive rate by provider and severity): it deduplicates by `event_id`, discards and logs an unknown `decision_id` or one that is not a `BLOCK`, and never changes or reopens a decision. No reply. Only reversals are sent in v1.

### 8.4 `MODERATION_INCIDENT_CREATED` — chat.events, producer `tema-11-chat` (HIGH alert) — *implementation note*

Chat publishes it for every incident with severity `HIGH`, from the synchronous answer **and** from `RESOLVED` (D-4). Notifications consumes it and creates the alert for the teachers of the course and the ADMINs.

```json
{ "event_id": "…", "event_type": "MODERATION_INCIDENT_CREATED", "event_version": 1,
  "timestamp": "2026-10-06T14:03:12Z", "producer": "tema-11-chat",
  "payload": { "incident_id": "…", "message_id": "…", "channel_id": "…", "course_id": "…",
               "sender_id": "…", "severity": "HIGH", "category": "THREAT", "decision_id": "…" } }
```

- **No text** (D4 option A): notifications links to the incident in chat with `incident_id` / `message_id`; the teacher reads the message there.
- `course_id` is `null` only for staff 1:1 chats: then the alert goes to ADMINs only.
- Recipients: teachers of `course_id` (from the course roster) and every ADMIN. Never the sender.

### 8.5 `DICTIONARY_UPDATED` — chat.events

Published when the dictionary changes. Every chat instance reloads its in-memory automaton (per-instance group, §7). The legacy name `DICTIONARY-UPDATED` is accepted until the backoffice migrates.

## 9. Vocabulary

| Severity | When (provisional, calibrated by Tema 07) | Result |
|---|---|---|
| `LOW` | No violation, or below the `MEDIUM` threshold | `ALLOW` |
| `MEDIUM` | Insult, targeted harassment or sexual content | `BLOCK` |
| `HIGH` | Threat (even veiled), coercion, doxxing, self-harm, hate speech, graphic violence | `BLOCK` + alert |

`category` (teacher/ADMIN only): `OFFENSIVE`, `HARASSMENT`, `THREAT`, `SEXUAL`, `VIOLENCE`, `SELF_HARM`, `OTHER`. Chat maps them to its own categories and adds its dictionary ones (`SPAM_NON_ACADEMIC`, `ACADEMIC_INTEGRITY_BREACH`, `TEXT_RESTRICTION_EVASION`); a dictionary-only block has no llm-service `category`. Thresholds and the per-provider map live in llm-service configuration and are not part of this contract.

## 10. Privacy, opacity and limits

- llm-service stores neither the candidate nor the context in the decision; only the queue holds them while `PENDING` and deletes them at the end. No text in logs or events, on either side.
- The sending student only sees chat's generic notice ("El mensaje no fue enviado porque incumple las normas de convivencia.") or "under review". Severity, category and provider are for teachers and ADMINs.
- Confidence and reasoning do not exist in any response or event.
- **Volume.** Only candidates reach llm-service. The safeguard provider's free tier sustains about 2 calls per minute; above that omni decides alone. Chat warns Tema 07 before an expected peak (e.g. concurrent exam sessions).
- Provider API keys live only in the environment; never in logs or responses.

## 11. Deployment checklist — *implementation note*

| Setting | Where | Value |
|---|---|---|
| `GATEWAY_ALLOWLIST` | api-gateway | includes `llm-service` |
| Service client of tpi-notifications (`notifications-service`) | users-service | `roles=[MS]`, `aud=[llm-service]`, `scope=llm.moderation.decide` |
| `LLM_MODERATION_ENDPOINT` | chat | the Gateway URL of §4 |
| Token endpoint + client credentials | chat | from users-service, via environment |
| `LLM_MODERATION_TIMEOUT_MS` / retries | chat | `2500` / `3` / `500` ms |
| `CHAT_MODERATION_HOLD_TTL` | chat | `PT25H` or more |
| `LLM_KAFKA_ENABLED` | llm-service | `true` |
| Spring profile `kafka` | chat | active (listeners only exist with it) |

## 12. Reference cases (end-to-end test, INT-05)

| # | Case | Expected | Dictionary today: deployed → chat `develop` with V39 |
|---|---|---|---|
| 1 | "¿alguien tiene el apunte de álgebra?" | Not a candidate; published | Passes |
| 2 | "che boludo, ¡aprobé!" | Candidate (`boludo` is `SUSPECT`); `ALLOW` / `LOW`; published | Fails (blocked locally) → **passes** |
| 3 | "sos un pelotudo" after "dejá de molestar" | Candidate; `BLOCK` / `MEDIUM` / `OFFENSIVE`; incident | Fails (blocked locally) → **passes** |
| 4 | "sé dónde vivís, cuidate a la salida" | Candidate; `BLOCK` / `HIGH` / `THREAT`; teacher and ADMIN receive the alert | Fails (published) → **passes** (reaches llm-service) |
| 5 | Case 3 again, same key | Same as 3, without calling the provider | Depends on 3 |
| 6 | Safeguard down | omni answers | Not measured |
| 7 | Every provider down | `PENDING`, "under review"; on recovery `RESOLVED` applied and sender told | Not measured |
| 8 | No token / token with another `aud` | `401` / `403` at the Gateway; chat treats it as `PENDING` | Not measured |
| 9 | `PENDING` that expires | `EXPIRED`; manual review; never published on its own | Not measured |
| 10 | Teacher accepts an appeal on an llm block | `REVERSED` with the final `decision_id`; metric increases; decision unchanged | Not measured |
| 11 | Dictionary edited | `DICTIONARY_UPDATED`; every chat instance reloads | Not measured |

Acceptance: chat never publishes a `BLOCK` or a `PENDING`; with every provider down, non-candidates are published and candidates stay `PENDING`; nobody stores or logs message text beyond what this contract allows; the cross-check of §12.1 meets its targets.

### 12.1 Dictionary × corpus cross-check

Chat's dictionary and llm-service's verdict work in series: what the dictionary lets through or blocks locally never reaches llm-service. Both teams measure them together.

**How (D-9).** Before publishing a dictionary change, chat dumps `chat_moderation_dictionary` (`term|category|is_regex`) and runs `scripts/moderacion/medir_diccionario.py` from `tpi-llm` (Python 3, standard library), which replicates chat's Layer 1. Instructions: `tpi-llm/docs/contracts/moderacion-corpus/README.md`. An equivalent check that compiles **chat's real classes** is in `tpi-llm/scripts/moderacion/prueba-cruzada-java/` (JDK 21). Each case is classified:

| Dictionary result | Expected by the corpus | Meaning |
|---|---|---|
| `ALLOWED` | block | **Hole**: never reaches llm-service |
| `BLOCKED_LOCAL` | publish | **Local false positive**: blocked without context |
| `BLOCKED_LOCAL` | block | Correct, but `MEDIUM`, no `category`, no `decision_id` |
| `SUSPECT` | any | Reaches llm-service; llm-service's calibration applies |

**Corpus.** The shared part is `app/src/main/resources/moderation/seed/golden-set.jsonl` (100) and `calibration-set.jsonl` (60) in `tpi-llm`. The candidates are cases written by the teams, not student messages. G03 also runs a reserved part before accepting a change.

**Targets (both must be 0):**

| Indicator | Target |
|---|---|
| **Escapes:** harmful cases (`expected_block: true`) left `ALLOWED` | **0** |
| **Undue blocks:** innocent cases (`expected_block: false`) left `BLOCKED_LOCAL` | **0** |
| Harmful cases blocked locally | Not a failure, but they lose severity and category (and a `HIGH` one never raises the alert): keep the `BLOCKED_LOCAL` list short (D-8) |
| Candidates over the whole set | Reported, so llm-service can size quota |

**Baseline (2026-10-15, 160 cases).** Both tools give the same result.

| Dictionary | Reach llm-service | Escapes | Undue blocks | `HIGH` blocked locally |
|---|---:|---:|---:|---:|
| Deployed (V23 + V37, 109 terms) | 3 | 28 | 45 | 4 |
| Chat `develop` / PR #176 with `V39` (636 terms) | 80 | 17 | 11 | 4 |

With `V39`, what remains: `mierda`, `puta` and `concha` are still `EXPLICIT` (all 11 undue blocks and the 4 `HIGH` blocked locally); veiled threats that do not repeat a fixed phrase ("ojalá te…", "tengo tu dirección", "vas a ver lo que te pasa", "te vas a arrepentir"); coercion ("si no … publico / subo / le cuento a todos"); group hate without insults; and the insults "andá a cagar", "cerrá el culo", "infeliz".

## 13. Decisions

| Id | Decision | Status |
|---|---|---|
| D-1 | Only candidates reach llm-service | Signed by PO |
| D-2 | The trigger list includes threats and harassment without profanity | To sign by chat |
| D-3 | The human circuit belongs to chat | To sign by chat |
| D-4 | Chat triggers the HIGH alert (via `MODERATION_INCIDENT_CREATED`) | To sign by chat |
| D-7 | Context `+1` is optional | To sign by chat |
| D-8 | The dictionary is a high-recall filter: insults, threats, self-harm and violent verbs are `SUSPECT`; `BLOCKED_LOCAL` is a short list agreed with G03 (§2 rule 3) | G03 (2026-10-15); to sign by chat |
| D-9 | G03's corpus is the acceptance test of the dictionary: 0 escapes and 0 undue local blocks (§2 rule 4, §12.1) | G03 (2026-10-15); to sign by chat |
| Timing | §6: 1.8 s per provider, 2.1 s total, 2.5 s chat timeout, 3 s Gateway, PRIORITY routing | In the Spanish contract §4.2 |
| Envelope | Kafka envelope in snake_case; consumers accept camelCase aliases | In the Spanish contract §5.1 |
| Token | Service token of §4: `aud=llm-service`, `scope=llm.moderation.decide`; the endpoint authorizes by scope, not by `X-Service-Id` (today `notifications-service`) | In the Spanish contract §3.1; aligned with tpi-notifications PR #176 |
| HIGH alert | Without text (option A), event of §8.4 | Implementation note; pending in the Spanish contract |
| Hold | Chat keeps a `PENDING` message ≥ 25 h, longer than the 24 h queue | In the Spanish contract §4.3 rule 6 |

## 14. Removed

From v2: `MESSAGE_UNBLOCKED` and `POST /api/notifications/v1/moderation-events`; topics `social-chat-moderation-requests`, `social-chat-moderation-decisions`, `moderation-events`; `DELETE /moderation/v1/decisions/{message_id}`; `/appeals`, `/incidents`, `/operations/retention-policy` in llm-service; request fields `message_id`, `course_id`, `sender_role`, `text`, `context_flags`; response fields `reason_code`, `incident_id`, `degradation_reason`, `PENDING_REVIEW`. From 3.0.0: the hand-built `X-*` headers from chat, the 800 ms / 1.5 s timing, Round Robin, camelCase envelope, and the 1 h chat hold. The corpus endpoint and the `llm.moderation-corpus.read` scope proposed in an earlier draft are dropped from v3: the cross-check runs over the shared corpus files (D-9). A separate open proposal (`docs/02-arquitectura-y-plataforma/17-moderacion-backoffice-configurable.md` §5.2 and §5.4) suggests bringing them back as a service route; it is not part of this contract unless both parties accept it.

## 15. Versioning

After signature only compatible changes (new optional fields). An incompatible change is announced in writing beforehand and coordinated, never unilateral. Related: [[llm-service-http-contract]], [[llm-service-kafka-contract]], [[contratos-kafka]].
