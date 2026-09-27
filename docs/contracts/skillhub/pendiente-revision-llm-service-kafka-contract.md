# `llm-service-kafka-contract` en el Skill Hub — revisión v8 pendiente

**Estado (2026-09-27): PROPUESTA, SIN REVISAR.** Revisión **v8** enviada con `propose_revision` sobre la
v7 publicada. Reemplazó a las propuestas anteriores del mismo día: una alineada con `contratos-kafka` v1, que quedó
obsoleta cuando Notificaciones publicó la v2, y otra igual a esta pero sin el consumer group. Hasta que un admin la acepte, `get_skill` sigue devolviendo la v7
con `pending_revision: true`. Al aceptarse, comprobar que el adjunto tenga el mismo tamaño y `sha256` que el
archivo del repo.

Adjunto: [`../llm-service.asyncapi.yaml`](../llm-service.asyncapi.yaml) v5.0.1 del commit `53e2ae9`, 17.022 bytes
(finales de línea LF), `sha256 a7a38cfd4f2558cffc8ccddf2c32b5c61248c8ed3b7723b1db8804644c093358`.

Motivo: el grupo de Notificaciones (Tema 11), dueño del broker, publicó `contratos-kafka` v2
([copia local](../../../.skill-hub/contratos-kafka.md)). La v2 fija la regla "un dominio = un tópico" y le asigna
`llm.events` al dominio LLM. También exige `eventVersion` exactamente 1, keys por agregado y `producer` con
formato `tema-XX-service-name`.

Qué cambia en la v8:

- Todo el dominio LLM va por `llm.events`: el `ATTEMPT_CLOSED` de entrada y los `SCORE_*` y `MESSAGE_UNBLOCKED`
  de salida. Cada consumidor filtra por `eventType`.
- `eventVersion: 1` exacto.
- Keys: `attemptId` para intentos y scores, `messageId` para `MESSAGE_UNBLOCKED`.
- `producer` pasa a ser `tema-07-llm-service` y el consumer group, `tema-07-llm-service-group`.
- Los payloads no cambian. La skill aclara que los ejemplos de payload de `contratos-kafka` v2 §4.2 son
  ilustrativos.

**`description`:** Canonical payloads, keys and event types of llm-service Kafka events on llm.events, conforming to the notifications team's contratos-kafka v2.

**`when_to_use`:** Use when consuming llm-service scores or moderation events, or publishing ATTEMPT_CLOSED, over Kafka on llm.events: payloads, keys, eventVersion, filtering by eventType.

## Pendiente fuera de esta revisión

- Notificaciones tiene que crear `llm.events` y `llm.events.DLT` en `tpi-system-compose/event-bus/init-topics.sh`.
  Hoy no existen, y el broker tiene la auto-creación deshabilitada.
- Hay que confirmar con Notificaciones que practice-service publica `ATTEMPT_CLOSED` en `llm.events`. La v2 no
  incluye un dominio de práctica.
- Hay que pedirle a Notificaciones que la sección §4.2 de `contratos-kafka` remita a esta skill para los
  payloads.
- La guía de practice-service
  ([`building-the-practice-service-tutor-client-and-score-consumer.md`](building-the-practice-service-tutor-client-and-score-consumer.md))
  y los documentos de `docs/contracts/equipos/` todavía describen v3.
