# Rúbrica asistida — armado simplificado de rúbrica, golden set y calibración (modos A y C, curso)

Fecha: 2026-10-30. Épica «#345 / G03 — Evaluador». Responsable: Lucas Quevedo Jaime.
Plan: `TPI/EVALUADOR/PLAN-RUBRICA-SIMPLIFICADA.md` (fuera del repo), fases 1 a 4. La fase 5 (ámbito
plataforma/admin) queda pendiente del OK de las migraciones de la sección 11.2/11.3 (P3).

## Decisión anterior

Para llegar a una rúbrica calibrada el docente recorría 7 pasos sueltos (pack con anclas a mano,
golden set, publicación de ambos, prompt detallado, borrador de calibración, corrida) y escribía las
anclas y los casos a mano (modo B, que no cambia).

## Regla vigente

Dos formas nuevas de llegar al mismo resultado (rúbrica publicada + golden set publicado + calibración
en cola), todo detrás de `llm.evaluation.detailed-prompt.enabled` (sigue en `false`) y solo para
personas docentes del curso con escritura (`requirePermittedUser` + `requireCourseMutation`; un token
de servicio no entra):

- **User prompt sin IA** (`POST /courses/{id}/rubric-authoring/prompt-previews`): la plantilla pública
  `user-prompt-template-v1.txt` lista las dimensiones (nombre, clave, peso) y pide niveles y casos. El
  docente lo acepta, edita o rechaza. El contrato de salida vive solo en los system prompts.
- **Modo C, IA externa** (`external-templates` y `external-validations`): instrucciones en español y
  una plantilla JSON reducida (sin ids, versiones, estados ni system prompt); la validación no guarda
  nada, toma nombre/peso/descripción del pedido y del JSON solo claves, niveles y casos, y devuelve los
  errores con ruta exacta (`golden_cases[2].reference_scores.claridad`). No gasta IA de la plataforma.
- **Modo A, asistido**: validación previa barata (`RUBRIC_PREFLIGHT`, tope de 400 tokens de salida,
  chequeo local sin tokens antes) y, solo con la última suficiente, vigente (30 min) y del mismo pedido
  (huella SHA-256 de prompt + dimensiones), la propuesta (`RUBRIC_BUNDLE_PROPOSAL`: una llamada de
  niveles y una por caso, rotando LOW/MEDIUM/HIGH, con notas coherentes con el nivel). Ambas son 202 +
  consulta y cada persona ve solo sus trabajos. Un trabajo activo por persona, curso y tipo (409
  `AUTHORING_JOB_ACTIVE`).
- **Bloqueo del modo A**: 3 validaciones previas insuficientes seguidas, con la última hace menos de 10
  minutos, bloquean preflights, propuestas y la confirmación con origen `AI_ASSISTED` hasta 10 minutos
  después de la última: 429 `EVALUATION_AUTHORING_BLOCKED` con `Retry-After`, `retry_after` y
  `blocked_until`. Una suficiente corta la racha. Sin tabla nueva: sale de los trabajos terminados.
  Solo cuentan las validaciones `COMPLETED`: una que termina `FAILED` (timeout o falla del proveedor) no
  suma ni corta la racha, porque no es culpa del docente.
- Chequear y encolar van juntos: la validación previa y la propuesta toman un `pg_advisory_xact_lock` por
  persona y curso, así pedidos en paralelo no superan el tope ni dejan dos trabajos activos.
- **Confirmación** (`POST .../confirmations`, `Idempotency-Key` obligatoria): síncrona y en una sola
  transacción. Revalida el bundle desde cero (mismo validador que el modo C) y crea en orden: pack en
  borrador, golden set **preparado para las claves del pack**, sus casos, publicación del golden set,
  aprobación del user prompt como prompt detallado (`GENERATED` si quedó igual a la plantilla,
  `EDITED` si no; `generator_version = user-prompt-template-v1`), publicación del pack, borrador de
  calibración y corrida. Si cualquier paso falla no queda nada. La misma clave devuelve lo ya creado
  (lectura por `calibration_runs (course_id, idempotency_key)`). Pedidos simultáneos con la misma clave se
  serializan con un `pg_advisory_xact_lock` por curso y clave; una clave que ya usó otra corrida de
  calibración del curso (cuyo borrador no viene de una confirmación) responde 409
  `LLM_IDEMPOTENCY_KEY_REUSED`. Exige además `llm.rubric.write` y
  `llm.golden-set.write` (la anotación es `llm.calibration.write`), con la misma regla de roles que
  esas rutas tienen en develop, GESTOR incluido (Users, V197).
- Textos de la persona o de la IA se anonimizan (`TranscriptSanitizer`) y se neutralizan
  (`UntrustedText`) antes de guardarse, porque después entran a los prompts del evaluador.
