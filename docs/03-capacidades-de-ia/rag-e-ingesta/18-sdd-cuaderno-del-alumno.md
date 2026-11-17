# 18 — SDD: Cuaderno del alumno (NotebookLM por curso)

> Diseño por fases del cuaderno de estudio del alumno: una página de solo chat, por curso, donde el
> alumno elige sobre qué fuentes conversa con el agente del curso y suma material propio.
> Cubre `llm-service` (este repo) y el monolito Angular (`2026-PIV-TPI-FE`).

## 1. Metadatos

- **Capacidad:** Agente del curso / RAG. Extiende el chat 1 a 1 del agente (OpenAPI 4.64.0).
- **Rama:** `feature/notebook-del-alumno` → PR contra `develop`.
- **Estado:** diseño aprobado. **F1, F2, F3, F5 y F7 (backend) implementadas en esta rama**; F4 (página del
  cuaderno, y el selector de conversaciones de F5) vive en el frontend y F6 queda pendiente de la prueba
  de punta a punta. Las migraciones de §7.2 y F5 y el contrato de §6 fueron **aprobados por la dueña del
  servicio el 2026-11-16** (AGENTS.md §3). Cualquier tabla, columna o ruta fuera de lo descripto acá vuelve a
  requerir aprobación.
- **Contrato base:** OpenAPI 4.82.0 (F1 lo lleva a 4.85.0; F7 a 4.89.0). Última migración en `develop`: V265.
- **F7 (notas propias):** migración V273 y contrato 4.89.0 aprobados por la dueña del servicio el 2026-11-16.

## 2. Decisiones tomadas (2026-11-16)

| # | Decisión |
|---|---|
| D1 | El cuaderno **extiende el agente del curso** (`/courses/{courseId}/agent/chat`). No es un producto nuevo: mismo agente, misma cuota, mismo cobro |
| D2 | El material que sube el alumno **es propio de él**: no lo ve el docente, ni otros alumnos, ni lo usan el tutor, el generador, el corrector ni las menciones al @agente |
| D3 | `llm-service` recibe el archivo, lo indexa en **tablas propias** y **descarta el binario**. No interviene Cursos |
| D4 | Fuentes propias: **archivos, links y videos de YouTube**, los mismos formatos que el material del curso. Repositorios quedan fuera hasta que se confirmen |
| D5 | Indexar es **gratis** para el alumno (embeddings con el modelo local). Lo que consume es la **generación de la respuesta**. La cuota diaria del chat del agente sube un 25 % |
| D6 | Un curso sin IA **no accede** al cuaderno |
| D7 | El agente **charla** y tiene tono pedagógico, pero los **contenidos los responde solo con las fuentes elegidas**; si no alcanzan, lo dice |
| D8 | Fuentes del curso agrupadas por **unidad**; las propias en **«Mis fuentes»**, organizables con **etiquetas** |
| D9 | Tope de **20 MB por archivo** y **10 fuentes propias por cuaderno**. Las citas muestran la fuente y su fragmento, sin visor del documento |
| D10 | Backend y frontend se documentan en este único archivo |

### Puntos cerrados en la segunda ronda (2026-11-16)

| # | Punto | Decisión |
|---|---|---|
| P1 | Cuota diaria | **40 preguntas** (`llm.agent.chat.daily-quota`), una sola cuota compartida entre la burbuja y el cuaderno |
| P2 | Curso con IA pero sin cobro de créditos activo (ver §5) | El cuaderno funciona y lo limita solo la cuota diaria, igual que hoy la burbuja |
| P3 | Varias conversaciones | Sí, en una fase propia (F5): el modelo lee los últimos 6 mensajes, y separar por tema evita que una conversación contamine a otra |
| P4 | Etiquetas | Solo sobre fuentes propias. Las del curso ya están ordenadas por unidad |
| P5 | Dónde espera el archivo entre la subida y el worker | Tabla temporal en Postgres que se borra al terminar (§7.3). Funciona con cualquier cantidad de réplicas |
| P6 | Cierre de la cohorte | Al archivarse la cohorte **se borran las fuentes propias** de todos sus alumnos, con sus fragmentos, bytes temporales y etiquetas (§7.8) |

## 3. Estado actual

### 3.1 RAG del curso

- **Almacenamiento:** Postgres + pgvector. `rag_documents` (por `course_cohort_id`), `rag_chunks`
  (`vector(768)`, HNSW, más índice léxico V142), `rag_material_documents` (material de Cursos ↔
  documento, uno activo por material), `rag_material_sections` (material → sección),
  `rag_ingestion_jobs` (cola con `SKIP LOCKED`).
- **Binarios:** son de Cursos. `llm-service` guarda una copia de staging en disco hasta 24 h.
- **Un índice, muchos consumidores:** tutor, agente (mención y chat), `/rag/chat` M2M, generador
  teórico y corrector de abiertas leen `findActiveByCourse`. No hay noción de dueño alumno.
- **Corpus aislado existente:** el Centro de Ayuda usa `help_manuals` / `help_manual_chunks` (V220).

### 3.2 Ciclo de vida del material del curso

1. El docente crea el material en Cursos; el FE sube los bytes con URL prefirmada y confirma.
2. Cursos publica `COURSE_MATERIAL_PUBLISHED` (`FILE`, `LINK`, `VIDEO`, `REPOSITORY`, `SECTION`).
3. `CourseMaterialListener` valida, deduplica y encola (`QUEUED`).
4. `RagIngestionJobWorker` toma el job (`RUNNING`): descarga (hash, firma, 20 MB), extrae
   (Tika/PDFBox, HTML, subtítulos de YouTube), controla calidad, fragmenta (1000/200) y vectoriza
   por el AI Gateway.
