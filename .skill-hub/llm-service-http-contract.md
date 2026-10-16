---
slug: llm-service-http-contract
title: LLM Service HTTP contract
description: Canonical OpenAPI contract for synchronous communication with llm-service, including the
  tutor contract for practice-service.
when_to_use: 'Use when integrating practice-service, courses-service or backoffice-service with llm-service
  over HTTP: the AI tutor, Idempotency-Key, unavailable state, rubrics, Golden Sets or calibration runs.'
stack: shared
type: contract
owning_team: Evaluación LLM
version: 9
tags:
- backoffice-service
- calibration
- contracts
- courses-service
- gateway
- http
- llm-service
- microservices
- openapi
- practice-service
- tutor
---

## Rule

Use the attached OpenAPI document as the canonical HTTP contract for synchronous integrations with llm-service. Route every request through the API Gateway and follow its authentication, correlation, idempotency and Problem Details rules.

## Test bot first, real model later

Today llm-service answers with a **test bot** (`fake`): there is no real AI model behind it, the tutor text is a template, but the shape of every request, response and error is the real one. Its purpose is to let practice-service test the **connection**: route, token, headers, errors and idempotency. Once practice-service has verified that, llm-service switches to the real model without a redeploy and without any change on the practice-service side.

- **What stays the same.** Route, headers, scope, request and response fields, status codes and the error body.
- **What changes.** The text of the tutor answers, the latency, and how often `state: unavailable` appears.
- **What the bot does not validate.** The quality of the answers, the real latency and how often the model fails. The bot never returns `unavailable`: ask the llm-service team to force it.

## Tutor (practice-service)

`POST /api/llm/tutor/interactions`. The test bot and the real model share this exact contract: only the content of the answers changes, never their shape.

- **Token.** `client_credentials` with `audience: llm-service` and scope `llm.tutor.interact`, as the platform identity `practical-challenge-service`. The Gateway adds the `X-*` identity headers: never send or trust them yourself.
- **Student identity.** The student is the `learnerId` in the body. With a service token the Gateway sends only `X-Principal-Type`, `X-Service-Id` and `X-Service-Scopes`, never `X-Delegated-User`, and llm-service does not require it: the caller is already the trusted service with `llm.tutor.interact`.
- **Headers.** `Authorization: Bearer <token>` and `Idempotency-Key` (a new UUID for every student message).
- **Request.** Required: `attemptId`, `challengeId`, `courseCohortId`, `learnerId` (UUIDs), `message` (not blank), `riskLevel` (`low`, `medium`, `high`). Optional: `conversacionId` (groups turns; omit it on the first message and reuse the one returned) and `expectedSolution` (used in memory by the output guard only: never store, log or return it). Only the current message is sent; the service keeps the conversation history. Unknown fields are ignored.
- **Response `200`.** `message`, `state` (`completed`, `blocked`, `unavailable`), `conversacionId`. Any model failure (timeout, invalid answer, provider down, budget exhausted) returns `200` with `state: unavailable` and a fixed notice. `blocked` is reserved and not produced today, but handle it.
- **Output guard.** The answer is replaced by a Socratic redirection, with `state` still `completed`, when: in **any** `riskLevel`, including `low`, it literally contains `expectedSolution` (case-insensitive, whitespace-normalised); and, **only in `medium`/`high`**, it contains a code block longer than 8 lines, any backtick-quoted text, or a code-shaped line (starting with `if`, `for`, `while`, `return`, `public`, `class`, `import`... or ending in `;`, `{` or `}`). Without `expectedSolution`, `low` does not check the output and `medium`/`high` apply only the code-shape rules. An input jailbreak attempt returns a fixed message with `state: completed`, without calling the model.
- **Errors** (`application/problem+json`, always with `requestId`). `400` missing `Idempotency-Key`, empty body or body that is not valid JSON; `401` wrong service or scope; `403` only when an `X-Delegated-User` reaches the service and is not a UUID or differs from `learnerId` (never through the Gateway); `409` same key while the first request is still running; `422` invalid body, or a key reused with a different body. Treat any other 4xx or 5xx as a failure.
- **Idempotency.** Same key and same body return the same response without a new model call (`expectedSolution` is not part of the comparison). An `unavailable` response is stored under its key, so retry with a **new** key.
- **Timeout.** The API Gateway cuts every call at 3 s and answers `503`, so a longer client timeout does not help: treat a `503` like `state: unavailable`. With the bot the answer is immediate; llm-service adjusts its side to answer within that limit before switching to the real model.

The file also defines `/tutor/conversations` and `/tutor/conversations/{conversationId}/messages` (list and create conversations and messages) for the tutor UI; practice-service does not need them to integrate. Those operations still use the delegated user. Both operations on `/messages` answer `404` for a conversation that does not exist, and appending a message requires an `Idempotency-Key`.

## Institutional calibration (backoffice-service)

`/api/llm/admin/institutional-calibration/**` is for the Back Office (Tema 12). It requires the trusted `backoffice-service` identity, the `llm.institutional-calibration.manage` scope and an `X-Delegated-User` carrying the UUID of the ADMIN who triggered the action. `POST .../runs` requires an `Idempotency-Key` (a new UUID per attempt; reuse with a different body is `409`); `GET .../runs/{runId}` answers `404` with `error: not_found` when the run does not exist; the list is `{ "items": [...] }`, newest first. Model assignments under `/api/llm/admin/model-assignments/**` use the `llm.model-assignment.manage` scope.

## Reasoning

Turning every model failure into `200 unavailable` gives the student something to see and keeps the idempotency key from being stuck in progress. The output guard keeps the tutor from handing over the solution: comparing `expectedSolution` in every risk level closes the leak for low-risk challenges, while the stricter code-shape rules stay reserved for medium and high. The tutor identifies the student by `learnerId` because the Gateway authenticates the calling service and never forwards a user for a service token; a delegated user, if present, must match. Other endpoints in the file serve courses-service and backoffice-service. The complete guide for the practice-service team is attached to [[building-the-practice-service-tutor-client-and-score-consumer]]; the events side is [[llm-service-kafka-contract]].