# Tasks — MOD-H04 · Round Robin of free classifiers

> **Parent story:** [`../../historias/ep-08/mod-h04.md`](../../historias/ep-08/mod-h04.md) · Disca 20 h (8 h Could) · Chachagua 15 h.
> Source: `EP-08-DEFINICION-FINAL` (2026-09-24 definition, kept outside the repo) §7 and §9.3.

| ✔ | ID | Task | h | Owner | Wave | Depends on | Done when |
|:-:|---|---|--:|---|:-:|---|---|
| ✅ | `H04-01` | `ModerationClassifierPort` + common result + `FakeClassifier` | 5 | Chachagua | 1 | H01-02 | MOD-H03's use case compiles and is tested only against the port with the fake |
| ✅ | `H04-02` | omni and Llama-Guard (Groq) adapters + WireMock tests | 8 | Disca | 2 | H04-01 | Each adapter turns a provider response into a valid `ClassificationResult` (WireMock, shaped on the public APIs; real recordings come in `H05-04`). *Open for `H04-04`: credentials come from configuration; routing the calls through the M1 `GatewayExecutor` (ADR-001) is pending, since it retries and would break the 2-attempt / 300 ms budget.* |
| ✅ | `H04-03` | Round Robin router: `AtomicInteger`, breaker skipping, max 2 attempts, concurrency test | 6 | Chachagua | 2 | H04-01 | 8 calls ⇒ 4 and 4; first failing ⇒ second answers; 50 threads stay balanced (±1) |
| ✅ | `H04-04` | Circuit breaker and 300 ms `TimeLimiter` per provider + Micrometer metrics | 4 | Chachagua | 2 | H04-03 | After N failures the breaker opens and WireMock sees 0 calls to that provider |
| ✅ | `H04-05` | Tests for rotation, failover, open breaker and logs without API key | 4 | Disca | 2 | H04-04 | Every MOD-H04 BDD scenario is green |
| ⬜ | `H04-06` | Phase 2: Perspective and RoBERTuito adapters *(Could)* | 8 | Disca | **S2** | H05-06 | Same as `H04-02`, plus ≥ 90 % on the golden set before joining the rotation |