5. Publica `MATERIAL_INDEXED` o `MATERIAL_INDEXING_FAILED` con motivo, sub-motivo y `humanHint`
   (`MaterialFailureDiagnosticResolver`). Reintentos: 30 s, 2 min, 5 min; máximo 4.
6. Versiones: `QUEUED → RUNNING → READY → ACTIVE → RETIRED`. Retiro por `COURSE_MATERIAL_RETIRED`
   o por el docente.

Lo que ve cada alumno lo resuelve `StudentMaterialScope`: secciones disponibles por fecha, grupo y
visibilidad según Cursos; si Cursos no responde, el alumno queda sin material.

### 3.3 Chat del agente (base del cuaderno)

- `GET /courses/{courseId}/agent/chat`: disponibilidad, preguntas restantes, últimos 50 mensajes.
- `GET .../agent/chat/materials`: fuentes del curso con `id`, `name`, `unit`.
- `POST .../agent/chat/messages`: `text` y `document_ids`; idempotente por `Idempotency-Key`.
- Respuesta clasificada en `material`, `course_topic`, `small_talk`, `off_topic`; citas solo en
  `material`. Un hilo único por alumno y curso (`agent_chat_messages`, V212).
- FE: burbuja flotante `course-agent-chat`, con checkboxes por unidad y avisos de cuota y saldo.

## 4. Brecha

| Falta | Dónde |
|---|---|
| Fuentes con dueño alumno: tablas, subida, cola, estados, errores | BE, con migración |
| Recuperación sobre fuentes del curso + propias, con aislamiento | BE |
| Modo de respuesta estricto y pedagógico | BE (prompt) |
| Etiquetas | BE + FE |
| Página completa con layout NotebookLM | FE |
| Varias conversaciones | BE (migración) + FE |

## 5. Créditos y cuota

- La autoridad es el ledger en USD; los créditos son su presentación (`CREDITS_V1`, 100.000 por
  USD). ADMIN fija la bolsa de la cohorte, el docente la reparte, el alumno consume.
- El chat del agente ya pasa por `MultidomainBudgetGate` con el flujo `AGENT_CHAT`: reserva antes
  de enviar y liquida por costo real. Sin saldo: 429 `LLM_AI_BALANCE_EXHAUSTED`.
- **«Sin cobro activo»** significa que la cohorte no está en `ENFORCE` o que `AGENT_CHAT` no está
  en `llm.gateway.economy.multidomain.flows`. Hoy ambos vienen apagados por defecto. En ese caso
  el chat no descuenta créditos y solo lo frena la cuota diaria. Es distinto de «curso sin IA».

Reglas del cuaderno:

| Situación | Comportamiento |
|---|---|
| Curso sin IA (`CourseAiGuard` no permite) o agente apagado | 409 `LLM_AGENT_CHAT_UNAVAILABLE` en todas las rutas del cuaderno; el FE no muestra la entrada |
| Curso con IA, cobro activo | Cada pregunta reserva y liquida créditos con el flujo `AGENT_CHAT` existente, sin flujo nuevo |
| Curso con IA, cobro no activo | Solo cuota diaria (P2) |
| Subir e indexar una fuente propia | No consume créditos ni preguntas. Se atribuye como costo institucional de la cohorte |
| Pregunta rechazada antes del modelo (sin fuentes, guardarraíl) | No gasta pregunta ni créditos, como hoy |

Supuesto de D5: la cohorte vectoriza con el modelo local. Si una cohorte usa embeddings externos,
indexar tiene un costo físico que paga la institución, no el alumno; lo acotan los topes de D9.

## 6. Contrato (aditivo, OpenAPI 4.85.0 en F1)

Todas bajo `/api/llm/courses/{courseId}/agent/notebook`, solo para el alumno activo del curso, con
los permisos existentes `llm.conversation.read` / `llm.conversation.write` (no se piden permisos
nuevos a Identity). Errores en RFC 7807.

| Método y ruta | Uso |
|---|---|
| `GET /` | `available`, `remaining_questions`, `daily_quota`, límites (`max_own_sources`, `max_file_bytes`, tipos aceptados) |
| `GET /sources` | Fuentes del curso por unidad y fuentes propias con estado, etiquetas y, si falló, el mensaje |
| `POST /sources/files` (multipart, `Idempotency-Key`) | Sube un archivo. 202 con la fuente en `QUEUED` |
| `POST /sources/links` (`url`, `Idempotency-Key`) | Suma un link o un video de YouTube. 202 |
| `GET /sources/{sourceId}` | Estado de una fuente propia |
| `PATCH /sources/{sourceId}` | Renombrar y asignar etiquetas |
| `POST /sources/{sourceId}/retry` | Reintenta una fuente fallida reintentable |
| `DELETE /sources/{sourceId}` | Borra la fuente y sus fragmentos |
| `GET`/`POST`/`PATCH`/`DELETE /labels` | Etiquetas del cuaderno |

Cambios aditivos en lo existente:

- **Ruta propia para preguntar:** `POST .../agent/notebook/messages` (mismo cuerpo, `Idempotency-Key`,
  cuota, cobro e historial que el chat). Reemplaza la idea inicial de un `mode: "notebook"` en
  `POST .../agent/chat/messages`: así la burbuja no cambia en nada y el cuaderno se enciende y
  apaga por separado. F3 le suma `own_source_ids` (hasta 10).
