# 03 — Sincronización de calibración y avisos de operación

> **Decisiones:** D-21 a D-26, D-78 a D-85, D-95 a
> D-99, D-110 a D-112, D-115 a D-116, D-164 y D-165. D-164 y D-165 son propuestas técnicas pendientes
> de confirmación: no modifican OpenAPI, AsyncAPI ni contratos de contrapartes.

### D-21 — Integración asíncrona de notificaciones

**Restricción de integración:** [01 — Inventario y brechas](01-inventario-y-brechas.md)
no contiene todavía el contrato técnico con `notification-service`. La
implementación exige definir canal, evento, destinatarios, severidad, payload,
reintentos y DLQ.

**Decisión de diseño:** `llm-service` persiste localmente el incidente de seguridad, la
suspensión/recalibración y el evento de auditoría. En la misma transacción guarda
un registro outbox. Un relay publica el aviso por Kafka de manera asíncrona;
`notification-service` es dueño de guardar, entregar y marcar leída/no leída la
notificación de cada destinatario. Kafka nunca es síncrono ni reemplaza la
respuesta HTTP inmediata de la carga.

**Reglas del contrato:** envelope de plataforma con `event_id`, `event_type`
(`MAYÚSCULAS_CON_GUION_BAJO`, en inglés, sin sufijo de versión), `event_version`
(exactamente `1`), `timestamp`, `producer` y `payload`, por `llm.events`
(`contratos-kafka`, resumido en `KAFKA_EVENT_STANDARD.md`, ADR-022); correlación sólo en
los headers `traceparent` y `X-Request-Id`; publicación at-least-once mediante
outbox y consumo idempotente con deduplicación por `event_id`.

### D-22 — Responsabilidades de alertas confirmadas

**Decisión de Producto:** se confirma la separación: `llm-service`
es dueño del incidente, la auditoría, la suspensión/recalibración y el outbox;
`notification-service` es dueño de persistir, entregar y administrar el estado
de lectura de las notificaciones por destinatario.

**Implicancia de diseño:** la integración se implementará sólo tras acordar el
contrato con el equipo de Notificaciones. La respuesta HTTP del flujo crítico no
depende de Kafka ni de la entrega del aviso.

### D-23 — Dueño del catálogo de desafíos publicados

**Decisión de Producto:** `challenges-service` es dueño del catálogo de desafíos
publicados y debe proveer la información necesaria para listarlos y
seleccionarlos durante la subcalibración.

**Implicancia de diseño:** `llm-service` no accede a la base de datos de
Desafíos. El contrato interequipos deberá acordar los campos de catálogo y la
validación de pertenencia a curso/estado publicado antes de implementar el
selector o permitir crear una subcalibración.

### D-24 — Sin proyección de catálogo ni ciclo de vida en `llm-service`

**Decisión de Producto:** `llm-service` no mantiene una proyección del catálogo,
estado ni vencimiento de desafíos. Sólo registra el `challenge_id` y `course_id`
que se le asocian al crear, ejecutar o activar una subcalibración.

### D-25 — Elegibilidad de desafíos

**Decisión de Producto:** sólo los desafíos publicados y vigentes pueden
seleccionarse para crear o recalibrar una subcalibración.

**Implicancia de diseño:** el dueño del catálogo limita el selector a desafíos
publicados y vigentes. `llm-service` no valida el ciclo de vida externo; responde
únicamente por el estado de su calibración asociada.

### D-26 — Recursos publicados seleccionables por desafío

**Decisión de Producto:** una subcalibración puede seleccionar cualquier rúbrica
y Golden Set publicados que pertenezcan al curso, aunque no sean los usados por
la calibración global.

**Implicancia de diseño:** el backend valida publicación y pertenencia al curso
para ambos recursos. La interfaz mostrará los valores heredados y permitirá
reemplazarlos por cualquier versión elegible, dejando visible esa diferencia en
la vista previa.

### D-78 — Recordatorios de borradores próximos a vencer

**Decisión de Producto:** el docente recibe recordatorios sobre borradores de
subcalibración pendientes antes del vencimiento del desafío asociado.

