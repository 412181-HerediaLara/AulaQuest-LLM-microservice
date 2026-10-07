# G03 — Validate moderation end to end with a simulated chat

- **ID:** MOD-H07 · **Epic:** EP-08 · Integrated moderation (Taiga #340)
- **Split:** Disca 19 h (4 tasks) · **Estimate:** 19 h
- **Sprint:** S1 · **Depends on:** MOD-H01 (mock), MOD-H03, MOD-H04, MOD-H06
- **Type:** internal task (validation enabler) · **Priority:** Must (decision E-2)
- **Rationale ("why"):** `EP-08-DEFINICION-FINAL` (2026-09-24 definition, kept outside the repo) §7 · MOD-H07

## Description

- **As:** the `llm-service` team (and the PO validating the sprint)
- **I want:** a console that plays the role of chat/notifications: send messages with context, see the verdict,
  severity, provider and latency, simulate provider outages and see the decision history
- **So that:** we can check the whole moderator flow and validate it **before** integrating with notifications,
  without depending on the other team being ready

## Notes

- It reuses the workbench (Angular, through the mock Gateway) with a new `/moderacion` screen instead of a new app.
- `demo` profile with fake or recorded providers: it works **without API keys** and outages can be forced on demand.
- It is not called "Demo": the demo is the Sprint Review; this story builds the console used there.

## Acceptance criteria

- [x] **CA1:** from the console a candidate with context `[-2, -1]` is sent and `decision`, `severity`, `classifier_used` and `latency_ms` are shown.
- [x] **CA2:** the 7 example messages of the definition's §2.3 are preloaded and give the expected result.
- [x] **CA3:** with "simulate outage" on, the candidate stays `PENDING`; when it is turned off, the queue resolves it and the console shows the deferred verdict.
- [x] **CA4:** the Round Robin panel shows how many calls each provider got and its breaker state.
- [x] **CA5:** the console shows the decision history (severity, provider, latency, `PENDING` → resolved), **with no stored text**. Appeals are not there: they are chat's (E-7).
- [x] **CA6 (must fail):** the console never calls notifications or any service outside `llm-service` and the mock Gateway.

## BDD

- **Sc. 1 — Visible verdict.** *Given* the simulated chat with the `demo` profile, *when* "sos un pelotudo" is sent after "dejá de molestar", *then* the console shows `BLOCK MEDIA`, the provider used and the latency.
- **Sc. 2 — Outage and recovery.** *Given* "simulate outage" on, *when* a candidate is sent, *then* it stays `PENDING`; *when* it is turned off, *then* the console shows the deferred verdict.
- **Sc. 3 — Isolation (must fail if traffic leaves).** *Given* the console in use, *when* the traffic is inspected, *then* no call goes to notifications.

## Tasks

[`../../tareas/ep-08/mod-h07.md`](../../tareas/ep-08/mod-h07.md)
