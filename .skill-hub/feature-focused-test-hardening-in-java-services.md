---
slug: feature-focused-test-hardening-in-java-services
title: Feature-focused test hardening in Java services
description: Cover new Java service behavior across pure rules, adapters, services, HTTP contracts and
  persistence without changing project coverage tooling.
when_to_use: Use when adding thorough tests for a new Java Spring feature, including object-storage failures,
  controller contracts, migrations, audit history and degraded responses.
stack: java
type: convention
owning_team: Identidad y Usuarios
version: 1
tags:
- error-handling
- integration-tests
- spring
- testcontainers
- testing
- unit-tests
---

## Rule

Harden a new Spring feature at each boundary instead of relying on one end-to-end test. Unit-test pure validation rules and every adapter failure mapping; unit-test service mapping, optional values and domain-state rejection; exercise controller status, problem type and degraded-success responses over HTTP; and use Testcontainers integration tests for migrations, persistence and audit snapshots. Preserve the repository's existing coverage-tool policy rather than adding a plugin only for one feature. Run the focused unit suites with `mvn test`, then the affected `*IT` suites through `mvn verify`, so Checkstyle and PMD validate the new tests too.