> **Actualización vigente — 2026-10-10.** Esta actualización sustituye las decisiones D-79,
> D-81 a D-85 y D-95 a D-99 en lo relativo al registro de recursos y al requisito de
> calibración. LLM no recibe ni mantiene un catálogo de cursos/desafíos, no procesa
> `requiresCalibration` y no determina si corresponde calibrar. El microservicio dueño del flujo
> solicita explícitamente una corrida para el recurso que corresponda con el scope
> `llm.calibration.manage`. Las rutas de listado/sincronización que representaban ese registro se
> conservan sólo como compatibilidad deprecada en OpenAPI; no habilitan decisiones nuevas.
>
> La información de curso/cohorte que LLM necesite para autorizar una operación humana se consulta
> puntualmente a `course-service` mediante su contrato de membresía. El cierre de cohorte continúa
> siendo un evento independiente para tratar trabajos pendientes, no una señal de requisito de
> calibración.

### D-79 — Alcance de conocimiento de `llm-service`

**Decisión de Producto:** `llm-service` no conoce el catálogo completo de
cursos o desafíos ni sus vencimientos. Mantiene un registro acotado de cursos
activos y de desafíos marcados como `requiresCalibration`, junto con el estado
de las calibraciones que efectivamente existan: en ejecución, aprobada, activa,
fallida, requerida nuevamente o bloqueada por seguridad. No infiere un estado
pendiente si un recurso requerido aún no tiene corrida, ni persiste el resto del
catálogo.

**Precisión (2026-09-25) — la calibración no es simétrica entre curso y
desafío:** todo curso activo requiere calibración vigente para operar; no
existe un flag opcional a nivel curso, por eso **todo curso activo entra al
registro** sin necesidad de marcarlo. Un desafío (examen incluido, es un tipo
de desafío) sólo entra al registro si se lo marca `requiresCalibration: true`
al crearlo (D-82); sin el flag, ni siquiera se registra. Esta asimetría ya
estaba implícita en el texto de esta decisión y en D-82; queda enunciada aquí
como regla explícita para evitar leer `requiresCalibration` como si aplicara
también a cursos.

### D-80 — `challenges-service` no gobierna la habilitación

**Decisión de Producto:** `challenges-service` no tiene la potestad de habilitar
ni deshabilitar un desafío o examen. La compuerta de aprobación/publicación debe
ubicarse en el servicio que realmente gobierna esa decisión.

### D-81 — Contrato agnóstico de estado de calibración

**Decisión de Producto:** `llm-service` expone un contrato HTTP de consulta que
cualquier servicio puede invocar mediante el API Gateway; ningún consumidor
concreto queda codificado en el contrato.

**Recurso acordado:**

```http
GET /api/llm/courses/{courseId}/challenges/{challengeId}/calibration-status
```

La variante por curso (`/courses/{courseId}/calibration-status`) se retiró del
OpenAPI porque nadie la llamaba; queda la consulta por desafío.

La respuesta informa exclusivamente `registered`, `calibrationState` y, si
existe, el identificador de calibración efectiva. Si el recurso no fue marcado
como `requiresCalibration`, responde `registered: false` y no crea ni persiste
ningún registro por la consulta.

El contrato no decide elegibilidad, no publica ni habilita cursos o desafíos, y
no valida existencia, catálogo o vencimiento. Tampoco devuelve rúbricas, Golden
Set, skills ni contenido académico. La consulta protege el endpoint mediante el
JWT de servicio y propaga `traceparent` y `X-Request-Id`. Cada consumidor aplica
su propia política: por ejemplo, un curso (calibración siempre obligatoria)
puede bloquearse sin calibración vigente, y un desafío (calibración opcional
vía `requiresCalibration`) puede publicarse sin ella si no la requiere.

### D-82 — Registro acotado de recursos que requieren calibración

