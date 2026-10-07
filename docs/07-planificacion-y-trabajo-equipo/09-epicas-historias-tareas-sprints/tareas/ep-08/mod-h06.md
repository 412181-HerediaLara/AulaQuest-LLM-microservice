# Tasks — MOD-H06 · Keep the chat working if the classifier goes down

> **Parent story:** [`../../historias/ep-08/mod-h06.md`](../../historias/ep-08/mod-h06.md) · Chachagua 25 h · Disca 10 h.
> Source: `EP-08-DEFINICION-FINAL` (2026-09-24 definition, kept outside the repo) §7 and §9.3.
> ⚠️ `H06-01` includes the queue migration, already in `develop` as `V61`; any new migration needs explicit approval.

| ✔ | ID | Task | h | Owner | Wave | Depends on | Done when |
|:-:|---|---|--:|---|:-:|---|---|
| ✅ | `H06-01` | Re-moderation queue: migration `V61` + `FOR UPDATE SKIP LOCKED` worker | 7 | Chachagua | 2 | H02-01 | Two parallel workers never take the same job |
| ✅ | `H06-02` | Backoff, `FAILED` state and queue metric/alert | 4 | Disca | 4 | H06-01 | After N attempts a job is `FAILED`; queue size and `FAILED` count are visible in Micrometer |
| ✅ | `H06-03` | `PENDING` + enqueue in the same transaction + rollback test | 6 | Chachagua | 4 | H06-01, H03-06 | Providers down → `PENDING` answer + queue row; if enqueueing fails, no decision is left behind |
| ✅ | `H06-04` | Re-moderate with `+1`, final decision with `supersedes_id`, idempotent, and emit the event | 5 | Chachagua | 4 | H06-03, H01-05 | Re-moderating the same `message_id` twice leaves one final decision |
| ✅ | `H06-05` | Tests: restart, two concurrent workers and outage → recovery | 6 | Disca | 4 | H06-04 | Every MOD-H06 BDD scenario is green |
| ⬜ | `INT-05` | End-to-end tests with notifications: full flow (CAE1) and outage (CAE2) | 7 | Chachagua | **S2** | INT-03 | CAE1 and CAE2 pass against the real notifications |
