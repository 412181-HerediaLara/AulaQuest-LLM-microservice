---
slug: llm-service-kafka-contract
title: LLM Service Kafka Contract
description: Canonical payloads, keys and event types of the llm-service Kafka events on llm.events, courses.events
  and administration.events, by counterpart, conforming to contratos-kafka (AsyncAPI 8.3.1).
when_to_use: 'Use when consuming or publishing llm-service events on llm.events, courses.events or administration.events:
  ATTEMPT_CLOSED, SCORE_* (incl. NOT_EVALUATED, CORRECTED), moderation, ingestion, keys.'
stack: shared
type: contract
owning_team: Evaluación LLM
version: 18
tags:
- asyncapi
- backoffice-service
- chat-service
- contracts
- courses-service
- events
- kafka
- llm-service
- llm.events
- practice-service
---

## Rule

Use the attached complete ZIP as the canonical integration package for llm-service Kafka contracts. It contains the AsyncAPI baseline plus the accepted Tema 02 calibration-result addendum. For those calibration result events, the addendum supersedes legacy proposed names and payloads in the baseline. It distinguishes accepted contract from implementation status.

- The LLM domain owns `llm.events`. Every event uses the six-field envelope `event_id`, `event_type`, `event_version` (exactly `1`), `timestamp`, `producer`, `payload`, as plain JSON text, in `snake_case` since AsyncAPI 9.0.0 (2026-10-11). Event types are `UPPER_SNAKE_CASE` in English.
- Each `operations` entry carries `x-implementation-status` (`implemented` or `proposed`) and each channel carries `x-topic-status` (`available` or `assigned`). Read the operation description too: `SCORE_CORRECTED` is marked implemented because the code exists, but it is switched off and not agreed with practice-service.
- **Everything on the wire is `snake_case`** (project rule, AsyncAPI 9.0.0): the envelope and the payloads of every implemented event, published or consumed. Field names written below in camelCase for readability travel in `snake_case` (`attemptId` is `attempt_id`). Only the header names (`eventId`, `eventType`, `traceparent`, `X-Request-Id`) and enum values keep their form. The attached ZIP predates 9.0.0; where it differs, `docs/contracts/llm-service.asyncapi.yaml` 9.2.0 in tpi-llm wins.
- This contract is **Kafka only**. HTTP is in `llm-service-practice-service-http-contract`, `llm-service-courses-service-http-contract`, `llm-service-backoffice-service-http-contract` and `llm-service-chat-service-http-contract`.
- Changes are **additive**: `eventVersion` stays `1`, new fields are optional and consumers ignore unknown fields. An incompatible change is agreed with the notifications team first.

## Accepted Tema 02 calibration-result contract (2026-10-11)

This section is authoritative for Tema 02 and overrides older text below that describes `CALIBRATION_APPROVED` / `CALIBRATION_OUT_OF_TOLERANCE` as proposed.

- `courseId` and `courseCohortId` are the same UUID in this integration. Use `courseCohortId` as the canonical cross-service identifier and `course_cohort_id` in JSON.
- A teacher configures and starts a custom calibration run manually. Changing `ai_enabled` does not start a run. Courses decides whether to enable AI; llm-service reports the result and current status.
- Courses can query `GET /api/llm/courses/{courseCohortId}/calibration-status`, which returns `registered`, `calibration_state`, and `effective_calibration_id`. A specific-run GET exists, but currently has teacher authorization; Courses should use the status GET unless M2M access to run details is separately enabled.
- Run states are `QUEUED`, `RUNNING`, `PASSED`, `FAILED`, and `CANCELLED`. `PASSED` does not mean the calibration is activated (`ACTIVE`).
- The accepted terminal event types are `CALIBRATION_PASSED` and `CALIBRATION_FAILED`, published on `llm.events`; no `PENDING` or `RUNNING` events. The full six-field JSON envelope and payload use snake_case per platform v8, with `event_version: 1`.
- Payload: `course_cohort_id`, `calibration_run_id`, `state` (`PASSED`/`FAILED`), `rubric_version_id`, `golden_set_version_id`, `model_deployment_id`, `occurred_at`; `failure_code` appears only for FAILED and is a stable safe code, never free text.
- Kafka key is the UUID value of `course_cohort_id`. The producer preserves `event_id` on retries; consumers deduplicate by `event_id`. `traceparent` and `X-Request-Id` remain required headers. The exact names of mirrored event identity headers remain open under issue #150.
- Contract accepted, publication not implemented yet. The schema/wire format must be deployed in the coordinated cutover; do not treat these events as live until then.

