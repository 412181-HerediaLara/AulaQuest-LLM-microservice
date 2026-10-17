# Addendum v1.2.0 — Moderation: candidate + context → verdict with severity (EP-08)

> **REEMPLAZADA (2026-10-06)** por [`../CONTRATO-MODERACION-LLM-CHAT.md`](../CONTRATO-MODERACION-LLM-CHAT.md), que es la
> fuente única del acuerdo con chat y notificaciones (severidad `LOW/MEDIUM/HIGH`, `category`, `EXPIRED`, `snake_case`).
> Este documento queda como historia de las decisiones D-1 a D-7; no se firma.

> **Status: DRAFT (internal, `llm-service` side).** Written in S1 (`H01-01`). It is negotiated and
> signed with notifications-service / chat in S2 (`INT-01`). Until then S1 builds against this draft
> and the mock (decision E-2 in `EP-08-DEFINICION-FINAL.md`).
>
> - **Contract:** `docs/contracts/llm-service-v1-moderacion.openapi.yaml` **1.1.0 → 1.2.0** (breaking).
>   The YAML itself is changed by `H01-02` (request) and `H01-03` (response + mock); this addendum
>   fixes the agreements behind it.
> - **Parties:** G03 `llm-service` (moderator) · notifications-service / chat (caller).
> - **Source of every decision below:** `EP-08-DEFINICION-FINAL.md` §4 (H-1…H-8), §6 and §8 (D-1…D-8).

## 1. Who owns what

| `llm-service` (G03) | notifications-service / chat |
|---|---|
| Verify a candidate and assign a severity | The **dictionary**, text normalization and the **trigger list** |
| Round Robin across classifiers, via the M1 AI Gateway | Publish, hold or block the message according to the verdict |
| Store the decision **without the student's text** (audit + idempotency) | Keep a `PENDING` candidate unpublished until the deferred verdict arrives |
| Re-moderation queue and **deferred verdict** event | Notify the teacher on `ALTA`, and the student on any block |
| Calibrate thresholds, including the reversals chat sends us (S2) | **Human loop:** appeal, teacher resolution, restitution, evidence and its purge |

- `llm-service` **does not own, receive or query** the dictionary.
- **The trigger list is not only insults (D-2).** It must also include **threat and harassment
  phrases without offensive words** ("sé dónde vivís", "a la salida", "te voy a…"). Messages that match
  nothing never reach us. So a threat that is not on the list is never reviewed (gap H-2).

## 2. Request — `POST /api/llm/moderation/v1/decisions`

Synchronous call (ADR-003), made **before** the message is published. Only **candidates** are
sent, meaning messages that matched the trigger list.

As written in the 1.2.0 YAML (`H01-02`):

| Field | Type | Required | Rule |
|---|---|:-:|---|
| `idempotency_key` | string 1–255 | ✔ | Same key ⇒ same (latest) decision, and the provider is not called again. Missing ⇒ `400`. Same key with a **different** `candidate` ⇒ `422` `idempotency_key_reused` (the verdict of the old text is never inherited). A pre-1.2 `ALLOW` without severity is classified again and replaced; a pre-1.2 `BLOCK` is never loosened: it is returned as `BLOCK` with severity `MEDIA` and nothing is saved |
| `candidate` | string 1–4096 | ✔ | The suspicious message. **Replaces `text`** |
| `context` | array, max 3 | — | `{ position, sender_id, text }`, `text` 1–512 chars. The `-2` and `-1` messages are sent **when they exist** (the candidate can be one of the first messages of a conversation); a position never repeats |
| `context[].position` | int | ✔ | `-2`, `-1` or `+1`. **`+1` is optional (D-7):** it does not exist yet on the synchronous path; it is only used by the re-moderation queue |

`message_id` left the request in 1.2.0: **`idempotency_key` is chat's message id** and the deferred-verdict
event carries it as `message_id`. `course_id`, `sender_id` and `sender_role` are **optional fields of the same
draft 1.2.0** (strings up to 255, proposed to chat in `INT-01`): the re-moderation queue needs them to
partition and audit by course. A client that does not send them keeps working (we store NULL). There is no
1.2.1: nobody has integrated the draft, and the next version in the plan is 1.3.0 (agenda points 8, 10, 11).