- El historial del cuaderno se lee con `GET .../agent/notebook/messages` (comparte mensajes, cuota y cobro con el chat; `GET .../agent/chat` sigue devolviendo la conversación por defecto).
- Las citas suman `origin` (`course` | `own`).
- F5 suma `conversation_id` y las rutas `/conversations` (OpenAPI 4.88.0).
- F7 suma `POST /sources/notes`, `GET` y `PUT /sources/notes/{sourceId}`, `kind: note` y `limits.max_note_chars`
  (OpenAPI 4.89.0). Borrar una nota usa el `DELETE /sources/{sourceId}` existente.

Códigos nuevos: `LLM_NOTEBOOK_SOURCE_LIMIT_REACHED` (409), `LLM_NOTEBOOK_SOURCE_NOT_FOUND` (404,
también para fuentes de otro alumno), `LLM_NOTEBOOK_SOURCE_NOT_RETRYABLE` (409),
`LLM_NOTEBOOK_UNSUPPORTED_SOURCE` (422), `LLM_NOTEBOOK_FILE_TOO_LARGE` (413).

Sin cambios de AsyncAPI: el cuaderno no publica ni consume eventos.

## 7. Diseño de backend

### 7.1 Paquetes

- `domain/notebook`: `NotebookSource`, `NotebookSourceState`, `NotebookSourceKind` (`FILE`, `LINK`,
  `VIDEO`), `NotebookLimits`, `NotebookLabel`, `NotebookFailure`. Sin Spring ni JDBC.
- `application/service/notebook`: `NotebookSourceService`, `NotebookLabelService`,
  `NotebookRetrieval`, `NotebookFailureMessages`.
- `application/worker`: `NotebookIngestionWorker`.
- `application/port/out`: `NotebookSourcePort`, `NotebookChunkSearchPort`, `NotebookUploadPort`.
- `adapter/in/web/agent`: `NotebookController`, `NotebookSourceController`, DTO `record`.
- `adapter/out/persistence/notebook`: adaptadores JDBC.

### 7.2 Migración propuesta (requiere aprobación; número a fijar contra `develop`)

| Tabla | Contenido |
|---|---|
| `llm.notebook_sources` | `id`, `organization_id`, `course_cohort_id`, `learner_id`, `kind`, `name`, `source_url`, `media_type`, `size_bytes`, `content_hash`, `state`, `failure_code`, `attempts`, `next_attempt_at`, `claim_token`, `claimed_until`, `chunk_count`, `embedding_model`, `request_id`, `traceparent`, fechas |
| `llm.notebook_source_chunks` | `source_id` (FK con `ON DELETE CASCADE`), `course_cohort_id`, `learner_id`, `page_number`, `chunk_index`, `content`, `embedding vector(768)`, columna léxica; índice HNSW e índice por `(course_cohort_id, learner_id)` |
| `llm.notebook_source_uploads` | `source_id` (PK, FK), `bytes BYTEA`. Se borra al llegar a un estado terminal (P5) |
| `llm.notebook_labels` | `id`, `course_cohort_id`, `learner_id`, `name`, `color`; único por alumno, curso y nombre |
| `llm.notebook_source_labels` | `source_id`, `label_id` |

`course_cohort_id` es la clave de partición en fuentes y fragmentos. Solo tablas nuevas: ninguna
tabla existente cambia en F2.

### 7.3 Ingesta de una fuente propia

1. El controller valida alumno activo, curso con IA, tope de 10 fuentes y tamaño declarado.
2. Archivo: se valida firma y tipo (`DocumentUploadValidator`, `FileSignatures`), se guarda la fila
   en `QUEUED` y los bytes en `notebook_source_uploads`. Link o video: se valida la URL con
   `OutboundUrlGuard` y se guarda la fila. Responde 202.
3. `NotebookIngestionWorker` toma la fuente con `SKIP LOCKED` y token de claim, y reutiliza los
   puertos existentes: `DocumentExtractionPort`, `UrlExtractionPort`, `VideoTranscriptPort`,
   `TextChunker`, `ChunkSanitizer`, `IngestionQualityEvaluator`, `EmbeddingInvocationService`.
4. Persiste fragmentos y pasa a `READY`; borra los bytes temporales.
5. Ante un fallo clasifica con `RagJobFailureClassifier`: reintenta con el backoff vigente o
   termina en `FAILED` con `failure_code`.

Estados: `QUEUED → RUNNING → READY`, o `FAILED`. Un duplicado (mismo `content_hash` o URL del
mismo alumno y curso) responde la fuente existente.

### 7.4 Mensajes de error al alumno

`NotebookFailureMessages` traduce el código interno a un texto en lenguaje natural y dice si
conviene reintentar. Parte de los textos de `MaterialFailureDiagnosticResolver`, reescritos para
el alumno. El detalle técnico va solo al log.

