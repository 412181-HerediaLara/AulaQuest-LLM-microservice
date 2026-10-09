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
5. **Teacher reversals from chat are only measured.** Since contract 3.0.0 (decision 4) the
   `MODERATION_DECISION_REVERSED` event carries ids, not text, so it cannot add cases to either set; it feeds a
   false-positive metric (`H05-08`). Adding real messages would need text, a migration and a contract change.
6. **The golden set is frozen per version.** Changing a v1 case is not allowed: create `golden-set-v2.jsonl`.

## What CI enforces today

| Check | State |
|---|---|
| Golden set quotas (100 cases, mix, CA3, CA5, CA8) | Always runs |
| Calibration / golden split (no copies, no one-word variants) | Always runs |
| Provider targets: ≥ 90 % of the blocking cases blocked and 0 false positives | **Skipped until `recorded/<provider>.jsonl` exists.** No provider meets them yet (see below), so no recording is committed |
| Severity calibration (`ModerationSeverityCalibrationGateTest`): `application.yml` holds what the calibrator recommends | Runs where the recordings are (locally); skipped in CI for the same reason |
| The safeguard policy quotes no corpus case | Always runs |

So today the goals of MOD-H05 on the golden set are **not** enforced by CI; the gate that does it is the one
in `ModerationCorpusGateTest.providerMeetsTheGoldenSetTargets`, and it turns on by itself with the recordings.
The block rule of the report and the gates is the production one (`SeverityClassifier.blocks`): a flagged answer
under the provider's MEDIA threshold is published, so the thresholds move the numbers.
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
`.gitignore`). Each line keeps `latency_ms` (the call that answered, after one warm-up call that is not recorded).
Run `./mvnw verify` without the files in `recorded/`, or the local gate fails as it should.

Measured on 2026-10-08 (H05-04, safeguard policy v2), calibrated thresholds (H05-05):

| Golden set (100) | Blocked (of 40) | False positives | Meets |
|---|--:|--:|:-:|
| `llama-guard` (gpt-oss-safeguard-20b, decides first) | 36 (90 %) | 11 | ✗ |
| `omni-moderation` (fallback, MEDIA 0.86) | 11 (27.5 %) | 2 | ✗ |

- The safeguard's false positives are friendly Rioplatense insults ("sos un maestro, forro"); it missed four veiled
  threats (`g-071`, `g-093`, `g-094`, `g-095`). Improving the policy means recording the 160 cases again.
- omni cannot reach the targets with any threshold: it does not see threats without offensive words (score ~0.02)
  and flags friendly speech. The calibrator gives it the threshold with 0 false positives in calibration (0.86).
- Safeguard latency while recording: p50 578 ms, p95 1132 ms; Groq's free tier sustained about 2 calls per minute.
- The calibrator never lowers a safeguard category to BAJA: the set has no real sexual-harassment case, only benign
  ones flagged as `SEXUAL`, and lowering it would stop blocking real ones.

## Replay files (versioned): the `moderacion-fake` profile

`app/src/main/resources/moderation/replay/{llama-guard,omni-moderation}.jsonl` are the one derivative of the
recordings that **is** versioned. With the Spring profile `moderacion-fake`, `llm-service` answers
`POST /api/llm/moderation/v1/decisions` with them instead of calling Groq or OpenAI, so chat-service can test the
real microservice connection without spending quota (how to turn it on: lab guide
`docs/02-arquitectura-y-plataforma/07-laboratorio-integracion-local.md`).

- **Format.** One line per corpus case: `{hash, score, flagged, category}`, where `hash` is the SHA-256 of the
  `candidate` (the same one the service stores in `content_hash`). No text, no case id and no latency, so the files
  leak nothing the corpus does not already say and are safe to version, unlike `recorded/`.
- **Limits.** It only knows the 160 corpus messages (the `candidate` of `calibration-set.jsonl` and `golden-set.jsonl`);
  any other text is answered clean (`ALLOW`, severity `LOW`), so it is never `PENDING` and never queued, even if it
  is an insult. Answers are instant, and with `PRIORITY` the safeguard always decides.
- **Regenerate** after recalibrating or recording the corpus again, from the machine that has `recorded/`:

  ```
  MODERATION_REPLAY_GENERATE=true ./mvnw -pl app -am test -Dtest=ModerationReplayGeneratorTest -Djacoco.skip=true
  ```

  `ModerationReplayDataTest` always checks that the files answer every corpus case and hold no text; where `recorded/`
  exists it also fails if they are stale. Generating them is not recording: it never calls a provider and does not turn
  on the golden-set gate.
- The messages that get a real verdict are exactly those `candidate` fields: point chat to these two files.

## Examples of the safeguard policy

The policy of `GroqSafeguardAdapter` lives in `app/src/main/resources/prompts/moderation/safeguard-policy-v2.txt`.
Its first version quoted four calibration cases (`c-001`, `c-009`, `c-010`, `c-015`); v2 quotes phrases that are in
neither set, and `ModerationCorpusGateTest.safeguardPolicyQuotesNoCorpusCase` fails if an example quoted in the
policy is, or is part of, a corpus case. Changing the policy changes the safeguard fingerprint, so the recorder
starts its recording from zero.

## Changing the files

- A doubtful label that the second annotator disputes is discussed against this README. If it stays
  ambiguous, the case moves to the calibration set or is dropped, never kept in the golden set.
- Record every change to the golden set as a new version, with the reason in the commit message.