Legacy camelCase schema notes elsewhere in the current AsyncAPI baseline describe the pre-cutover format and do not override this accepted target or the platform v8 rule.

## Topics and keys

| Topic | What travels | Key | Status |
|---|---|---|---|
| `llm.events` | `ATTEMPT_CLOSED` (practice-service to llm-service); `SCORE_CALCULATED`, `SCORE_NOT_EVALUATED`, `SCORE_DEFERRED`, `SCORE_DEFERRED_RETRY_EXHAUSTED`, `EVALUATOR_UNAVAILABLE`, `EVALUATOR_RECOVERED`, `MODERATION_DECISION_RESOLVED`, `MODERATION_DECISION_EXPIRED`, `COURSE_MATERIAL_INGESTION_FAILED` (llm-service to consumers); proposed `SCORE_CORRECTED` (implemented but off), accepted-but-not-implemented `CALIBRATION_PASSED` and `CALIBRATION_FAILED`, `JAILBREAK_INCIDENT_DETECTED` | `attemptId` for attempts and scores; `incidentId` for the evaluator incident events; the value of `message_id` for the moderation events; `courseCohortId` for the ingestion failure; `rubricVersionId` for `CALIBRATION_*` | **available** |
| `courses.events` | Consumed by llm-service: `COURSE_MATERIAL_UPLOADED`, `_UPDATED`, `_REMOVED` (implemented); `COURSE_ARCHIVED` (proposed) | `courseCohortId` | available |
| `chat.events` | Consumed by llm-service: only `MODERATION_DECISION_REVERSED` from producer `tema-11-chat` (implemented 2026-10-15) | the value of `message_id` | available |
| `administration.events` | Consumed by llm-service: `MODEL_CHANGED` (proposed) | producer-defined | available |

`llm.events` mixes event types, so **every consumer filters by `eventType`** and discards the rest. llm-service consumes only `ATTEMPT_CLOSED` from it and ignores its own events without reserving them. The official dead letter topic is `llm.events.DLT`; llm-service does not publish there yet: its rejected input goes to its `event_dead_letter` table, which keeps only redacted metadata (ids, reason, size, fingerprint), not the message body. The notifications team accepted in writing (2026-10-10) that, when llm-service does publish there, it sends only a redacted envelope with no student text and no exception headers. Nobody reads that topic and it notifies nobody.

## How we work (all counterparts)

- **Bus.** Two addresses for the same broker, both in the attachment's `servers`: `tpi-plataforma.tail767776.ts.net:9092` from the Tailscale mesh, where each team deploys, and `event-bus:29092` only inside the platform host's Docker network. contratos-kafka names the variable `KAFKA_BOOTSTRAP_SERVERS`; llm-service's own is `KAFKA_BOOTSTRAP`: make sure your compose injects the variable your app reads. llm-service consumes with group `tema-07-llm-service-group`; each consumer uses its **own** group.
- **Envelope in the body**, plain JSON text, exactly six fields. `eventId` and `eventType` are repeated as headers so consumers can filter without parsing. No `__TypeId__` header. `producer` follows `tema-XX-service-name` (llm-service publishes `tema-07-llm-service`; practice-service `tema-05-practice-service`).
- **Correlation headers are mandatory.** Every message requires `eventId`, `eventType`, `traceparent` (a valid W3C Trace Context, lowercase, ids not all zeros) and `X-Request-Id` (1 to 200 characters, no Unicode control characters and no line or paragraph separators; symbols, spaces and printable Unicode are fine). The last two carry end-to-end correlation and never go in the `payload`. Results carry the same `X-Request-Id` and trace as the `ATTEMPT_CLOSED` that caused them.
- **`timestamp` is text**, ISO-8601 UTC ending in `Z`, for example `"2026-09-19T23:53:00Z"`. A numeric `Instant`, another offset or a missing value is not accepted.
- **Bad input.** A repeated `eventId` is ignored. An event is rejected into `event_dead_letter`, producing no effect and without blocking the partition, when it has malformed JSON, a missing or non-UUID `eventId`, an `eventVersion` other than `1`, a `timestamp` that is not ISO-8601 UTC text, a `producer` outside `tema-XX-service-name`, a missing or invalid `traceparent` or `X-Request-Id`, non-UUID `attemptId`, `courseCohortId` or `learnerId`, or a `transcript` that is not an array. Envelope and header checks happen before the `eventId` is reserved, so a corrected event can be resent with the same `eventId`; after a payload rejection the id is reserved, so resend it with a new one.
- **Size.** Pilot limits agreed with practice-service, **not validated yet**: 200 turns, 4000 Unicode code points per turn, 512 KiB for the whole event. llm-service never truncates. The broker hard limit is 1 MiB (platform team); the 512 KiB is a design margin.

