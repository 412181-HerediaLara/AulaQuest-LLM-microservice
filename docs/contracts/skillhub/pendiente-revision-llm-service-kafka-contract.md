# `llm-service-kafka-contract` en el Skill Hub — revisión v8 pendiente

**Estado (2026-09-27): PROPUESTA, SIN REVISAR.** Revisión **v8** enviada con `propose_revision` sobre la
v7 publicada. Hasta que un admin la acepte, `get_skill` sigue devolviendo la v7 con
`pending_revision: true`. Al aceptarse, comprobar que el adjunto tenga el mismo tamaño y `sha256` que el
archivo del repo.

Adjunto: [`../llm-service.asyncapi.yaml`](../llm-service.asyncapi.yaml) v4.0.0 del commit `fe4e65a`, 16.982 bytes
(finales de línea LF), `sha256 6de1dbce28912d1b1f2bac10421e9d2476ed97156ecc9f04e1c6c7bee4979d52`.

Motivo: el grupo de Notificaciones (G02), dueño del broker, publicó `contratos-kafka` v1
([copia local](../../../.skill-hub/contratos-kafka.md)). Ese contrato exige `eventVersion` (int) en el envelope y
lista los únicos tópicos que existen. La v7 no tenía `eventVersion` y usaba tópicos que no existen en el broker
(`llm.evaluation.results`, `llm.moderation.events`).

Qué cambia en la v8:

- Envelope de seis campos con `eventVersion: 1`, solo en el body.
- Moderación en `system.moderation.events`, que ya existe.
- `practice.events` y `evaluation.events` marcados como **pedidos** a Notificaciones: todavía no existen en el
  broker compartido.
- Sección *Breaking change from v7* para practice-service.

**`description`:** Canonical AsyncAPI contract for llm-service Kafka events, aligned with the notifications team's contratos-kafka: six-field envelope with eventVersion.

**`when_to_use`:** Use when consuming llm-service scores or moderation events, or publishing ATTEMPT_CLOSED over Kafka: practice.events, evaluation.events, system.moderation.events, eventVersion.

**`content`:** el texto completo está en la revisión pendiente del hub. Secciones: *Rule*, *Topics and broker
status*, *Breaking change from v7*, *Test bot first, real model later*, *Attempt evaluation (practice-service)*,
*Chat moderation (chat-service)*, *Proposed alerts toward the notifications team* y *Reasoning*.

## Pendiente fuera de esta revisión

- Notificaciones tiene que crear `practice.events`, `evaluation.events` y sus `.DLT` en
  `tpi-system-compose/event-bus/init-topics.sh`. El pedido lo hace la persona responsable; este repo no toca
  tpi-system-compose ni la skill de G02.
- La guía de practice-service
  ([`building-the-practice-service-tutor-client-and-score-consumer.md`](building-the-practice-service-tutor-client-and-score-consumer.md))
  y los documentos de `docs/contracts/equipos/` todavía describen el envelope sin `eventVersion` y los nombres de
  tópico anteriores.