| Código | Mensaje | Reintento |
|---|---|---|
| `DOCUMENT_PASSWORD_PROTECTED` | «El archivo está protegido con contraseña. Subí una copia sin contraseña.» | No |
| `INVALID_FILE` | «No pudimos leer el archivo. Puede estar dañado o no ser del tipo que indica su extensión.» | No |
| `UNSUPPORTED_MEDIA_TYPE` | «Este tipo de archivo no se puede usar como fuente. Probá con PDF, Word, PowerPoint, Excel, texto o Markdown.» | No |
| `SIZE_LIMIT_EXCEEDED` | «El archivo pesa más de 20 MB. Probá dividirlo o comprimirlo.» | No |
| `IMAGE_WITHOUT_TEXT` / `QUALITY_CHECK_FAILED` | «El documento casi no tiene texto legible. Si es un escaneo o fotos, necesitamos una versión con texto.» | No |
| `PPT_SLIDES_LOW_TEXT` | «La presentación tiene muy poco texto. Lo que está en imágenes no se puede leer.» | No |
| `TRANSCRIPT_UNAVAILABLE` / `VIDEO_DISABLED` | «El video no tiene subtítulos disponibles, así que no podemos leer lo que dice.» | No |
| `SPA_REQUIRES_JAVASCRIPT` | «No pudimos leer esa página porque carga su contenido de forma dinámica. Probá copiar el texto en un archivo.» | No |
| `SOURCE_UNREACHABLE` | «No pudimos abrir el enlace. Revisá que la dirección sea correcta y que la página sea pública.» | Sí |
| `SOURCE_ACCESS_DENIED` | «La página pide iniciar sesión o no permite el acceso. Solo podemos leer contenido público.» | No |
| `EMBEDDING_UNAVAILABLE` / otros | «Tuvimos un problema de nuestro lado al procesar la fuente. Tu archivo está bien: probá de nuevo en unos minutos.» | Sí |

### 7.5 Recuperación y respuesta

- `NotebookRetrieval` busca en las fuentes del curso elegidas (camino actual, `TutorRagContextPort`)
  y en las propias elegidas (`NotebookChunkSearchPort`, siempre filtrando por cohorte **y** alumno
  en SQL), une por puntaje y aplica la `SupportPolicy` vigente.
- Los puntajes son comparables solo si ambos corpus usan el mismo modelo de embeddings: cada fuente
  guarda `embedding_model`; una fuente indexada con otro modelo se marca para reindexar y no
  participa hasta entonces.
- `AgentChatService.visible(...)` suma las fuentes propias vigentes al conjunto visible, para no
  ocultar turnos que las citan.
- Modo `notebook` (D7), con prompt propio en `prompts/agent/`:
  - Saludos y charla breve: permitidos (`small_talk`).
  - Contenidos: solo con los fragmentos recuperados, con citas (`material`).
  - Tema del curso que las fuentes elegidas no cubren: no responde con conocimiento general; lo
    dice y sugiere reformular o sumar fuentes (`course_topic`).
  - Tono pedagógico: explica paso a paso, pide al alumno que lo intente antes de dar la solución
    completa y cierra con una pregunta de comprobación o sugerencias de seguimiento.
  - Sin tipos de respuesta nuevos: no hace falta tocar el `CHECK` de `reply_kind`.
- El texto de las fuentes propias pasa por `ChunkSanitizer`, como el material del curso.

### 7.6 Seguridad

- Toda ruta resuelve al alumno desde la sesión (`ActiveStudentAuthorization`), nunca desde
  parámetros. Una fuente ajena responde 404.
- Links: `OutboundUrlGuard` y `OutboundAllowlist` contra SSRF; profundidad 0.
- Los logs no incluyen texto del alumno, contenido de fuentes ni prompts.
- `traceparent` y `X-Request-Id` se guardan en la fuente y se propagan al worker.

### 7.7 Configuración

`llm.agent.notebook.enabled` (apagado por defecto), `llm.agent.notebook.max-own-sources=10`,
`llm.agent.notebook.max-file-bytes=20971520`, `llm.agent.notebook.worker-delay-ms` (F2), `llm.agent.notebook.reindex-delay-ms=30000` (F3) y
`llm.agent.chat.daily-quota=40`. El cuaderno solo responde si también está encendido el chat.

### 7.8 Borrado al cerrar la cohorte

- Disparador: el evento `COURSE_COHORT_ARCHIVED` que `CourseMaterialListener` ya consume para
  retirar el material del curso. No hace falta contrato nuevo con Cursos.
- En la misma transacción del evento se encola el borrado; un worker elimina por lotes las filas
  de `notebook_sources` de la cohorte (la cascada se lleva fragmentos, bytes y asignaciones de
  etiquetas) y luego las etiquetas. Es idempotente: reprocesar el evento no falla.
- Las fuentes en `QUEUED` o `RUNNING` se cancelan: el worker de ingesta valida su claim antes de
  persistir y descarta el trabajo de una fuente borrada.
- El historial de mensajes se conserva. Los turnos que citan fuentes borradas dejan de mostrarse,
  por la regla de visibilidad vigente.
- Una cohorte archivada no acepta subidas nuevas.

## 8. Diseño de frontend (`2026-PIV-TPI-FE`)

Ruta `/courses/:cohortId/notebook`, con `cohortStudentGuard` y `cohortAiEnabledGuard`, entrada en
el menú del alumno. La burbuja se oculta en esta ruta.

```
┌──────────────────────────┬──────────────────────────────────────────────┐
│ Fuentes         [+ Sumar]│ Cuaderno de <curso>            Créditos · 12/40│
│ [x] Seleccionar todas    │                                              │
│ ▾ Unidad 1               │   mensajes del alumno y del agente           │
│   [x] Apunte 1.pdf       │   respuesta con citas [1] [2]                │
│   [ ] Video intro        │        └ al abrir: fuente + fragmento        │
│ ▾ Unidad 2               │                                              │
│ ▾ Mis fuentes   (3/10)   │                                              │
│   filtros: #parcial #tp  │                                              │
│   [x] resumen.docx #parcial                                             │
│   [ ] paper.pdf  ⏳ procesando                                          │
│   [!] escaneo.pdf  No pudimos leer…                                     │
│                          │ [ Preguntá sobre 4 fuentes…          ] [➤]  │
└──────────────────────────┴──────────────────────────────────────────────┘
```

