# User stories — EP-08 · Integrated moderation (Taiga #340)

> **Source of truth:** `EP-08-DEFINICION-FINAL` (2026-09-24 definition, kept outside the repo) (2026-09-24). It replaces the
> previous plan: the dictionary and the fast filter move to notifications/chat, and `llm-service` becomes the **second
> opinion** that verifies a candidate with its context and returns a verdict with severity.
> Epic: [`../../epicas/ep-08.md`](../../epicas/ep-08.md). Tasks: [`../../tareas/ep-08/`](../../tareas/ep-08/README.md).

## Current stories (S1: isolated demo · S2: integration)

| ID | Title | Type | Split | Sprint |
|---|---|---|---|---|
| [MOD-H01](mod-h01.md) | Moderation contract with notifications (candidate + context + severity; in force: 3.0.0) | Enabler | Disca 17 h · Chachagua 22 h | S1 + S2 |
| [MOD-H02](mod-h02.md) | Decision schema with severity, idempotency and append-only | Enabler | Chachagua 12 h · Disca 6 h | S1 |
| [MOD-H03](mod-h03.md) | Verify the candidate and assign a severity | ⭐ Value | Chachagua 22 h · Disca 19 h | S1 (+1 h S2) |
| [MOD-H04](mod-h04.md) | Round Robin of free classifiers for moderation | Enabler | Disca 20 h · Chachagua 15 h | S1 (+Could S2) |
| [MOD-H05](mod-h05.md) | Corpus, golden set and calibration of the moderator | Quality evidence | Disca 36 h · Chachagua 4 h | S1 (+4 h S2) |
| [MOD-H06](mod-h06.md) | Keep the chat working if the classifier goes down | ⭐ Value | Chachagua 25 h · Disca 10 h | S1 + S2 |
| [MOD-H07](mod-h07.md) | Validate moderation end to end with a simulated chat | Validation enabler | Disca 19 h | S1 |
| [MOD-TEC](mod-tec.md) | EP-08 technical cleanup | Technical tasks | Disca 10 h · Chachagua 2 h | S1 + S2 |

**Total:** 239 h · 49 tasks — Disca 137 h (29) · Chachagua 102 h (20).

## Admin-configurable moderator (S2, merged in `develop`)

These stories were planned on 2026-10-10 and have no story file here: their design lives in
`02-arquitectura-y-plataforma/` and their tracking in Taiga. The entry point is the
[moderation overview](../../../../02-arquitectura-y-plataforma/15-moderacion-vista-general.md).

| ID | Title | Taiga | PR | Design |
|---|---|---|---|---|
| MOD-H11 | Common provider verdict (`ProviderVerdict`) | #7954 | #125, #127 | [10](../../../../02-arquitectura-y-plataforma/10-moderacion-traduccion-por-proveedor.md) |
| MOD-H09 | Corpus editable by the ADMIN | #7992 | #139 | [11](../../../../02-arquitectura-y-plataforma/11-moderacion-corpus-editable.md) |
| MOD-H12 | Golden set coherent with the corpus | #8187 | #142 | [12](../../../../02-arquitectura-y-plataforma/12-moderacion-golden-coherente.md) |
| MOD-H10a | Policy versions: save, activate and roll back | #8225 | #163 | [16](../../../../02-arquitectura-y-plataforma/16-moderacion-politica-versionada.md) |
| MOD-H10b | Calibrate, preview and examine the policy | #8226 | #163 | [16](../../../../02-arquitectura-y-plataforma/16-moderacion-politica-versionada.md) |
| MOD-H13a | Demo panel: console and providers | #8260 | #169 | [13](../../../../02-arquitectura-y-plataforma/13-moderacion-guion-demo-panel.md) |
| MOD-H13b | Demo panel: Corpus and Policy tabs | #8309 | #169 | [13](../../../../02-arquitectura-y-plataforma/13-moderacion-guion-demo-panel.md) |

## Fallback without AI (S3, in progress)

| ID | Title | Taiga | PR | Design |
|---|---|---|---|---|
| [MOD-H14](mod-h14.md) | Block what is clear when no AI can moderate | #10553 | — | [20](../../../../02-arquitectura-y-plataforma/20-moderacion-respaldo-sin-ia.md) |
| [MOD-H15](mod-h15.md) | Alert a possible self-harm even with no AI (blocked by chat's signature) | #10558 | — | [20](../../../../02-arquitectura-y-plataforma/20-moderacion-respaldo-sin-ia.md) §7 |

MOD-H08 is a separate proposal (AI Gateway) and is not part of this group. Chat reversals counted as false
positives and the chat dictionary measurement script came later, in PR #184, outside the stories above.

## Built stories (loaded **closed** in Taiga, with their real authors — E-4)

"Closed" means *no more work on it*, not *current*. Any change to this code is a new task above (E-5).

| ID | Title | Tag | What happens to it |
|---|---|---|---|
| [LLM-S11-H01](h01.md) | Allow or block a chat message before delivery | — (kept) | Evolved by MOD-H01 and MOD-H02 |
| [LLM-S11-H02](h02.md) | Detect spam, offensive content and hidden code | `reemplazada` | Detectors retired in `H03-08`, deleted in `H03-09` |
| [LLM-S12-H01](h03.md) | Appeal a message blocked by moderation | `derivada` | Human loop belongs to chat: switched off by `TEC-01`, deleted or reactivated in `INT-06` |
| [LLM-S12-H02](h04.md) | Teacher reviews and resolves an incident | `derivada` | Same as above; its Kafka + outbox publisher is reused by `H01-05` |
| [LLM-S13-H01](h05.md) | Degraded mode if the contextual classifier fails | `reemplazada` | Replaced by MOD-H04 + MOD-H06; fallback retired in `H03-08` |
| [LLM-S13-H02](h06.md) | Retain moderation evidence and purge it | `derivada` | No text stored on our side, nothing to purge: switched off by `TEC-01` |

The old files `h01.md`–`h06.md` are kept as the record of what was built and verified (migrations `V30`–`V34`).