**Decisión de Producto:** `courses-service` registra en `llm-service` los
cursos activos. Cuando quien crea un desafío indica que requiere calibración,
Cursos informa a LLM únicamente ese desafío y su relación con el curso. Los
recursos requeridos aparecen en la lista de recursos que requieren calibración
aun antes de que exista una corrida; el resto del catálogo de desafíos no se
almacena ni se lista en LLM. LLM no los clasifica ni gestiona como pendientes por
la ausencia de una calibración.

### D-83 — Nombre visible en el registro de calibración requerida

**Decisión de Producto:** al registrar un curso o desafío con
`requiresCalibration`, se guarda también un nombre visible como snapshot para
mostrarlo en las listas de LLM.

**Implicancia de diseño:** el snapshot se asocia al identificador externo y, en
el caso de un desafío, a su `course_id`. Es sólo información de presentación; no
convierte a `llm-service` en dueño del catálogo, del ciclo de vida ni del
vencimiento del recurso.

### D-84 — Versionado de cambios de nombre del snapshot

**Decisión de Producto:** un cambio de nombre de un curso o desafío registrado
crea una versión nueva del snapshot de presentación. Las versiones anteriores
se conservan para auditoría.

**Implicancia de diseño:** el historial de calibraciones mantiene el nombre que
era visible cuando se creó o ejecutó. Actualizar el snapshot no modifica
calibraciones, subcalibraciones ni evaluaciones históricas; sólo actualiza la
versión vigente mostrada en las listas futuras.

### D-85 — Sincronización por eventos de cursos activos y requisitos

**Decisión de Producto:** `courses-service` informa a `llm-service` por eventos
Kafka los cursos activos, sus cambios de nombre y los cambios de
`requiresCalibration` de cursos o desafíos.

**Implicancia de diseño:** los eventos entregan únicamente el tipo e
identificador del recurso, `course_id` cuando corresponda, el estado activo o de
requisito y la nueva versión del nombre visible. Se publican mediante outbox y
se consumen idempotentemente por `event_id`, con `traceparent` y
`X-Request-Id` en headers. `llm-service` actualiza su registro acotado sin
adquirir el catálogo, fechas de vencimiento ni la potestad de publicación.

### D-95 — Desactivación del requisito de calibración

**Decisión de Producto:** cuando el dueño informa
`requiresCalibration: false`, LLM conserva el registro como inactivo para
auditoría y lo oculta de la lista vigente de recursos requeridos.

**Implicancia de diseño:** el registro `requiresCalibration` existe sólo para
que LLM pueda obtener y mostrar los datos de cursos o desafíos requeridos. No
crea una tarea, pendiente ni proceso autónomo por falta de calibración; las
calibraciones ya existentes mantienen su historial independiente.

### D-96 — Agrupación de desafíos requeridos por curso

**Decisión de Producto:** la lista de LLM agrupa los desafíos que requieren
calibración debajo de su curso relacionado.

**Implicancia de diseño:** el registro acotado conserva la relación externa
`challenge_id → course_id` y los snapshots vigentes de nombres para presentar la
jerarquía. No replica el catálogo completo ni el estado de publicación de los
desafíos.

### D-97 — Cursos activos provistos por `courses-service`

**Decisión de Producto:** los cursos son inmutables bajo responsabilidad de
`courses-service`, que provee a LLM la lista de cursos activos. Cuando un curso
deja de estar activo, LLM oculta de su lista vigente el curso y sus desafíos
requeridos, conservando su historial.

**Implicancia de diseño:** LLM no decide ni modifica el ciclo de vida del curso.
Usa la información de actividad provista por Cursos para filtrar su registro
acotado de requisitos y snapshots de presentación.

### D-98 — Sincronización inicial e incremental de cursos activos

**Decisión de Producto:** `courses-service` ofrece una lista inicial de cursos
activos para sincronizar LLM y luego emite eventos Kafka para sus altas o
cambios.

**Implicancia de diseño:** LLM puede reconstruir su registro acotado después de
una caída o desincronización y aplicar los cambios incrementales de manera
idempotente. La lista inicial no transfiere la propiedad del catálogo ni del
ciclo de vida de Cursos.

### D-99 — Lista persistente y filtro por existencia de calibración

