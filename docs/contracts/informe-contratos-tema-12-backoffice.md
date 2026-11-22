# Tema 12 — Backoffice ↔ LLM

Todo HTTP pasa por API Gateway. Errores: RFC 7807.

## Headers

| Origen | Headers enviados | Headers inyectados por Gateway / bus |
|---|---|---|
| Backoffice → LLM | `Authorization: Bearer <JWT>`; `X-Request-Id` cuando la operación lo declara; `traceparent` opcional; `Idempotency-Key: <UUID>` en cada escritura que lo declara. | Principal humano: `X-Principal-Type`, `X-User-Id`, `X-User-Roles`. M2M: `X-Principal-Type`, `X-Service-Id`, `X-Service-Scopes`. |
| Kafka | — | `traceparent` y `X-Request-Id` obligatorios; envelope v1. |

`X-Delegated-User` es la identidad delegada del ADMIN: el API Gateway no lo agrega, lo manda el
servicio confiable (`backoffice-service`) con el UUID del administrador que originó la acción.
`llm-service` lo acepta solo en las rutas que exigen ADMIN explícito, junto con el `X-Service-Id`
confiable y el scope del grupo.

## Contratos

| Contrato | Para qué sirve |
|---|---|
| HTTP `/api/llm/admin/**` | Administrar adaptadores, proveedores, credenciales, modelos y asignaciones. |
| HTTP `/api/llm/admin/rubric-templates/**` y `/api/llm/courses/{courseId}/rubrics/**` | Crear, versionar, publicar y consultar rúbricas institucionales y por cohorte. |
| HTTP `/api/llm/courses/{courseId}/golden-sets/**` | Gestionar Golden Sets, casos, importaciones y evidencia para calibrar. |
| HTTP `/api/llm/courses/{courseId}/calibrations/**` | Crear corridas, consultar estado, previsualizar y activar una calibración. |
| HTTP de auditoría, skills, rubric packs y shadow runs | Operar y auditar configuración pedagógica y de modelos. |
| Kafka `administration.events` → `MODEL_CHANGED` | Declarado para notificar cambios de modelo al LLM. **Payload entrante definido (v9.9.0); sin consumidor implementado.** |
| Kafka `llm.events` → `CALIBRATION_APPROVED`, `CALIBRATION_OUT_OF_TOLERANCE`, `CALIBRATION_RUN_FAILED`, `LLM_BUDGET_ALERT`, `JAILBREAK_INCIDENT_DETECTED` | `CALIBRATION_APPROVED`/`CALIBRATION_OUT_OF_TOLERANCE` están **implementados** (v9.9.0): `calibration_run_id`, `course_id`, `deviation_metric`, `dimension_deviations`, `occurred_at`. `CALIBRATION_RUN_FAILED` también está **implementado** (`calibration_run_id`, `course_id`, `reason` con el código estable de la falla, `failed_at`). `LLM_BUDGET_ALERT` queda **propuesto** con payload definido (v9.9.0). `JAILBREAK_INCIDENT_DETECTED` sigue **propuesto**. |

La API ejecutable exige principal humano (`ADMIN` o docente autorizado según recurso); no un M2M de `backoffice-service`.

## Información faltante para la issue #92

| Punto a cerrar | Información o decisión necesaria |
|---|---|
| Identidad y autorización | No hay identidad delegada. Resta alinear autorización humana o M2M por ruta. |
| Servicio confiable | Alinear `llm.generator.trusted-service` y `llm.institutional-calibration.trusted-service`: código configura `admin-service`, Backoffice integra como `backoffice-service`. |
| Corridas institucionales | Tipar lista y detalle: contenedor, `id`, `state`, métricas, `dimension_errors`, fechas, `failure_code` y `expiration_reason`. Confirmar `Idempotency-Key` del POST. |
| Estado y resultado | Distinguir `FAILED` técnico (con `failure_code`) de fuera de tolerancia; enumerar `result` y definir si existe `CALIBRATION_RUN_FAILED`. |
| Activación de modelo | Confirmar si basta corrida institucional aprobada o se requiere evidencia/calibración de curso. |
| Modelo activo y deriva | Definir endpoint y schema del evaluador activo. La deriva no está expuesta ni implementada. |
| PAR-14 | Código actual: `mae_final <= 5`, desvío de la nota final por caso `<= 10` y error por dimensión `<= 20`, todos en `llm.calibration.verdict.*`. Son fijos para todas las organizaciones y llm-service ya no los lee de Backoffice. |
| Eventos Kafka | Cerrar schemas, tópico, key y estado de `MODEL_CHANGED`, `CALIBRATION_*` y `LLM_BUDGET_ALERT`. |
| OpenAPI de modelos | Tipar credenciales, deployments y modelos evaluadores; alinear `Idempotency-Key` y `404 not_found`. |
| Registro y Skill Hub | Ofrecer `llm.model-assignment.manage` y publicar Skill Hub alineado. |

## Fuentes

- `docs/contracts/llm-service.openapi.yaml`
- `docs/contracts/llm-service.asyncapi.yaml`
- `docs/contracts/equipos/tema-12-backoffice-admin.md`
