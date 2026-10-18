# Contrato Backoffice ↔ llm-service (issue #92): arreglos HTTP y shapes de eventos

Se responde la issue #92 con cambios acotados y sin migración de base de datos.

## HTTP

- `GET /api/llm/admin/institutional-calibration/runs/{runId}` responde `404` con `error: not_found`
  cuando la corrida no existe o no es institucional (antes: `409` genérico).
- El OpenAPI declara `Idempotency-Key` en `POST /api/llm/admin/institutional-calibration/runs` y
  documenta `400` (header faltante) y `409` (sin perfil o sin candidato), además del `422` existente.
- `CalibrationRun.state` documenta `EXPIRED` y la semántica de `FAILED`: técnico cuando trae
  `failure_code` y "fuera de tolerancia" cuando no lo trae. No hay un estado separado "fuera de
  tolerancia".

## Eventos (AsyncAPI 9.9.0, aditivo)

Se agregan los shapes todavía `proposed` sin publicador: `CALIBRATION_RUN_FAILED` (key `course_id`;
`calibration_run_id`, `course_id`, `reason`, `failed_at`), `LLM_BUDGET_ALERT` (key `llm-budget`; `percentage`,
`threshold`, `remaining_usd`, `monthly_cap_usd`, `date`) y el payload entrante de `MODEL_CHANGED`
desde `administration.events` (`deployment_id`, `provider_key`, `model_id`, `activated_at`).

## Registro y documentación

- `tpi-integration.yml`: llm-service declara `backoffice.parameters.read` en `needs` y
  `llm.model-assignment.manage` en `offers`.
- SkillHub: `llm-service-http-contract` v9 (menciona `backoffice-service` y las rutas
  institucionales) y `llm-service-kafka-contract` v14.
- Se corrige el informe de Tema 12, que afirmaba que `X-Delegated-User` no se usa.

PAR-14 sigue fijo en 5/10 (documentado); la lectura desde Backoffice y la doble evidencia quedan
como decisiones abiertas. El alta de scopes en `tpi-system-compose` y la firma de `CONTRATOS.md`
son externas al repo.
