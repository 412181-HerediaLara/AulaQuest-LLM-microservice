# Tasks — MOD-H01 · Moderation contract with notifications (v1.2.0 draft, 3.0.0 in force)

> **Parent story:** [`../../historias/ep-08/mod-h01.md`](../../historias/ep-08/mod-h01.md) · Disca 17 h · Chachagua 22 h.
> Source: `EP-08-DEFINICION-FINAL` (2026-09-24 definition, kept outside the repo) §7 (definition) and §9.3 (Taiga load).
> Taiga title: `[ID] description` · tags `g03` `llm` `ep-08` `s1`/`s2`.

| ✔ | ID | Task | h | Owner | Wave | Depends on | Done when |
|:-:|---|---|--:|---|:-:|---|---|
| ✅ | `H01-01` | Internal draft of addendum v1.2.0 (request, severity, `PENDING`, event) | 3 | Disca | 1 | — | [`EP-08-moderation-context-severity.md`](../../../../contracts/adendas/EP-08-moderation-context-severity.md) exists with decisions D-1…D-7 to sign |
| ✅ | `H01-02` | OpenAPI 1.2.0: request with `candidate` and `context` (optional `+1`, size caps) | 3 | Chachagua | 1 | — | `openapi-generator validate` passes with the new request schema |
| ✅ | `H01-03` | OpenAPI 1.2.0: response with `severity` and `PENDING` + Prism mock of the 4 cases | 5 | Disca | 1 | H01-02 | The mock returns `ALLOW`, `BLOCK MEDIA`, `BLOCK ALTA`, `PENDING` (selected with `Prefer: example`, see `MOCK.md` §5) |
| ✅ | `H01-04` | `record` DTOs with Bean Validation + `ProblemDetail` errors + MockMvc tests | 6 | Disca | 1 | H01-02 | No `idempotency_key` → `400`; `context` without `+1` → valid |
| ✅ | `H01-05` | `MODERATION_DECISION_RESOLVED` event: payload and mock-mode publishing (reuses the Kafka + outbox publisher) | 6 | Chachagua | 3 | H01-03 | A test publishes the event when a `PENDING` is resolved; with `NOTIFICATIONS_ENABLED=false` it runs in mock mode |
| ✅ | `H01-06` | Remove legacy routes and test that everything is under `/api/llm` | 3 | Disca | 1 | — | `ModerationRoutePrefixTest` walks every moderation route and fails outside `/api/llm` |
| ⬜ | `INT-01` | Negotiate and sign addendum v1.2.0 with notifications (D-1, D-2, D-3, D-4, D-7) | 5 | Chachagua | **S2** | H01-01 | The addendum has both teams' written acceptance |
| ⬜ | `INT-02` | Contract check in CI (YAML hash in the addendum) + breaking test | 5 | Chachagua | **S2** | INT-01 | Changing one byte of the YAML without touching the addendum breaks the build |
| ⬜ | `INT-03` | Connect the event to the real notifications (`NOTIFICATIONS_ENABLED=true`) | 3 | Chachagua | **S2** | INT-01 | Notifications receives the event in the integration environment |
