# Adenda de contrato: modos por función y caída a la organización (borrador)

- **Estado:** Borrador (propuesto 2026-11-09). Plan `plan-modos-funciones-ia`; decisión en `docs/00-gobierno-y-evolucion/adr/ADR-032-modo-por-funcion-y-caida-a-la-organizacion.md`.
- **Base:** `docs/contracts/llm-service.openapi.yaml` (OpenAPI 4.64.0 al 2026-11-09).
- **Versión OpenAPI:** se fija al mergear cada PR de backend. Esta adenda no fija número.
- **Alcance:** solo agregados. Nada de lo existente cambia de nombre ni de forma.
- **Uso:** el front y los demás servicios trabajan contra esta adenda hasta que cada PR pase su parte a `llm-service.openapi.yaml`.

Convenciones:
- JSON en snake_case.
- Los campos marcados "(propuesto)" no están definidos en el plan: se derivaron de lo que el plan dice que la respuesta muestra o de la columna que lo sostiene. Se confirman en la implementación.
- Los campos sin marca son los que el plan define.
- Ningún `DELETE` borra filas. Desactiva o cancela y deja rastro (quién, cuándo y por qué).
- Organización: todos los endpoints admin operan sobre la organización del request. Cómo se identifica en el request: A precisar en la implementación.

## 1. Endpoints admin

Permiso general: `llm.catalog.*` (ADMIN ya lo tiene, tpi-users V202). El permiso exacto de lectura: A precisar (propuesto `llm.catalog.read`).

### 1.1 GET /function-policies

Lista la política de cada función de la organización.

Respuesta: `items`, lista de objetos con los campos de abajo.

| Campo | Tipo | Obligatorio | Descripción |
|---|---|---|---|
| function | string | sí | Función (`ModelFunction`). Valores: A precisar en la implementación (propuesto: los del enum actual) |
| mode | string | sí (propuesto) | ORGANIZATION, TEACHER_KEY_ONLY u OFF. Nulo solo en AGENT, que hereda del TUTOR |
| fallback_to_organization | boolean | sí (propuesto) | Si la key de la organización sirve de respaldo. En la columna se llama `fallback_to_org` (M2) |
| fallback_cap_usd | number | no (propuesto) | Tope de respaldo por curso y período. Nulo sin tope |
| fallback_cap_period | string | no (propuesto) | MONTH, WEEK o COURSE |
| ai_hold_hours | integer | sí (propuesto) | Horas de retención de trabajos sin key ni fallback. Plan: 72 por defecto |
| pending_mode | string | no (propuesto) | Modo programado, si hay cambio pendiente |
| pending_effective_at | string (date-time) | no (propuesto) | Fecha efectiva del cambio pendiente |
| pending_requested_by | string | no (propuesto) | Quién programó el cambio |
| pending_requested_at | string (date-time) | no (propuesto) | Cuándo se programó |
| pending_fallback_to_organization | boolean | no | Desde 4.132.0: respaldo que rige con el cambio programado. Nulo: mantiene el vigente |
| pending_fallback_cap_usd | number | no | Desde 4.132.0: tope del respaldo programado |
| pending_fallback_cap_period | string | no | Desde 4.132.0: MONTH, WEEK o COURSE |
| version | integer | sí (propuesto) | Versión de la política |
| updated_by | string | no (propuesto) | Último que cambió la política |
| updated_at | string (date-time) | sí (propuesto) | Última modificación |

### 1.2 PUT /function-policies/{function}

Cambia el modo y el fallback de una función. El cambio a ORGANIZATION es inmediato. El cambio a TEACHER_KEY_ONLY u OFF tiene fecha efectiva y aviso. Desde 4.132.0 el respaldo y su tope de un cambio con fecha futura se programan junto con el modo y rigen en esa misma fecha; la retención (`ai_hold_hours`) se guarda en el acto.

Cuerpo:

| Campo | Tipo | Obligatorio | Descripción |
|---|---|---|---|
| mode | string | sí | ORGANIZATION, TEACHER_KEY_ONLY u OFF |
| effective_at | string (date-time) | no | Fecha efectiva. Ahora o programada. Si se omite: +7 días para TEACHER_KEY_ONLY y OFF (decisión 7). Para ORGANIZATION se ignora: el cambio es inmediato |
| fallback_to_organization | boolean | sí | Sí o no al respaldo con la key de la organización |
| fallback_cap_usd | number | no | Tope opcional de USD por curso y período |
| fallback_cap_period | string | no | MONTH, WEEK o COURSE |
| ai_hold_hours | integer | no | Horas de retención. Por defecto 72 (configurable) |
| acknowledge_dependents | boolean | no | Confirma las funciones que dependen de esta (diálogo de dependencias del MODERATOR). Si es obligatorio en ese caso: A precisar |
| reason | string | sí | Motivo del cambio, guardado en el historial |

