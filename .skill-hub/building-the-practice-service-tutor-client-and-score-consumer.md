---
slug: building-the-practice-service-tutor-client-and-score-consumer
title: Building the practice-service tutor client and score consumer
description: 'How to build the practice-service side of the llm-service integration: token client, tutor
  client, ATTEMPT_CLOSED publisher and score consumer, tested first against the test bot.'
when_to_use: connecting practice-service to llm-service; integrating the AI tutor or the evaluator; testing
  against the fake bot; debugging a 403 or unavailable from the tutor; building the score consumer
stack: shared
type: skill
owning_team: Evaluación LLM
version: 6
tags:
- contracts
- evaluator
- integration
- llm-service
- practice-service
- tutor
---

## Rule

Build the practice-service side of the llm-service integration from the published contracts, test it against the test bot first, and never decide the open points yourself: leave them configurable and report them.

1. **Read the attached guide first.** It is the complete contract for the practice-service team and explains the whole integration: `llm-service-contrato-para-desafios-practicos.md` (guide v3, in Spanish; `get_skill` returns its `download_url`). Then read the contracts [[llm-service-http-contract]] and [[llm-service-kafka-contract]], the platform Kafka rules in [[contratos-kafka]], and follow [[backend-service-integration]] for the general contract-first workflow. Never invent fields, routes, topics or codes; ask when something is missing. If the hub contracts and the guide differ, follow the guide.
2. **Build in this order.**
   - Configuration: gateway URL, client id, secret from an environment variable, topic `llm.events` for both publishing and consuming (created by the notifications team; never create topics), `KAFKA_BOOTSTRAP` (default `event-bus:29092`), your own consumer group id in the format `tema-XX-service-group` (e.g. `tema-05-practice-service-group`).
   - Token client: `client_credentials` with `audience: llm-service` and scope `llm.tutor.interact`, cached until it expires.
   - Tutor client: `POST /api/llm/tutor/interactions` through the API Gateway with a new `Idempotency-Key` per message and a 30 s timeout. Send only the current message plus the ids and `riskLevel`; omit `conversacionId` on the first message and reuse the one returned. Handle `completed`, `unavailable` and `blocked`, and 400, 401, 403, 409 and 422. Any model failure comes back as `200` with `state: unavailable`, and that response is stored under its key, so retry with a new key. The output guard replaces an answer containing `expectedSolution` in every `riskLevel` (also `low`), and in `medium`/`high` also any code-shaped answer; `state` stays `completed`.
   - `ATTEMPT_CLOSED` publisher: on `llm.events`, key `attemptId`; six-field envelope (`eventId`, `eventType`, `eventVersion`, `timestamp`, `producer`, `payload`) with `eventVersion: 1` exactly, as plain JSON text (`StringSerializer`, no `__TypeId__`); `producer` in the format `tema-XX-service-name` (e.g. `tema-05-practice-service`); `timestamp` as ISO-8601 UTC text ending in `Z` (Jackson writes an `Instant` as a number unless configured); mandatory headers `eventId`, `eventType`, `traceparent` (a valid lowercase W3C Trace Context) and `X-Request-Id` (non-blank, at most 200 characters); the whole `transcript` as `{role, content}`; an outbox, and the same `eventId` when a send is retried. llm-service rejects an event that breaks any of these rules, so the event produces no score.
   - Score consumer on `llm.events`: your own group id; the topic mixes several event types (including your own `ATTEMPT_CLOSED` and chat's `MESSAGE_UNBLOCKED`), so read the body as text/`JsonNode`, keep only `SCORE_CALCULATED` / `SCORE_DEFERRED` and discard the rest; dedupe by `eventId`, keep the latest event per `attemptId`, and forward the score to the challenges engine (llm-service never grants XP). A `SCORE_DEFERRED` is not retried by llm-service: to re-evaluate, resend `ATTEMPT_CLOSED` with a new `eventId`. Each `SCORE_*` carries the `X-Request-Id` and the trace-id of the `ATTEMPT_CLOSED` that caused it: use them to correlate.
3. **Test each case against the bot.**
   - **Tutor.** A normal message gives `200` and `completed`. The same key and body gives an identical response, and the same key with another body gives `422`. A wrong scope gives `401`, no delegated identity gives `403`, and an invalid `riskLevel` gives `422`.
   - **Valid `ATTEMPT_CLOSED`.** It gives one `SCORE_CALCULATED` on `llm.events` keyed by `attemptId`, with `eventVersion: 1`, `producer: tema-07-llm-service`, your `X-Request-Id` and a `traceparent` with your trace-id. A repeated `eventId` still gives a single score; resending with a new `eventId` gives a second score.
   - **Invalid `ATTEMPT_CLOSED`.** Each of these produces no score and is kept in llm-service's `event_dead_letter` table with its reason (llm-service does not publish to `llm.events.DLT`): no `attemptId`, a `transcript` that is not an array, no `eventVersion: 1`, a numeric or non-UTC `timestamp`, a `producer` outside `tema-XX-service-name`, a missing or invalid `traceparent`, or a missing `X-Request-Id`. An envelope or header error is rejected before the `eventId` is reserved, so resend the corrected event with the same `eventId`.
   - **Limits.** The bot never returns `unavailable` or `SCORE_DEFERRED`: ask the llm-service team to force it. Its text is a template, so check the shape, not the content. Until `llm.events` exists on the shared broker, test the events against llm-service's local compose (section 11 of the guide).
4. **Never** call the service directly (except in local tests), send `X-*` headers, create topics, or log tokens, secrets or `expectedSolution`.
5. **Report at the end** what was built, which tests pass and against which environment, and which open points stayed configurable: the `producer` value, the consumer group id, `expectedSolution`, the source of the IDE events and the "tutor unavailable" screen.

## Reasoning

llm-service answers with a test bot first so that practice-service can verify the connection, the errors and the events without a real model; then it switches to the real model with no change on the practice-service side. The contract is the same for both, so passing these tests against the bot is what protects the switch. With the real model only the answer text, the scores, `evaluator.provider` and `evaluator.model`, the latency and how often `unavailable` appears change, and the bot cannot validate the quality of the answers or the scores. The event contract follows the notifications team's contratos-kafka: one topic per domain (`llm.events`), six-field envelope with `eventVersion: 1`, keys by aggregate id, bus `event-bus:29092`. llm-service enforces the envelope and the correlation headers because the correlation lets both teams trace an evaluation from the closed attempt to its score. Known risks to mention: a `403` with a valid token (the Gateway may not add the delegated user for a pure service token), the token endpoint route to confirm with users-service, and `llm.events` not existing yet on the shared broker until the notifications team creates it. The guide assumes Java with Spring; translate it if the repo uses another stack.