# Spec — Habilitación de IA en cohortes gobernada por calibración

**Para:** Tema 02 — Cursos y Matrícula (`tpi-course`)
**De:** Tema 07 — `llm-service`
**Fecha:** 2026-10-20
**Estado:** propuesta para revisión bilateral (referencia: tpi-llm#158, tpi-course#111)
**Alcance:** botón "uso de IA" de la cohorte, proyección de `calibration_status` y resolución del bloqueo de arranque.

---

## 1. Resumen

El botón de **uso de IA** de una cohorte no detecta una calibración activada en `llm-service`. Cuando la IA se apaga, no se puede volver a encender aunque exista una calibración activa, porque:

1. Cursos no está proyectando `calibration_status` a `APPROVED` a partir de `CALIBRATION_ACTIVATED`.
2. El toggle no consulta (o no puede consultar) la fuente de verdad `GET /courses/{courseId}/active-calibration`.
3. La lectura servicio-a-servicio está **deshabilitada hoy** en `llm-service` (falta `LLM_CALIBRATION_STATUS_TRUSTED_SERVICE`).
4. Existe un deadlock de nacimiento: una cohorte nueva arranca `ai_enabled=false`, `llm-service` rechaza calibrar sin IA y Cursos exige calibración aprobada para encender la IA.
5. **Desfase de contrato:** el consumidor de Cursos escucha `CALIBRATION_PASSED`/`CALIBRATION_FAILED` (v1) y `llm-service` publica `CALIBRATION_APPROVED`/`CALIBRATION_OUT_OF_TOLERANCE`/`CALIBRATION_ACTIVATED`. Cursos descarta el 100 % de los eventos (ver §3.1).

Esta spec define el estado, el contrato y los cambios mínimos para que "encender IA" dependa de una calibración activa real, sin depender de eventos que se puedan perder.

---

## 2. Evidencia medida en el servidor (2026-10-20)

Consulta real a `GET /api/course/course-cohorts/{id}` (token M2M de `llm-service`) contrastada con `llm.active_calibrations`:

| Cohorte | `ai_enabled` | `calibration_status` | Calibración activa en LLM | Evento `CALIBRATION_ACTIVATED` |
|---|---|---|---|---|
| `ffb3cd8f…` | false | PENDING | no | no |
| `42348ac6…` | false | PENDING | **sí** (18:01:48) | **sí** (18:01:49, publicado) |
| `871d4dbc…` | false | PENDING | **sí** (18:11:54) | **sí** (18:11:56, publicado) |
| `226f8299…` | false | PENDING | **sí** (19:22:11) | **sí** (19:22:13, publicado) |
| `af4b4e89…` | **true** | PENDING | sí (10:48) | sí |

Hechos verificados:

- `llm.event_outbox`: 10 eventos `CALIBRATION_ACTIVATED` publicados, con `published_at` no nulo.
- `llm.active_calibrations`: filas creadas para `42348ac6`, `871d4dbc`, `226f8299` y `af4b4e89`.
- Para `42348ac6` se publicaron además `CALIBRATION_APPROVED` (18:45:12) y `CALIBRATION_ACTIVATED` (18:01:48); Cursos no reflejó ninguno (ver §3.1).
- En los logs de `llm-service` **no se observó ninguna consulta de servicio** (`X-Service-Id: course-service`) a `/active-calibration` ni a `/calibration-status`.
- Aunque el `.env` no defina `LLM_CALIBRATION_STATUS_TRUSTED_SERVICE`, **no queda vacía**: `application.yml` y `compose.server.yaml` la resuelven por defecto a `course-service`. La lectura servicio-a-servicio, entonces, no está deshabilitada por falta de identidad; falta confirmar si el `401/403` viene del scope en el Gateway o de que Cursos no invoca el endpoint.
- `LLM_DEMO_FORCE_AI_COHORTS=*` estaba activo **al momento de la medición (2026-10-20)**: `llm-service` ignoraba `ai_enabled` y trataba a todas las cohortes como "con IA". Ese override se eliminó el **2026-10-23** (código en `3dff6628d`, compose en `4fa78306a`), así que hoy no existe; la evidencia de calibración sigue siendo válida, pero no se reproduce con el código actual.

Resultado: la calibración existe y el evento se emite, pero Cursos nunca refleja el estado ni habilita la IA.

---

## 3. Causas raíz

| # | Causa | Dueño | Efecto |
|---|---|---|---|
| R1 | No se consume `CALIBRATION_ACTIVATED` / `CALIBRATION_SUSPENDED` de `llm.events` (o el consumidor no actualiza la proyección) | Cursos | `calibration_status` queda en `PENDING` para siempre |
| R2 | El toggle no consulta la fuente de verdad `GET /active-calibration` antes de encender | Cursos | Aun con evento perdido o desordenado, no se recupera |
| R3 | Lectura servicio-a-servicio sin verificar de punta a punta: la identidad ya resuelve a `course-service`, pero falta confirmar el scope en el Gateway y que Cursos invoque el endpoint | Tema 07 + Gateway | Cursos no puede (o no intenta) consultar como servicio |
| R4 | Deadlock `ai_enabled=false` → no calibra → no enciende | Ambos | Cohorte nueva no puede usar IA nunca |
| R5 | El override de demo vigente al medir (eliminado el 2026-10-23) enmascaraba R4 | Tema 07 | Sin el override, R4 se reproduce también en el entorno compartido |
| R6 | **Desfase de contrato de eventos**: el consumidor de Cursos escucha `CALIBRATION_PASSED` / `CALIBRATION_FAILED` (v1) y `llm-service` publica `CALIBRATION_APPROVED` / `CALIBRATION_OUT_OF_TOLERANCE` / `CALIBRATION_ACTIVATED` | Ambos | Cursos descarta todos los eventos y `calibration_status` nunca sale de `PENDING` |

### 3.1 Desfase de contrato con `tpi-course` v2.0.0 (evidencia del reporte de Cursos)

Cursos reporta que su `CalibrationEventConsumer` (revisado sobre `tpi-course` v2.0.0, commit `203ff7b5`, 12/10) espera:

| Campo esperado por Cursos | ¿Existe en los eventos actuales de `llm-service`? |
|---|---|
| `event_type = CALIBRATION_PASSED` / `CALIBRATION_FAILED` | **No**: se publican `CALIBRATION_APPROVED`, `CALIBRATION_OUT_OF_TOLERANCE`, `CALIBRATION_RUN_FAILED`, `CALIBRATION_ACTIVATED`, `CALIBRATION_SUSPENDED` |
| `course_cohort_id` | **No**: el campo se llama `course_id` (mismo valor, distinto nombre) |
| `state` (`PASSED`/`FAILED`) | **No**: el estado va implícito en `event_type` |
| `rubric_version_id` | **No** en el evento (sí en `GET /calibrations/{runId}`) |
| `golden_set_version_id` | **No** en el evento (sí en `GET /calibrations/{runId}`) |
| `model_deployment_id` | **No** en el evento (sí en `GET /calibrations/{runId}`) |
| `calibration_run_id` | **Sí** |
| `occurred_at` | **Sí** en el payload |

Consecuencia: el consumidor ignora el 100 % de los eventos de calibración, `calibration_status` queda en `PENDING` y `CohortAiRules` devuelve `409` al encender IA en una cohorte activa.

> **Origen del desfase:** `CALIBRATION_PASSED`/`CALIBRATION_FAILED` **nunca se publicaron** como eventos de `llm-service`. El único lugar donde aparecen es un documento de planificación antiguo (`docs/.../planes-de-ejecucion/02_PLAN_GOLDEN_SET_DOBLE_NIVEL.md`, máquina de estados `CALIBRATING → CALIBRATION_PASSED → ACTIVE`). Cursos se implementó contra ese borrador, no contra el AsyncAPI publicado (v9.x), que separa el resultado de la corrida (`CALIBRATION_APPROVED`) del hecho de activación (`CALIBRATION_ACTIVATED`).

**Ejemplo real:** la cohorte `42348ac6-2308-464d-b680-dc2f3a2054c2` recibió `CALIBRATION_APPROVED` el 20/10 a las 18:45Z y `CALIBRATION_ACTIVATED` a las 18:01Z; hoy sigue con `ai_enabled=false` y `calibration_status=PENDING`.

### 3.2 Respuesta a las preguntas de Cursos

**¿Quién se adapta?** Recomendación: **Cursos**, y no sólo a `CALIBRATION_APPROVED`. El evento correcto para habilitar es `CALIBRATION_ACTIVATED`, por estas razones:

1. `CALIBRATION_APPROVED` es el resultado de **una corrida** que cumplió PAR-14. Una calibración son **3 corridas de estabilidad**; la primera puede aprobar y la tercera fallar (visto hoy: `ffb3cd8f` aprobó una corrida y terminó con las 3 en `FAILED`, `PAR14_NOT_MET`). Mapear `APPROVED → APPROVED` habilitaría IA con una calibración que después falla.
2. El contrato ya define `CALIBRATION_ACTIVATED` (`activation_id`, `scope`, `course_id`, `calibration_run_id`) como el hecho de "esta cohorte tiene calibración vigente". Es el único evento que lo garantiza.
3. `CALIBRATION_PASSED`/`CALIBRATION_FAILED` no existen en el AsyncAPI actual (v9.x) y no tienen semántica de activación ni de grupo de estabilidad.

**Mapeo propuesto para Cursos:**

| Evento actual | Transición en Cursos | ¿Habilita IA? |
|---|---|---|
| `CALIBRATION_ACTIVATED` (`scope=COURSE`) | `APPROVED` | Sí, si el docente lo pide (o automático si `ai_requested_at` existe) |
| `CALIBRATION_SUSPENDED` | `PENDING` | No (conserva `ai_enabled`, muestra "recalibrar") |
| `CALIBRATION_APPROVED` | Informativo: `last_run_passed=true` | **No** |
| `CALIBRATION_OUT_OF_TOLERANCE` | Informativo: `last_run_passed=false`; `REJECTED` si no hay activa | **No** |
| `CALIBRATION_RUN_FAILED` | Informativo: `last_run_error`; `REJECTED` si no hay activa | **No** |

**¿`APPROVED` debería encender `ai_enabled` solo?** **No.** La activación es una decisión explícita del docente (`POST /calibrations/{runId}/activate`) y así está documentado en el contrato (§4.1 de `tema-02-cursos-y-matricula.md`). Lo que sí puede automatizarse es el paso posterior: si la cohorte ya tiene `ai_requested_at` (el docente pidió IA antes de calibrar), al recibir `CALIBRATION_ACTIVATED` Cursos puede encender `ai_enabled` sin otra interacción. Sin pedido previo, debe requerir acción del docente.

**¿Hace falta publicar `CALIBRATION_PASSED`/`FAILED` además?** No para habilitar IA. Si Cursos los necesita para su modelo de datos, se pueden agregar como **alias aditivos** de `CALIBRATION_APPROVED`/`CALIBRATION_OUT_OF_TOLERANCE`, pero eso duplica hechos y no resuelve la activación. Mejor: consumir los eventos actuales y, si necesita `rubric_version_id` / `golden_set_version_id` / `model_deployment_id`, leerlos de `GET /api/llm/courses/{courseId}/calibrations/{runId}` (los expone) o pedir un campo aditivo en el payload.

**Versión desplegada de `tpi-course`:** no se pudo verificar desde el servidor de `llm-service`. El actuator de Cursos (`course-service:8087`) no responde por la mesh y el Gateway no expone `/api/course/actuator/*` (404). Queda a confirmar por Tema 02 si lo desplegado es `v2.0.0` (`203ff7b5`).

---

## 4. Objetivos y no objetivos

### Objetivos

1. Que "encender IA" en Cursos requiera y verifique una **calibración activa real** en `llm-service`.
2. Que el estado se recupere aunque se pierda o desordene un evento (reconciliación síncrona).
3. Que una cohorte nueva pueda **solicitar** IA, calibrarse y quedar habilitada sin intervención manual.
4. Que apagar la IA siga siendo inmediato y siempre posible.
5. Que Cursos y LLM nunca discrepen sobre si la cohorte está calibrada.

### No objetivos

- No se cambia el dueño del dato `ai_enabled`: sigue siendo de Cursos.
- No se permite que `llm-service` escriba `ai_enabled`.
- No se modifica la semántica de PAR-14 ni los umbrales de calibración.
- No se implementa calibración automática por vencimiento (queda en R4/P5, fuera de alcance).

---

## 5. Decisiones de diseño

| # | Decisión |
|---|---|
| **D1** | Cursos es la única fuente de escritura de `ai_enabled`. `llm-service` solo lee y emite eventos. |
| **D2** | `calibration_status` es una proyección **derivada**, nunca escrita a mano: `PENDING`, `APPROVED`, `REJECTED`. |
| **D3** | Encender IA = consulta síncrona a `GET /active-calibration` (fuente de verdad) + fallback a la proyección local si LLM no responde. |
| **D4** | Apagar IA = `200`, inmediato, sin consultar a LLM. |
| **D5** | Una cohorte en `PENDING` con `ai_requested_at` no nulo **puede calibrarse** aunque `ai_enabled=false`. Es el permiso explícito del docente para gastar sólo en el dominio CALIBRATION. |
| **D6** | Los eventos son idempotentes por `event_id` y se ordenan por `occurred_at` + `activation_id`; un evento viejo no pisa uno nuevo. |
| **D7** | Si LLM no responde al encender, Cursos **no** habilita IA: falla cerrado con `503` (regla: ante la duda no se gasta). |
| **D8** | `CALIBRATION_APPROVED` **no** habilita IA ni cambia `calibration_status`; solo `CALIBRATION_ACTIVATED` lo hace. |
| **D9** | El consumidor de Cursos filtra por `event_type` y **descarta sin error** los tipos que no conoce (contrato de tópico compartido). |

---

## 6. Contrato Cursos → LLM (lectura de verdad)

### 6.1 Endpoint

```
GET /api/llm/courses/{courseId}/active-calibration
```

**Auth:** por el API Gateway, con `X-Service-Id: course-service` y scope `llm.calibration.read` (sin docente delegado ni membresía).

**Config requerida en `llm-service`:**

```yaml
LLM_CALIBRATION_STATUS_TRUSTED_SERVICE: course-service
LLM_CALIBRATION_STATUS_REQUIRED_SCOPE: llm.calibration.read
```

**Respuestas:**

| Código | Cuerpo | Significado |
|---|---|---|
| `200` | `{"course_id": "...", "calibration_run_id": "...", "activated_at": "..."}` | Hay calibración activa |
| `404` | — | No hay calibración activa |
| `401` / `403` | `application/problem+json` | Falta identidad o scope |
| `5xx` / timeout | — | Desconocido: **no** habilitar IA |

**Timeout sugerido:** 1500 ms, 1 reintento corto. Sin caché del lado de Cursos para el toggle (sí se puede cachear la proyección para pantallas).

### 6.2 Uso obligatorio

Antes de persistir `ai_enabled = true`, Cursos **debe** llamar este endpoint. El `200` es la fuente de verdad aunque la proyección local diga otra cosa.

---

## 7. Contrato LLM → Cursos (eventos)

Canal `llm.events`, envelope de 6 campos, `event_version: 1`, `message_key = course_id` (la cohorte).

| `event_type` | Payload | Transición en Cursos |
|---|---|---|
| `CALIBRATION_ACTIVATED` | `activation_id`, `course_id`, `scope`, `calibration_run_id`, `challenge_id`, `occurred_at` | `calibration_status = APPROVED` (si `scope = COURSE`) |
| `CALIBRATION_SUSPENDED` | `activation_id`, `course_id`, `scope`, `reason_code`, `occurred_at` | `calibration_status = PENDING` |
| `CALIBRATION_APPROVED` | `calibration_run_id`, `course_id`, `deviation_metric`, `dimension_deviations`, `occurred_at` | **No cambia** el estado (solo informativo: corrida aprobada, falta grupo estable y activación) |
| `CALIBRATION_OUT_OF_TOLERANCE` | idem | Opcional: `REJECTED` si no hay calibración activa |
| `CALIBRATION_RUN_FAILED` | `calibration_run_id`, `course_id`, `reason`, `failed_at` | Opcional: `REJECTED` si no hay calibración activa |

**Ejemplo real de `CALIBRATION_ACTIVATED`:**

```json
{
  "scope": "COURSE",
  "course_id": "226f8299-ead2-42f3-989d-e7fbae624fc3",
  "occurred_at": "2026-10-20T19:22:11.984561984Z",
  "challenge_id": null,
  "activation_id": "e97d0e6e-a384-4298-9340-92cb32b15685",
  "calibration_run_id": "b151712d-46f7-43c3-ba5b-8a7ad5841809"
}
```

> **Importante:** `CALIBRATION_APPROVED` **no** significa "calibrada". Una calibración son 3 corridas de estabilidad; recién al activarla existe calibración vigente. Cursos no debe habilitar IA con `APPROVED`.

> **Compatibilidad con el consumidor actual:** el `CalibrationEventConsumer` de `tpi-course` v2.0.0 espera `CALIBRATION_PASSED`/`CALIBRATION_FAILED` con `course_cohort_id`, `state`, `rubric_version_id`, `golden_set_version_id` y `model_deployment_id`. Ese contrato **no existe** en el AsyncAPI vigente. Ver §3.1 y §3.2 para el mapeo y la recomendación.

### 7.1 Si Cursos necesita los IDs de rúbrica, Golden Set y deployment

No viajan en el evento. Están disponibles en:

```
GET /api/llm/courses/{courseId}/calibrations/{runId}
```

Respuesta `CalibrationRun`: `id`, `course_id`, `state`, `stage`, `progress`, `rubric_version_id`, `golden_set_version_id`, `model_deployment_id`, `mae_final`, `max_individual_error`, `created_at`, `finished_at`, `failure_code`, `failure_detail`, `results[]`.

Si Cursos prefiere no hacer esa lectura, Tema 07 puede agregar esos tres campos como **aditivos opcionales** al payload de `CALIBRATION_ACTIVATED` (compatible: `event_version` sigue en `1` y los consumidores viejos los ignoran). Decisión a acordar.

---

## 8. Diseño en Cursos

### 8.1 Modelo de datos (cohorte)

Campos propuestos (nombres a definir por Cursos):

| Campo | Tipo | Origen | Uso |
|---|---|---|---|
| `ai_enabled` | boolean | existente | Dueño: Cursos |
| `calibration_status` | enum `PENDING\|APPROVED\|REJECTED` | existente | Proyección |
| `calibration_activation_id` | uuid nullable | evento/consulta | Deduplicación e idempotencia |
| `calibration_checked_at` | timestamptz nullable | consulta | Última verificación contra LLM |
| `ai_requested_at` | timestamptz nullable | toggle | Permiso explícito para calibrar (D5) |
| `ai_requested_by` | uuid nullable | toggle | Auditoría |

Índice sugerido: `(calibration_status, ai_requested_at)`.

### 8.2 Consumidor de eventos

- Grupo propio de Cursos sobre `llm.events` (no compartir el de `llm-service`).
- Idempotencia: tabla `processed_events(event_id PK, processed_at)` o `ON CONFLICT DO NOTHING`.
- Orden: descartar `occurred_at` menor al último aplicado para esa cohorte/activación.
- Reintentos con DLQ; nunca bloquear el tópico por un evento inválido.
- Al procesar `CALIBRATION_ACTIVATED`: set `APPROVED`, guardar `activation_id`, **no** tocar `ai_enabled` (eso lo decide el docente al encender).

### 8.3 Toggle "uso de IA"

**Apagar (`true → false`):** `200` inmediato. No se consulta LLM. Se registra auditoría.

**Encender (`false → true`):**

```
1. POST/PATCH ai_enabled=true
2. Cursos llama GET /active-calibration (timeout 1500 ms)
3. 200 → ai_enabled=true, calibration_status=APPROVED, 200 OK
   404 → 409 CALIBRATION_REQUIRED (no cambia ai_enabled)
   401/403/5xx/timeout → 503 CALIBRATION_UNVERIFIABLE (no cambia ai_enabled)
```

**Error `409` sugerido (RFC 7807):**

```json
{
  "type": "urn:tpi:course:problem:calibration-required",
  "title": "La cohorte no tiene una calibración activa",
  "status": 409,
  "code": "CALIBRATION_REQUIRED",
  "detail": "Iniciá y activá una calibración en la pestaña de IA antes de habilitar el uso de IA."
}
```

La UI debe mostrar este mensaje y un acceso directo a la calibración, no un error genérico.

### 8.4 Reconciliación

- Job periódico (cada 5–10 min) sobre cohortes con `ai_enabled=true` o `calibration_status=PENDING` y `ai_requested_at` no nulo: consulta `/active-calibration` y corrige la proyección.
- Reconciliación on-demand en el toggle (D3).
- Backfill inicial: para cada cohorte con `ai_enabled=true`, consultar y fijar el estado real.

### 8.5 Resolución del deadlock (D5)

Una cohorte nueva nace `ai_enabled=false`. Para permitir calibrar sin encender IA:

1. El docente pulsa **"Usar IA"**.
2. Cursos **no** enciende `ai_enabled`; persiste `ai_requested_at` y deja `calibration_status=PENDING`, devolviendo `202 Accepted` con `next_step: "calibrate"`.
3. `llm-service` acepta calibraciones cuando `ai_enabled=false` **y** `calibration_status=PENDING` (permiso de calibración). Sigue rechazando tutor, evaluador, RAG, generador y moderación con 409 `AI_DISABLED`.
4. Al activar la calibración, LLM emite `CALIBRATION_ACTIVATED`; Cursos proyecta `APPROVED`.
5. El docente vuelve a pulsar "Usar IA" (o la UI lo hace automático) → `200` y `ai_enabled=true`.

> Esta regla exige un cambio en `llm-service`: la guarda de calibración debe leer `calibration_status` del mismo payload de cohorte que ya consume, y permitir el dominio `CALIBRATION` con `PENDING`. Queda como contraparte de Tema 07 en esta spec.

**Alternativas descartadas:**

- *Encender IA temporalmente* (`ai_enabled=true` durante la calibración): rompe la regla de costo cero y deja una ventana de consumo en otros dominios.
- *Campo `ai_calibration_enabled` separado*: duplica estado y no resuelve la semántica de "pedido".

---

## 9. Diagramas de secuencia

### 9.1 Camino feliz (cohorte nueva)

```mermaid
sequenceDiagram
    actor D as Docente
    participant C as Cursos
    participant L as llm-service
    participant K as llm.events

    D->>C: "Usar IA"
    C->>C: ai_requested_at=now, status=PENDING
    C-->>D: 202 Accepted (calibrar)
    D->>L: Crear calibración (3 corridas)
    L-->>D: 202 + run_id
    D->>L: Activar calibración
    L->>L: active_calibrations
    L->>K: CALIBRATION_ACTIVATED
    K->>C: evento
    C->>C: status=APPROVED
    D->>C: "Usar IA"
    C->>L: GET /active-calibration
    L-->>C: 200 {run_id, activated_at}
    C->>C: ai_enabled=true
    C-->>D: 200 OK
```

### 9.2 Evento perdido (reconciliación)

```mermaid
sequenceDiagram
    actor D as Docente
    participant C as Cursos
    participant L as llm-service

    Note over C: status=PENDING (evento perdido)
    D->>C: "Usar IA"
    C->>L: GET /active-calibration
    L-->>C: 200
    C->>C: status=APPROVED, ai_enabled=true
    C-->>D: 200 OK
```

### 9.3 LLM caído

```mermaid
sequenceDiagram
    participant C as Cursos
    participant L as llm-service
    C->>L: GET /active-calibration
    L--xC: timeout / 5xx
    C-->>C: 503 CALIBRATION_UNVERIFIABLE
    Note over C: ai_enabled no cambia (fail-closed)
```

---

## 10. Criterios de aceptación

**AC-01 — Encender con calibración activa**
Dada una cohorte con `ai_enabled=false` y una calibración activa en `llm-service`,
cuando el docente habilita IA,
entonces Cursos consulta `/active-calibration`, recibe `200`, persiste `ai_enabled=true` y responde `200`.

**AC-02 — Encender sin calibración**
Dada una cohorte sin calibración activa,
cuando el docente habilita IA,
entonces Cursos responde `409 CALIBRATION_REQUIRED` y `ai_enabled` no cambia.

**AC-03 — Evento perdido**
Dado que `CALIBRATION_ACTIVATED` no llegó,
cuando el docente habilita IA,
entonces la consulta síncrona recupera el estado y la IA queda habilitada.

**AC-04 — Apagar siempre**
Dada una cohorte con `ai_enabled=true`,
cuando el docente apaga IA,
entonces se persiste `false` y responde `200` sin consultar a LLM.

**AC-05 — Evento tardío/duplicado**
Dado un `CALIBRATION_ACTIVATED` duplicado o anterior al último aplicado,
cuando se consume,
entonces no se altera el estado ni se duplica la auditoría.

**AC-06 — Suspensión**
Dado un `CALIBRATION_SUSPENDED`,
cuando se consume,
entonces `calibration_status=PENDING`, se conserva `ai_enabled` y la UI muestra "recalibrar".

**AC-07 — LLM no disponible**
Dado que `/active-calibration` responde `5xx` o timeout,
cuando el docente habilita IA,
entonces Cursos responde `503 CALIBRATION_UNVERIFIABLE` y no habilita.

**AC-08 — Cohorte nueva (deadlock)**
Dada una cohorte `ai_enabled=false`,
cuando el docente solicita IA y luego calibra,
entonces `llm-service` acepta la calibración (sin `409 AI_DISABLED`) y al activarla Cursos pasa a `APPROVED` y permite encender.

**AC-09 — Sin regresión de costo**
Dado un curso `PENDING` sin `ai_requested_at`,
cuando se invoca tutor/evaluador,
entonces `llm-service` sigue respondiendo `409 AI_DISABLED` y no consume modelo.

**AC-10 — Contrato de eventos alineado**
Dado un `CALIBRATION_ACTIVATED` publicado por `llm-service`,
cuando lo consume Cursos,
entonces actualiza `calibration_status=APPROVED` y registra `activation_id` (idempotente por `event_id`), sin exigir campos que no existen en el evento.

**AC-11 — `APPROVED` no habilita**
Dada una cohorte con una corrida `CALIBRATION_APPROVED` y sin `CALIBRATION_ACTIVATED`,
cuando llega el evento,
entonces `calibration_status` no pasa a `APPROVED` y el toggle sigue devolviendo `409 CALIBRATION_REQUIRED`.

**AC-12 — Tipo de evento desconocido**
Dado un evento de `llm.events` con un `event_type` que Cursos no conoce,
cuando se consume,
entonces se descarta sin error, sin bloquear el tópico y sin afectar la proyección.

---

## 11. Casos de prueba

| # | Escenario | Esperado |
|---|---|---|
| T1 | Cohorte con activación + evento aplicado + toggle | `200`, `ai_enabled=true` |
| T2 | Cohorte con activación + evento perdido + toggle | `200` por consulta síncrona |
| T3 | Cohorte sin activación + toggle | `409 CALIBRATION_REQUIRED` |
| T4 | Apagar IA | `200` inmediato |
| T5 | Evento duplicado | Idempotente |
| T6 | Evento `CALIBRATION_APPROVED` sin activación | No habilita |
| T7 | `CALIBRATION_SUSPENDED` | `PENDING`, no apaga `ai_enabled` |
| T8 | LLM 5xx en el toggle | `503`, no habilita |
| T9 | Cohorte nueva: pedir IA → calibrar → activar → encender | Flujo completo |
| T10 | Cohorte `PENDING` sin pedido: tutor | `409 AI_DISABLED` |
| T11 | Consumir `CALIBRATION_ACTIVATED` real (payload de §7) | `APPROVED`, idempotente |
| T12 | Consumir `CALIBRATION_APPROVED` sin activación | No habilita |
| T13 | Evento `CALIBRATION_PASSED` (v1, inexistente) | Se descarta sin error, no rompe el consumer |

Contrato verificable desde Tema 07: `GET /active-calibration` con `X-Service-Id: course-service` y scope `llm.calibration.read` debe responder `200`/`404` (según la medición del §2 hoy responde `401/403`; falta precisar si el faltante es el scope del Gateway o la invocación desde Cursos).

---

## 12. Observabilidad

**Métricas (Cursos):**
- `course.ai.toggle{result=ok|required|unverifiable}`.
- `course.calibration.projection{status}` (gauge por estado).
- `course.calibration.event{type,result=applied|duplicate|stale|failed}`.
- `course.calibration.reconcile{result}`.

**Logs:** incluir `traceparent` y `X-Request-Id`; loguear `course_id`, `activation_id`, `event_id`, resultado. Nunca loguear tokens.

**Alertas:**
- Cohorte con `ai_enabled=true` y `/active-calibration` en `404` durante más de N minutos (divergencia).
- Tasa de `503 CALIBRATION_UNVERIFIABLE` > umbral.
- Consumer lag de `llm.events` > umbral.

---

## 13. Plan de entrega

| Fase | Qué | Dueño | Salida |
|---|---|---|---|
| 0 | Verificar la lectura servicio-a-servicio: `LLM_CALIBRATION_STATUS_TRUSTED_SERVICE=course-service` (ya es el default); habilitar el scope `llm.calibration.read` en el Gateway y el `needs` en `tpi-integration.yml` | Tema 07 + Gateway | `GET /active-calibration` responde a Cursos |
| 1 | Toggle consulta `/active-calibration` antes de encender (D3, D7) | Cursos | AC-01, 02, 07 |
| 2 | Consumidor de `llm.events`: reemplazar la escucha de `CALIBRATION_PASSED`/`FAILED` por `CALIBRATION_ACTIVATED` / `CALIBRATION_SUSPENDED` (y mapear `APPROVED`/`OUT_OF_TOLERANCE` solo como informativos) | Cursos | AC-10, 11, 12 |
| 3 | Reconciliación periódica + backfill | Cursos | Consistencia |
| 4 | Estado `PENDING` + `ai_requested_at` y guarda de calibración en LLM | Ambos | AC-08 |

> **Fase completada:** el soporte de `llm.demo.force-ai-cohorts` se eliminó el 2026-10-23 (código en
> `3dff6628d`, compose en `4fa78306a`). No queda una fase de código pendiente por ese override; sólo
> verificar que no queden variables de demo en el `.env` de cada host.

> **Prerrequisito de la fase 2:** confirmar qué versión de `tpi-course` está desplegada (el reporte habla de v2.0.0 / `203ff7b5`). Si el consumidor desplegado todavía espera los tipos v1, la fase 2 lo reemplaza; no se agregan ambos caminos en paralelo.

Cada fase debe poder desplegarse sin romper la anterior (compatibilidad hacia atrás).

---

## 14. Riesgos

| Riesgo | Mitigación |
|---|---|
| Cursos llama a LLM en cada toggle y agrega latencia | Timeout 1500 ms + mensaje claro; cachear solo la proyección, no la decisión |
| Eventos desordenados o duplicados | Idempotencia por `event_id` y `occurred_at` |
| Divergencia silenciosa permanente | Job de reconciliación + alerta de divergencia |
| Consumidor viejo (v1) desplegado y nuevo evento ignorado | Confirmar versión desplegada; prueba T11/T13 antes de desplegar; no habilitar IA hasta ver `APPROVED` |
| Cambio de guarda en LLM habilita más de lo debido | Solo el dominio `CALIBRATION` con `PENDING` y `ai_requested_at`; tests de AC-09 |
| Cohorte sin calibración con IA encendida por datos viejos | Backfill y `calibration_checked_at` visible en backoffice |

---

## 15. Anexo — Evidencia y consultas

**Eventos publicados por LLM (Postgres, `llm.event_outbox`):**

```sql
select event_type, count(*), max(occurred_at)
from llm.event_outbox
group by 1 order by 3 desc;
```

**Calibraciones activas (`llm.active_calibrations`):**

```sql
select course_id, calibration_run_id, activated_at, deployment_model
from llm.active_calibrations
order by activated_at desc;
```

**Consulta del estado en Cursos (lectura):**

```bash
curl -s -H "Authorization: Bearer $TOKEN" \
  "$GATEWAY/api/course/course-cohorts/$COURSE_ID"
# → ai_enabled, calibration_status
```

**Verificación del contrato (Tema 07):**

```bash
curl -s -H "Authorization: Bearer $SERVICE_TOKEN" \
  -H "X-Service-Id: course-service" \
  "$GATEWAY/api/llm/courses/$COURSE_ID/active-calibration"
# esperado: 200 {course_id, calibration_run_id, activated_at} | 404
```

---

## 16. Preguntas abiertas (a definir con Tema 02)

1. ¿`CALIBRATION_SUSPENDED` debe apagar `ai_enabled` automáticamente o solo marcar `PENDING`? (Propuesta: solo `PENDING`, para no cortar IA en medio del cursado.)
2. ¿El toggle que recibe `202 Accepted` (pedido de calibración) es el mismo botón o uno nuevo "Calibrar y habilitar"?
3. ¿Cursos quiere guardar `deviation_metric` de `CALIBRATION_APPROVED` para mostrarlo en la UI? (Hoy no se usa para decidir.)
4. ¿Se acepta `REJECTED` como estado visible o alcanza con `PENDING` + último error?
5. ¿Se confirma que lo desplegado de `tpi-course` es `v2.0.0` (`203ff7b5`)? No se pudo verificar desde el servidor.
6. ¿Cursos prefiere leer `rubric_version_id`/`golden_set_version_id`/`model_deployment_id` con `GET /calibrations/{runId}` o que Tema 07 los agregue como campos aditivos al evento de activación?