Respuesta: la política resultante, con los mismos campos que 1.1 (propuesto).

Errores: `LLM_FUNCTION_POLICY_INVALID` (422), `LLM_FUNCTION_POLICY_DEPENDENTS_UNACKNOWLEDGED` (422).

### 1.3 GET /function-policies/{function}/impact?mode=

Muestra el impacto de cambiar la función a `mode` antes de guardar. Lo usa el diálogo de impacto.

Parámetro de consulta: `mode` (string, obligatorio): ORGANIZATION, TEACHER_KEY_ONLY u OFF.

Respuesta (propuesto, derivada del plan: "el admin ve el impacto antes de guardar" y "el diálogo de impacto tiene que mostrar cuántos"):

| Campo | Tipo | Obligatorio | Descripción |
|---|---|---|---|
| function | string | sí | Función consultada |
| mode | string | sí | Modo simulado |
| courses_affected | integer | sí (propuesto) | Cursos cuya función cambia de comportamiento |
| courses_without_tutor | integer | no (propuesto) | Cursos que quedarían sin tutor o agente por la dependencia del MODERATOR |
| dependent_functions | array | no (propuesto) | Funciones que dependen de esta, con su cantidad de cursos |
| teacher_keys_affected | integer | no (propuesto) | Activaciones de docentes que quedarían desactivadas o sin uso |

### 1.4 DELETE /function-policies/{function}/pending

Cancela el cambio programado. No borra la fila de política: limpia los campos `pending_*` y anota el cambio en el historial con acción CANCELLED.

Respuesta: la política resultante, con `pending_*` vacíos (propuesto).

Errores: no definidos en el plan (si no hay cambio pendiente): A precisar.

### 1.5 GET /function-policies/{function}/history

Historial solo de inserción de la política.

Respuesta: `items`, lista de cambios (propuesto):

| Campo | Tipo | Obligatorio | Descripción |
|---|---|---|---|
| action | string | sí | Acción registrada. CANCELLED está en el plan; los demás valores: A precisar (propuesto: CHANGED, SCHEDULED, APPLIED) |
| mode | string | sí | Modo del registro |
| effective_at | string (date-time) | no | Fecha efectiva |
| fallback_to_organization | boolean | sí | Respaldo en ese registro |
| fallback_cap_usd | number | no | Tope en ese registro |
| fallback_cap_period | string | no | Período del tope |
| ai_hold_hours | integer | sí | Horas de retención en ese registro |
| reason | string | sí | Motivo |
| changed_by | string | sí | Quién hizo el cambio |
| changed_at | string (date-time) | sí | Cuándo se registró |

### 1.6 POST /admin/courses/{id}/personal-keys/{function}/deactivate

Baja lógica de la activación de un docente en un curso, hecha por el ADMIN. Avisa al dueño. Existe porque el ADMIN no tiene `llm.personal-key.write` (matriz v222 de tpi-users).

Permiso: `llm.catalog.write`.

Cuerpo:

| Campo | Tipo | Obligatorio | Descripción |
|---|---|---|---|
| reason | string | sí | Motivo de la desactivación, guardado en `deactivation_reason` |

Respuesta: la activación (propuesto): `course_id`, `function`, `enabled` (false), `deactivated_at`, `deactivated_by`, `deactivation_reason`.

Errores: los de autorización que apliquen: A precisar.

### 1.7 GET /function-policies/fallback-usage (fase 5)

Informe de uso del fallback. El plan no define sus campos. Propuesta mínima, derivada de `ai_call_log.routing_reason` (ORG_FALLBACK) y de `llm.course_fallback_spend`:

Parámetros de consulta: A precisar (propuesto: `function`, `from`, `to`).

Respuesta (propuesto): `items`, con:

| Campo | Tipo | Obligatorio | Descripción |
|---|---|---|---|
| function | string | sí | Función |
| course_id | string | sí | Curso |
| period | string | sí | Período del tope |
| calls_fallback | integer | sí (propuesto) | Llamadas con routing_reason ORG_FALLBACK |
| spent_usd | number | sí (propuesto) | Gasto de respaldo en el período |
| cap_usd | number | no (propuesto) | Tope configurado |

### 1.8 Excepciones por curso

La política de la organización es la regla por defecto. Una excepción activa reemplaza la política completa de esa función en un curso: modo, respaldo, tope y período, y horas de espera. No hay herencia campo por campo. El ADMIN crea, cambia y quita excepciones con `llm.catalog.read` / `llm.catalog.write` (o el rol ADMIN heredado); el docente no las administra desde el curso en esta fase.

