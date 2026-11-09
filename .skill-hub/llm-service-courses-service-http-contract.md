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
version: 6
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

Use `.skill-hub/llm-service-tema-02-cursos-complete-updated.zip` as the complete integration package for Courses and Enrollment (Tema 02) ↔ llm-service (Tema 07). It includes the source-of-truth report for this group, the narrative integration contract, the full OpenAPI and AsyncAPI documents, the common API Gateway and Kafka rules, and the latest calibration addendum. Do not integrate from a counterpart-only OpenAPI slice: the complete schemas and group context are required together.

## Identity and headers

Follow the Tema 02 source-of-truth report in the ZIP. The caller sends its bearer token and the operation's declared request headers; the Gateway injects `X-Principal-Type` plus the service identity headers `X-Service-Id` and `X-Service-Scopes`. Clients do not send identity `X-*` headers. Propagate `X-Request-Id` and `traceparent` according to platform correlation rules and the source report. Do not use or accept `X-Delegated-User`.

## Contract contents

The source report covers membership authorization, material upload/update/removal and RAG download, ingestion failure notifications, and course/challenge calibration-status reads. Archive/archive-cohort events remain proposed until their name and payload are agreed. The full schemas document executable fields; the report remains authoritative for this group's current routes, ownership and open decisions.

## Reading order

Start with `groups/source-of-truth/informe.md`, then `group/contract-guide.md`. Use the complete OpenAPI and AsyncAPI in the archive for executable request and event shapes. The archive README defines the precedence and common Gateway headers.