## Practice service (Tema 05)

practice-service publishes a closed attempt and reads the result later from the same topic: nobody waits for the evaluation in the same call.

- **Never block the submission.** Accept the closed attempt and grant base XP right away, without waiting for the score: an evaluator outage must never block a student, and a student with no chat can still submit. When the result arrives, forward it to the challenges engine (Tema 03), which applies the XP modifier. llm-service returns only a 0 to 100 score and its breakdown, never XP, pass or fail, grades or badges.
- **`ATTEMPT_CLOSED`.** Key `attemptId`, one event per closed attempt, published through an outbox; reuse the same `eventId` and payload when a send is retried. Payload:
  - Required: `attemptId`, `courseCohortId`, `learnerId` (UUIDs) and `transcript` (an array, possibly empty).
  - Optional, sent by practice-service on new events: `challengeId` (UUID; without it the calibration gate cannot apply), `conversationId` (UUID or `null` when several conversations were consolidated; informative, never used to evaluate) and `closeReason` (`SUBMITTED`).
  - Each turn: `role` (`student` or `tutor`), `content` (non-empty), and optional `interactionId`, `position` (the array index; llm-service does not validate it), `at` (ISO-8601 UTC) and `outcome` (`completed`, `blocked`, `unavailable`).
  - `transcript` is the only chat evaluated: llm-service reads no other history. A turn without `outcome` (old v1 events) counts as usable. A `student` turn with `outcome` `unavailable` has no `tutor` turn and is neither sent to the model nor penalised.
  - Never send the expected solution, hidden tests, tokens, workspace, telemetry or `riskLevel`.