| Pieza | Ubicación | Rol |
|---|---|---|
| `course-notebook-page` | `features/courses/pages/` | Contenedor: estado, recursos HTTP |
| `notebook-sources-panel` | `features/courses/ui/` | Grupos por unidad, «Mis fuentes», seleccionar todas |
| `notebook-source-item` | `ui/` | Checkbox, estado, mensaje de error, menú (renombrar, etiquetas, reintentar, borrar) |
| `notebook-add-source-modal` | `ui/` | Pestañas archivo / link o video; valida tamaño y tipo antes de subir |
| `notebook-label-filter` | `ui/` | Chips de etiquetas |
| `notebook-chat` | `ui/` | Log, compositor, avisos de cuota, saldo y sin fuentes |
| `notebook-citation` | `ui/` | Chip numerado con popover: fuente y fragmento |
| `notebook.service`, `notebook.models`, `notebook.state` | `data-access/` | HTTP con `httpResource`, mutaciones, estado con signals |

- Pregunta con `NotebookService.ask` (`POST .../agent/notebook/messages`, §6); no toca `agent-chat.service`. Reutiliza los modelos de mensaje, `groupSourcesByUnit` y los avisos existentes.
- Mientras haya fuentes en `QUEUED` o `RUNNING`, el panel reconsulta `GET /sources` cada pocos
  segundos y se detiene al quedar todas en estado final.
- Pantallas angostas: el panel de fuentes pasa a un drawer.
- Componentes de `@2026-p4-fe/ui`, textos por i18n, código en inglés, standalone, signals, OnPush,
  control flow nativo.

### 8.1 SDD de frontend (detalle)

**Repo y rama:** `2026-PIV-TPI-FE`, `feature/course-notebook` → PR (borrador) contra `develop`. Código,
comentarios y nombres en inglés; textos al usuario por i18n en `es.json`, `en.json` y `pt.json` (las claves del cuaderno van en los tres; el FE verifica si un test exige paridad).

**Reglas que aplican** (`AGENTS.md` del FE): standalone, `inject()`, signals `readonly`, OnPush, control
flow nativo, sin `NgModule`; componentes solo de `@2026-p4-fe/ui`; CSS propio con tokens `--tpi-*`;
accesibilidad WCAG 2.2 AA; cada fallo de request lo cuenta una sola vez (la pantalla, no el toast:
las llamadas son `QUIET`); sin `localStorage` salvo preferencias (fuentes destildadas, como hoy).

**Estructura**

```
features/courses/
  data-access/
    notebook.models.ts        tipos del contrato (§6) y constantes de límites
    notebook.service.ts       httpResource para lecturas, Observables para mutaciones
    notebook-upload.ts        validación local de tamaño y tipo antes de subir
  ui/course-notebook/
    notebook.state.ts         señales y reglas, sin HTTP (como AgentChatState)
    notebook-sources-panel/   notebook-source-item/  notebook-add-source-modal/
    notebook-label-filter/    notebook-chat/          notebook-citation/
  pages/course-notebook-page/ contenedor, ruta y recursos
```

**Contrato de tipos (`notebook.models.ts`)**

- `NotebookInfo`: `available`, `remainingQuestions`, `dailyQuota`, `limits` (`maxOwnSources`,
  `maxFileBytes`, `acceptedTypes`).
- `NotebookSource`: `id`, `name`, `origin` (`course` | `own`), `unit` (curso), `kind`, `state`
  (`queued` | `running` | `ready` | `failed`), `labels`, `failure` (`message`, `retryable`) y
  `chunkCount`. Solo las propias tienen `state`, `labels` y `failure`.
- `NotebookLabel`: `id`, `name`, `color`.
- Citas: se extiende el `AgentCitation` compartido de `shared/agent` con `origin?: 'course' | 'own'` (aditivo, la burbuja lo ignora). El backend manda un único `CitationView` (`document_id`, `document_name`, `page_number`, `excerpt`, `origin`); `origin` viene siempre, `course` por defecto. Una cita `own` puede apuntar a una fuente ya borrada: el historial la conserva.
- Constantes: `NOTEBOOK_MAX_OWN_SOURCES = 10`, `NOTEBOOK_MAX_FILE_BYTES = 20 * 1024 * 1024`.
- Los límites reales vienen de `GET /`; las constantes son el valor por defecto mientras carga.

**Servicio.** Todas las rutas bajo `/llm/courses/{cohortId}/agent/notebook`, con `SKIP_ERROR_TOAST`.
`info()` y `sources()` son `httpResource`; la subida usa `FormData` con `Idempotency-Key`; preguntar
es `NotebookService.ask` contra `POST .../agent/notebook/messages` (`text`, `document_ids`, `own_source_ids`, y `conversation_id` desde F5); no hay `mode: 'notebook'`. El historial se lee con `GET .../agent/notebook/messages` (con `conversation_id` opcional desde F5).

**Estado (`NotebookState`).** Señales: fuentes del curso y propias, selección, etiqueta activa,
borrador, mensajes, `sending`, `failure`. Reglas puras y testeadas:

- Selección: se guarda lo **destildado** (una fuente nueva entra tildada). Una fuente propia
  `queued`, `running` o `failed` no se puede tildar ni se envía.
- `documentIds` (curso) y `ownSourceIds` (propias) se calculan por separado; `undefined` en el primero
  solo mientras todas las del curso estén tildadas y no haya propias elegidas.