- La rúbrica 1..N calibrada **no se usa** para evaluar intentos reales mientras
  `llm.evaluation.modular-rubrics.enabled` siga apagado (Tema 05 todavía no acepta `dimensions` libre).

## Cambios fuera de los archivos nuevos (y por qué)

- `CalibrationDraftRepository.transition`: `updated_at`/`consumed_at` pasan de `now()` a
  `greatest(now(), created_at)`. `created_at` se escribe con el reloj de Java y `now()` es el inicio de
  la transacción: crear y consumir el borrador en la misma transacción (la confirmación) dejaba
  `updated_at < created_at` y el dominio lo rechazaba. En los flujos existentes el resultado es el mismo.
- `CourseGoldenSetRepository.prepareDraft` y `CourseGoldenSetService.createPreparedDraft`: sin las
  claves del pack, un golden set cuyas claves fueran un subconjunto de las 5 institucionales se
  rechazaba al cargar los casos. Escribe columnas que ya existen; sin DDL.
- `EvaluatorAuthoringModelPort.ask(..., maxOutputTokens)`: el tope por llamada ya existía en
  `ResolvedModelInvocation`; el adaptador lo pasa. Sin cambios en los proveedores.
- `RubricDimensionSpec`: la forma de la clave y los largos máximos pasan a visibilidad de paquete para
  reusarlos en `DimensionDraft`.
- Proveedor fake: reconoce las tres tareas nuevas (y `FAKE_INSUFICIENTE` para probar el bloqueo).
- `CourseGoldenSetMaintenancePort.prepareDraft`: el servicio llega al repositorio por el puerto que ya usaba,
  sin sumar deuda aplicación→adaptador (`ArchitectureTest`).
- `GatewayEconomicUpgradeIT`: suma `V198` a las versiones esperadas, como cada migración anterior.

## Contratos y base

- **Migración `V198__evaluator_authoring_jobs_rubric_kinds.sql`** (aprobada, sección 11.1 del plan):
  amplía el `CHECK` de `kind` con `RUBRIC_PREFLIGHT` y `RUBRIC_BUNDLE_PROPOSAL`. Las filas toman
  `organization_id` del trigger de `V196` (dueño del curso); no hace falta DDL de organización.
- **OpenAPI** (aprobado para curso): 9 operaciones bajo `/courses/{courseId}/rubric-authoring/`, solo
  `gatewayUser`; códigos nuevos `RUBRIC_BUNDLE_INVALID`, `RUBRIC_BUNDLE_SCHEMA_UNSUPPORTED`,
  `EVALUATION_AUTHORING_BLOCKED`, `AUTHORING_JOB_ACTIVE`, `AUTHORING_PREFLIGHT_REQUIRED` y
  `AUTHORING_CALIBRATION_UNAVAILABLE`. AsyncAPI sin cambios.
- Configuración nueva `llm.evaluation.rubric-authoring.*` (intentos, minutos, largos mínimos, vigencia,
  casos por defecto, tope del JSON pegado y tokens de la validación previa).
- Sin permisos nuevos: las rutas se agregaron a `authz/develop-route-roles.tsv` con los códigos y
  roles existentes.

## Evidencia

- Unitarios focalizados: validador del bundle, user prompt, modo C, confirmación, bloqueo, servicio
  del modo A, tareas, controllers, handler del 429, adaptador del modelo y fake (107 + 8, en verde).
- Integración contra Postgres real: `RubricAuthoringConfirmationIT` (camino feliz, idempotencia,
  rollback total con 409 si no se puede calibrar, 422, 403) y `RubricAssistIT` (validación previa →
  propuesta → confirmación con el fake, 409 por trabajo activo y por validación ajena, bloqueo con 429 y
  `Retry-After`, desbloqueo a los 10 minutos, 422 local sin encolar, 404 ajeno, 403 de otro curso).
- Gate completo (`clean compile` + `verify` + `jacoco:report` sobre `origin/develop` `2016a5331`, 0 commits
  detrás, 47 min): 11.307 tests, 0 fallas, 0 errores, 48 omitidos; Checkstyle 0 violaciones, PMD sin
  fallas y JaCoCo «All coverage checks have been met» (app: 95,95 % líneas, 85,89 % ramas; clases nuevas:
  99,87 % líneas).

## Pendiente

- Fase 5 (admin/plataforma, rúbricas 1..N de plataforma): necesita el OK de las migraciones 11.2/11.3.
- Verificación E2E con el servicio levantado (`compose.yaml`) y con cuentas reales por el gateway
  (`tpi-verify-integration`).
- Frontend (repo aparte).