**Decisión de Producto:** un curso o desafío requerido permanece en la lista de
LLM después de calibrarse, para poder seleccionarlo y recalibrarlo. La lista
ofrece un filtro explícito entre recursos con calibración existente y recursos
sin calibración.

**Implicancia de diseño:** LLM conoce la existencia de sus propias
calibraciones y usa ese dato sólo para filtrar y presentar la lista. El filtro
no crea una pendiente, no solicita una calibración ni aplica una compuerta de
publicación.

### D-110 — Alerta administrativa por falta total de modelo

**Decisión de Producto:** la indisponibilidad del modelo evaluador único genera
una alerta inmediata al administrador.

**Implicancia de diseño:** LLM registra el incidente y publica la solicitud de
notificación de manera confiable mediante el mecanismo asíncrono ya definido,
con correlación y causa. La alerta permite intervenir sobre la disponibilidad de
proveedores sin que LLM asuma el rol de gobernar cursos, desafíos o bloqueos.

### D-111 — Aviso a docentes ante indisponibilidad de evaluación

**Decisión de Producto:** ante falta total de un modelo utilizable, también se
notifica a los docentes cuyos cursos o desafíos puedan resultar afectados.

**Implicancia de diseño:** LLM determina los destinatarios a partir de las
asociaciones de calibración y la autorización de cursos que recibe de sus
dueños, sin replicar su catálogo completo. La notificación identifica el
recurso afectado y la indisponibilidad, pero no divulga información sensible de
proveedores ni de otros cursos.

### D-112 — Notificación de recuperación operativa

**Decisión de Producto:** cuando vuelve a existir un modelo utilizable, se
notifica la recuperación al administrador y a los docentes afectados por la
indisponibilidad.

**Implicancia de diseño:** el incidente conserva una transición explícita de
abierto a recuperado y enlaza ambos avisos para evitar ambigüedad. La
recuperación informa el restablecimiento de capacidad; no modifica evaluaciones
históricas ni fuerza recalibraciones fuera de las reglas ya establecidas.

### D-115 — Cierre de curso condicionado a scores de IA pendientes

**Decisión de Producto:** un curso no puede cerrarse mientras tenga scores de
uso de IA pendientes de cálculo diferido.

**Implicancia de diseño:** LLM conserva una cola persistente e idempotente de
evaluaciones diferidas y expone el contador de pendientes por curso. El servicio
dueño del cierre consulta ese estado y aplica el bloqueo de RF-IA-34; LLM no
cierra cursos ni modifica la economía del alumno. La cola debe monitorearse por
antigüedad además de cantidad para permitir intervención operativa antes de un
cierre.

### D-116 — Sin excepción administrativa al cierre con pendientes

**Decisión de Producto:** ningún rol, incluido Administración, puede forzar el
cierre de un curso que tenga scores de IA pendientes.

**Implicancia de diseño:** la consulta de pendientes es una precondición dura
del cierre en el servicio que lo gobierna. LLM mantiene el conteo verificable y
la trazabilidad de cada trabajo pendiente, sin exponer una operación de omisión,
vaciado manual ni cierre forzado.

### D-164 — Propuesta: superficie HTTP y congelamiento de campos

**Alcance:** punto 6. Esta es una propuesta de contrato para revisión previa;
no modifica `llm-service.openapi.yaml` ni acuerda aún consumidores. Todas las
rutas públicas quedan bajo `/api/llm/**`, pasan por API Gateway, requieren JWT
M2M con `aud=llm-service`, scopes mínimos por operación y propagan
`traceparent`, `X-Request-Id` e `Idempotency-Key` en cada escritura. Los errores
se expresarán como RFC 7807 con un `codigo` estable.

#### Consulta de estado de calibración

Se conserva el recurso por desafío ya acordado (la variante por curso se
retiró del OpenAPI):

```http
GET /api/llm/courses/{courseId}/challenges/{challengeId}/calibration-status
```

Respuesta propuesta, sin rúbricas, Golden Set, skills, prompts ni contenido
académico:

```json
{
  "registered": true,
  "calibrationValidity": "VALID",
  "evaluatorAvailability": "AVAILABLE",
  "effectiveCalibrationRunId": "uuid | null"
}
```

- `registered=false` indica que LLM no posee un registro de requisito para el
  recurso y no crea ninguno por leerlo.
- `calibrationValidity` propone los valores `NO_ACTIVE`, `VALID`,
  `VERIFICATION_PENDING`, `RECALIBRATION_REQUIRED` y `SECURITY_SUSPENDED`.
- `evaluatorAvailability` propone `AVAILABLE` o `UNAVAILABLE`, separado de la
  validez para distinguir una calibración vigente de un proveedor temporalmente
  indisponible.
- `effectiveCalibrationRunId` es nulo cuando no existe configuración efectiva.
  No se expone una causa técnica del proveedor, secretos ni estados de otros
  cursos.

Esta propuesta ajusta D-81: allí `calibrationState` era un único campo. Se
recomienda sustituirlo por las dos dimensiones anteriores, ya que un solo enum
no puede expresar sin ambigüedad validez y disponibilidad. Esta modificación
queda pendiente de confirmación antes de cualquier OpenAPI.

#### Listado por curso (evita N+1 desde la GUI del profesor)

**Propuesta (2026-09-25):** el servicio que arma la pantalla del profesor
(calibrados vs. no calibrados) no debería tener que llamar
`calibration-status` una vez por desafío. Se propone un tercer recurso, sólo
lectura, agnóstico igual que los dos anteriores:

```http
GET /api/llm/courses/{courseId}/calibration-status/challenges
```

Devuelve, sin filtro por `challenge_id` en la query, **todo lo que LLM ya tiene
registrado** para ese curso (los desafíos que en algún momento se marcaron
`requiresCalibration: true`), cada uno con la misma forma que el recurso
individual:

```json
[
  {
    "challenge_id": "uuid",
    "registered": true,
    "calibrationValidity": "VALID",
    "evaluatorAvailability": "AVAILABLE",
    "effectiveCalibrationRunId": "uuid | null"
  }
]
```

Este endpoint **no resuelve ni necesita conocer el catálogo completo de
desafíos** del curso (D-24, D-79 no cambian): el consumidor sigue siendo el
dueño de saber qué desafíos existen y cuáles requieren calibración; nosotros
sólo evitamos que tenga que pedirnos el estado uno por uno para los que sí
registramos. Un desafío que el consumidor conoce pero que no aparece en esta
lista se interpreta según su propio dominio (no requiere calibración, o no
llegó el evento de alta — eso no lo decide LLM). Igual que los otros dos
recursos de este apartado, no decide elegibilidad ni aplica paginación
definida todavía (queda pendiente de congelar junto con el resto de D-164).

#### Indicadores de scores diferidos

> **Retirado.** `GET /api/llm/courses/{courseId}/deferred-evaluation-summary`
> ya no está en el OpenAPI: se retiró por no tener llamador. Lo que sigue queda
> como registro de la propuesta original.

Se propuso un recurso de sólo lectura para el servicio que gobierna el cierre y
para las vistas autorizadas:

```http
GET /api/llm/courses/{courseId}/deferred-evaluation-summary
```

Respuesta propuesta:

```json
{
  "pending_count": 12,
  "oldest_pending_at": "2026-09-21T18:20:00Z | null",
  "retryExhaustedCount": 1,
  "hasRetryExhausted": true,
  "updated_at": "2026-09-21T18:25:00Z"
}
```

El recurso no devuelve `attempt_id`, alumno, transcripciones ni detalle de una
entrega. `pending_count` incluye `DEFERRED`, `QUEUED`, `RUNNING`, `RETRY_WAIT` y
`RETRY_EXHAUSTED`; sólo `COMPLETED` queda fuera. `oldest_pending_at` es nulo con
contador cero. El dueño del cierre usa el contador, no una operación de
excepción de LLM.

#### Comandos de calibración propuestos