- `canSend`: hay al menos una fuente lista tildada, hay preguntas, no está enviando y hay texto.
- `polling`: hay alguna propia en `queued` o `running`; el contenedor reconsulta cada 3 s con un tope
  de 10 minutos y se detiene al quedar todas en estado final o al salir de la ruta.
- Fallos de la pregunta: mismo mapeo que `agentChatFailure`, más `sourcesNotReady`.
- Fallos de la subida: tope de fuentes (409), archivo grande (413), tipo no soportado (422),
  duplicado (se muestra la existente), de red (reintento con la misma clave).

**Mensajes de error de fuentes.** Los textos de §7.4 llegan en el campo `failure.message` ya en
lenguaje natural; el FE los muestra tal cual junto al botón «Reintentar» si `retryable`. Para errores
de la subida misma (antes de que exista la fuente) el FE usa claves i18n propias, nunca el `detail`
del backend.

**Rutas y navegación.** `notebook` dentro de `:cohortId` en `courses.routes.ts`, con
`cohortStudentGuard` y `cohortAiEnabledGuard`; entrada en el menú del alumno de la cohorte. La burbuja
del agente se oculta en esa ruta (`agentChatVisibleAt` ya es una lista de inclusión: la ruta nueva no
la muestra).

**Accesibilidad.** Panel de fuentes como `role="group"` con `fieldset` por unidad; estado de cada
fuente con texto, no solo color; el log del chat con `aria-live="polite"`; la cita se abre con
teclado (botón) y se cierra con Escape; en pantallas angostas el panel es un `GenericDrawer`.

**Pruebas (Vitest).** Estado (reglas arriba), mapeo de errores, validación de subida, servicio
(rutas, cabeceras, cuerpo `document_ids`/`own_source_ids`), componentes (checkbox, estados, citas,
avisos) y diccionarios `es`/`en`/`pt`. Mock server con el contrato de §6 para trabajar antes de F2.

**Orden de implementación FE:** 1) modelos, servicio y estado con pruebas; 2) página, ruta y panel con
las fuentes del curso (necesita F1); 3) chat con citas; 4) subida, estados y etiquetas (necesita F2);
5) conversaciones (necesita F5; contrato en OpenAPI 4.88.0).

## 9. Fases

### F0 — Preparación

- Verificar que el Gateway enruta `/api/llm/courses/**` sin cambios y que acepta multipart de 20 MB.
- **Sale:** contrato 4.82.0 redactado y número de migración reservado.

### F1 — Cuaderno sobre el material del curso (BE, sin migración) · implementada

- `GET /agent/notebook`, `GET /agent/notebook/sources` (solo fuentes del curso, con `kind`) y
  `POST /agent/notebook/messages`, en `NotebookController`.
- `AgentChatService.ask(..., notebook)` elige `AgentPromptBuilder.NOTEBOOK_SYSTEM_PROMPT` (estricto con
  las fuentes y pedagógico) y un aviso propio (`AgentReply.NOT_IN_SOURCES_NOTICE`) para el tema del
  curso que las fuentes no cubren, en lugar del de «conocimiento general».
- `NotebookSettings` (`llm.agent.notebook.*`), apagado por defecto. Cuota diaria a 40.
- **Pruebas:** unitarias del prompt y del controller; 200, 409 (curso sin IA), 422 (sin fuentes),
  429 (cuota y saldo). La burbuja sin `mode` responde igual que antes.

### F2 — Fuentes propias (BE, con migración) · implementada

- Tablas de §7.2, subida de archivos, links y videos, worker, estados, borrado y reintento.
- Borrado al archivarse la cohorte (§7.8).
- Mensajes de §7.4.
- **Pruebas:** dominio puro; IT con Testcontainers de la cola, el claim y el borrado en cascada;
  202, 409 (tope), 413, 422, 404 (fuente ajena); cada código de fallo con su mensaje;
  `COURSE_COHORT_ARCHIVED` borra las fuentes de la cohorte y solo de esa, también reprocesado.

### F3 — Recuperación combinada, citas y etiquetas (BE) · implementada

- `own_source_ids`, `NotebookRetrieval`, `origin` en las citas, visibilidad del historial.
- CRUD de etiquetas y asignación.
- **Pruebas:** IT de aislamiento (un alumno nunca recupera fragmentos de otro ni de otra cohorte;
  tutor, generador, corrector y menciones no ven fuentes propias); admisión económica con
  `AGENT_CHAT`; indexar no reserva ni liquida.

Notas de implementación (2026-11-16):

- `NotebookRuntime` agrupa la recuperación combinada y las fuentes propias listas para que el chat
  del agente dependa de una sola pieza; `NotebookSelection` resuelve qué fuentes entran en cada
  pregunta y `AgentChatHistory` la visibilidad del historial.
- La búsqueda de fuentes propias vive en `llm.notebook_source_chunks` y usa
  `OPERATOR(llm.<=>)`, porque la extensión `vector` se crea en el esquema `llm`.
- Cobertura: `NotebookRetrievalTest`, `NotebookRuntimeTest`, `NotebookLabelServiceTest`,
  `JdbcNotebookLabelsTest`, `JdbcNotebookChunkSearchTest`, `NotebookRetrievalIT` y los casos de
  etiquetas y aislamiento en `NotebookSourcesIT`.
