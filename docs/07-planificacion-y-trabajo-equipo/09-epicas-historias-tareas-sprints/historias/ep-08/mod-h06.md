# G03 — Keep the chat working if the classifier goes down

- **ID:** MOD-H06 · **Epic:** EP-08 · Integrated moderation (Taiga #340)
- **Split:** Chachagua 25 h (4 tasks, incl. S2 end-to-end) · Disca 10 h (2 tasks) · **Estimate:** 35 h
- **Sprint:** S1 queue and outage (validated with the MOD-H07 simulated chat) · S2 D-1 signing and tests with the real notifications (`INT-05`)
- **Depends on:** MOD-H04, MOD-H01·T5
- **Type:** ⭐ **value story** (the student is the protagonist) · **Priority:** Must
- ⚠️ **Any new migration needs explicit approval.** The queue is already in `develop` as `V61`.
- **Rationale ("why"):** `EP-08-DEFINICION-FINAL` (2026-09-24 definition, kept outside the repo) §2.5, §4 H-1 and §7 · MOD-H06

## Description

- **As:** a student
- **I want:** to keep using the chat even if the moderation analysis is down, and to have my held messages resolved on
  their own when it comes back
- **So that:** an external dependency does not leave me without the course channel or make me lose messages

## Notes

- Non-candidates (most messages) never reach us, so our outage never delays them (P-02).
- Candidates stay `PENDING` and go to a persistent Postgres queue (`FOR UPDATE SKIP LOCKED`); **never** automatic `ALLOW` (D-1).
- **Nothing is retracted:** a `PENDING` candidate was never published.
- On resolution, `MODERATION_DECISION_RESOLVED` is emitted (MOD-H01·T5). Re-moderation may use the `+1` message (H-3).

## Acceptance criteria

- [ ] **CA1:** with the classifier down, the candidate stays `PENDING` with `degradation_reason` and enters the queue.
- [ ] **CA2:** when the service is back, the queue is processed, the final decision is inserted (`supersedes_id`) and **the deferred verdict is emitted**.
- [ ] **CA3 (must fail):** with moderation fully down, the candidate stays `PENDING` and is not published.
- [ ] **CA4 (must fail):** the queue survives a restart.
- [ ] **CA5:** re-moderating an already resolved message does not create another decision.
- [ ] **CA6:** a non-candidate never waits because of a classifier outage.
- [ ] **CA7:** a message that runs out of retries becomes `FAILED` and shows up in a metric/alert; it does not disappear.

## BDD

- **Sc. 1 — Outage and recovery.** *Given* the classifier down and a queued candidate, *when* the service comes back, *then* it is processed and notifications receives the verdict.
- **Sc. 2 — Restart (must fail if lost).** *Given* messages in the queue, *when* the service restarts, *then* they are still there and get processed.
- **Sc. 3 — Double processing (must fail if duplicated).** *Given* an already resolved message, *when* the worker picks it again, *then* no other decision is created.

## Tasks

[`../../tareas/ep-08/mod-h06.md`](../../tareas/ep-08/mod-h06.md)
