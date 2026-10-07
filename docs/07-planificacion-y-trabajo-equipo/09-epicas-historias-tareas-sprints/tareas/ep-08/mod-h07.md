# Tasks — MOD-H07 · Validate moderation end to end with a simulated chat

> **Parent story:** [`../../historias/ep-08/mod-h07.md`](../../historias/ep-08/mod-h07.md) · Disca 19 h.
> Source: `EP-08-DEFINICION-FINAL` (2026-09-24 definition, kept outside the repo) §7 and §9.3.

| ✔ | ID | Task | h | Owner | Wave | Depends on | Done when |
|:-:|---|---|--:|---|:-:|---|---|
| ✅ | `H07-01` | `/moderacion` screen in the workbench: form, result and the 7 preloaded cases | 6 | Disca | 2 | H01-03 | Against the mock, the 7 cases give the expected verdicts (CA1, CA2) |
| ✅ | `H07-02` | `demo` profile: fake or recorded providers, no API keys | 3 | Disca | 4 | H04-03 | The service starts with `demo` and answers without any key configured |
| ✅ | `H07-03` | Simulate outage + queue and Round Robin panels | 5 | Disca | 5 | H07-02, H06-04 | "Simulate outage" leaves the candidate `PENDING` and turning it off shows the deferred verdict (CA3, CA4) |
| ✅ | `H07-04` | Decision history in the console + validation script and README | 5 | Disca | 5 | H07-01, H03-04 | The history shows severity, provider, latency and `PENDING` → resolved, with no text (CA5) |

> **Done 2026-09-26 (Disca).** Backend in tpi-llm, `demo` profile only: `ModerationDemoConsoleController`
> (`/moderation/demo/outage`, `/state`, `/decisions`), `compose.moderacion.yaml` (`scripts/up.sh moderacion`) and
> `scripts/validar-moderacion.sh` (cases 2–7 + recovery, all ✓ through the gateway). Screen `/moderacion` in the
> workbench (Doc-Tpi-Programacion, branch `feature/EP08-DiscaJuli`), 9 specs including CA6. How to run it:
> the EP-08 explainer guide (local, not versioned) §8.