- Reindexado: la búsqueda excluye las fuentes cuyo `embedding_model` no es el activo y
  `NotebookReindexWorker` las vuelve a vectorizar desde el texto de sus fragmentos (los bytes del archivo ya no
  existen). Reclama con `claim_token` y `claimed_until` de la propia fuente y, si falla, deja vencer el reclamo
  (5 min) en lugar de reintentar en cada vuelta. Cobertura: `NotebookReindexWorkerTest` y `NotebookReindexIT`.

### F4 — Página del cuaderno (FE)

- Ruta, layout, panel de fuentes, subida con estados, chat, citas, etiquetas, saldo y cuota.
- **Pruebas:** Vitest de estado y componentes; flujo feliz y errores (subida rechazada, fuente
  fallida, cuota, saldo, servidor caído) contra el mock server; `npm run verify`.

### F5 — Varias conversaciones (BE + FE, con migración) · BE implementado

- Tabla `agent_chat_conversations` (V272) y `conversation_id` opcional en `agent_chat_messages`; los
  mensajes existentes quedan en la conversación por defecto (la implícita, sin `conversation_id`, que
  no figura en el listado). Rutas `GET`/`POST /conversations`, `PATCH`/`DELETE /conversations/{id}`,
  `conversation_id` en `POST /messages` y `GET /messages?conversation_id=`. Contrato publicado en
  OpenAPI 4.88.0. Una conversación ajena o inexistente responde 404.
- FE: selector de conversaciones y «Nueva conversación».

Notas de implementación BE (2026-11-16):

- V272: `llm.agent_chat_conversations` y `conversation_id` opcional en `agent_chat_messages` (`ON DELETE CASCADE`).
  La conversación por defecto es implícita (`conversation_id` NULL): no tiene fila, no figura en el listado y es la
  que usa la burbuja. No hace falta renombrar ni migrar los mensajes existentes.
- Rutas: `GET`/`POST /conversations`, `PATCH`/`DELETE /conversations/{conversationId}` y `GET /messages` con
  `conversation_id` opcional; `POST /messages` acepta `conversation_id`. Una conversación ajena responde 404
  `LLM_NOTEBOOK_SOURCE_NOT_FOUND` (no se sumó un código).
- Cada turno actualiza `updated_at` de su conversación, que ordena el listado.
- Cobertura: `NotebookConversationServiceTest`, `NotebookControllerTest`, `AgentChatServiceTest` y
  `AgentChatConversationsIT` (historial por conversación, aislamiento entre alumnos y cascada al borrar).
- Sin tope de conversaciones por alumno: el SDD no lo definió.

### F7 — Notas propias del alumno (BE, con migración V273) · BE implementado

El alumno escribe una nota en un editor del cuaderno (título, formato y texto) y la usa como fuente propia. Antes
de F7 ya podía subir `.txt`, `.md` y `.html` como archivo, pero no escribirlos ni reabrirlos.

| # | Decisión |
|---|---|
| N1 | Una nota es una fuente propia con `kind = NOTE`: cuenta para el tope de 10 y se etiqueta, renombra, reintenta y **borra** por las rutas de las demás fuentes |
| N2 | Formatos `txt`, `md` y `html`. El backend nunca renderiza HTML: extrae su texto |
| N3 | El texto de la nota **se guarda** (`notebook_note_texts`), a diferencia de los bytes de un archivo (D3). Se borra con la fuente y con la cohorte (§7.8) |
| N4 | Escribir o editar una nota no gasta créditos ni preguntas (D5) |
| N5 | Editar el texto o el formato **borra los fragmentos al instante** y la nota vuelve a `QUEUED`; no se recupera texto viejo. Cambiar solo el título renombra sin releer |
| N6 | Entre 100 caracteres (`NotebookUploads.MIN_TEXT_CHARS`) y 100.000 (`llm.agent.notebook.max-note-chars`) |
| N7 | Dos ediciones simultáneas: gana la última (el único editor es el dueño) |

**Migración V273.** Amplía el `CHECK` de `notebook_sources.kind` con `NOTE` y crea `llm.notebook_note_texts`
(`source_id` PK/FK con `ON DELETE CASCADE`, `format`, `body`, `updated_at`). La tabla hereda organización, curso y
alumno de su fuente (`TableOrganizationCoverageIT`): toda lectura pasa por el filtro de dueño de `notebook_sources`.

**Contrato (4.89.0).** `POST /sources/notes` responde 202; `GET /sources/notes/{sourceId}` devuelve `title`,
`content`, `format`, `state`, `labels` y `failure`; `PUT /sources/notes/{sourceId}` responde 202 si vuelve a la cola
o 200 si solo cambió el título. Sin códigos nuevos: 422 `LLM_NOTEBOOK_UNSUPPORTED_SOURCE` (formato desconocido, menos
de 100 caracteres o una edición igual a otra fuente del alumno), 413 `LLM_NOTEBOOK_FILE_TOO_LARGE` (más de
`max_note_chars`; se eligió 413 y no 400 porque el máximo es configurable y lo valida el servicio), 409
`LLM_NOTEBOOK_SOURCE_LIMIT_REACHED` y 404 `LLM_NOTEBOOK_SOURCE_NOT_FOUND` (ajena, inexistente o que no es una nota).

Notas de implementación BE (2026-11-16):

- `NoteFormat` y `NotebookNote` en `domain/notebook`; `NotebookNotePort` y `JdbcNotebookNotes`; `NotebookNoteService`
  y `NotebookNoteController`. La lógica de tope y duplicado de la nota vive en su servicio: `NotebookSourceService` no
  cambió.
- La cola entrega el texto de una nota como bytes UTF-8 (`notebook_note_texts`, no `notebook_source_uploads`) y el
  `Claim` suma el `media_type` de la fuente.
