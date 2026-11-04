# Laboratory: canonical student credit settlement

This laboratory executes the G03 application controllers using MockMvc, the real
M1 admission/quotation/provider/settlement path, HTTP to a loopback OpenAI-compatible
WireMock service and PostgreSQL pgvector in a disposable Testcontainer. It is not
an E2E of the shared server, the API Gateway, frontend sessions, Courses or Identity.
Those identity and membership boundaries use the existing integration-test fixtures.

All credentials, model prices and identities are synthetic fixtures in test source
and the ephemeral database. The prices are arithmetic test inputs, never a proposed
production tariff. No server configuration, provider key or deployed model changes.
The fixture provider binds `127.0.0.1` on a dynamic port. All three Tutor stages
(classifier, embedding retrieval, answer) use that endpoint; the test verifies their
three HTTP requests and the positive canonical debit. There is no external fallback
configured for this course. Existing tests in the same class separately exercise
personal-key failure and system fallback, denied budgets and replay.

The test configuration is under `app/src/test`, outside the packaged application.
It adds no production profile, HTTP route, authorization bypass or alternate pricing
resolver. `prod` cannot enable it by a flag. The installed fake provider remains
incompatible with facturable provider-cost quotes, by design.

## Run

Requirements: Java 21, Docker available to Testcontainers, cached or downloadable
`pgvector/pgvector:pg16` and Maven dependencies. Docker may download infrastructure
images; that is distinct from a paid inference call.

From the repository root, run:

```powershell
./labs/credits/run.ps1
```

The runner compiles and executes only the two new test methods with Failsafe. It
does not execute or replace the required full `./mvnw verify` quality gate. It does
not set `skipTests`, relax coverage or modify Checkstyle/PMD rules.

Scenarios:

1. `administrativeCreditsThenReservedTutorConsumptionSettleAndReplayWithoutAnotherGrant`:
   ADMIN changes course pool, professor assigns 100000 test Credits, recharges 1000
   once across replay, learner sees the uninitialized account, Tutor reserves before
   its delayed HTTP classifier response, three stages settle 50 exact test Credits,
   holds release, final balance is 100950 and replay does not dispatch again. The
   pre-existing allocation is preserved instead of adding AUTO_INITIAL.
2. `invalidTutorPriceDoesNotOpenAnAccountOrGrantBeforeRejecting`, with missing, stale-reference and
   future-effective price snapshots: 503 `ai_pricing_unavailable`, no financial account/grant
   and no inference HTTP request.

Results are written to `app/target/failsafe-reports`. A completed Maven invocation
and reports with zero failures/errors are required evidence; source code alone is
not a passed laboratory. The 2026-11-03 run passed all three focused scenarios;
the complete class also passed all 18 scenarios during the full quality gate.
See the [dated evidence and limitations](../../docs/registro/2026-11-03-creditos-e2e-cierre.md)
for actual counts, coverage, existing skips and the distinction from platform E2E.

Recovery and concurrency are additionally covered by `EconomicLedgerIT` (75 cases
passed in that gate), including restarted workers, expired envelopes and exposed
uncertainty that must not be refunded. The packaged application was inspected:
the laboratory test class, isolated database configuration and local test provider
are absent from the JAR. No production flag can enable this test-only fixture.

Testcontainers performs infrastructure cleanup; no `docker compose down`, volume
deletion, shared database cleanup or SSH command belongs to this runner.

For offline SQL proposals, import-preserving Compose preflight and the operational review, see
[OPERATIONS.md](OPERATIONS.md). The expanded runner requires four scenarios; the
three-scenario counts above describe the original dated run, not the expanded tree.

The catalogue CLI has no shared execution mode. Its proposal reference does not authorize
financial writes. Run `python -B -m unittest discover -s labs/credits -p 'test_*.py' -v`
for its separate offline/ephemeral-PostgreSQL suite and the Compose preservation tests.
Maven verify does not execute those Python tests. Current review evidence is recorded in
[the review closure](../../docs/registro/2026-11-04-pr402-revision.md).
