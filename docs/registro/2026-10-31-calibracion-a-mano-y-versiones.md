# Calibración simple — rúbrica a mano, versión siguiente y casos de prueba nuevos

Fecha: 2026-10-31. Épica «#345 / G03 — Evaluador». Responsable: Lucas Quevedo Jaime.
Rama: `feature/calibracion-manual-y-versiones` (desde `develop`, después del merge de PR #367).
Pedido: lo que le falta al backend para el front simple de calibración (pestaña IA del curso → Calibración),
que deja «Armar a mano», «Cambiar esta rúbrica» y «Casos de prueba nuevos» detrás de «Todavía no disponible».

## Decisión anterior

- `POST rubric-authoring/confirmations` solo aceptaba `origin` `AI_ASSISTED` o `EXTERNAL_AI`, exigía
  `user_prompt` y siempre creaba una familia nueva (versión 1).
- Un nombre de rúbrica o de golden set repetido chocaba en la base y salía como 422 `CONFLICT` genérico.
- Un golden set preparado para un pack solo se obtenía clonando otro publicado (`derive-golden-set`).

## Regla vigente

Todo sigue detrás de `llm.evaluation.detailed-prompt.enabled`, solo para docentes del curso con escritura y
`llm.rubric.write` + `llm.golden-set.write`.

- **A mano (`origin: MANUAL`)** en `confirmations`: mismo bundle, misma validación por ruta, misma transacción
  y misma corrida. No pasa por la validación previa ni por el bloqueo de 3 intentos (nunca 429) y no usa IA de
  autoría. `user_prompt` es optativo: sin él no se aprueba prompt detallado y la calibración corre con el
  `user_prompt` del pack, que en estos packs está vacío. Los casos quedan con `metadata.origin = MANUAL`.
- **Versión siguiente (`base_rubric_version_id`)**, en los tres orígenes: guarda la rúbrica como versión
  siguiente de esa familia (`createNext` + `update` del borrador; `based_on_version_id` = la base), con el
  nombre actual de la familia, aunque haya cambiado después de publicar la base. Si viene `rubric_name` distinto,
  422. No hereda el prompt detallado de la base, porque se aprobó para los criterios de esa versión. Base de otro curso o inexistente: 404; no
  publicada: 409 `LLM_VERSION_SOURCE_NOT_PUBLISHED`. **No** hay regla de "tenés que cambiar algo" (decisión de
  Lucas). Su golden set se llama «rúbrica · vN» (recortado a 160) porque los nombres de golden set son únicos
  por curso desde V2.
- **Rúbrica nueva repetida** (sin base), validado antes de insertar:
  - 409 `LLM_RUBRIC_NAME_TAKEN` si otra rúbrica activa del curso tiene ese nombre.
  - Solo con `origin: MANUAL`, 409 `LLM_RUBRIC_DUPLICATE_CONTENT` si los criterios (nombre, descripción y peso, sin
    claves ni orden, sin mayúsculas ni espacios de más) y los niveles (conducta, nota y ejemplo) son iguales a los de
    una versión guardada (no borrador) del curso. Con IA no aplica, para no rechazar pedidos que ya eran válidos. Los
    casos no se comparan: casos distintos para la misma rúbrica van por el endpoint nuevo. `params` trae `family_id`,
    `rubric_version_id`, `name`, `version`.
  - La huella se calcula al vuelo sobre `GET rubric-packs`; sin columna nueva.
- **Choque en la base**: el índice `rubric_families_course_name_active_unique` y
  `golden_set_families_course_name_unique` se traducen en el repositorio JDBC (`UniqueNameInsert`) a 409
  `LLM_RUBRIC_NAME_TAKEN` / `LLM_GOLDEN_SET_NAME_TAKEN`. Alcanza también a `POST rubric-packs` y
  `POST golden-sets` con nombre repetido, que pasan de 422 `CONFLICT` a 409 (aprobado por Lucas).
- **Casos de prueba nuevos** (`POST /courses/{courseId}/rubric-packs/{versionId}/golden-set-confirmations`,
  `Idempotency-Key` obligatoria): `{origin: MANUAL, name, golden_cases[3..5]}`. Pack publicado del curso; los
  casos se validan con las reglas del bundle contra las claves del pack (422 `RUBRIC_BUNDLE_INVALID` con un
  error por ruta). Crea el golden set preparado para el pack, lo publica y lanza la calibración en una
  transacción. La misma clave para el mismo pack devuelve lo ya creado; con otro pack, otra corrida o una
  clave de `confirmations`, 409 `LLM_IDEMPOTENCY_KEY_REUSED`. El borrador de calibración lleva
  `operation: golden-set` en `baseline` para distinguirlo, sin DDL. Con IA (`AI_ASSISTED`/`EXTERNAL_AI`) responde 422: queda para una segunda etapa.
- **Plantillas (P2b)**: `GET /rubric-templates` ya sirve sin cambios. Cada dimensión trae `key` (enum en
  mayúsculas), `label`, `criterion`, `weight` y `anchors`; el front mapea `key` en minúsculas → `key`,
  `label` → `name`, `criterion` → `description`.

## Contratos y base

- OpenAPI 4.44.0 (develop ya usó hasta la 4.43.0). Aditivo: `MANUAL` en `origin` (también en `provenance`),
  `base_rubric_version_id` opcional, `rubric_name` y `user_prompt` pasan a condicionales, 404 en `confirmations`,
  endpoint y esquemas `GoldenSetConfirmationInput` / `GoldenSetConfirmation`, y los tres códigos nuevos en el catálogo.
- **No aditivo:** `POST rubric-packs` y `POST golden-sets` con nombre repetido pasan de 422 `CONFLICT` a 409. Hay que
  avisarlo a quienes consumen esas rutas.
- Sin migraciones ni DDL. AsyncAPI sin cambios; `ATTEMPT_CLOSED` no se toca.

## Pendiente

- P3 con IA (propuesta asíncrona de casos y plantilla para otra IA) y P4 a P8 del pedido, solo si Lucas lo pide.
- Renombrar un borrador (`PUT rubric-packs/{id}`) con un nombre tomado sigue saliendo por el handler genérico.

## Evidencia

- Tests unitarios: `RubricBundleConfirmationServiceTest`, `GoldenSetConfirmationServiceTest`,
  `CourseGoldenSetConfirmationControllerTest`, `CourseRubricAuthoringControllerTest`, `UniqueNameInsertTest`;
  contrato: `OpenApiContractTest`, `OpenApiSecurityConsistencyTest`, `LlmErrorCodeContractTest`,
  `PersonRoutePermissionsTest`.
- IT contra Postgres: `CalibrationManualAndVersionsIT` (a mano sin prompt, nombre y contenido repetidos, versión
  siguiente sin cambios y sin heredar prompt, familia renombrada, índice del nombre en `POST rubric-packs`, reintento e
  idempotencia entre endpoints, clave mal formada, casos nuevos con 201/409/422/404, y calibración sin prompt medida
  hasta el final).
- Gate (`git diff --check`, `./mvnw clean compile`, `./mvnw verify`, `./mvnw jacoco:report`): resultado en el PR #380.