AGENT no tiene modo propio: hereda el TUTOR efectivo del curso (la excepción si existe, si no la política de la organización). TUTOR y AGENT dependen del MODERATOR efectivo del mismo curso.

Quitar una excepción es un cambio de modo a la política de la organización. Requiere motivo y sigue las reglas de vigencia y aviso de un PUT. Si el resultado es TEACHER_KEY_ONLY u OFF viniendo de ORGANIZATION, exige fecha efectiva y aviso. La baja es lógica: la excepción queda inactiva, sin borrar su fila. Un cambio de la política de la organización no afecta a los cursos que tengan una excepción activa para esa función, sea inmediato o programado; esos cursos quedan fuera del impacto y de los avisos.

Todos los endpoints respetan el alcance de `organizations.organizationFilter()`. La organización del curso se obtiene de `llm.course_organizations`; si no tiene fila, se considera de la organización por defecto, igual que en V218 y `EventOutboxRepository.ORGANIZATION_OF_COURSE_SQL`. Si la organización resultante no coincide con la del request, responde 404 `LLM_COURSE_COHORT_NOT_FOUND`. tpi-llm no consulta tpi-courses para comprobar existencia: un curso aceptado por esta regla se trata como válido. GET y DELETE de una excepción devuelven el mismo 404 si no hay una excepción activa; history conserva el historial tras la baja y devuelve 404 solo si no existe fila ni historial.

#### 1.8.1 GET /function-policies/{function}/courses

Lista las excepciones activas de la función.

Respuesta: `items`.

| Campo | Tipo | Obligatorio | Descripción |
|---|---|---|---|
| course_id | string (uuid) | sí | Curso de la excepción |
| course_name | string | no (propuesto) | Nombre si tpi-llm lo tiene; si no, lo resuelve el front |
| function | string | sí | Función |
| mode | string | sí | Modo de la excepción |
| fallback_to_organization | boolean | sí | Si la key de la organización sirve de respaldo |
| fallback_cap_usd | number | no | Tope del respaldo |
| fallback_cap_period | string | no | MONTH, WEEK o COURSE |
| ai_hold_hours | integer | sí | Horas de retención |
| pending_mode | string | no | Modo programado |
| pending_effective_at | string (date-time) | no | Vigencia programada |
| pending_fallback_to_organization | boolean | no | Desde 4.132.0: respaldo programado; nulo en una baja o si mantiene el vigente |
| pending_fallback_cap_usd | number | no | Desde 4.132.0: tope del respaldo programado |
| pending_fallback_cap_period | string | no | Desde 4.132.0: período del tope programado |
| pending_removal | boolean | sí | `true` si hay un DELETE con fecha futura pendiente |
| version | integer | sí | Versión de la excepción |
| updated_by | string | no | Último que cambió la excepción |
| updated_at | string (date-time) | sí | Última modificación |

#### 1.8.2 GET /function-policies/{function}/courses/{courseId}

Devuelve la excepción del curso. Respuesta: los campos de una política de 1.1, más `course_id`, `course_name` (propuesto y opcional) y `pending_removal`. 404 `LLM_COURSE_COHORT_NOT_FOUND` si la organización del curso no coincide con la del request o no tiene excepción activa.

#### 1.8.3 PUT /function-policies/{function}/courses/{courseId}

Crea o cambia la excepción completa. Cuerpo: los mismos campos y reglas de 1.2, incluida `reason`, `effective_at` opcional y `version` para concurrencia. Un PUT sobre una excepción con baja pendiente cancela esa baja (propuesto). Respuesta: política resultante con los mismos campos de 1.8.2.

Errores: `CONFLICT` (409) por conflicto de versión; `LLM_FUNCTION_POLICY_FALLBACK_WITHOUT_MODEL` (422), evaluado por el resolver con el modelo del curso si lo tiene; `LLM_FUNCTION_POLICY_MODE_UNSUPPORTED` (422), si TEACHER_KEY_ONLY no está admitido por una función sin `PersonalKeyUse`; `LLM_FUNCTION_POLICY_DEPENDENTS_UNACKNOWLEDGED` (422) para MODERATOR cuando no se confirma el impacto sobre TUTOR o AGENT de ese curso; organización del curso distinta a la del request (`LLM_COURSE_COHORT_NOT_FOUND`, 404).

#### 1.8.4 GET /function-policies/{function}/courses/{courseId}/impact?mode=

Calcula el impacto de un modo en ese curso. Parámetro `mode` obligatorio: ORGANIZATION, TEACHER_KEY_ONLY u OFF. Respuesta: campos de impacto de 1.3, limitados al curso, incluidos activaciones con key afectadas y si el curso se queda sin TUTOR o AGENT por el MODERATOR (campos propuestos). Organización del curso distinta a la del request: `LLM_COURSE_COHORT_NOT_FOUND` (404).

