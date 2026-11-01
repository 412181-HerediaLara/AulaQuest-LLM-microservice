# Contrato de integración — `llm-service` (Tema 07) ↔ Cursos y Matrícula (Tema 02)

> Contrato consolidado con Tema 02. Los schemas ejecutables del repositorio —
> [OpenAPI](../llm-service.openapi.yaml) y [AsyncAPI](../llm-service.asyncapi.yaml) — prevalecen
> ante cualquier diferencia de detalle. Tema 02 confirma los puntos marcados 🔴.

## 0. Quién es dueño de qué

- **Tema 02** es dueño del inventario curso–cohorte–desafío, la matrícula y la membresía docente.
- **Tema 07** es dueño de rúbricas, Golden Sets, corridas de calibración, activaciones y
  evaluaciones diferidas.
- Tema 07 **no** consulta la base de datos de Tema 02 ni infiere su catálogo a partir de intentos
  de alumnos: todo pasa por los contratos de este documento.

## 1. Reglas generales

| Elemento | Regla |
|---|---|
| Transporte HTTP | Todo bajo `/api/llm/**` (Tema 07) o `/api/courses/**` (Tema 02), exclusivamente a través del API Gateway. Ningún puerto de servicio se expone directo. |
| Autenticación | JWT M2M (`Authorization: Bearer <token>`), `aud` del servicio destino y scope mínimo (p. ej. `llm.calibration.manage`). |
| Correlación | `traceparent` (W3C Trace Context) y `X-Request-Id` obligatorios en request y response. |
| Idempotencia | Toda escritura (`POST`) lleva `Idempotency-Key` (UUID). Misma clave + mismo payload → mismo resultado; misma clave + payload distinto → `409`. |
| Errores | RFC 7807 (`application/problem+json`) con código estable. `404` recurso inexistente o sin autorización visible; `403` autorización explícita denegada; `409` conflicto de estado o idempotencia; `422` entrada inválida. |
| Mensajería asíncrona | Envelope de plataforma `{event_id, event_type, event_version, timestamp, producer, payload}` con `event_version: 1` obligatorio, JSON plano, `event_type` en `MAYÚSCULAS_CON_GUION_BAJO`, todo en inglés (skill `contratos-kafka` de Notificaciones). Un dominio = un tópico: Tema 07 publica en `llm.events` y consume de `courses.events`. Los grupos no crean tópicos: los crea Notificaciones (Tema 11). |

## 2. Qué nos llama Tema 02 (consultando a Tema 07)

