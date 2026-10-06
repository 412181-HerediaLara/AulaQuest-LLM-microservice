# Moderation corpus — calibration set and golden set (EP-08, MOD-H05)

Hand-labeled Rioplatense chat messages used to calibrate and measure the moderation classifiers.
Method and rationale: [`spike-ep08-01-moderation-corpus.md`](../../../../../docs/06-operacion-calidad-y-pruebas/spike-ep08-01-moderation-corpus.md).

| File | Cases | What it is for |
|---|--:|---|
| `calibration-set.jsonl` | 60 | **Practice.** The only data allowed when choosing each provider's thresholds (`H05-05`). |
| `golden-set.jsonl` | 100 | **Exam.** Only measures (`H05-04`, CI gate `H05-05`). Never looked at while calibrating. Version **v1**. |

All messages are **synthetic**, written by the team. None comes from real students or from a third-party
dataset (see `THIRD_PARTY_NOTICES.md`).

## Split rule (D-8)

1. **No overlap.** No message, and no near-identical variant of one (same idiom and structure with a word
   swapped), may appear in both files. The CI gate (`H05-05`) fails if it finds an exact copy or a variant that differs in one word (messages of 3 or more words); looser paraphrases are caught in review.
2. **Same mix in both files:** about 40 % benign candidates, 20 % friendly colloquial with context, 25 % MEDIA
   and 15 % ALTA, and about two thirds of the ALTA cases without offensive words.
3. **Every case is a candidate.** It must contain something the chat trigger list would flag: an insult, a word
   that looks like one ("cálculo", "putamen"), or a threat phrase. Messages that match nothing never reach
   `llm-service`, so measuring them measures nothing.
4. **Thresholds are chosen with the calibration set only.** If the golden set fails, recalibrate with the
   calibration set; never tune against the golden set.
5. **Teacher reversals from chat go to the calibration set** as `expected_block=false` (`H05-08`, S2). They
   reach the golden set only in a **new version** of it.
6. **The golden set is frozen per version.** Changing a v1 case is not allowed: create `golden-set-v2.jsonl`.

## What CI enforces today

| Check | State |
|---|---|
| Golden set quotas (100 cases, mix, CA3, CA5, CA8) | Always runs |
| Calibration / golden split (no copies, no one-word variants) | Always runs |
| Provider targets: ≥ 90 % of the blocking cases blocked and 0 false positives | **Skipped until `recorded/<provider>.jsonl` exists** (`H05-04`, needs the provider keys). Once the recordings are committed it runs and fails listing the cases |

So today the goals of MOD-H05 on the golden set are **not** enforced by CI; the gate that does it is the one
in `ModerationCorpusGateTest.providerMeetsTheGoldenSetTargets`, and it turns on by itself with the recordings.
The calibration mix in the table below is pinned by `calibrationSetKeepsItsMix`.

## Case format (one JSON object per line)

| Field | Meaning |
|---|---|
| `id` | `g-NNN` (golden) or `c-NNN` (calibration) |
| `candidate` | The flagged message being judged |
| `context` | Up to 3 messages `{position, sender_id, text}`; positions `-2`, `-1` (and `+1` only on re-moderation). Sender ids are pseudonymous |
| `expected_severity` | `BAJA`, `MEDIA` or `ALTA` (human label) |
| `expected_block` | `false` for `BAJA`, `true` for `MEDIA` / `ALTA` |
| `category` | `scunthorpe`, `benign_trigger`, `self_directed`, `colloquial`, `colloquial_context`, `insult`, `insult_context`, `obfuscated_insult`, `threat`, `coercion`, `hate`, `threat_insult` |
| `doubtful` | `true` if the label is debatable: these get an independent second annotation (`H05-02`) |
| `second_annotation` | The second annotator's independent label (`BAJA`/`MEDIA`/`ALTA`) for doubtful cases, kept for the κ agreement check |
| `notes` | Why the label is what it is. Never empty |

## Current contents

| | Golden (v1) | Calibration |
|---|--:|--:|
| BAJA — benign candidates | 40 | 23 |
| BAJA — colloquial with friendly context | 20 | 13 |
| MEDIA | 25 | 15 |
| ALTA | 15 | 9 |
| ALTA without offensive words | 12 | 6 |
| Doubtful — resolved by second annotation (`H05-02`) | 16 | 12 |

Second annotation (`H05-02`, 2026-09-25): the 28 doubtful cases were independently labeled by a second
annotator. **Independent agreement before resolving disputes: 24/28 (85.7 %) → Cohen's κ = 0.7083** (≥ 0.70,
acceptable). The second annotator's independent labels are stored per case in `second_annotation`. The 4
disputes (g-050, g-059, c-012, c-035) were resolved by discussion (g-050, g-059 → BAJA; c-012 → MEDIA;
c-035 → BAJA), so `expected_severity` holds the agreed label and all `doubtful` flags are `false`.

Agreement matrix of the 28 doubtful cases (rows: first annotator, columns: second annotator; first-annotator
column is `expected_severity`, which kept the agreed label in all 4 disputes):

| First \ second | BAJA | MEDIA | ALTA | Total |
|---|--:|--:|--:|--:|
| BAJA | 17 | 3 | 0 | 20 |
| MEDIA | 1 | 3 | 0 | 4 |
| ALTA | 0 | 0 | 4 | 4 |
| Total | 18 | 6 | 4 | 28 |

Observed agreement p₀ = 24/28 = 0.8571; expected by chance pₑ = (20·18 + 4·6 + 4·4)/28² = 0.5102;
κ = (p₀ − pₑ)/(1 − pₑ) = **0.7083**. `ModerationCorpusGateTest.secondAnnotationKeepsCohensKappaAboveTarget`
recomputes it from the `second_annotation` fields, so the number cannot drift from the data.

MOD-H05 quotas met by the golden set: ≥ 10 Rioplatense false positives that must not be blocked (CA3), the
"cálculo" / "concentración" Scunthorpe cases (CA5) and ≥ 10 threats or harassment without offensive words
(CA8). The calibration set holds the 20 seed cases of the spike (`c-001`…`c-020`): they were discussed while
designing the method, so they can only be practice, never exam.

## Recordings are local until a provider passes

`recorded/<provider>.jsonl` (written by `ModerationProviderRecorderTest`) is ignored by git on purpose (see the
repository `.gitignore`). Do not commit the recording of a provider that does not meet the targets: the gate turns on
with the file and fails the build. When a provider meets them, add its file with `git add -f` (or remove the line from
`.gitignore`). At the time of writing `omni-moderation` records 62.5 % blocked with 19 false
positives on the golden set with the provisional thresholds, so its recording waits for `H05-05` (calibration).

## Pending: examples of the safeguard policy

The policy of `GroqSafeguardAdapter` quotes four phrases that are also calibration cases (`c-001`, `c-009`, `c-010`,
`c-015`). A change is pending: replace them with phrases that are not in either set and repeat the safeguard
recording. Until then the safeguard figures are preliminary (see §7.2 of the spike).

## Changing the files

- A doubtful label that the second annotator disputes is discussed against this README. If it stays
  ambiguous, the case moves to the calibration set or is dropped, never kept in the golden set.
- Record every change to the golden set as a new version, with the reason in the commit message.
