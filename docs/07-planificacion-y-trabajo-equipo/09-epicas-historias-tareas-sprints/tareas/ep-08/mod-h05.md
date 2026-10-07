# Tasks — MOD-H05 · Corpus, golden set and calibration

> **Parent story:** [`../../historias/ep-08/mod-h05.md`](../../historias/ep-08/mod-h05.md) · Disca 36 h · Chachagua 4 h.
> Source: `EP-08-DEFINICION-FINAL` (2026-09-24 definition, kept outside the repo) §7 and §9.3.

| ✔ | ID | Task | h | Owner | Wave | Depends on | Done when |
|:-:|---|---|--:|---|:-:|---|---|
| ✅ | `H05-01` | SPIKE-EP08-01: methodology + 20 Rioplatense cases against omni and Llama-Guard | 6 | Disca | 1 | — | [`spike-ep08-01-moderation-corpus.md`](../../../../06-operacion-calidad-y-pruebas/spike-ep08-01-moderation-corpus.md) answers the 5 questions *(provider run moved to `H05-04`: no API keys during the time-box)* |
| ✅ | `H05-02` | Second annotation: spike cases and doubtful golden-set cases (inter-annotator agreement) | 4 | Chachagua | 2 | H05-01 | Cohen's κ reported; target ≥ 0.70 |
| ✅ | `H05-03` | Split the corpus (calibration / golden set) and build the 100-case golden set | 8 | Disca | 2 | H05-01 | `golden-set.jsonl` has 100 rows with quotas met and a note on each; split rule in the README of `test/resources/moderation/` |
| ⬜ | `H05-04` | Record real responses + runner + per-provider report and agreement | 8 | Disca | 3 | H05-03, H04-02, H03-02 | The spike’s 20 cases are run against omni and Llama-Guard (spike §7.2 filled in); the report is generated on every run, offline, in < 30 s |
| ⬜ | `H05-05` | Calibrate each provider's thresholds with the calibration set | 3 | Disca | 4 | H05-04 | Placeholders replaced in `application.yml`; each threshold justified in the report |
| ⬜ | `H05-06` | CI gate: ≥ 90 % per provider, 0 false positives, quotas and split | 4 | Disca | 4 | H05-05 | Lowering a threshold on purpose breaks the build and lists the cases; copying a calibration case into the golden set breaks it too |
| ⬜ | `H05-07` | Licenses: verify `profanity-filter` and write `THIRD_PARTY_NOTICES.md` | 3 | Disca | 1 | — | `THIRD_PARTY_NOTICES.md` (written on the EP-08 branch, travels with the calibration PR): Apache-2.0 verified against Maven Central and upstream |
| ⬜ | `H05-08` | Receive teacher reversals from chat and add them to the calibration set, anonymized | 4 | Disca | **S2** | H05-03, INT-01 | A received reversal shows up in the regenerated calibration set and not in the golden set |

> **H05-04 / H05-06 progress (2026-09-26, Disca).** Tooling ready and tested, still ⬜ because the real run needs the
> API keys: `ModerationProviderRecorderTest` records the 160 synthetic cases per provider (runs only with the key),
> `ModerationCorpusReportTest` writes `target/moderation-report.md` offline, `ModerationCorpusGateTest` already
> enforces the golden-set quotas and the calibration/golden split, and turns on the ≥ 90 % / 0 false positives
> targets once the answers are recorded. Commands: the EP-08 explainer guide (local, not versioned) §9.
> Open question before H05-05: confirm that the block decision follows OUR thresholds (`LOW` ⇒ `ALLOW`; `MEDIUM`/`HIGH` ⇒ `BLOCK`) and that the provider's `flagged` only gives the category.