Para evitar que la API replique todo el perfil en cada inicio, la corrida debe
partir de un borrador persistente y privado. Se proponen estos recursos:

| Operación propuesta | Cuerpo final propuesto | Resultado |
|---|---|---|
| `POST /api/llm/courses/{courseId}/calibration-drafts/{draftId}/runs` | Body opcional con `deployment_id` para elegir un modelo ofrecido al curso; si se omite, se usa el predeterminado. El servidor materializa el snapshot del borrador. | `202`, corrida y `Location` de consulta. |
| `POST /api/llm/courses/{courseId}/calibrations/{runId}/activate-preview` | Sin body; `Idempotency-Key`. | `200`, `ActivationPreview`: token de la previsualización y desafíos migrables o bloqueados. |
| `POST /api/llm/courses/{courseId}/calibrations/{runId}/activate` | `preview_token` y `challenge_ids`; `Idempotency-Key`. | `200`, calibración activa. |
| `POST /api/llm/courses/{courseId}/calibration-verifications` | `reason` obligatorio para origen manual; `Idempotency-Key`. | `202`, verificación encolada o reutilizada. |

El `draftId` identifica de manera suficiente el objetivo (`COURSE` o un único
`CHALLENGE`), recursos seleccionados y baseline esperado; por eso no se aceptan
IDs redundantes ni identidad de curso/desafío en el body. Todas las escrituras
requieren `Idempotency-Key`; el servidor rechaza `draftId` ajeno al actor,
`run_id` fuera de curso, preview vencido u obsoleto, baseline cambiado y una
lista de migración que contenga desafíos bloqueados.

**Decisiones que deben congelarse antes de editar OpenAPI:** nombres definitivos
de recursos, scopes por operación, las dos dimensiones del estado, enum de
validez, forma y paginación del listado por curso, forma exacta del preview,
semántica de `reason`, paginación del futuro detalle administrativo y
consumidores autorizados del resumen de pendientes.

### D-165 — Propuesta: eventos propios, outbox y mensajes a Notificaciones

**Alcance:** punto 7. Esta propuesta no modifica el AsyncAPI actual ni el
contrato de `notification-service`; enumera eventos que requieren acuerdo de
consumidores antes de publicarse.

**Reglas propuestas de publicación:** todo hecho se inserta en una outbox local
en la misma transacción que su cambio de estado. Un relay lo publica a Kafka de
forma at-least-once. Cada mensaje usa el envelope de plataforma vigente
(`contratos-kafka` de Notificaciones, resumido en `KAFKA_EVENT_STANDARD.md`):

```text
event_id, event_type (MAYÚSCULAS_CON_GUION_BAJO, inglés), event_version=1, timestamp, producer="tema-07-llm-service", payload
```

`traceparent` y `X-Request-Id` viajan exclusivamente en headers Kafka. El
relay no reconstruye ni altera la correlación original. Un consumidor deduplica
por `event_id`; LLM aplica la misma regla al consumir eventos ajenos. No se
asume orden entre topics: cada evento se particiona por el identificador de su
agregado (`course_id`, `challenge_id`, `attempt_id` o `incident_id` según el caso).
No se crean tópicos nuevos: por la regla "un dominio = un tópico" de
`contratos-kafka`, todos estos eventos van por `llm.events` (asignado a nuestro
dominio, todavía no creado en el broker compartido) y se distinguen por
`event_type`.

**Un evento por hecho, no un evento por consumidor** (`KAFKA_EVENT_STANDARD.md`
§7): la versión anterior de esta tabla proponía un evento de dominio y,
además, un evento separado sólo para que `notification-service` reaccionara al
mismo hecho. Eso duplica el mismo hecho de negocio en dos eventos y el estándar
lo prohíbe explícitamente. `notification-service` se suscribe directamente a
los eventos de dominio de abajo, igual que cualquier otro consumidor, y decide
él mismo destinatarios y severidad — no le pre-calculamos un
`recipientScope`, porque esa es una decisión de su dominio, no del nuestro.

**Eventos de LLM publicados; falta acordar el consumo de Notificaciones:**