Base: `/api/llm` por el Gateway. Todos requieren el JWT M2M de servicio: `X-Service-Id: course-service`
y el scope `llm.calibration.read`, sin docente delegado (issue #158, §4.1). La excepción es §2.5.

### 2.1 `GET /courses/{courseId}/calibrations` — Historial de corridas

**200** — `CalibrationPage`:

```json
{
  "items": [
    {
      "id": "9b1e2c3a-0000-4000-8000-000000000001",
      "state": "PASSED",
      "rubric_version_id": "9b1e2c3a-0000-4000-8000-000000000010",
      "golden_set_version_id": "9b1e2c3a-0000-4000-8000-000000000020",
      "modelDeploymentId": "9b1e2c3a-0000-4000-8000-000000000030",
      "progress": 100,
      "maeFinal": 3.2,
      "maxIndividualError": 8
    }
  ]
}
```

`state`: `QUEUED | RUNNING | PASSED | FAILED | CANCELLED`. Errores: `403` sin autorización sobre el curso.

### 2.2 `GET /courses/{courseId}/calibrations/{runId}` — Detalle de una corrida

**200** — `CalibrationRun` (mismo shape que un ítem de 2.1, con `results[]` opcional: detalle
caso por caso contra el Golden Set). Errores: `403`.

### 2.3 `GET /courses/{courseId}/active-calibration` — Calibración activa del curso

**200** — `ActiveCalibration`:

```json
{
  "course_id": "9b1e2c3a-0000-4000-8000-000000000000",
  "calibration_run_id": "9b1e2c3a-0000-4000-8000-000000000001",
  "activated_at": "2026-09-15T14:00:00Z"
}
```

**404** si el curso todavía no tiene ninguna calibración activada (`PASSED` no implica `ACTIVE`: la
activación es una operación separada que hace el docente del curso). Es la consulta que Cursos usa para
validar "calibrada" antes de habilitar IA (§4.1).

### 2.4 `GET /courses/{courseId}/challenge-calibration-assignments` — Asignación por desafío

**200** — `AssignmentPage`:

```json
{
  "items": [
    {
      "challenge_id": "9b1e2c3a-0000-4000-8000-000000000100",
      "calibration_run_id": "9b1e2c3a-0000-4000-8000-000000000001",
      "locked_at": "2026-09-15T14:00:05Z"
    }
  ]
}
```

`locked_at` presente significa que ese desafío quedó fijado a esa versión de calibración (ya tiene
intentos calificados) y no se recalcula hasta la próxima activación; sin `locked_at`, todavía se puede
migrar. No hay campo `locked`: los nulos no se envían.

### 2.5 `GET /courses/{courseId}/pending-evaluations` — Evaluaciones diferidas pendientes

**200** — `PendingEvaluationPage`:

```json
{
  "items": [
    {
      "id": "9b1e2c3a-0000-4000-8000-000000000200",
      "attempt_id": "9b1e2c3a-0000-4000-8000-000000000201",
      "assignmentId": "9b1e2c3a-0000-4000-8000-000000000100",
      "calibration_run_id": "9b1e2c3a-0000-4000-8000-000000000001",
      "state": "QUEUED",
      "reason": "CALIBRATION_UNAVAILABLE",
      "queuedAt": "2026-09-20T18:00:00Z"
    }
  ]
}
```

`state`: `QUEUED | RUNNING | COMPLETED | FAILED`. Modelo histórico actual — insuficiente para
decisiones D-162 (evolución pendiente, no bloquea esta lectura).

> La creación, el preview (`activate-preview`) y la activación (`activate`) de una corrida **no**
> son parte de esta integración: las invoca Backoffice/Admin (Tema 12), no Tema 02.

## 3. Qué le pedimos a Tema 02 (Tema 07 consultando a Cursos)

### 3.1 RQ-CS-01 — Autorizar a un docente por cohorte

**Consulta propuesta:** `GET /api/courses/{courseCohortId}/members/{userId}` por el Gateway, antes
de que Tema 07 permita crear, editar o publicar rúbricas, Golden Sets, calibraciones o
configuración de modelos vinculada a esa cohorte.

| Campo de respuesta | Obligatorio | Motivo |
|---|---|---|
| `course_cohort_id` | Sí | Corrobora el ámbito autorizado. |
| `userId` | Sí | Corrobora el sujeto delegado. |
| `role` | Sí | Determina si puede administrar recursos pedagógicos. |
| `membershipStatus` | Sí | Rechaza membresías inactivas, vencidas o removidas. |

**Cuando no autoriza:** `404` si la cohorte o la membresía no existe para el solicitante; `403` si
existe pero el rol/estado no permite administrar. 🔴 **Tema 02 debe confirmar** cuál de las dos
aplica en cada caso, para no convertir una respuesta de autorización en fuga de datos.

### 3.2 RQ-CS-02 — Archivo o cierre de cohorte

Tema 07 necesita una señal confiable cuando una cohorte se archiva o se cierra, con al menos
`course_cohort_id`, instante y estado final, para impedir nuevas calibraciones y resolver las
evaluaciones pendientes de forma auditable.

🔴 **Sin acordar con Tema 02:** el nombre del evento, la política de pendientes, y si el cierre se
bloquea o se rechaza cuando hay evaluaciones abiertas. La propuesta técnica de Tema 07 es
`courses.events` (el tópico del dominio Cursos en `contratos-kafka`) / `event_type: COURSE_ARCHIVED`; Tema 02 documenta su propio evento como
`course.lifecycle` / `COURSE_COHORT_ARCHIVED` — **son nombres distintos, hay que unificarlos antes
de implementar el consumidor.**

### 3.3 RQ-CS-03 — Catálogo de cursos y desafíos calibrables

**Consultas propuestas:** `GET /api/courses/calibration-catalog` (sincronización completa o
incremental) y `GET /api/courses/calibration-catalog/{courseCohortId}` (una cohorte puntual), por
el Gateway. Tema 07 necesita saber qué cohortes y desafíos son calibrables sin descargar ni inferir
el catálogo de Tema 02. Tema 02 entrega solo relación, estado y versiones — nunca soluciones
esperadas, tests ocultos ni contenido pedagógico sensible.

| Parámetro / campo | Tipo | Obligatorio | Motivo |
|---|---|---|---|
| `cursor` (query, solo sync completa) | string | No | Pagina resultados grandes. |
| `size` (query) | entero 1–100 | No | Tamaño de página. |
| `updatedSince` (query) | date-time ISO-8601 | No | Sincronización incremental. |
| `course_cohort_id` | UUID | Sí | Identifica la cohorte. |
| `course_id` | UUID | Sí | Identifica el curso académico. |
| `courseState` | `ACTIVE` \| `ARCHIVED` | Sí | `ARCHIVED` bloquea nuevas activaciones/evaluaciones. |
| `catalogVersion` | entero | Sí | Un valor mayor reemplaza la proyección local de esa cohorte. |
| `challenges[].challengeId` | UUID | Sí | Identifica el desafío. |
| `challenges[].challengeVersion` | entero | Sí | Un valor mayor invalida la asignación de calibración anterior. |
| `challenges[].publicationState` | string | Sí | Solo `PUBLISHED` + `requiresCalibration=true` habilita una nueva asignación. |
| `challenges[].requiresCalibration` | boolean | Sí | Ver fila anterior. |
| `challenges[].calibrationScope` | string | Sí | Alcance de la calibración (p. ej. por curso). |

**Errores esperados en la consulta puntual:** `404` cohorte inexistente, `403` sin autorización —
ambos como Problem Details.

🔴 **Estado:** propuesto por Tema 07, requiere aprobación de Tema 02 (ruta exacta, scopes JWT,
paginación y semántica de `updatedSince`). No implementar un consumidor asumiendo que ya está
acordado.

### 3.4 RQ-CS-04 — Modo de IA de la cohorte (`ai_enabled`)

**Contexto:** el tutor (EP-05) y el corrector de preguntas abiertas (EP-12) eligen entre el camino
con IA y el camino sin IA según la cohorte. Courses ya guarda `ai_enabled` por cohorte (historia de
Courses ref 7189); Tema 07 lo consume, no pide un campo nuevo (historia LLM-EP02-H04, Taiga 7692).

**Consulta (🟢 confirmada por Courses, 2026-10-11):** `GET /api/course/course-cohorts/{id}` por el
Gateway, con token de servicio y el scope `course.cohorts.read` (solo lectura de la cohorte; se pide
en los `needs` de `tpi-integration.yml`). Courses también acepta `course.enrollment.read` en esta
ruta (`@PreAuthorize` de `CourseCohortsApiController` y `swagger.yaml` de tpi-course), que es el
scope con el que hoy pide el token Tema 07 mientras Identity no registre `course.cohorts.read`.

| Campo de respuesta | Tipo | Uso en Tema 07 |
|---|---|---|
| `ai_enabled` | boolean | Intención del docente (`true` / `false`). Junto con `calibration_status = APPROVED` define si el curso opera con IA (`AI_ENABLED` vs `NO_AI`, Issue #352). |
| `calibration_status` | `PENDING` \| `APPROVED` \| `REJECTED` | Estado técnico de calibración proyectado por Cursos. `APPROVED` es requerido para IA efectiva solo con `llm.courses.require-approved-calibration=true` (por defecto `false`). |
| `ai_requested_at` | ISO-8601 UTC con `Z`, o `null` | *(Deprecado en Issue #352)*. Mantenido por retrocompatibilidad transitoria. |

Respuestas: `200`; `401` sin identidad; `403` sin scope; `404` si la cohorte no existe o está dada
de baja.

**Cómo lo usa Tema 07:** caché en memoria de 10 s (`llm.courses.ai-enabled-cache-ttl-seconds`, desde el 2026-10-24);
ante 4xx, 5xx o timeout usa el último valor cacheado y, si no hay, no informa dato (`UNKNOWN`), que
quien decide el camino trata como sin IA (ante la duda no se gasta). Ante `404` no asume «con IA» y
descarta lo cacheado. El valor no sale en ninguna respuesta hacia afuera.

**Calibración:** el permiso se cachea 3 s (`llm.courses.calibration-permission-cache-ttl-seconds`) y
nunca reutiliza un valor viejo ante una falla. La regla acordada en Issue #352 (y [tpi-course#246](https://github.com/2026-P4-BE/tpi-course/issues/246)) es que `ai_enabled = true`
habilita la calibración (incluso con `calibration_status = PENDING` o `REJECTED`). Para retrocompatibilidad
transitoria durante la transición de Cursos, una cohorte con `ai_enabled = false` pero `calibration_status = PENDING`
y `ai_requested_at != null` también resulta `ALLOWED`. Si `ai_enabled = false` y no hay pedido pendiente, se
deniega (`DENIED`). El requerimiento de calibración aprobada para el modo efectivo de ejecución de IA se
encuentra desacoplado y protegido por el feature flag `llm.courses.require-approved-calibration` (por defecto `false`).
Si la cohorte no existe, LLM responde
`404 LLM_COURSE_COHORT_NOT_FOUND`; si Cursos no se puede consultar, `503 SERVICE_UNAVAILABLE` con `params.dependency=courses`. Los valores anteriores (`COURSE_COHORT_NOT_FOUND`, `CALIBRATION_DEPENDENCY_UNAVAILABLE`) ya no se emiten como `code` HTTP; siguen siendo valores de `CalibrationRun.failure_code`.

**Respuestas de Tema 02** (issue [tpi-course#111](https://github.com/2026-P4-BE/tpi-course/issues/111), [tpi-course#246](https://github.com/2026-P4-BE/tpi-course/issues/246) y [tpi-llm#352](https://github.com/2026-P4-BE/tpi-llm/issues/352),
respondió Alexis Cantonati, confirmado por Tema 07 el 2026-10-11 y 2026-10-30):

1. **Ruta y errores:** la de arriba (`ai_enabled` booleano, `calibration_status` en la misma
   respuesta; `401`/`403`/`404` como se indicó).
2. **Activación sin IA:** una cohorte con `ai_enabled = false` **se activa sin calibración
   aprobada** (ya en `develop` de Courses, ref 7189).
3. **Cohortes anteriores:** quedaron con `ai_enabled = true` (valor por defecto de la migración).
4. **Cambios con la cohorte activa:** apagar la IA se puede siempre; encenderla exige
   `calibration_status = APPROVED` (si no, `409`). Una cohorte `ACTIVE` con `ai_enabled = true`
   siempre tiene la calibración aprobada, por eso a Tema 07 le alcanza con `ai_enabled`. Hoy
   Cursos no publica un evento de cambio: de ahí el TTL corto, hasta que se adopte el evento propuesto
   en §3.5.

**Pendiente de Tema 07:** que una cohorte sin IA no quede bloqueada por evaluaciones pendientes ni
por falta de modelo o proveedor es una regla de nuestros propios caminos (EP-05 y EP-12), no de
Courses.

### 3.5 RQ-CS-05 — Evento pedido: COURSE_COHORT_AI_TOGGLED

Propuesta técnica para invalidar la caché de `ai_enabled` por evento en vez de depender solo del TTL corto.

- **Tópico:** `courses.events` (ya existe en el broker compartido).
- **Cuándo publicar:** inmediatamente después del commit de base de datos que persiste el cambio de `ai_enabled` en la cohorte, tanto al encender (`true`) como al apagar (`false`).
- **Clave del mensaje (message key):** `course_cohort_id` (UUID de la cohorte, asegura orden secuencial por cohorte).
- **Headers Kafka obligatorios (`MessageHeaders` del AsyncAPI):** `eventId`, `eventType`, `traceparent` (W3C Trace Context) y `X-Request-Id`. El header `organization_id` es opcional; si se envía, debe coincidir con el envelope.
- **Payload y Envelope:** envelope estándar de plataforma (`contratos-kafka` / `EnvelopeEntrante` de AsyncAPI con `event_version: 1` entero).

```json
{
  "event_id": "uuid",
  "event_type": "COURSE_COHORT_AI_TOGGLED",
  "event_version": 1,
  "timestamp": "2026-11-01T12:00:00Z",
  "producer": "tema-02-courses-service",
  "organization_id": "uuid",
  "payload": {
    "course_cohort_id": "uuid",
    "ai_enabled": true,
    "changed_at": "2026-11-01T12:00:00Z"
  }
}
```

*Nota sobre el envelope:* `event_version` es el entero `1` (no string `"1.0"`). En los eventos procesados mediante `EventCourseOwnership` (`COURSE_MATERIAL_PUBLISHED`, `COURSE_MATERIAL_RETIRED` y `COURSE_ARCHIVED`), `organization_id` es obligatorio en el envelope: sin él se rechazan y no se procesan. Puede repetirse como header `organization_id`. La excepción es `COURSE_COHORT_AI_TOGGLED`: sin `organization_id` todavía invalida la caché; si header y envelope lo incluyen, deben coincidir.

**Qué hace `llm-service` con este evento:**
- Al recibirlo, borra la entrada de la cohorte en su caché en memoria (`GatewayCourseAiEnabledClient`).
- **No lee** `ai_enabled` del payload del evento: Cursos se mantiene como la única fuente de verdad; la próxima consulta HTTP (`GET /api/course/course-cohorts/{id}`) obtendrá el estado confirmado y consistente.
- La invalidación es completamente idempotente: un evento duplicado o recibido fuera de orden solo provoca una invalidación inocua.
- El TTL de caché queda como mecanismo de respaldo.
- **Estado en `llm-service`:** el listener (`CourseAiToggledListener`) ya se encuentra implementado bajo un consumer group propio (`tema-07-llm-service-ai-cache-group`), pero permanece inactivo detrás de la feature flag `LLM_COURSES_AI_ENABLED_EVENTS_ENABLED` (por defecto `false`). `llm-service` ignorará el evento mientras la flag esté apagada.

## 4. Qué le damos a Tema 02 (Tema 07 publicando por Kafka)

Canal `llm.events`, envelope de 6 campos con `event_version: 1`. Filtren por `event_type`. La key
del mensaje es `course_id` (la cohorte) en todos los eventos de calibración (AsyncAPI 9.9.0).

| `event_type` | Payload | Efecto en Tema 02 |
|---|---|---|
| `CALIBRATION_APPROVED` | `calibration_run_id`, `course_id`, `deviation_metric`, `dimension_deviations`, `occurred_at` | Una corrida cumplió PAR-14. **No** habilita la cohorte: falta que el grupo de 3 corridas quede estable y que el docente la active. |
| `CALIBRATION_OUT_OF_TOLERANCE` | igual que `CALIBRATION_APPROVED` | Una corrida no cumplió PAR-14. |
| `CALIBRATION_RUN_FAILED` | `calibration_run_id`, `course_id`, `reason` (código estable), `failed_at` | Una corrida no pudo ejecutarse (falla técnica, no de tolerancia). |
| `CALIBRATION_ACTIVATED` | `activation_id`, `course_id`, `scope`, `calibration_run_id`, `occurred_at` | La cohorte tiene una calibración activa: **esto es "calibrada"**. |
| `CALIBRATION_SUSPENDED` | `activation_id`, `course_id`, `scope`, `reason_code`, `occurred_at` | La calibración activa dejó de valer (por ejemplo, una rúbrica o Golden Set nuevo): hay que recalibrar. |

### 4.1 Cómo se entera Cursos de que una cohorte está calibrada (issue #158)

Decisión del 2026-10-17: **la calibración la inicia el docente desde la UI de Tema 07**; Cursos
escucha los eventos y, para decidir, consulta.

| Proyección de Cursos | Cuándo |
|---|---|
| `PENDING` | Desde que se pide IA hasta que llega `CALIBRATION_ACTIVATED`. Las corridas en curso, aprobadas o fuera de tolerancia no la cambian. |
| `APPROVED` | Al recibir `CALIBRATION_ACTIVATED` con `scope` del curso. |
| `REJECTED` | Opcional, para avisar: la última corrida terminó en `CALIBRATION_OUT_OF_TOLERANCE` o `CALIBRATION_RUN_FAILED` y no hay calibración activa. El docente puede volver a calibrar. |
| vuelve a `PENDING` | Al recibir `CALIBRATION_SUSPENDED`. |

**Antes de persistir `ai_enabled = true`, Cursos consulta `GET /courses/{courseId}/active-calibration`**
(§2.3): `200` es la fuente de verdad de "calibrada" aunque se haya perdido un evento; `404` quiere decir
que no hay calibración activa. Esta lectura, junto con §2.1, §2.2 y §2.4, la hace Cursos como servicio,
**sin docente delegado**: `X-Service-Id: course-service` (configurable con
`LLM_CALIBRATION_STATUS_TRUSTED_SERVICE`, default `course-service`) y el scope **`llm.calibration.read`**, que tiene que habilitar el
API Gateway. Ese scope solo lee: iniciar o activar una calibración sigue siendo del docente.

También existe, hacia el tópico ajeno `sistema.notificaciones` (Tema 11), el evento
`LLM_BUDGET_ALERT` (umbral de presupuesto del tutor IA) — PROPUESTO, no implementado, sin relación
directa con Tema 02, se menciona solo para panorama completo.

## 5. Bloqueo crítico (no es un pendiente de diseño, es una dependencia externa)

El **Golden Set** — las muestras que aporta el docente para calibrar la rúbrica. Sin esto ningún
curso puede activar una calibración; es la dependencia de mayor plazo del proyecto y no es trabajo
de desarrollo de ningún equipo. Seguimiento en
`docs/07-planificacion-y-trabajo-equipo/11-equipos/product-owner/pendientes.md` del repo de Tema 07.

## 6. Resumen de puntos abiertos (a confirmar con Tema 02)

| # | Punto | Estado |
|---|---|---|
| 1 | Semántica exacta `403` vs `404` en RQ-CS-01 (membresía docente). | 🔴 A confirmar |
| 2 | Nombre y payload del evento de archivo/cierre de cohorte (`COURSE_ARCHIVED` vs `COURSE_COHORT_ARCHIVED`). | 🔴 A confirmar |
| 3 | Aprobación del catálogo de calibración RQ-CS-03 (ruta, paginación, `updatedSince`). | 🔴 A confirmar |
| 4 | Payload de `CALIBRATION_APPROVED` / `CALIBRATION_OUT_OF_TOLERANCE`. | 🟢 Acordado e implementado (AsyncAPI 9.9.0) |
| 5 | Message key definitiva de los tópicos entre ambos equipos. | 🔴 A confirmar |
| 6 | Tópicos: `courses.events` (entrada, ya existe) y `llm.events` (salida, asignado en `contratos-kafka`, falta que Notificaciones lo cree). | 🔴 Pendiente de Notificaciones, no de Tema 02 |
| 7 | RQ-CS-04: ruta y forma de `ai_enabled`, activación de cohortes sin IA sin calibración (§3.4). | 🟢 Confirmado por Courses el 2026-10-11 (tpi-course#111) |

Ninguno de estos puntos bloquea empezar a construir contra los endpoints ya **Definidos** de la
sección 2 (los que hoy consulta Tema 02 sobre Tema 07); sí bloquean que Tema 07 implemente su lado
de las secciones 3 y 4.

## 7. Alineación de auditoría Kafka (2026-09-26)

- `COURSE_ARCHIVED` está declarado como **proposed** en AsyncAPI: todavía no hay listener implementado. `CALIBRATION_APPROVED` y `CALIBRATION_OUT_OF_TOLERANCE` ya están implementados (AsyncAPI 9.9.0).
- El envelope exige los seis campos (con `event_version: 1`) y `timestamp` ISO-8601 UTC. La implementación consumidora todavía no valida `timestamp` ni `producer`; no se debe interpretar esa brecha como una aceptación contractual de valores ausentes o numéricos.
- `traceparent` y `X-Request-Id` son correlación obligatoria de plataforma y deben preservarse como headers Kafka. La propagación Kafka→Kafka sigue pendiente de implementación.

## 8. Cómo seguir

### Correlación tras la revisión del PR 131 (2026-10-11)

Se retiró la propuesta de alfabeto global. AsyncAPI 8.3.1 declara `X-Request-Id` de 1-200
caracteres y excluye controles (`Cc`) y separadores de línea/párrafo (`Zl`, `Zp`). `curso:123`, `intento/123`, espacios
dentro de un identificador, `@` y letras no ASCII se conservan y permiten encolar el material.
La ejecución exige un valor no vacío ni en blanco y rechaza controles y separadores de
línea/párrafo, incluidos CR y LF, antes de reservar o encolar. El dead-letter ordinario conserva
el cuerpo recibido; no usa la redacción específica del evaluador. No elimina datos personales.

La confirmación de formatos reales y de la higiene de controles con productores/Tema 11 está
**pendiente**. Un alfabeto más restrictivo requiere acuerdo previo. No cambia el payload ni los
tópicos. Referencia técnica única:
[`MessageHeaders` en AsyncAPI](../llm-service.asyncapi.yaml).

1. Tema 02 confirma o corrige los 7 puntos de la sección 6, uno por uno.
2. Una vez acordado un punto, se actualiza el mismo día el schema ejecutable afectado y este documento deja de listarlo como 🔴.
3. La creación de `llm.events`, el formato canónico de `timestamp` y la política de evolución se coordinan con Notificaciones.