- **`SCORE_CALCULATED`.** Payload `attemptId`, `courseCohortId`, `learnerId`, `rubricVersionId`, `rubricKind` (`DEFAULT_INSTITUTIONAL` or `MODULAR_CUSTOM`, required), `score` (integer 0 to 100, weighted by code, not by the model; do not recompute it), `dimensions` (a map of dimension key to integer 0 to 100; with the institutional rubric exactly `autonomy`, `clarity`, `progression`, `compliance`, `efficiency`), optional `justifications` (one short text per dimension, 1 to 280 characters, never the evaluator confidence) and `evaluator` (`provider`, `model`, opaque text). Modular rubrics are implemented but switched off (`llm.evaluation.modular-rubrics.enabled=false`) until practice-service accepts `dimensions` as a free map; while off, an attempt with a modular rubric is deferred with `RUBRIC_UNAVAILABLE`.
- **`SCORE_NOT_EVALUATED`.** A **terminal result with no score**, published once per attempt, with no call to the model. Payload `attemptId`, `courseCohortId`, `learnerId`, `reason`: `NO_CHAT` (empty `transcript`) or `NO_USABLE_TUTOR_RESPONSE` (only `unavailable` turns). No `score`, `dimensions` or `retryFrom`. It is not a zero and it is not pending: do not retry and do not show a grade. A mix of usable and `unavailable` turns is evaluated on the usable ones. Its effect on the overall grade belongs to Tema 03.
- **`SCORE_DEFERRED`.** Payload `attemptId`, `courseCohortId`, `learnerId`, `reason` (`MODEL_UNAVAILABLE`, `INVALID_MODEL_RESPONSE`, `RUBRIC_UNAVAILABLE`), `retryFrom` (first eligible UTC instant). llm-service **retries by itself** with bounded exponential backoff (30 min, 1 h, 2 h, 4 h, 4 h by default, not an SLA) and publishes another `SCORE_DEFERRED` for each failed retry. practice-service must not resend the close to force a retry. While an attempt waits, its transcript stays in llm-service's retry queue and is deleted once it is evaluated or the retries run out.
- **`SCORE_DEFERRED_RETRY_EXHAUSTED`.** Published once when a deferred attempt runs out of retries. Payload `attemptId`, `courseCohortId`, `learnerId`, `attemptCount`, `occurredAt`. Key `attemptId`. `attemptCount` is the number of **retries done**, not total executions: at exhaustion it equals the limit fixed when the attempt was queued, **5 by default** (`llm.evaluation.deferred-retry.max-retries`, configurable). Do not expect 6. Show it as an evaluation error with no grade, neither pending nor zero.
- **`SCORE_CORRECTED`.** *Proposed, implemented but off* (`llm.evaluation.score-corrected-event.enabled=false`) until practice-service agrees. Published when a teacher changes a grade; confirming a grade publishes nothing. Payload `attemptId`, `courseCohortId`, `learnerId`, `correctionId`, `rubricVersionId`, `previousScore`, `score`, `dimensions`, `origin` (`APPEAL`, `AUDIT_SAMPLE`, `LOW_CONFIDENCE`). It never carries the teacher's reason. It does not replace or delete `SCORE_CALCULATED`, and the teacher fixes the total, so do not recompute it from the dimensions. Corrections stored while it was off are not republished. practice-service does not consume it yet and rejects "latest event received" as the current-grade rule: the rule needs an authoritative revision and a rule for out-of-order delivery, still to be agreed.
- **`EVALUATOR_UNAVAILABLE` and `EVALUATOR_RECOVERED`.** An evaluator outage is one incident. `EVALUATOR_UNAVAILABLE` opens it (payload `incidentId`, `reasonCode` as a blind code and never the provider message, `occurredAt`, `courseCohortId`, `affectedAttemptCount`; `deploymentId` is reserved and always `null`); `EVALUATOR_RECOVERED` closes it when the last attempt of the incident is evaluated (payload `incidentId`, `occurredAt`). If the incident closes because every attempt ran out of retries, there is no recovery event. Key `incidentId`. practice-service ignores both.
- **One result per attempt.** An attempt that already has a `SCORE_CALCULATED` or a `SCORE_NOT_EVALUATED` is never evaluated again, even if `ATTEMPT_CLOSED` is resent with a new `eventId`; a second distinct event for the same `attemptId` is suppressed, never a second grade. There is no AI re-evaluation: the only way a grade changes is a teacher correction.
- **Consumers.** Consume the raw JSON body, keep only the `SCORE_*` types you need, dedupe by `eventId`. Do not use "latest event wins": a calculated score never goes back to deferred or exhausted because of a late event, an exhausted attempt never goes back to pending because of an earlier deferral, and a contradiction between terminal results is recorded for intervention rather than decided by arrival order.
- **Open with other teams.** Context and rubric selection and the destination of the grade (Tema 03), and production retention, erasure, encryption and ACL (platform) are not agreed. The 30-day dead-letter retention, the 72-hour erasure and a 30 s evaluation budget were **not** ratified. The calibration gate (`llm.evaluations.calibration-gate-enabled`) is off by default, so an attempt is evaluated even with a `challengeId`.
- **Test bot.** In some environments the evaluator is a test bot (`fake`): scores are arbitrary and `evaluator` says `fake`, but the events have the real shape. When it switches to the real model nothing changes for you.

The build and test guide for practice-service is [[building-the-practice-service-tutor-client-and-score-consumer]].

## Chat service (Tema 11)

- **`MODERATION_DECISION_RESOLVED`.** The final verdict of a candidate that the decision API answered `PENDING`. Payload in `snake_case`: `message_id` (the `idempotency_key` of the decision call), `decision` (`ALLOW` or `BLOCK`, never `PENDING`), `severity` (`LOW` with `ALLOW`, `MEDIUM` or `HIGH` with `BLOCK`), `category` (`OFFENSIVE`, `HARASSMENT`, `THREAT`, `SEXUAL`, `VIOLENCE`, `SELF_HARM`, `OTHER`, or `null` with `ALLOW`; for teachers and admins only), `decision_id`, `resolved_at`. It never carries the candidate text. Key: the value of `message_id`.
- **`MODERATION_DECISION_EXPIRED`.** Nobody could resolve a `PENDING` candidate (retries exhausted or the 24 h TTL passed). Payload `message_id`, `decision_id`, `expired_at`. chat-service sends it to manual review and never publishes it by itself. Key: the value of `message_id`.
- **`MODERATION_DECISION_REVERSED` (consumed, implemented).** chat-service publishes it on `chat.events` (producer `tema-11-chat`, key the value of `message_id`) when a teacher or ADMIN overturns one of llm-service's blocks. Payload `message_id`, `decision_id` (of the **final** decision, not the `PENDING` one), `reversed_at` (ISO-8601 UTC ending in `Z`). llm-service uses it **only as a metric** (`llm.moderation.false_positive` by provider and severity): it never changes or reopens a decision and there is no reply. It deduplicates by `event_id`, ignores the other chat events and discards an unknown `decision_id` or one that is not a `BLOCK`. The message must carry `traceparent` and `X-Request-Id`; without them, or from another producer, it goes to `event_dead_letter`.
- **`MESSAGE_UNBLOCKED` is gone.** It was withdrawn from the contract and the code in v8.0.0: the human circuit belongs to chat-service.