| Topic | `event_type` | Hecho | `payload` mínimo | Consumidor previsto |
|---|---|---|---|---|
| `llm.events` | `CALIBRATION_ACTIVATED` | Una activación fue creada o reemplazó la previa. | `activation_id`, `scope`, `course_id`, `challenge_id` nullable, `calibration_run_id`, `occurred_at`. | Servicios que consultan o proyectan disponibilidad; `notification-service`. |
| `llm.events` | `CALIBRATION_SUSPENDED` | Una activación dejó de ser apta por cambio de rúbrica, Golden Set, skills o vencimiento. | `activation_id`, `scope`, `course_id`, `challenge_id` nullable, `reason_code` (`NEW_RUBRIC_VERSION` \| `NEW_GOLDEN_SET_VERSION` \| `TIME_LIMIT_EXCEEDED` \| `SKILLS_CHANGED` \| `MODEL_IDENTITY_CHANGED`), `occurred_at`. | Consumidores de estado y `notification-service` (suscripción directa). |
| `llm.events` | `SCORE_CALCULATED` | Se completó el único score de un intento. | Ya definido en el AsyncAPI: `attempt_id`, `course_cohort_id`, `learner_id`, `rubric_version_id`, `rubric_kind`, `score`, `dimensions` (mapa de enteros 0-100 para N dimensiones) y `evaluator` (US #368). | `practice-service`. |
| `llm.events` | `SCORE_DEFERRED` | Un score pasa a diferido o cambia su causa. | Ya definido en el AsyncAPI actual: `attempt_id`, `course_cohort_id`, `learner_id`, `reason`, `retry_from`. | `practice-service` y quien controla el cierre; por confirmar. |
| `llm.events` | `SCORE_DEFERRED_RETRY_EXHAUSTED` | Un pendiente alcanza el límite de reintentos. | `evaluationId`, `course_id`, `challenge_id`, `attempt_id`, `attempt_count`, `occurred_at`. | `notification-service` (suscripción directa) y operación; por confirmar. |
| `llm.events` | `EVALUATOR_UNAVAILABLE` / `EVALUATOR_RECOVERED` | Se abre o recupera una indisponibilidad total del evaluador. | `incident_id`, `deployment_id`, `reason_code`, `affectedCourseIds` sólo si se acuerda, `occurred_at`. | `notification-service` (suscripción directa); por confirmar. |

`CALIBRATION_APPROVED` y `CALIBRATION_OUT_OF_TOLERANCE` (definidos e
implementados en el AsyncAPI 9.9.0, topic `llm.events`) no equivalen a
`CALIBRATION_ACTIVATED`: los primeros confirman PAR-14 de una corrida; el
segundo cambia el puntero de activación efectiva. Tampoco una suspensión
equivale a una falla técnica de corrida. Los cuatro se mantienen como
`event_type` distintos dentro del mismo topic, ramificando por `event_type` al
consumir (igual que ya se hace en `llm.events` con `SCORE_CALCULATED` /
`SCORE_DEFERRED`).

Cada `CALIBRATION_ACTIVATED` y `CALIBRATION_SUSPENDED` lleva un `event_id` UUID
determinista por `(activation_id, event_type)`. `activation_id` es una identidad durable distinta: la suspensión
reutiliza la identidad de la activación y una reactivación histórica crea una
nueva. Los consumidores afectados son los servicios que proyectan disponibilidad
y `notification-service` (suscripción directa); deben deduplicar por `event_id`,
no por curso y corrida. Los eventos históricos ya entregados no se reemiten; las
activaciones vigentes reciben un `activation_id` al aplicar V133 y los consumidores
reconcilian ese estado consultando la API. Las filas pendientes del formato previo
conservan topic, payload y `event_id` antiguos: deben agotarse antes de activar
consumidores del contrato nuevo o estos deben tolerar explícitamente el formato legado.

Con Notificaciones falta confirmar la suscripción a estos eventos y su tratamiento
de severidad, destinatarios y DLQ. El topic `llm.events` y los `reason_code` están
definidos en el AsyncAPI vigente.

