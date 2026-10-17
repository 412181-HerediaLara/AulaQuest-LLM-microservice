# Tema 02 — Cursos y Matrícula ↔ LLM

Todo HTTP pasa por API Gateway. Errores: RFC 7807.

## Headers

| Origen | Headers enviados | Headers inyectados por Gateway / bus |
|---|---|---|
| Cursos ↔ LLM (HTTP M2M) | `Authorization: Bearer <token client_credentials>`; `X-Request-Id`; `traceparent` si existe. | `X-Principal-Type: service`, `X-Service-Id`, `X-Service-Scopes`. |
| Kafka | — | `traceparent` y `X-Request-Id` obligatorios; envelope v1. |

## Contratos

| Contrato | Para qué sirve |
|---|---|
| HTTP `GET /api/course/course-cohorts/{courseCohortId}/membership?user_id={userId}` | Autorizar que un docente lea o modifique recursos LLM. Devuelve rol, estado y `can_read`/`can_write`; M2M con `aud=course-service` y `course.enrollment.read`. |
| Kafka `courses.events` → `COURSE_MATERIAL_UPLOADED`, `COURSE_MATERIAL_UPDATED`, `COURSE_MATERIAL_REMOVED` | Avisar que material debe incorporarse, actualizarse o retirarse del RAG. Key: `courseCohortId`. |
| HTTP de descarga bajo `/api/courses/**` | Descargar por Gateway y token M2M el archivo para indexarlo en RAG. |
| Kafka `llm.events` → `MATERIAL_INDEXING_FAILED` | Informar falla permanente de ingesta para que Cursos avise al docente. Key: `material_id`. |
| HTTP `GET /api/llm/courses/{courseId}/calibration-status` y `GET /api/llm/courses/{courseId}/challenges/{challengeId}/calibration-status` | Consultar existencia y estado de calibración sin transferir catálogo ni decisiones de publicación a LLM. |

`COURSE_ARCHIVED` / `COURSE_COHORT_ARCHIVED` permanece propuesto: no hay listener efectivo ni nombre/payload unificado.

## Fuentes

- `docs/contracts/llm-service.openapi.yaml`
- `docs/contracts/llm-service.asyncapi.yaml`
- `docs/contracts/equipos/tema-02-cursos-y-matricula.md`
