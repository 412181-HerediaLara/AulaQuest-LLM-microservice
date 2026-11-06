---
slug: optimizing-maven-verify-for-java-microservices
title: Optimizing Maven Verify for Java Microservices
description: A measured workflow for reducing Maven verify time while preserving tests, security assertions,
  coverage, and build gates.
when_to_use: Use when reducing mvn verify time in a Java or Spring Boot microservice; also when profiling
  slow integration tests, Testcontainers, Kafka, or test context startup.
stack: java
type: skill
owning_team: Desafíos Prácticos
version: 1
tags:
- integration-tests
- kafka
- maven
- performance
- spring-boot
- testcontainers
- verify
---

## Rule

Reduce `mvn verify` time only through measured changes that preserve the complete test suite, security assertions, coverage thresholds, and existing quality gates. If a recent, comparable benchmark and a validated optimization recipe already exist, apply that recipe directly and spend the next full verify on the final combined candidate. Otherwise establish a baseline before optimizing. Never treat a faster failing or incomplete build as an improvement.

## Procedure

### 1. Discover the repository's rules and build shape

- Read `AGENTS.md`, other repository instructions, the Maven wrapper/build files, CI workflows, and test configuration before changing anything. Follow any stricter local limits and branch/push rules.
- Check the organization's skill catalogue for existing Maven, Spring testing, Testcontainers, and Kafka conventions. Reuse established helpers instead of copying one service's implementation blindly.
- Identify the normal CI command, test count, coverage and static-analysis gates, profiles, forks, cache behavior, and any existing parallel test settings. Look for recent comparable full-verify results and proven changes before scheduling a new baseline run.
- Record the current branch and worktree state. Keep the optimization focused; do not change CI or build-wide test behavior unless the task explicitly includes it.

### 2. Set a valid baseline

- Ensure no other Maven verify is running. Check available RAM before the run and respect the repository's test limits.
- Reuse a recent full-verify result as the baseline when the commit/test population, command, cache condition, and gates are comparable. Run a new baseline only when that evidence is missing or the repository has changed enough to invalidate it; do not spend a full run on a ritual baseline.
- Run the normal full command, usually `mvn -B verify`, with no skipped tests or gates. For warm-cache comparisons, do not run `clean`; use the same cache/target conditions for later comparisons.
- Where required by local instructions, confine the command. Example for an 8 GB, two-CPU, 2 GB swap limit:

  ```bash
  free -m
  systemd-run --user --scope \
    -p MemoryMax=8G -p MemorySwapMax=2G -p CPUQuota=200% \
    -- mvn -B verify
  ```

- Save the complete log as a per-run artifact. Record wall time, test totals/failures/errors/skips, Checkstyle/PMD/coverage results, initial available RAM, resource limits, and whether caches were warm. Follow the user's maximum-run authorization; do not infer permission for extra runs from a benchmark plan.
- Wait on the process/session for completion or use infrequent event-oriented checks. Avoid streaming or repeatedly querying a large verify log when only the terminal summary is needed.

### 3. Find the dominant cost before editing

- Separate Surefire test time from compilation, packaging, Checkstyle, PMD, and coverage. If tests dominate, inspect slow suite reports and timestamps; if not, profile the slow build phase instead.
- Classify slow integration work: per-class container startup, repeated schema migration, Spring context misses, embedded broker startup, retries to absent services, background schedulers, excessive console output, or expensive test fixtures. If a proven recipe matches the target service, validate its assumptions and proceed to apply it; profile from scratch only where the service differs or the expected bottleneck is unclear.
- Use logs and counters as clues, not proof of time saved. For example, fewer log lines can lower I/O and noise, but only comparable full runs demonstrate wall-time change.
- Check test output capture, log assertions, service discovery tests, and real integration behavior before changing shared test defaults.

### 4. Apply only changes that preserve test meaning

Prefer the smallest repository-supported change for the measured bottleneck:

- **Apply the proven bundle directly when its preconditions match:** use test-only Spring defaults with Hibernate SQL output and Eureka registration disabled where tests do not depend on either; use a PostgreSQL server shared per test JVM with a separate database per class when many classes otherwise start their own PostgreSQL containers; and apply the Kafka lifecycle rules below to real Kafka integration suites. These changes can be prepared as one final candidate instead of running a full verify after each individual edit. Adapt names and helpers to the target repository and preserve its migration and test semantics.

- **PostgreSQL/Testcontainers:** If independent classes repeatedly start PostgreSQL, consider one server per test JVM with a distinct database per test class. Preserve class-level state isolation, migration behavior, Docker-unavailable behavior, and a clean shutdown at JVM end. Do not reuse a database across Maven processes or tests unless the repository has an explicit, validated design for it.
- **Kafka:** Keep real brokers for tests that exercise message delivery, serialization, listeners, retries, or DLT behavior. Use an embedded broker with a suite-specific bootstrap property. Close manually created producers and consumers, reset managed producer factories after each test when needed, clear broker system properties after the suite, and stop test-only schedulers deliberately. For incidental dependencies, mock or disable Kafka only after confirming the behavior under test does not rely on it. Register application-owned producer factories as managed Spring beans so their clients follow context lifecycle.
- **External discovery and test defaults:** Disable Eureka registration in shared test configuration only when the suite does not validate discovery behavior and no test relies on a live Eureka service. Add the property to test resources, not development or production configuration.
- **Hibernate SQL output:** Turn off SQL console output in common test configuration when no test asserts on that output. Check output-capture tests first. Keep targeted SQL logging available when debugging.
- **Spring context cache:** Measure hit/miss/eviction counts before changing cache capacity or test context shapes. Do not increase the cache based only on a high startup count; confirm the actual miss rate and memory tradeoff.
- **Parallelism:** Do not enable global JUnit parallel execution as a default optimization. First classify isolation and shared state, then test a bounded candidate separately. Preserve all tests and gates, and reject it if it creates timeouts, output contamination, state races, or unstable results.

Do not lower security timeouts, weaken latency or isolation assertions, exclude slow tests, skip Docker-backed coverage, or change JaCoCo/Checkstyle/PMD thresholds to improve the number.

### 5. Validate incrementally, then validate the full build

- Prefer one full verify on the final combined candidate. Reuse prior comparable baseline evidence; do not run full verifies between compatible low-risk changes merely to observe each intermediate version.
- Run focused tests only where they validate a changed seam or diagnose a failure; they do not replace the final full verify.
- If the full verify fails, do not rerun the same code unchanged just to see whether it passes. Diagnose the failing class and assertion, then compare the target repo against this guide in order: command and test selection; resource limits and other active builds; test-wide Spring properties; database isolation and migration behavior; Kafka broker properties and client/scheduler cleanup; test output capture and timing assertions. Run the failing class in isolation only as a diagnostic, and treat an isolated pass as evidence of context sensitivity, not proof that the suite is stable.
- Make another full verify only after a meaningful fix or a target rebase changes the candidate, and only within the user's authorized run budget. If diagnosis finds no change to make, report the failure and its uncertainty instead of spending runs on identical retries. Repeat full verifies to establish stability only when that level of confidence is required and authorized.
- After rebase/merge with a newer target branch, run the full verify if the integrated code or test population changed. Report the new test count and do not directly compare its time with an older run that had a different test count or cache state.

### 6. Report evidence and transfer the convention

Provide a compact table of baseline and final runs with command, test totals, skips/failures, gate results, time, resource cap, cache condition, and log path. Include a per-suite comparison for the main bottleneck. State which edits were reverted and why. Distinguish measured time savings from reduced log output or inferred savings, and list unresolved broker/client retries or timing flakiness.

Update project guidance only for repeatable conventions that apply to future tests. Keep test-only defaults in test resources; do not alter production settings. Do not commit, push, open a PR, or publish a catalogue skill without the user's authorization.