The HTTP side is `llm-service-chat-service-http-contract`.

## Courses service (Tema 02)

- **Consumed, implemented.** `COURSE_MATERIAL_UPLOADED`, `COURSE_MATERIAL_UPDATED` and `COURSE_MATERIAL_REMOVED` on `courses.events`, key `courseCohortId`. They start the asynchronous ingestion of material (file, link or video). `FILE` brings `downloadUrl`; `LINK` and `VIDEO` bring `url`; a video can bring `transcriptUrl`. `downloadUrl` and `transcriptUrl` are paths **relative** to the Gateway under `/api/courses/`; llm-service permanently rejects absolute or protocol-relative values, `..` and encoded escapes. `url` must be a public http or https address.
- **Published, implemented.** `COURSE_MATERIAL_INGESTION_FAILED` on `llm.events` when an ingestion fails permanently. Payload `courseCohortId`, `contentId`, `reason` (`PERMANENT_ERROR`), `details` (a closed code: `INVALID_SOURCE`, `TRANSCRIPT_UNAVAILABLE`, `SOURCE_UNREACHABLE`, `SOURCE_REJECTED`, `GATEWAY_UNREACHABLE`, `GATEWAY_REJECTED`, `VIDEO_DISABLED`, `PROCESSING_ERROR` or `RETRIES_EXHAUSTED`, never the URL or the exception message). Key `courseCohortId`. Transient failures are retried inside llm-service up to four runs and are not published.
- **Proposed, not implemented.** `COURSE_ARCHIVED` on `courses.events`. The event name and payload are not agreed.

The HTTP side is `llm-service-courses-service-http-contract`.

## Backoffice service (Tema 12)

- **Consumed, proposed.** `MODEL_CHANGED` on `administration.events`: a model change that should trigger recalibration. The payload is not defined, and whether it applies to the platform or to a course is open.
- **Published, proposed.** `CALIBRATION_APPROVED` and `CALIBRATION_OUT_OF_TOLERANCE` (key `rubricVersionId`) and `JAILBREAK_INCIDENT_DETECTED`. None has a payload defined; when defined it must not contain expected solutions, transcripts, Markdown or secrets. There is still no event for "a run could not execute" as opposed to "a run did not pass".

The HTTP side is `llm-service-backoffice-service-http-contract`.

## Proposed, not implemented

- **Administrative resumption of deferred evaluations.** `POST /api/llm/admin/deferred-evaluations/{evaluationId}/resumptions` is not in the OpenAPI; proposed shape only.
- **Alerts toward the notifications team** (not owned by llm-service): `LLM_BUDGET_ALERT` (proposed payload `percentage`, `threshold`, `remainingUsd`, `monthlyCapUsd`, `date`) and `CALIBRATION_SUSPENDED` (listed by contratos-kafka for `llm.events`; payload not agreed).
- **Publishing a redacted envelope to `llm.events.DLT`**: accepted by the notifications team, not coded in llm-service yet.

## Reasoning

contratos-kafka sets one topic per business domain and assigns `llm.events` to the LLM domain. Following it avoids a third naming scheme on the bus. The domain owner still defines its payloads: practice-service and chat-service already integrate against these fields, and the contratos-kafka examples lack what they need. Keys follow the aggregate-id rule, which keeps per-attempt ordering, the only order consumers rely on; the ingestion failure uses `courseCohortId` because it is the platform partition key. The score travels asynchronously so a submission never depends on the model being up, and XP stays with the single owner of the economy. A result without a grade is a separate terminal event, not a zero and not a deferral, because a deferral promises a retry that will never come. Rejecting envelope and header violations before reserving the `eventId` keeps a bad event from consuming the id of its corrected resend. Modular rubrics and `SCORE_CORRECTED` stay behind properties so a consumer validating five keys, or one that has not agreed to corrections, never receives what it does not expect.
