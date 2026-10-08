# Tasks — MOD-TEC · EP-08 technical cleanup

> **Parent:** [`../../historias/ep-08/mod-tec.md`](../../historias/ep-08/mod-tec.md) · Disca 10 h · Chachagua 2 h.
> Source: `EP-08-DEFINICION-FINAL` (2026-09-24 definition, kept outside the repo) §7 and §9.3.

| ✔ | ID | Task | h | Owner | Sprint | Depends on | Done when |
|:-:|---|---|--:|---|:-:|---|---|
| ✅ | `TEC-01` | Switch off the human loop derived to chat (appeal, resolution, retention, purge) with a flag, delete the HTML view and `ModerationDataPurgeJob` | 4 | Disca | S1 | — | With `llm.moderation.human-loop.enabled=false` (default) those endpoints and the purge job are not registered (`ModerationHumanLoopFlagTest`); view and alias deleted |
| ✅ | `TEC-02` | Documentation cleanup: migrations/states and rewrite ep-08 `historias/` and `tareas/` | 3 | Disca | S1 | — | This folder and `historias/ep-08/` follow the final definition |
| ⬜ | `INT-04` | Update the boundary in `tema-11-chat.md` | 2 | Chachagua | **S2** | INT-01 | No "we emit the high-severity event" (D-4); incident log moved to chat (E-7) |
| ⬜ | `INT-06` | Per the addendum: delete the human-loop code (chat takes it) or reactivate it (plan B, ~12 h) | 3 | Disca | **S2** | INT-01 | Either the code is gone, or the flag is on and wired to the new decision table |

> **INT-06 status (2026-10-07):** the human-loop code, `DELETE /decisions/{message_id}` and `MESSAGE_UNBLOCKED` are removed (contract frozen de facto). Chat confirmed on 2026-10-07 that it uses none of them and that the whole human loop is theirs. The detectors package and `profanity-filter` stay: agent mentions still use them. Tables stay, no migration.
