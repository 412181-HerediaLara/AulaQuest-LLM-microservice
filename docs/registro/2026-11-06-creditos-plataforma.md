# Créditos de IA de la organización del llamador (ADMIN)

Fecha: 2026-11-06. Issue #348 (Backoffice, Tema 12). Rama `feature/resumen-creditos-plataforma`.
Contrato: OpenAPI 4.75.0 (aditivo; era 4.54.0 antes de sincronizar con develop). Sin migraciones ni dependencias.

## Decisión anterior

- El resumen de créditos solo existía por cohorte (`GET /courses/{id}/ai-consumption/credits`).
- `GET /admin/consumption/credits` es el saldo de una cuenta (cohorte y alumno), no un total.

## Regla vigente

- `GET /admin/consumption/credits/platform`, solo ADMIN (`llm.consumption.read`), auditado y fail-closed
  (`PLATFORM_AI_CREDITS_VIEWED`).
- Misma forma que el resumen de una cohorte, con `course_cohort_id: null`, y las mismas consultas
  canónicas: `CourseCreditSql` arma ambos totales con las mismas reglas, cambiando solo el alcance.
- `financial`: saldo actual de todas las cuentas de alumno de todas las cohortes de la organización del llamador, incluidas las de cohortes cerradas o
  archivadas, porque llm-service no conoce el estado del curso.
- `physical`: toda la actividad de la organización del llamador en el período, también la que no es de ninguna cohorte (moderación por
  lotes, evaluación en sombra, benchmark del RAG, pruebas de modelo del ADMIN), que no descuenta de
  ninguna cuenta.

## Evidencia

`CreditConsumptionControllerIT` (suma de otra cohorte y de actividad sin cohorte, 403 a docente y
alumno, 422, 503 sin auditoría), `CreditRequestParametersTest`, `PlatformCreditQueryTest` y
`CreditOpenApiContractTest` con el ejemplo `admin-platform-summary.json`.

- `physical_without_cohort` identifica la actividad sin cohorte; `physical.totals` menos ese valor es comparable con `financial`. La auditoría registra `from`, `to` y `granularity`.
