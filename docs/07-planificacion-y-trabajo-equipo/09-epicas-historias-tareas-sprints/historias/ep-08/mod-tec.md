# G03 — EP-08 technical cleanup (MOD-TEC)

- **ID:** MOD-TEC · **Epic:** EP-08 · Integrated moderation (Taiga #340)
- **Not a user story:** technical tasks under the epic, so the debt EP-08 found in the code ends up on the board.
- **Split:** Disca 10 h (3 tasks: 2 in S1, 1 in S2) · Chachagua 2 h (1 task, S2)
- **Rationale ("why"):** `EP-08-DEFINICION-FINAL` (2026-09-24 definition, kept outside the repo) §7 · MOD-TEC and §4 H-5

## What it covers

- **Switch off the human loop derived to chat (E-7).** Appeal, teacher resolution, retention and purge stay in the code
  as plan B, but with no endpoints exposed (`llm.moderation.human-loop.enabled=false`). The unauthenticated HTML
  teacher view and the unused `ModerationDataPurgeJob` are deleted.
- **Documentation cleanup:** stories and tasks of ep-08 rewritten from the final definition.
- **S2:** update the boundary in `tema-11-chat.md` and, depending on the signed addendum, delete or reactivate the
  human loop.

## Tasks

[`../../tareas/ep-08/mod-tec.md`](../../tareas/ep-08/mod-tec.md)
