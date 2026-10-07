# Tasks — MOD-H03 · Verify the candidate and assign a severity

> **Parent story:** [`../../historias/ep-08/mod-h03.md`](../../historias/ep-08/mod-h03.md) · Chachagua 22 h · Disca 19 h.
> Source: `EP-08-DEFINICION-FINAL` (2026-09-24 definition, kept outside the repo) §7 and §9.3.

| ✔ | ID | Task | h | Owner | Wave | Depends on | Done when |
|:-:|---|---|--:|---|:-:|---|---|
| ✅ | `H03-01` | Candidate + context use case: text tagged by position and idempotency checked before the provider | 8 | Chachagua | 3 | H01-04, H04-01, H02-02 | With a `FakeClassifier`: insult ⇒ `BLOCK`, greeting ⇒ `ALLOW`, repeated key ⇒ zero calls to the fake |
| ✅ | `H03-02` | `SeverityClassifier` with per-provider thresholds in configuration | 5 | Chachagua | 2 | H04-01 | With omni at `0.5/0.85`: 0.84 ⇒ MEDIA, 0.85 ⇒ ALTA; changing the YAML changes the result without recompiling |
| ✅ | `H03-03` | Llama-Guard mapping by category + edge tests on the thresholds | 3 | Disca | 3 | H03-02 | `unsafe` + category maps to MEDIA/ALTA; every threshold edge has a test |
| ✅ | `H03-04` | Store the decision with severity, provider and latency (no text, no incident) and return `decision_id` | 4 | Chachagua | 3 | H03-01, H03-02 | `BLOCK MEDIA` returns `decision_id` and the row has no text; same for `BAJA` and `ALTA` |
| ✅ | `H03-05` | Safe answer: no term/category/rule + discard the client's `severity` | 4 | Disca | 3 | H03-04 | A client `severity` is ignored and logged; the answer exposes no rule |
| ✅ | `H03-06` | 800 ms limit → `PENDING` + Awaitility test | 5 | Chachagua | 3 | H03-01, H04-04 | A fake that takes 1 s produces `PENDING`, never `ALLOW` |
| ✅ | `H03-07` | Test suites: Rioplatense (Scunthorpe, "boludo"), threats and leaks in the JSON | 5 | Disca | 3 | H03-05 | Every MOD-H03 BDD scenario is green; the serialized JSON has no `pattern`, `regex`, `term`, `rule` |
| ✅ | `H03-08` | Retire the deterministic engine (detectors and degradation fallback) + architecture test | 6 | Disca | 4 | H03-01, H06-03 | No `POST /decisions` path calls a detector (architecture test) |
| ⬜ | `H03-09` | Delete the detectors package and `profanity-filter` (once notifications confirms) | 1 | Disca | **S2** | H03-08, INT-01 | The package and the dependency no longer exist; `THIRD_PARTY_NOTICES.md` updated |
