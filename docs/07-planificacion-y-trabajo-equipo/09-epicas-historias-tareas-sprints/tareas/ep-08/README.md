# Tasks — EP-08 · Integrated moderation (Taiga #340)

> **Source of truth:** `EP-08-DEFINICION-FINAL` (2026-09-24 definition, kept outside the repo): §7 defines each task (what, why,
> how it is measured) and §9.3/§9.4 load them into Taiga with owner, hours, sprint and wave.
> Parent stories: [`../../historias/ep-08/`](../../historias/ep-08/README.md).
> Each row is **one Taiga task** titled `[ID] description`, tags `g03` `llm` `ep-08` and `s1` or `s2`.
> Mark progress by switching ⬜ to ✅ once the code is merged and the tests are green.

## Current tasks

| Story | File | Tasks | h | Disca | Chachagua |
|---|---|--:|--:|--:|--:|
| MOD-H01 · Contract | [`mod-h01.md`](mod-h01.md) | 9 | 39 | 17 | 22 |
| MOD-H02 · Schema | [`mod-h02.md`](mod-h02.md) | 3 | 18 | 6 | 12 |
| MOD-H03 · Verify + severity | [`mod-h03.md`](mod-h03.md) | 9 | 41 | 19 | 22 |
| MOD-H04 · Round Robin | [`mod-h04.md`](mod-h04.md) | 6 | 35 | 20 | 15 |
| MOD-H05 · Corpus, golden set and calibration | [`mod-h05.md`](mod-h05.md) | 8 | 40 | 36 | 4 |
| MOD-H06 · Outage and queue | [`mod-h06.md`](mod-h06.md) | 6 | 35 | 10 | 25 |
| MOD-H07 · Simulated chat validation | [`mod-h07.md`](mod-h07.md) | 4 | 19 | 19 | — |
| MOD-TEC · Cleanup | [`mod-tec.md`](mod-tec.md) | 4 | 12 | 10 | 2 |
| **Total** | | **49** | **239** | **137** | **102** |

## Where EP-08 stands (2026-10-07)

> Taiga is the source of truth for task status; this is a snapshot. Wire severity is `LOW`/`MEDIUM`/`HIGH`
> (the database keeps `BAJA`/`MEDIA`/`ALTA`, translated at the edge). Single contract with chat:
> [`CONTRATO-MODERACION-LLM-CHAT.md`](../../../../contracts/CONTRATO-MODERACION-LLM-CHAT.md) (OpenAPI 3.0.0, AsyncAPI 8.0.0).

| Block | Tasks | State |
|---|---|---|
| Contract with chat | `H01-07` severity + `category`, `H01-08` deferred verdict, `H01-09` malformed JSON, `H01-10` `EXPIRED` event, `INT-02` hash mechanism | Merged in `develop` |
| Round Robin and safeguard | `H04-07`, `TEC-03` | Merged in `develop` |
| Documentation | `TEC-02` | This folder |
| Needs G02 (chat) | `INT-01` signature, `INT-03` real connection, `INT-04`, `INT-05` end to end, `INT-06` delete human-loop code and detectors, `H05-08` reversals | Waiting for the signed contract |
| Corpus and calibration | `H05-04` record real answers (needs API keys), `H05-05` calibrate, `H05-06` CI gate, `H05-07` licenses | Open |

Open design point before `H05-05`: today **our** threshold decides the block; the provider's `flagged` only
supplies the category.

## Tasks of the built stories (closed)

The files below are the SMART tasks of the six built stories. They are **done** (🟢) and stay as a record; they are not
worked on again.

| Story | File | Tasks | h | Status |
|---|---|--:|--:|---|
| LLM-S11-H01 | [`h01.md`](h01.md) | 7 | 34 | 🟢 Built |
| LLM-S11-H02 | [`h02.md`](h02.md) | 5 | 28 | 🟢 Built — `reemplazada` |
| LLM-S12-H01 | [`h03.md`](h03.md) | 5 | 26 | 🟢 Built — `derivada` |
| LLM-S12-H02 | [`h04.md`](h04.md) | 5 | 30 | 🟢 Built — `derivada` |
| LLM-S13-H01 | [`h05.md`](h05.md) | 5 | 24 | 🟢 Built — `reemplazada` |
| LLM-S13-H02 | [`h06.md`](h06.md) | 4 | 18 | 🟢 Built — `derivada` |
