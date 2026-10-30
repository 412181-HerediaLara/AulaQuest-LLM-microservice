---
slug: llm-service-http-contract
title: LLM Service HTTP contract
description: Canonical OpenAPI contract for synchronous communication with llm-service, including the
  tutor contract for practice-service.
when_to_use: 'Use when integrating practice-service, courses-service or backoffice-service with llm-service
  over HTTP: tutor, Idempotency-Key, rubrics, Golden Sets, calibration or model assignment.'
stack: shared
type: contract
owning_team: Evaluación LLM
version: 11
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

Use the attached complete ZIP as the canonical integration package for llm-service HTTP and Kafka contracts. It includes the OpenAPI and AsyncAPI baselines, the source-of-truth reports and group guides for Topics 02, 05 and 12, and the accepted Tema 02 calibration-result addendum. For that addendum, its specific contract supersedes older proposed event names and payloads in the baseline.

For group-specific routes, headers, ownership and decisions, read the group's source-of-truth report first, then its guide and executable schemas. Accepted contracts that are not implemented are explicitly marked; do not treat them as live behavior.

## Tema 02 calibration and cohort identity

- In this integration, `courseId` and `courseCohortId` refer to the same UUID. The canonical cross-service name is `courseCohortId` (JSON: `course_cohort_id`); no ID conversion is needed.
- Calibration is configured and started manually by the teacher. Toggling `ai_enabled` does not start a run. Courses owns the decision to enable AI; llm-service reports calibration state and result.
- Courses reads the effective cohort status from `GET /api/llm/courses/{courseCohortId}/calibration-status`: `registered`, `calibration_state`, and `effective_calibration_id`. The current code's route placeholder is named `courseId`, but the value is the cohort UUID.
- A specific run can be read from `GET /api/llm/courses/{courseCohortId}/calibrations/{calibrationRunId}`; current authorization is teacher-based, so Courses should use the status GET unless M2M access to run detail is separately enabled.
- Run states are `QUEUED`, `RUNNING`, `PASSED`, `FAILED`, and `CANCELLED`. `PASSED` is a run result, not an activation; `ACTIVE` is a separate state. Courses applies its own `ai_enabled` policy.

## Accepted Kafka result contract

- llm-service publishes `CALIBRATION_PASSED` and `CALIBRATION_FAILED` on `llm.events` when a manual run reaches a terminal state. No `PENDING` or `RUNNING` events are published.
- The envelope uses the platform v8 wire format: `event_id`, `event_type`, `event_version: 1`, `timestamp`, `producer`, `payload`; all JSON keys are snake_case.
- Payload: `course_cohort_id`, `calibration_run_id`, `state` (`PASSED`/`FAILED`), `rubric_version_id`, `golden_set_version_id`, `model_deployment_id`, `occurred_at`; `failure_code` is present only for FAILED, is a stable safe code, and never contains free text.
- Kafka key: the `course_cohort_id` UUID. Retries preserve `event_id`; consumers deduplicate by `event_id`.
- `traceparent` and `X-Request-Id` are required. The mirror-header spelling for event identity is still being coordinated under issue #150.
- This result contract is accepted but not yet implemented/published. Do not treat it as a live event until implementation and the coordinated snake_case cutover are complete.

## Authentication and identity headers

Clients send `Authorization: Bearer <token>` and operation-specific headers such as `Idempotency-Key`. The API Gateway validates the token and injects identity headers: `X-Principal-Type` and either `X-User-Id` / `X-User-Roles` or `X-Service-Id` / `X-Service-Scopes`. Clients must not send these `X-*` identity headers. `X-Request-Id` and `traceparent` are platform correlation context; follow each group's report and operation declaration for requirements.

## Precedence and reading order

For group-specific routes, headers, ownership and open decisions, read that group's `source-of-truth/informe.md` first, then its narrative contract. The OpenAPI and AsyncAPI define the published executable schemas and wire format; the calibration addendum defines the accepted target for Tema 02 calibration results pending implementation.

The ZIP contains one group directory for each of Tema 02 Cursos, Tema 05 Desafíos Prácticos and Tema 12 Backoffice, plus common Gateway/Kafka guidance.