#### 1.8.5 DELETE /function-policies/{function}/courses/{courseId}

Quita la excepción y vuelve a la política de la organización. El cambio puede ser programado; hasta su fecha efectiva la excepción sigue activa y la respuesta conserva la excepción activa con `pending_removal=true`. Para una baja inmediata, la respuesta muestra la excepción inactiva. Cuerpo:

| Campo | Tipo | Obligatorio | Descripción |
|---|---|---|---|
| reason | string | sí | Motivo, registrado en el historial |
| effective_at | string (date-time) | no | Fecha efectiva; rigen las reglas de PUT |
| version | integer | sí | Versión esperada para control de concurrencia |
| acknowledge_dependents | boolean | condicional | Confirma el impacto sobre TUTOR y AGENT si se quita una excepción de MODERATOR, igual que en el PUT de organización |

Errores: `CONFLICT` (409) por conflicto de versión; `LLM_FUNCTION_POLICY_DEPENDENTS_UNACKNOWLEDGED` (422) al quitar una excepción MODERATOR si no se confirma el impacto sobre TUTOR o AGENT de ese curso; organización del curso distinta a la del request o ausencia de excepción activa: `LLM_COURSE_COHORT_NOT_FOUND` (404).

#### 1.8.6 GET /function-policies/{function}/courses/{courseId}/history

Devuelve el historial append-only de la excepción, con el `course_cohort_id` del curso. Esta forma de ruta es propuesta por el implementador, porque el plan deja abierto si extender el historial actual con `?course=`. Respuesta: `items` con los campos de 1.5 y `action` `REMOVED` cuando se quita la excepción (campos y forma de respuesta propuestos). Curso inexistente o ajeno: `LLM_COURSE_COHORT_NOT_FOUND` (404).

#### 1.8.7 Campo agregado a GET /function-policies

Cada función suma `course_exceptions` (integer, sí), cantidad de excepciones activas para esa función y organización.

#### 1.8.8 PUT /function-policies/{function}/courses

Aplica una misma excepción completa a todos los cursos en una sola transacción. Cuerpo: `course_ids` (1 a 200 UUID sin repetidos), los campos de cambio de 1.2 (`mode`, `fallback_to_organization`, `fallback_cap_usd`, `fallback_cap_period`, `ai_hold_hours`), `reason`, `effective_at` opcional, `versions` opcional (objeto UUID → versión esperada) y `acknowledge_dependents` opcional. Toda versión omitida equivale a 0; una excepción existente requiere su versión vigente para evitar un conflicto 409.

Respuesta 200: `{items: [...]}`, con una política por curso en el formato de 1.8.2. El lote se aplica todo o nada y agrega una fila de historial por curso con el mismo motivo. Un PUT cancela una baja pendiente como el PUT individual. Errores: 400 de validación para lista vacía, repetidos o más de 200; 404 `LLM_COURSE_COHORT_NOT_FOUND` con `course_ids` para cursos fuera de la organización; 409 `CONFLICT` con los cursos cuyas versiones no coinciden; y los 422 de 1.8.3, con `course_id` del primer curso que falla.

#### 1.8.9 POST /function-policies/{function}/courses/removals

Programa o aplica la baja lógica de las excepciones activas seleccionadas, todo o nada. Cuerpo: `course_ids` (1 a 200 UUID sin repetidos), `reason`, `effective_at` opcional, `versions` (objeto UUID → versión esperada) y `acknowledge_dependents` opcional. El mapa `versions` debe incluir cada curso; una versión ausente produce 400. Para MODERATOR, la confirmación cubre el impacto sumado sobre los cursos seleccionados. Respuesta 200: `{items: [...]}` en el formato de 1.8.2; cada curso recibe su fila de historial con acción `REMOVED` al aplicar la baja, o `SCHEDULED` si queda pendiente. La ausencia de excepción activa responde 404 `LLM_COURSE_COHORT_NOT_FOUND`, igual que el DELETE individual. Aplican además los errores 400, 404 por organización, 409 por versiones y 422 de 1.8.5; un error revierte el lote completo.

#### 1.8.10 POST /function-policies/{function}/courses/impact

Calcula en una sola operación el impacto agregado de `course_ids` (1 a 200 UUID sin repetidos) para `mode` (ORGANIZATION, TEACHER_KEY_ONLY u OFF). Respuesta 200: `{total: {...}, per_course: [{course_id, impact: {...}}]}`; `total` e `impact` contienen los campos de 1.3. Rechaza lista inválida con 400, y curso ajeno con 404 `LLM_COURSE_COHORT_NOT_FOUND` incluyendo `course_ids`.

## 2. Endpoints docente

### 2.1 GET /courses/{id}/ai-functions

