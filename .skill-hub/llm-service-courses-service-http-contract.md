---
slug: llm-service-courses-service-http-contract
title: LLM Service and Courses Service HTTP Contract
description: HTTP contract between llm-service and courses-service for membership, material and calibration
  state.
when_to_use: Use when courses-service or llm-service checks course membership, retrieves material or reads
  calibration state.
stack: shared
type: contract
owning_team: Evaluación LLM
version: 7
tags:
- calibration
- contracts
- courses-service
- gateway
- http
- llm-service
- openapi
- teacher-membership
---

## Rule

Use the attached complete ZIP as the integration package for Courses and Enrollment (Tema 02) ↔ llm-service (Tema 07). It contains the full source report, narrative guide, OpenAPI, AsyncAPI, common Gateway/Kafka rules, and the calibration addendum. The addendum records the accepted decisions that are not yet reflected in executable schemas.

## Identity and headers

Follow the group source report in the ZIP. The caller sends its bearer token and operation-declared headers; the Gateway injects `X-Principal-Type` and service identity headers `X-Service-Id` and `X-Service-Scopes`. Clients do not send identity `X-*` headers. Propagate `X-Request-Id` and `traceparent` per platform correlation rules. Do not use or accept `X-Delegated-User`.

## Calibration contract

For this integration, `courseId` and `courseCohortId` identify the same UUID. Use `courseCohortId` as the canonical name (JSON `course_cohort_id`). Calibration requires teacher configuration and a manual run; setting `ai_enabled=true` does not start it. LLM does not block course enablement. Courses decides whether to enable AI using the effective calibration status from `GET /api/llm/courses/{courseCohortId}/calibration-status`, which exposes `registered`, `calibration_state`, and `effective_calibration_id`.

The run detail GET exists but currently requires teacher authorization; Courses should use the status GET for M2M. A `PASSED` run is not the same as an activated calibration.

Terminal Kafka events `CALIBRATION_PASSED` and `CALIBRATION_FAILED` on `llm.events`, keyed by `course_cohort_id`, are formally accepted. Their envelope and snake_case payload are specified in `calibration/tema-02-calibration-contract.md`. Publication and AsyncAPI integration remain pending, as does coordination with Kafka snake_case migration (#150/#156). The addendum also lists the M2M headers and event delivery rules.

## Reading order

Read `source-of-truth/informe.md`, then `calibration/tema-02-calibration-contract.md`, then `group/contract-guide.md`. Use the complete OpenAPI and AsyncAPI for currently executable wire shapes. The ZIP README explains precedence and implementation status.