`decision_id` is the public id of the decision: a generated UUID, also for `ALLOW` (stored in the `incident_id` column, not the row's internal `id`, which `supersedes_id` uses). **It does not point to an incident** (see §7). It can change between the `PENDING` and the final verdict (append-only); correlate by
`idempotency_key`.

- Size caps protect the providers' free quotas: without them one request could carry an unbounded
  context.
- **The client never sends a severity.** If one is sent, it is ignored (`H03-05`).

## 3. Response `200`

| Field | Type | Notes |
|---|---|---|
| `decision` | enum | `ALLOW` \| `BLOCK` \| `PENDING` |
| `severity` | enum, nullable | `BAJA` \| `MEDIA` \| `ALTA`. `null` when `PENDING` |
| `decision_id` | uuid | Id of the stored decision (append-only) |
| `classifier_used` | string, nullable | The only provider information that is exposed. `null` when `PENDING` |
| `latency_ms` | int64 | |

Mock of the four cases: `docs/contracts/MOCK.md` §5 (`H01-03`).

The verdict **never reveals** the matched term, internal category, rule or provider details beyond
`classifier_used`.

**Removed from 1.1.0 (breaking):** `text` → `candidate` · `context_flags` → `context` ·
`reason_code` (it revealed the category) · `incident_id`, `PENDING_REVIEW` and `degradation_reason`
(incidents and review now belong to chat, see §7).

### What chat does with each verdict

| Verdict | Chat / notifications |
|---|---|
| `ALLOW` / `BAJA` | Publishes |
| `BLOCK` / `MEDIA` | Does not publish. The student sees "blocked" and may appeal **in chat** |
| `BLOCK` / `ALTA` | Does not publish and **notifications alerts the teacher** from this synchronous response (D-4). We emit no extra event for `ALTA` |
| `PENDING` | Does not publish yet and waits for the deferred verdict (§5) |

## 4. Failure policy (D-1: adjusts P-02)

- **Non-candidates** never reach `llm-service`, so our outage never stops the chat. That is P-02's
  intent.
- **Candidates:** if no provider answers within the **800 ms** internal limit, the answer is `PENDING`
  and the candidate goes to a persistent re-moderation queue. **There is never an automatic `ALLOW`**
  for something the trigger list already flagged.
- Errors use Problem Details (RFC 7807): `400 validation_error` and `401` without identity or scope.

## 5. Deferred verdict — `MODERATION_DECISION_RESOLVED` (gap H-4, option A)

When the queue re-moderates a `PENDING` candidate, `llm-service` publishes one event through the
existing Kafka + outbox publisher (the one `MESSAGE_UNBLOCKED` used). It follows the 5-field envelope
in `KAFKA_EVENT_STANDARD.md`:

```json
{
  "event_id": "6f1c2b1e-8d3a-4a57-9a61-0c6e2f4b7d10",
  "event_type": "MODERATION_DECISION_RESOLVED",
  "timestamp": "2026-10-01T14:03:12Z",
  "producer": "llm-service",
  "payload": {
    "message_id": "msg-102",
    "decision": "BLOCK",
    "severity": "MEDIA",
    "decision_id": "0b0e4a8e-5d1f-4c1e-9f7a-3a2d6c9e1b44",
    "resolved_at": "2026-10-01T14:03:12Z"
  }
}
```

- `decision` here is only `ALLOW` or `BLOCK`, never `PENDING`.
- The final decision is a **new row** that points to the `PENDING` row (`supersedes_id`). A retry
  with the same `idempotency_key` returns this latest row.
- Payload keys are camelCase, like the rest of `llm-service.asyncapi.yaml` (the synchronous API stays
  snake_case). Documented there as `ModerationDecisionResolvedEvent` (v5.1.0).
- Topic: `llm.events`, the single topic of our domain (`KAFKA_EVENT_STANDARD.md` §4); Message Key = `message_id`.
  The old `moderation-events` name is retired.
- **S1:** published in mock mode (`NOTIFICATIONS_ENABLED=false`, `H01-05`). **S2:** real (`INT-03`).

## 6. Data we keep

Only the decision: severity, `classifier_used`, latency, `decision_id`, keys and timestamps. **The decision
never stores the candidate text or chat history.** Evidence and its purge belong to chat (E-7).

One transient exception: while a verdict is `PENDING`, the re-moderation queue keeps the candidate and its
context so it can be classified again. That text is erased when the job finishes or fails, and a job still
pending after **24 h** (`llm.moderation.queue.ttl`) goes to `FAILED` and its text is erased too.

## 7. Human loop belongs to chat (D-3)

Appeal, teacher resolution, restitution, the teacher alert and evidence purge are chat's. On our
side:

- In S1 our existing code for these features is **turned off with a flag** and exposes no endpoints
  (`TEC-01`). The `/appeals`, `/incidents` and `/operations/retention-policy` paths leave the 1.2.0
  contract.
- In S2, depending on this addendum, that code is deleted, or reactivated as **plan B** if chat does
  not take the loop over (`INT-06`).
- **While plan B is off, a 1.2.0 `BLOCK` opens no incident.** Its `decision_id` does not exist in
  `moderation_incidents`, so appeals, teacher resolution and the metrics that join that table do not
  see it, and the retention purge by `incident_id` does not reach it. This is deliberate (D-3), not an
  omission. If `INT-06` picks plan B, the incident is opened when a `BLOCK` is stored. `INT-06` depends
  on signing `INT-01`.
- `MEDIA` is the floor for historical (pre-1.2) `BLOCK` rows, which have no severity.
- **Chat sends us teacher reversals** (`decision_id`, anonymized candidate, context) so we can
  recalibrate (`H05-08`). The channel, event or endpoint, is fixed when signing.

## 8. Security and routing

- Caller is a **service** principal with scope `llm.moderation.decide`, via the Gateway headers. No
  identity or scope ⇒ `401`.
- **Single route prefix:** every moderation path lives under `/api/llm/moderation/v1/**`. The legacy
  `/moderation/**` and `/operations/**` routes are removed (`H01-06`). The short `/api/llm/moderador`
  alias is **not** created.

## 9. Decisions to sign in `INT-01`

| # | Decision | Signs | ☐ |
|---|---|---|:-:|
| D-1 | Non-candidates always publish; candidates stay `PENDING` and are re-moderated (adjusts P-02) | PO | ☐ |
| D-2 | The trigger list includes threat/harassment phrases without insults | Notifications/chat | ☐ |
| D-3 | Appeal, resolution, teacher alert and purge are chat's; we only moderate and store the decision without text | G02 + G03 | ☐ |
| D-4 | The `ALTA` teacher alert is triggered by notifications from the synchronous response | Notifications | ☐ |
| D-7 | `context` position `+1` is optional | Notifications | ☐ |

## 10. Open points (to close before or during signing)

1. ~~**Message id**~~ — proposed close (pending chat's confirmation): `idempotency_key` **is** chat's message
   id and the event carries it as `message_id`; `course_id`, `sender_id` and `sender_role` return as optional
   request fields of the draft 1.2.0 (see section 2).
2. **Severity values:** the EP-08 plan uses `BAJA`/`MEDIA`/`ALTA`, but `KAFKA_EVENT_STANDARD.md` says
   everything emitted is in English. Agree whether the event (and the API) use `LOW`/`MEDIUM`/`HIGH`.
3. ~~**Topic name** for `MODERATION_DECISION_RESOLVED`~~ — closed: `llm.events` (one domain, one topic).
4. **Contract check in CI (`INT-02`):** once signed, record the SHA-256 of the 1.2.0 YAML here.

## Sign-off

| Team | Name | Date |
|---|---|---|
| G03 `llm-service` | | |
| notifications-service / chat | | |
| Product Owner (D-1) | | |