Estado de las funciones del curso para el docente. Alimenta el panel del curso.

Respuesta: `items`, una entrada por función (todos los campos son propuestos, derivados del plan):

| Campo | Tipo | Obligatorio | Descripción |
|---|---|---|---|
| function | string | sí | Función |
| effective_status | string | sí | Estado efectivo: AVAILABLE, DEGRADED o UNAVAILABLE (los estados del resolver). Qué estados tiene cada función: A precisar |
| effective_mode | string | sí | Modo que aplica hoy |
| pending_change | object | no | `mode` y `effective_at` del cambio programado |
| fallback | object | sí | `enabled`, `cap_usd`, `cap_period` y `remaining_usd` (saldo del fallback en el período) |
| activation | object | no | La activación del docente en la función: `enabled`, `status` (ACTIVE o SUSPENDED), `suspended_reason`, `student_cap_usd`, `student_cap_period`, `terms_version`, `accepted_at` |
| rag_index_model | string | no | Modelo del índice RAG del curso |
| calibrated_model | string | no | Modelo calibrado para el evaluador del curso |

No incluye datos de alumnos.

### 2.2 PUT /courses/{id}/personal-keys/{function}

Activa la key personal del docente en la función del curso. Las activaciones existentes siguen con su versión de términos.

Cuerpo: el cuerpo actual de esta operación (ya existe en `llm-service.openapi.yaml`) más los campos de abajo. Los campos del cuerpo actual que no se mencionan acá no cambian: A precisar en la implementación al cruzarlo con el contrato vigente.

| Campo | Tipo | Obligatorio | Descripción |
|---|---|---|---|
| accept_terms_version | string | sí | Versión de los términos aceptada. Debe coincidir con la vigente (ver 2.5) |
| student_cap_usd | number | no | Tope por alumno, en USD |
| student_cap_period | string | no | Período del tope por alumno. Valores propuestos: MONTH, WEEK o COURSE |
| replace | boolean | no | Confirma el reemplazo de la activación vigente de otro docente |

Respuesta: la activación (propuesto), con los campos de 2.1 `activation`.

Errores: `LLM_PERSONAL_KEY_TERMS_REQUIRED` (422), `LLM_PERSONAL_KEY_REPLACE_CONFIRMATION_REQUIRED` (409). Si la key es de otra organización: `LLM_DEPLOYMENT_FOREIGN_SCOPE`.

### 2.3 PATCH /courses/{id}/personal-keys/{function}/student-cap

Cambia el tope por alumno. Solo el dueño de la activación.

Cuerpo (propuesto):

| Campo | Tipo | Obligatorio | Descripción |
|---|---|---|---|
| student_cap_usd | number | sí (propuesto) | Nuevo tope por alumno. Nulo lo quita |
| student_cap_period | string | sí (propuesto) | MONTH, WEEK o COURSE |

Respuesta: la activación (propuesto).

Errores: el de no ser dueño: A precisar (no está en la tabla de errores del plan).

### 2.4 DELETE /courses/{id}/personal-keys/{function}

Baja lógica de la activación. La hacen el dueño o el GESTOR. El ADMIN usa 1.6. En GENERATOR cada docente desactiva solo la suya. Hoy alcanza con ser editor (`PersonalKeyController:143-150`); la restricción nueva la aplica el backend.

Respuesta: la activación con `enabled` en false, `deactivated_at`, `deactivated_by` y `deactivation_reason` (propuesto).

Errores: `LLM_PERSONAL_KEY_DEACTIVATION_FORBIDDEN` (403).

### 2.5 GET /personal-keys/terms

Devuelve la versión vigente de los términos de uso de datos y su texto. El texto vive en `app/src/main/resources/terms/personal-key/v1.md` (recurso versionado).

Respuesta (nombres propuestos):

| Campo | Tipo | Obligatorio | Descripción |
|---|---|---|---|
| version | string | sí | Versión vigente, por ejemplo `v1` |
| text | string | sí | Texto de los términos |
| published_at | string (date-time) | no (propuesto) | Fecha de la versión |

### 2.6 POST /courses/{id}/calibrations (ya existe)