- **HTML:** Tika no acepta `text/html` (lista blanca de `TikaDocumentExtractionAdapter`), así que el worker lee un
  archivo o una nota HTML con `HtmlDocumentExtractionPort`, el mismo extractor por secciones que el material del
  curso. Esto también corrige la subida de un `.html` como archivo, que antes terminaba en `INVALID_FILE`. Markdown
  y texto siguen por Tika. Un HTML anidado de más termina en `QUALITY_CHECK_FAILED`.
- Una nota sin texto suficiente falla con `NOTE_TOO_SHORT` («La nota tiene muy poco texto…»), no con el mensaje de
  escaneos.
- `PUT`: en una transacción bloquea la fila (`FOR UPDATE`), reemplaza el texto, borra los fragmentos y anula
  `claim_token`; si el worker estaba leyendo la versión vieja, su `complete` devuelve `false` y descarta el trabajo.
- Cobertura: `NotebookNoteDomainTest`, `NotebookNoteServiceTest`, `NotebookNoteControllerTest`, casos de nota y HTML
  en `NotebookIngestionWorkerTest` y `NotebookNotesIT` (migración, lectura, edición durante la lectura, borrado con
  texto, fragmentos y etiquetas, aislamiento entre alumnos, tope y cohorte archivada).
- FE (`2026-PIV-TPI-FE`): pestaña «Escribir nota» en `notebook-add-source-modal`, componente `notebook-note-editor`
  (título, formato, `textarea` y contador contra `limits.max_note_chars`), «Editar» y «Eliminar» con confirmación en
  el menú de una fuente `note`. El texto se muestra siempre como texto plano, nunca como HTML.

### F6 — Cierre

Adaptado a lo que ya existe (2026-11-16). El laboratorio base de este repo no trae Cursos
(`LLM_COURSES_BASE_URL` apunta al host), así que la prueba de punta a punta no se hace ahí: se cubre con
los ITs contra Postgres real y el recorrido con un curso real queda como una verificación manual en un
entorno que tenga Cursos.

| Punto | Estado | Dónde |
|---|---|---|
| Registro de cambios | Hecho | `docs/registro/2026-11-16-cuaderno-del-alumno.md` |
| Entrada en el README de la carpeta y del registro | Hecho | `rag-e-ingesta/README.md`, `registro/README.md` |
| Activación por entorno | Hecho | `LLM_NOTEBOOK_ENABLED` en `compose.yaml` y `compose.server.yaml` (apagado por defecto: se enciende en el `.env` del entorno) |
| Gate: `git diff --check`, `clean compile`, `verify`, `jacoco:report` | Hecho sobre F1, F2, F3 y F5 | Cobertura 96,3 % de líneas, Checkstyle y PMD sin violaciones. Se repite al integrar F4 |
| Flujo completo sobre Postgres real | Cubierto por tests | `NotebookSourcesIT` (sumar, leer, estado, errores, aislamiento, borrado al archivar), `NotebookRetrievalIT` (recuperación combinada y aislamiento), `NotebookReindexIT`, `AgentChatConversationsIT` |
| Recorrido con un curso real | **Pendiente, manual** | Ver abajo |

Verificación manual en un entorno con Cursos (no hay evidencia de que se haya hecho):

1. Encender `LLM_NOTEBOOK_ENABLED=true` y reiniciar; con un curso con IA y el agente habilitado,
   `GET .../agent/notebook` responde `available: true`; en un curso sin IA, 409
   `LLM_AGENT_CHAT_UNAVAILABLE`.
2. Subir un PDF con texto y un link: pasan de `queued` a `ready` y se pueden elegir; un PDF sin texto
   queda `failed` con su mensaje.
3. Preguntar sobre una fuente propia: la respuesta cita la fuente con `origin: own`; con otro alumno, la
   fuente no existe (404) y no aparece en sus resultados.
4. Crear una conversación, preguntar en ella y comprobar que el historial por defecto no cambia.
5. Archivar la cohorte y comprobar que las fuentes propias y sus fragmentos desaparecen.

Dependencias: F1 → F4 puede empezar con mocks; F2 → F3; F5 es independiente de F2–F3; F7 depende de F2.

## 10. Riesgos

| Riesgo | Mitigación |
|---|---|
| Borrado por un `COURSE_COHORT_ARCHIVED` equivocado o duplicado | Es irreversible: se borra solo ante el evento ya validado y deduplicado por el listener; queda registro de auditoría con cohorte y cantidad |
| Fuga de fuentes propias hacia otros consumidores del RAG | Tablas separadas; ningún consumidor existente las consulta; IT de aislamiento en F3 |
| Bytes temporales en Postgres (hasta 20 MB por fuente en cola) | Se borran al terminar; tope de 10 fuentes; limpieza periódica de huérfanos |
| Inyección de instrucciones desde un documento del alumno | `ChunkSanitizer`, guardarraíl de salida existente; el alcance del daño es su propio chat |
| Cambio del modelo de embeddings de la cohorte | `embedding_model` por fuente; se excluye y se marca para reindexar |
| Carga del worker por subidas masivas | Tope por alumno, worker propio separado del de material del curso |
| Links a sitios internos (SSRF) | `OutboundUrlGuard` y allowlist vigentes |

## 11. Fuera de alcance

Repositorios como fuente propia, visor del documento original, panel Studio (resúmenes, audio,
mapas), compartir cuadernos, etiquetas sobre fuentes del curso y OCR de escaneos.
