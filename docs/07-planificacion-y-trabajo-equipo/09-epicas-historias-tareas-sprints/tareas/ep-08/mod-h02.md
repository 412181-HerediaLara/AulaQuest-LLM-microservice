# Tasks — MOD-H02 · Decision schema with severity, idempotency and append-only

> **Parent story:** [`../../historias/ep-08/mod-h02.md`](../../historias/ep-08/mod-h02.md) · Chachagua 12 h · Disca 6 h.
> Source: `EP-08-DEFINICION-FINAL` (2026-09-24 definition, kept outside the repo) §7 and §9.3.
> ⚠️ `H02-01` needs explicit approval before writing SQL.

| ✔ | ID | Task | h | Owner | Wave | Depends on | Done when |
|:-:|---|---|--:|---|:-:|---|---|
| ✅ | `H02-01` | Migration `V44`: `severity`, `retention_until`, `supersedes_id` and unique index (draft for approval + migration) | 6 | Chachagua | 1 | H01-02 | Runs clean on Postgres 16 (Testcontainers) over existing data and the suite stays green |
| ✅ | `H02-02` | Append-only repository: `insertIfAbsent`, `insertSuperseding`, `findLatestByKey` | 6 | Chachagua | 2 | H02-01 | Two inserts with the same key leave one row; after `insertSuperseding`, `findLatestByKey` returns the new one |
| ✅ | `H02-03` | Testcontainers tests: idempotency, `PENDING` replacement, immutability, restart and "no text stored" | 6 | Disca | 2 | H02-02 | Every MOD-H02 BDD scenario is green |