Suma dos campos al cuerpo actual (PR #453):

| Campo | Tipo | Obligatorio | Descripción |
|---|---|---|---|
| funding | string | no | `TEACHER_KEY`: la corrida se paga con la key del docente. Otros valores y el valor por defecto: A precisar |
| personal_deployment_id | string (uuid) | cuando funding es TEACHER_KEY (propuesto) | Key personal que paga la corrida |

La corrida guarda `funding` y el dueño. La key se admite solo para esa corrida. Si la calibración pasa, el modelo queda como evaluador del curso y su activación EVALUATOR se crea en el mismo paso.

### 2.7 GET deferred-evaluation-summary (ya existe)

Suma los trabajos retenidos por política (causa en `deferral_cause`: TEACHER_KEY_UNAVAILABLE, FUNCTION_REQUIRES_TEACHER_KEY o FUNCTION_OFF, más `ai_hold_until`). Nombres de campos nuevos: A precisar en la implementación.

## 3. Tabla de errores

Todos son `LlmErrorCode` con `ApiExceptionHandler`. La lista es la del plan más `LLM_DEPLOYMENT_FOREIGN_SCOPE`.

| Código | HTTP | Nota |
|---|---|---|
| LLM_FUNCTION_OFF | 409 | |
| LLM_FUNCTION_REQUIRES_TEACHER_KEY | 409 | |
| LLM_TEACHER_KEY_UNAVAILABLE | 503 | Incluye `Retry-After` |
| LLM_TEACHER_KEY_STUDENT_CAP_REACHED | 429 | |
| LLM_FALLBACK_CAP_REACHED | 429 | |
| LLM_FUNCTION_DEPENDENCY_UNAVAILABLE | 409 | |
| LLM_PERSONAL_KEY_TERMS_REQUIRED | 422 | |
| LLM_PERSONAL_KEY_REPLACE_CONFIRMATION_REQUIRED | 409 | |
| LLM_PERSONAL_KEY_DEACTIVATION_FORBIDDEN | 403 | |
| LLM_FUNCTION_POLICY_INVALID | 422 | |
| LLM_FUNCTION_POLICY_DEPENDENTS_UNACKNOWLEDGED | 422 | |
| LLM_FUNCTION_POLICY_FALLBACK_WITHOUT_MODEL | 422 | También en excepciones por curso |
| LLM_FUNCTION_POLICY_MODE_UNSUPPORTED | 422 | También en excepciones por curso |
| CONFLICT | 409 | Conflicto de versión; también en excepciones por curso |
| LLM_COURSE_COHORT_NOT_FOUND | 404 | Curso ajeno a la organización o recurso de excepción inexistente |
| LLM_DEPLOYMENT_FOREIGN_SCOPE | 422 | Ya existe en `LlmErrorCode`. Key de otra organización |

Nota para el front: los códigos se evalúan antes que el status. Un 409 o un 429 se interpreta por su `code`, no por el status. El chat del agente hoy reintenta cualquier 409 con la misma key y muestra cualquier 429 como cuota agotada (`course-agent-chat.state.ts:18-26`). Ese mapeo tiene que estar desplegado en el front antes de la fase 2 de tpi-llm.

## 4. Recibo de inferencia de prácticos

Cambios en el recibo de la operación de inferencia (tpi-llm):

| Campo | Cambio | Descripción |
|---|---|---|
| waiting_reason | agregado | TEACHER_KEY_UNAVAILABLE, FUNCTION_REQUIRES_TEACHER_KEY o FUNCTION_OFF. Solo presente en WAITING |
| ai_hold_until | agregado | Fecha hasta la que la operación espera. Al vencer, pasa a FAILED con `AI_UNAVAILABLE_MANUAL` |
| contract_version | sin cambio | Sigue en 1 |
| failure.reason | nuevo valor | `AI_UNAVAILABLE_MANUAL` |

- Aceptar una operación (`AcceptInference`) acepta también en WAITING, con el motivo de política y `ai_hold_until`, en vez de rechazar con `MODEL_UNAVAILABLE` o `BUDGET_EXHAUSTED`.
- Con la función en OFF la operación también espera: se despierta si la función vuelve a ORGANIZATION y, si no, vence a `AI_UNAVAILABLE_MANUAL`.

Orden de despliegue: tpi-practical-challenge (4d) primero. Con la versión vieja de tpi-practical-challenge, un recibo en WAITING de más de 30 minutos termina en revisión por `INFERENCE_TIMEOUT`. Es seguro, pero pierde la retención.

## 5. Preguntas abiertas

- **`unavailable_reason` junto a `ai_outcome: UNAVAILABLE`** (preguntas abiertas de tpi-theoristcal-challenge): el plan agrega el campo, pero no define sus valores. Propuesta: los motivos del resolver (KEY_SUSPENDED, KEY_NO_BALANCE, STUDENT_CAP, FALLBACK_CAP). Confirmar. `LlmCorrectionPort` ya reintenta ante `AI_UNAVAILABLE` y trata un `ai_outcome` desconocido como `UNAVAILABLE`.
- Campos de `deferred-evaluation-summary`, parámetros de `fallback-usage` y errores de `DELETE .../pending` y de `PATCH .../student-cap`: A precisar.

## 6. Eventos a notifications.events

Todos los avisos van a `notifications.events` con `recipient_user_id`, un evento por destinatario (`RecipientPolicy.RECIPIENT_USER`). tpi-llm no conoce la lista de docentes de un curso ni su nombre: los destinatarios salen de lo que sí guarda (dueños de activaciones, incluidas las desactivadas, y el ADMIN que pidió un cambio). Un docente sin key se entera de un cambio programado por el panel del curso (`GET /courses/{id}/ai-functions`). El payload va en snake_case y no incluye datos de alumnos. El sobre sigue el estándar de `contratos-kafka` (`event_version` 1, `producer`, `event_id` determinístico): el plan dice que copia el de `CorrectionNoticeWriter` de tpi-theoristcal-challenge, pero los nombres exactos del sobre se confirman en la implementación (propuesto).

Reglas:
- `event_id` determinístico para no repetir un aviso.
- `AI_FALLBACK_USED` va como máximo una vez por curso, función y día.
- Las plantillas van solo en español, como las existentes.
- Plantillas de referencia: V62 de tpi-notifications (`RecipientPolicy.RECIPIENT_USER`). El aviso nuevo va en V137.

Las variables de plantilla son propuestas. Son mínimas: nombre del curso y nombre de la función, y la fecha o el monto cuando el aviso lo necesita. Todas son texto salvo que se indique.

### 6.1 AI_TEACHER_KEY_SUSPENDED

Motivo REPEATED_FAILURES (`suspended_reason`). Destinatario: dueño de la key.

| Variable | Obligatoria | Descripción (propuesto) |
|---|---|---|
| course_name | no | Nombre del curso. tpi-llm no lo guarda: lo completa si lo obtiene de tpi-course; si falta, la plantilla usa "tu curso" |
| function_name | sí | Nombre de la función |
| suspended_until_label | no | Fecha de fin de la suspensión, ya formateada. Si falta: "hasta que la pruebes de nuevo" |

- Título: `Key suspendida en {{course_name}}`
- Cuerpo: `Tu key de {{function_name}} en {{course_name}} quedó suspendida por errores repetidos hasta el {{suspended_until_label}}. Podés probarla de nuevo desde el panel del curso.`

### 6.2 AI_TEACHER_KEY_NO_BALANCE

Motivo PROVIDER_ECONOMIC_QUOTA (se informa como KEY_NO_BALANCE). Destinatario: dueño de la key.

| Variable | Obligatoria | Descripción (propuesto) |
|---|---|---|
| course_name | no | Nombre del curso. tpi-llm no lo guarda: lo completa si lo obtiene de tpi-course; si falta, la plantilla usa "tu curso" |
| function_name | sí | Nombre de la función |

- Título: `Sin saldo en tu key de {{course_name}}`
- Cuerpo: `Tu key de {{function_name}} en {{course_name}} no tiene saldo. Cargá saldo en tu proveedor y probala de nuevo desde el panel del curso.`

### 6.3 AI_TEACHER_KEY_REPLACED

Destinatario: dueño de la activación reemplazada. No incluye el nombre del docente que reemplaza.

| Variable | Obligatoria | Descripción (propuesto) |
|---|---|---|
| course_name | no | Nombre del curso. tpi-llm no lo guarda: lo completa si lo obtiene de tpi-course; si falta, la plantilla usa "tu curso" |
| function_name | sí | Nombre de la función |

- Título: `Tu key fue reemplazada en {{course_name}}`
- Cuerpo: `Otro docente reemplazó tu key de {{function_name}} en {{course_name}}. Tu activación quedó desactivada.`

### 6.4 AI_TEACHER_KEY_AUTO_DEACTIVATED

Baja automática por salida del curso o cambio de rol, o por limpieza de key o modelo. Destinatario: dueño de la key.

| Variable | Obligatoria | Descripción (propuesto) |
|---|---|---|
| course_name | no | Nombre del curso. tpi-llm no lo guarda: lo completa si lo obtiene de tpi-course; si falta, la plantilla usa "tu curso" |
| function_name | sí | Nombre de la función |
| reason_label | sí | Motivo ya redactado: "dejaste el curso", "cambió tu rol en el curso" o "se quitó el modelo de la key". Valores exactos: A precisar |

- Título: `Key desactivada en {{course_name}}`
- Cuerpo: `Tu key de {{function_name}} en {{course_name}} se desactivó porque {{reason_label}}.`

### 6.5 AI_FALLBACK_USED

Se usó la key de la organización como respaldo. Como máximo una vez por curso, función y día. Destinatario: el dueño de la activación de esa función en el curso.

| Variable | Obligatoria | Descripción (propuesto) |
|---|---|---|
| course_name | no | Nombre del curso. tpi-llm no lo guarda: lo completa si lo obtiene de tpi-course; si falta, la plantilla usa "tu curso" |
| function_name | sí | Nombre de la función |
| date_label | sí | Día del uso, ya formateado |

- Título: `Se usó la key de la organización en {{course_name}}`
- Cuerpo: `La función {{function_name}} de {{course_name}} usó la key de la organización el {{date_label}} porque tu key no pudo responder.`

### 6.6 AI_FALLBACK_CAP_REACHED

Se alcanzó el tope de respaldo del período. Destinatario: el dueño de la activación de esa función en el curso.

| Variable | Obligatoria | Descripción (propuesto) |
|---|---|---|
| course_name | no | Nombre del curso. tpi-llm no lo guarda: lo completa si lo obtiene de tpi-course; si falta, la plantilla usa "tu curso" |
| function_name | sí | Nombre de la función |
| cap_amount_usd | sí | Monto del tope, ya formateado en USD |
| cap_period_label | sí | Período del tope, ya redactado: "este mes", "esta semana" o "este curso" |

- Título: `Tope de respaldo alcanzado en {{course_name}}`
- Cuerpo: `Se alcanzó el tope de USD {{cap_amount_usd}} de respaldo de {{function_name}} en {{course_name}} para {{cap_period_label}}. La función queda cortada hasta el próximo período.`

### 6.7 AI_FUNCTION_MODE_CHANGE_SCHEDULED

Cambio de modo programado, a TEACHER_KEY_ONLY u OFF. Destinatario: los dueños de las activaciones de esa función en los cursos de la organización, y el ADMIN que pidió el cambio.

| Variable | Obligatoria | Descripción (propuesto) |
|---|---|---|
| course_name | no | Nombre del curso. tpi-llm no lo guarda: lo completa si lo obtiene de tpi-course; si falta, la plantilla usa "tu curso" |
| function_name | sí | Nombre de la función |
| new_mode_label | sí | Modo nuevo, ya redactado: "solo con key del docente" o "apagada" |
| effective_date_label | sí | Fecha efectiva, ya formateada |

- Título: `Cambio programado en {{course_name}}`
- Cuerpo: `{{function_name}} en {{course_name}} pasará a {{new_mode_label}} el {{effective_date_label}}. Si el cambio no corresponde, el admin de la organización lo puede cancelar.`

### 6.8 AI_FUNCTION_MODE_CHANGED

Cambio de modo aplicado. Destinatario: los dueños de las activaciones de esa función en los cursos de la organización, y el ADMIN que pidió el cambio.

| Variable | Obligatoria | Descripción (propuesto) |
|---|---|---|
| course_name | no | Nombre del curso. tpi-llm no lo guarda: lo completa si lo obtiene de tpi-course; si falta, la plantilla usa "tu curso" |
| function_name | sí | Nombre de la función |
| new_mode_label | sí | Modo nuevo, ya redactado |

- Título: `Cambió {{function_name}} en {{course_name}}`
- Cuerpo: `{{function_name}} en {{course_name}} ahora está {{new_mode_label}}.`

### 6.9 AI_FUNCTION_RETURNED_TO_ORGANIZATION

Vuelta a ORGANIZATION. Destinatario: dueños de las keys de docente de esa función (el plan dice "se avisa a sus dueños"). Las keys siguen con prioridad.

| Variable | Obligatoria | Descripción (propuesto) |
|---|---|---|
| course_name | no | Nombre del curso. tpi-llm no lo guarda: lo completa si lo obtiene de tpi-course; si falta, la plantilla usa "tu curso" |
| function_name | sí | Nombre de la función |

- Título: `Volvió la key de la organización en {{course_name}}`
- Cuerpo: `{{function_name}} en {{course_name}} volvió a usar la key de la organización. Tu key sigue activa y tiene prioridad.`

### 6.10 AI_GRADING_MOVED_TO_MANUAL

Correcciones que pasan a manual por vencer el plazo de retención sin IA. Destinatario: el dueño de la activación de la función en el curso o, si no hay una habilitada, el de la última desactivada.

| Variable | Obligatoria | Descripción (propuesto) |
|---|---|---|
| course_name | no | Nombre del curso. tpi-llm no lo guarda: lo completa si lo obtiene de tpi-course; si falta, la plantilla usa "tu curso" |
| pending_count | sí | Cantidad de correcciones que pasan a manual |

- Título: `Correcciones pasadas a manual en {{course_name}}`
- Cuerpo: `{{pending_count}} correcciones de {{course_name}} pasaron a corrección manual porque no hubo IA disponible en el plazo.`

## 7. Orden de despliegue

1. Front con el mapeo de errores nuevos, antes que la fase 2 de tpi-llm.
2. Migración M1 verificada en el entorno, antes que M3.
3. tpi-practical-challenge (4d), antes que tpi-llm (4a).
4. tpi-notifications V137, antes que el adaptador del outbox de la fase 5.
