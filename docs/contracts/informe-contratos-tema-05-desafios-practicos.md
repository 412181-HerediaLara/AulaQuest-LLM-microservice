# Tema 05 — Desafíos Prácticos ↔ LLM

Todo HTTP pasa por API Gateway. Errores: RFC 7807.

## Headers

| Origen | Headers enviados | Headers inyectados por Gateway / bus |
|---|---|---|
| Desafíos Prácticos → LLM | `Authorization: Bearer <token>`; `Idempotency-Key: <UUID>` para `POST /tutor/interactions`; `X-Request-Id`; `traceparent` si existe. | `X-Principal-Type: service`, `X-Service-Id`, `X-Service-Scopes`. |
| Kafka | — | `traceparent` y `X-Request-Id` obligatorios; envelope v1. |

El alumno viaja en `learner_id`, no en un header.

## Contratos

| Contrato | Para qué sirve |
|---|---|
| HTTP `POST /api/llm/tutor/interactions` | Chat tutor síncrono. Requiere M2M, `llm.tutor.interact` e `Idempotency-Key`; recibe intento, desafío, cohorte, alumno, mensaje y riesgo. |
| Kafka `llm.events` → `ATTEMPT_CLOSED` | Enviar cierre de intento para evaluación asíncrona. Key: `attemptId`; aporta intento, cohorte, alumno y transcripción. |
| Kafka `llm.events` ← `SCORE_CALCULATED`, `SCORE_DEFERRED`, `SCORE_DEFERRED_RETRY_EXHAUSTED` | Devolver resultado o diferimiento; Tema 05 gestiona envío posterior a XP. |
| HTTP `GET /api/llm/attempts/{attemptId}/evaluation` | Consultar evaluación calculada de un intento. |
| HTTP `GET /api/challenge/course-cohorts/{courseCohortId}/challenges` | Consultar catálogo con M2M `aud=challenge-service` y `challenge.catalog.read`; se usa en selección/listado de calibración. |

LLM no asigna XP ni se integra directamente con el motor de XP.

## Fuentes

- `docs/contracts/llm-service.openapi.yaml`
- `docs/contracts/llm-service.asyncapi.yaml`
- `docs/contracts/equipos/llm-service-contrato-para-desafios-practicos.md`
