# 22 — SDD: Cuaderno del alumno, resumen en PDF acordado con el profesor (evolución del resumen del SDD 19)

> Continúa el [SDD 18](18-sdd-cuaderno-del-alumno.md) y el [SDD 19](19-sdd-cuaderno-profesor-y-estudio.md).
> Es la **evolución del resumen** del SDD 19 (I3): el alumno sigue pidiendo un resumen en el chat y lo va
> ajustando con el profesor versión a versión (qué temas, en qué orden, qué profundizar, en qué enfocarse). Ahora
> cada resumen trae además su **plan**, que se ve en el panel de fuentes ensanchado. El alfiler 📌 sigue igual que
> hoy (guarda el resumen como nota). **Crear el PDF es una acción aparte**: el botón «Crear PDF» vive **solo en el
> panel** (y en el comando `/pdf`), nunca en los mensajes; abre un modal para configurar el documento (nombre, hojas,
> etc.). El PDF queda como fuente propia, descargable. Cubre `llm-service` y el monolito Angular (`2026-PIV-TPI-FE`).

## 1. Metadatos

- **Capacidad:** Agente del curso / cuaderno del alumno. Extiende `/api/llm/courses/{courseId}/agent/notebook`.
- **Rama sugerida:** `feature/cuaderno-resumen-pdf` → PR contra `develop` (y su par en el FE).
- **Estado:** **Backend implementado (2026-11-22)** en `feature/cuaderno-resumen-pdf`: F13 y F14, con las diferencias de §14. Falta la pantalla (F15). La dueña del
  servicio aprobó el 2026-11-22 las migraciones de §8, el contrato de §7, PDFBox como motor de render y el costo de
  D12; el mismo día se decidieron los límites del docente (D10, D13, D14) y que el diseño sea una **evolución del
  resumen**, con la nota y el PDF como acciones separadas y «Crear PDF» solo en el panel (D1–D4). Los puntos de la segunda ronda (Q9–Q14) también quedaron
  cerrados el mismo día (§12).
- **Base:** OpenAPI 4.126.0; última migración en `develop`: V327 (rebasado el 2026-11-22; el diseño se escribió sobre 4.116.0/V304 y se renumeró: V305 → V328, 4.117.0 → 4.129.0).

## 2. Qué se pide, en una línea por regla

| # | Regla del pedido | Qué es | Qué no es |
|---|---|---|---|
| R1 | Acordar el resumen con el profesor | El flujo de resúmenes del SDD 19: el alumno pide un resumen, el profesor responde con un mensaje `summary` y cada pedido de cambio es una versión nueva. Cada versión trae ahora su **plan** (secciones en orden, foco, profundidad, qué dejar afuera) | Un modo o un chat aparte: es la misma conversación, con su perfil del profesor (SDD 19, I1) |
| R2 | Crear el PDF con un botón o con un comando del chat | El botón «Crear PDF» del panel y el comando `/pdf`. **No hay botón de PDF en los mensajes**; si el alumno dice «listo», el profesor le indica el botón del panel | Que el modelo dispare la generación por su cuenta: **siempre** pasa por el modal (R4) |
| R3 | Ver el plan mientras se charla | El panel de fuentes se ensancha y muestra el último resumen (borrador) y su plan, que cambian con cada versión | Una vista previa del PDF ya maquetado |
| R4 | Modal antes de crear | Modal propio del PDF (no el del alfiler), con la configuración del documento: nombre, hojas, tamaño de página, portada, índice, fuentes, letra, etiquetas | Volver a negociar el contenido: eso se hace en el chat |
| R5 | El PDF queda en «Mis fuentes» y se descarga | Una fuente propia nueva (`kind: pdf`) con su archivo guardado, botón «Descargar» y su texto indexado | Compartirlo con el docente u otros alumnos |

## 3. Estado actual que importa para este diseño

- **Resúmenes con alfiler (SDD 19, F10, V280, 4.98.0):** el agente marca un resumen con `[RESUMEN]` y se guarda con
  `reply_kind = 'summary'` (hasta 4.000 caracteres). Pedir cambios genera otra versión: si el último mensaje del
  agente fue un resumen, `NotebookSummaries` lo pasa entero en `<resumen_anterior>`. `POST
  /messages/{messageId}/save-as-note` lo guarda como nota `md` (idempotente, `generated_from_message_id`).
- **Cuaderno:** conversaciones con selección de fuentes propia (V281) y perfil del profesor (V279). El modelo ve los
  últimos 6 mensajes, recortados a 1.000 caracteres.
- **Fuentes propias:** `llm.notebook_sources` con `kind` `FILE`, `LINK`, `VIDEO`, `NOTE` (`VARCHAR(8)` con `CHECK`),
  estados `QUEUED → RUNNING → READY | FAILED`. Dos topes: archivos (`max_files`, lo fija el docente con su key o el
  ADMIN con la de la institución; V293/V303) y links, videos y notas (`max_links_and_notes`, que desde V305 también
  fija el ADMIN con techo para el docente y el docente con su key; antes era fijo en 10). `NotebookFileGate.requireRoom`
  los cuenta por separado «así 30 PDFs no dejan sin lugar a una nota».
  **Los bytes de un archivo subido se borran al indexarlo**: hoy ninguna fuente propia tiene un original descargable.
- **Configuración del cuaderno:** `notebook/settings` (docente) y `/admin/notebook/settings` (ADMIN). Con
  `answers_with: INSTITUTION` el docente no edita nada (`editable: false`, `PUT` → 422 `field=answers_with`).
- **Cola diferida:** `NotebookIngestionWorker` reclama con `SKIP LOCKED`. Es el patrón a copiar.
- **Consumo:** cada mensaje cuenta una interacción (V294) y cobra créditos por costo real. Con la key propia del
  alumno no cuenta interacciones ni cobra créditos, pero cuenta contra un techo antiabuso diario
  (`llm.agent.notebook.student-key-daily-ceiling`, 300), porque el embedding, la moderación y la lectura de fuentes
  siguen con la key de la plataforma. Función de modelo: `AGENT`.
- **PDF en el backend:** `pdfbox` 3.0.5 ya es dependencia de `app`.
- **FE:** `course-notebook-page` es una grilla `19rem | 1fr` (fuentes | chat), con `is-narrow` en pantallas chicas.

## 4. Decisiones

| # | Decisión | Por qué |
|---|---|---|
| D1 | **Evolución del resumen (decidido 2026-11-22).** No hay modo plan ni botón «Armar resumen PDF»: el punto de partida es pedir un resumen en el chat, como hoy. Cada mensaje `summary` trae su **plan**, guardado aparte y atado al mensaje (`notebook_summary_plans` por `message_id`) | Un solo flujo: no compiten «resumen en el chat» y «plan del PDF». Cada versión del resumen tiene su plan |
| D2 | En un turno de resumen el modelo devuelve el resumen **y** su plan en un bloque JSON (`<plan>`) que el servidor valida (§5.2). Para una versión nueva, el plan anterior viaja entero en `<plan_del_resumen>` junto al `<resumen_anterior>` que ya existe | Un solo llamado por turno (no duplica costo) y el plan no depende del historial recortado |
| D3 | El alumno puede **retocar a mano** el plan del último resumen en el panel: reordenar, renombrar y quitar secciones, sin IA y sin gastar, con control de versión (`version`, 409 si cambió). No reescribe el texto del resumen: el retoque se aplica al generar el PDF | Lo mecánico no debería costar una interacción; lo de contenido («explicá más X») sigue en el chat |
| D4 | **Nota y PDF son acciones distintas (decidido 2026-11-22, revisa la versión anterior de D4):** el 📌 de cada resumen sigue como hoy (`save-as-note`, sin modal ni cambios). «Crear PDF» aparece **solo en el panel** (pestaña «Resumen») y con `/pdf`, siempre sobre el **último** resumen de la conversación; **no** aparece en los mensajes del chat. Abre `notebook-pdf-modal`. El modelo **nunca** dispara la generación | Guardar texto y generar un documento con costo son cosas distintas; un solo lugar para el PDF evita repetir el botón en cada mensaje, y el PDF sale del plan, que vive en el panel |
| D5 | El PDF se genera **en un worker** (cola con `SKIP LOCKED`): `POST` responde 202 y la fuente aparece enseguida en «Mis fuentes» como «Generando PDF…» | Son varios llamados al modelo y un render |
| D6 | Generación **por sección del plan**: para cada sección se buscan fragmentos en las fuentes elegidas con su título y foco y se redacta con citas, en modo estricto. El resumen del chat es el borrador; el PDF lo desarrolla hasta las hojas pedidas | Escala con las hojas sin pasarse de contexto y mantiene la regla de responder solo con las fuentes |
| D7 | **Hojas aproximadas (±1)**: presupuesto de palabras por sección según su profundidad; si sobra más de una hoja, una pasada de condensación; nunca se rellena | Un modelo no controla hojas exactas |
| D8 | Render con **PDFBox** (ya incluido; decidido 2026-11-22) y un maquetador propio mínimo sobre un subconjunto de Markdown, con Helvetica/Courier (WinAnsi cubre español) | No suma dependencias |
| D9 | El PDF es una **fuente propia nueva** `kind = PDF` (contrato `pdf`), con `generated: true` y `generated_from_message_id` del resumen; su archivo se **conserva** aparte hasta que se borra la fuente o se archiva la cohorte; su texto (el Markdown generado) se indexa como una nota | Aparece en «Mis fuentes», se descarga y se puede seleccionar para charlar |
| D10 | Cada PDF **ocupa un lugar del tope de archivos propios** (`max_files`; 10 por defecto), compartido con los archivos subidos: el alumno puede crear PDFs hasta completarlo. Al llegar, 409 `LLM_NOTEBOOK_FILE_LIMIT_REACHED`; borrar libera el lugar. Decidido 2026-11-22 | Es lo que pidió la dueña del servicio (un PDF es un archivo en «Mis fuentes») y coincide con `requireRoom`, que separa archivos de links y notas. Desde V305 los dos topes los fija el docente o el ADMIN; el PDF va al de archivos |
| D11 | Un trabajo de PDF activo por alumno y curso (409 si ya hay uno). `Idempotency-Key` en el `POST`. A diferencia de la nota, **el mismo resumen se puede convertir en varios PDFs** (con otra configuración) | Evita duplicados por doble clic; distintas hojas o formato son documentos distintos |
| D12 | **Costo (decidido 2026-11-22):** pedir y mejorar resúmenes cuesta lo mismo que cualquier mensaje (D9 del SDD 19). Generar el PDF cuenta `ceil(hojas / 2)` interacciones (mín. 1) y cobra créditos por costo real. Con la key propia usa su key, no cuenta interacciones ni cobra créditos y **el consumo es responsabilidad del alumno**. El modal muestra el costo antes de confirmar; 429 si no alcanza. Guardar como nota sigue gratis | Son varios llamados; cobrar 1 interacción abre un atajo |
| D13 | **Hojas según quién paga (decidido 2026-11-22):** con la key del curso (del docente o de la institución) rige el `pdf_max_pages` del docente (D14), su límite de interacciones y los créditos del curso. Con la key propia del alumno no hay máximo de hojas del producto. En los dos casos, una guarda técnica `llm.agent.notebook.pdf.technical-max-pages` (100) — cómo se muestra, en Q12. Bandera técnica `llm.agent.notebook.pdf.enabled`, apagada por defecto | Quien paga pone el límite |
| D14 | **El docente puede limitar el PDF con cualquier key del curso (decidido 2026-11-22):** `pdf_enabled` y `pdf_max_pages` en la sección Cuaderno, editables aunque responda la key de la institución (excepción a `answers_with`). Con la key de la organización solo restringe: apagar o bajar hojas; prender lo que el ADMIN apagó o subir por encima del ADMIN es 422. Con la key del docente fija las hojas que quiera, pero no prende lo que el ADMIN apagó. Por defecto en la organización: apagado y 10 hojas | Quien administra el curso decide cuánto se genera; con la key de la organización no puede gastar más de lo que permite la organización |

## 5. Diseño

### 5.1 Flujo de punta a punta

```
Alumno                          FE                                     llm-service
──────                          ──                                     ───────────
«Haceme un resumen de
 microservicios»     ─────────► POST /messages ──────────────────────► [RESUMEN] + <plan>
                                ◄── mensaje summary v1 + plan ────────  guarda mensaje y plan
                                panel ancho: borrador v1 + plan   (📌 en el mensaje: solo nota)
«Explicá más Kafka y
 sacá Docker»        ─────────► POST /messages ──────────────────────► <resumen_anterior> + <plan_del_resumen>
                                ◄── summary v2 + plan v2 ─────────────
                                panel: borrador v2 + plan v2 + [Crear PDF]
(reordena secciones) ─────────► PUT /messages/{v2}/summary-plan ─────► plan v2' (sin IA, sin gastar)
📌 en un mensaje ─────────────► POST /messages/{vN}/save-as-note ────► como hoy (SDD 19), sin modal
«Crear PDF» del panel / `/pdf` ► modal del PDF (último resumen, v2)
«Crear PDF» en el modal ──────► POST /messages/{v2}/summary-pdf ─────► 202: fuente PDF en `queued`
                                «Mis fuentes»: «Generando PDF…»         worker: secciones → render → guarda
                                GET /sources (sondeo, como hoy) ─────► `ready`
«Descargar» ──────────────────► GET /sources/{id}/file ──────────────► application/pdf
```

### 5.2 El plan de cada resumen (R1, R3)

**Forma** (`domain/notebook/SummaryPlan`, record inmutable, validado en el constructor compacto):

| Campo | Tope | Notas |
|---|---|---|
| `title` | 3–120 caracteres | El título del resumen; el modal lo usa como nombre por defecto |
| `goal` | ≤ 300 | Para qué lo quiere el alumno («repasar para el parcial») |
| `level` | `basic` · `intermediate` · `advanced` | Por defecto, el `depth` del perfil del profesor |
| `sections[]` | 1–10 | En orden. Cada una: `id` (estable, lo pone el servidor), `title` ≤ 120, `focus` ≤ 300, `depth` (`brief` · `normal` · `deep`), `examples` (bool), `uncovered` (bool, lo marca el servidor si las fuentes no traen material) |
| `emphasis[]` | ≤ 5 × 120 | En qué enfocarse en todo el documento |
| `exclude[]` | ≤ 5 × 120 | Qué dejar afuera |
| `version` | entero | Sube con cada retoque a mano; control de concurrencia |

Las fuentes del PDF son la **selección de la conversación** al crearlo (V281); el panel lo muestra («Basado en 4
fuentes»).

**Turno de resumen**

- `AgentPromptBuilder` amplía la instrucción de resumen que ya existe: además del texto, devolver el plan en
  `<plan>…</plan>` como JSON con el esquema fijo. En una versión nueva, el plan anterior viaja como **dato** en
  `<plan_del_resumen>` (se suma a `PROMPT_TAGS`), junto al `<resumen_anterior>` de hoy.
- El servidor separa `<plan>` (`SummaryPlanReply.parse`), lo valida, conserva los `id` de las secciones que siguen y
  asigna nuevos. JSON inválido o ausente: **se publica el resumen sin plan** (el 📌 lo guarda como nota igual;
  en el panel, «Crear PDF» queda deshabilitado con el aviso «pedile al profesor que lo arme de nuevo»); no falla el turno; métrica `plan/invalid`.
- El mensaje sigue siendo `reply_kind = 'summary'`: no hay valor nuevo.
- Sin cambios en el núcleo pedagógico (D4 del SDD 19) ni en las capas de seguridad. Los textos del plan salen del
  modelo a partir de palabras del alumno: son **no confiables** y pasan por `UntrustedTextScreen.rejectionReason` al
  guardarse (si un campo no pasa, se descarta ese campo).
- Si el alumno, sin un resumen previo, dice que quiere un PDF, el profesor le arma primero el resumen (es el mismo
  pedido); si dice «listo», le indica el botón «Crear PDF» del panel.

**Retoque a mano (D3):** `PUT /messages/{messageId}/summary-plan` con el plan y `version`; solo sobre el **último**
resumen de la conversación (uno anterior responde 409 `LLM_NOTEBOOK_PLAN_NOT_LATEST`); valida igual, sin modelo.

### 5.3 Crear el PDF (R2, R4)

| Acción | Dónde vive | Qué hace |
|---|---|---|
| 📌 en un mensaje `summary` | FE | **Sin cambios:** guarda esa versión como nota (`save-as-note`), sin modal |
| Botón «Crear PDF» del panel | FE, pestaña «Resumen» | Abre `notebook-pdf-modal` sobre el **último** resumen. Deshabilitado con motivo si el resumen no tiene plan, el PDF está apagado o no hay fuentes elegidas |
| `/pdf` en el compositor | FE (no viaja al backend, no gasta) | Igual que el botón; sin resumen en la conversación, ayuda: «primero pedile un resumen al profesor» |

En los mensajes del chat **no** hay botón de PDF: solo el 📌 de siempre. Para hacer un PDF de una versión anterior,
el alumno le pide al profesor que vuelva a ella (es una versión nueva) o la ajusta en el panel.

**Modal** (`notebook-pdf-modal`), solo opciones del documento:

| Campo | Valores | Por defecto |
|---|---|---|
| Nombre | 3–120 caracteres; nombre de la fuente y del archivo (`<nombre>.pdf`, saneado) | `title` del plan |
| Cantidad de hojas (aprox.) | Entero ≥ 1. Con la key del curso, hasta `pdf_max_pages`; con la key propia, sin máximo (solo la guarda técnica, Q12) | 3 (o el máximo, si es menor) |
| Tamaño de página | `a4` · `letter` | `a4` |
| Portada | sí / no | sí |
| Índice | sí / no (solo con ≥ 3 hojas) | sí |
| Fuentes consultadas al final | sí / no (las citas `[n]` siempre quedan) | sí |
| Tamaño de letra | `normal` (11 pt) · `large` (13 pt) | `normal` |
| Etiquetas | etiquetas existentes del alumno | ninguna |

El modal muestra, en vivo según las hojas: «Va a usar N interacciones (te quedan X)» o «con tu key: el consumo corre
por tu cuenta», y «Ocupa 1 de tus N archivos (te quedan X)», con el botón deshabilitado y el motivo si algo no
alcanza. «Crear PDF» manda el `POST`, cierra el modal y lleva la vista a «Mis fuentes».

### 5.4 Generación (worker)

`NotebookPdfWorker` (`application/worker`), mismo patrón que `NotebookIngestionWorker`:

1. **Al aceptar el pedido** (`NotebookPdfService.request`, transacción única): valida bandera, cuaderno activo,
   `pdf_enabled` (D14), mensaje `summary` del alumno con plan, fuentes elegidas, lugar en `max_files` (D10), hojas
   dentro de `pdf_max_pages` si paga el curso (D13), un trabajo activo (D11), cupo/créditos (reserva). Crea la fuente
   `PDF` en `QUEUED` y el trabajo con **una copia congelada** del plan, la configuración y la selección.
2. **Redacción** (función `AGENT`, vía AI Gateway): búsqueda por sección en las fuentes congeladas; prompt con el
   plan como dato, el resumen elegido como borrador, el perfil del profesor, presupuesto de palabras y modo
   estricto; salida en Markdown con citas. Cada sección se parte en tramos de ~1,5 hojas, un llamado por tramo (Q9). Cada tramo pasa por
   `NotebookReplyGuard`. Sin material: un párrafo fijo «Tus fuentes no cubren este tema».
3. **Armado:** portada, índice, secciones, «Fuentes consultadas» (solo nombres).
4. **Render** (`adapter/out/pdf/PdfBoxSummaryRenderer`, detrás de `SummaryPdfRendererPort`): cuenta de hojas; si
   sobra más de una, una pasada de condensación y nuevo render (una vez). Metadatos sin datos personales.
5. **Guardar:** bytes en `notebook_source_files` con `page_count` y `size_bytes`; fragmentos del Markdown en
   `notebook_source_chunks` con el embedding de la cohorte; fuente `READY`; se liquida el costo.
6. **Fallos:** reintento con espera (hasta 3); agotado → `FAILED` con `failure.message` y `retryable`; la reserva se
   libera si no hubo gasto real. `POST /sources/{id}/retry` vuelve a encolar desde lo congelado (se cobra de nuevo, Q13).
7. **Cancelar:** borrar la fuente mientras se genera cancela el trabajo; lo ya gastado se liquida.
8. El trabajo renueva `claimed_until` entre llamados (un PDF largo tarda más que el plazo de reclamo).

### 5.5 Cantidad de hojas

- Presupuesto ≈ `hojas × palabras_por_hoja` (A4, 11 pt: ~450; 13 pt: ~330; menos portada e índice), repartido por
  sección con peso `brief = 1`, `normal = 2`, `deep = 3`.
- Tolerancia ±1 hoja, que el modal dice. Si el material no da, el PDF queda más corto (`page_count` real).
- Prueba determinística del maquetador: textos fijos → cantidad de hojas esperada.

### 5.6 «Mis fuentes» y descarga (R5)

- `GET /sources` lista la fuente con `kind: pdf`, `generated: true`, `state`, `page_count` y `download_url`.
- `GET /sources/{sourceId}/file` es la misma ruta del original de una fuente (4.128.0, `NotebookSourceFileController`),
  que resuelve por `kind`: un PDF generado sale de lo que escribió el worker y cualquier otra fuente, del original. Sigue
  sus reglas: `200 application/pdf` incrustado para un PDF válido, `filename*` UTF-8 con nombre saneado,
  `X-Content-Type-Options: nosniff`, `Cache-Control: private, no-store`. Solo el dueño (404
  `LLM_NOTEBOOK_SOURCE_NOT_FOUND`); mientras se genera, 409 `LLM_NOTEBOOK_PDF_NOT_READY`; si falló al generarse, 404.
- Renombrar, etiquetar, borrar y «Ver texto» funcionan con las rutas de siempre. Borrar el mensaje del resumen no
  borra el PDF (queda sin `generated_from_message_id`, como las notas).

## 6. Diseño de backend (paquetes)

| Paquete | Piezas nuevas o cambiadas |
|---|---|
| `domain/notebook` | `SummaryPlan` (+ `PlanSection`, `PlanLevel`, `SectionDepth`), `PdfConfig` (+ `PageSize`, `FontSize`), `PageBudget`, `NotebookSourceKind.PDF` |
| `application/service/notebook` | `SummaryPlanService` (leer y retocar), `NotebookPdfService` (aceptar, reservar, encolar), `NotebookPdfCost`; `NotebookSummaryService` sin cambios para la nota |
| `application/service/agent` | `AgentPromptBuilder` amplía la instrucción de resumen; `SummaryPlanReply`; `NotebookSummaries` pasa también el plan anterior; `AgentChatService` guarda el plan con el mensaje |
| `application/worker` | `NotebookPdfWorker` + config |
| `application/port/out` | `SummaryPlanPort`, `NotebookPdfJobPort`, `NotebookSourceFilePort`, `SummaryPdfRendererPort` |
| `adapter/in/web/agent` | `NotebookSummaryPlanController`, `NotebookPdfController` (crear y descargar); `NotebookCourseSettings` y admin suman los campos de D14 |
| `adapter/out/persistence/notebook` | `JdbcSummaryPlans`, `JdbcNotebookPdfJobs` (`SKIP LOCKED`), `JdbcNotebookSourceFiles` |
| `adapter/out/pdf` | `PdfBoxSummaryRenderer` |
| Borrado al archivar (§7.8 del SDD 18) | Suma planes, trabajos y archivos de la cohorte |

Trazabilidad: el trabajo guarda `request_id` y `traceparent` y el worker los propaga a cada llamado al AI Gateway y a
los logs. Los logs no llevan texto del plan, de las fuentes ni del PDF.

## 7. Contrato (OpenAPI 4.129.0, aditiva)

| Cambio | Detalle |
|---|---|
| `AgentChatMessage` suma `plan` (nullable) en los mensajes `summary` | En `POST /messages` y `GET /messages`. Un FE viejo lo ignora |
| `GET` / `PUT /agent/notebook/messages/{messageId}/summary-plan` | `GET` 200 con el plan (404 si el mensaje no es un resumen del alumno o no tiene plan); `PUT` retoca (body `SummaryPlanInput` con `version`; 409 `LLM_NOTEBOOK_PLAN_VERSION_CONFLICT`; 409 `LLM_NOTEBOOK_PLAN_NOT_LATEST`; 422 de validación) |
| `POST /agent/notebook/messages/{messageId}/summary-pdf` | Gemela de `save-as-note`. Body `NotebookPdfRequest` (§5.3), `Idempotency-Key`. 202 con la `NotebookSource` en `queued`. Errores: 404 `LLM_NOTEBOOK_SOURCE_NOT_FOUND` (mensaje ajeno o que no es resumen), 422 `LLM_NOTEBOOK_PLAN_EMPTY` (sin plan o sin fuentes elegidas), 409 `LLM_NOTEBOOK_FILE_LIMIT_REACHED` (`maxFiles`), 409 `LLM_NOTEBOOK_PDF_IN_PROGRESS`, 409 `LLM_NOTEBOOK_PLAN_NOT_LATEST` (no es el último resumen de la conversación), 409 `LLM_NOTEBOOK_PDF_DISABLED`, 409 `LLM_AGENT_CHAT_UNAVAILABLE`, 429 interacciones / saldo / techo de la key propia (Q10), 422 `VALIDATION_ERROR` `field=pages` (Q14) |
| `POST /messages/{messageId}/save-as-note` | **Sin cambios** |
| `GET /agent/notebook/sources/{sourceId}/file` (la del original, 4.128.0) | `application/pdf`; 404 (ajena o PDF fallido) / 409 `LLM_NOTEBOOK_PDF_NOT_READY` mientras se genera |
| `NotebookSource.kind` suma `pdf`; suma `page_count` y `download_url` (nullable) | Aditivo |
| `GET /agent/notebook` suma `features.pdf_summary`, `limits.pdf_max_pages` (null con la key propia), `limits.pdf_technical_max_pages` (100) y `limits.pdf_pages_per_interaction` (2) | Para el modal |
| `GET`/`PUT /courses/{courseId}/agent/notebook/settings` suman `pdf_enabled`, `pdf_max_pages`, `pdf_editable` y `files_editable` | D14 y Q11: editables con cualquier key (`max_files` solo para bajar con la de la organización); con la de la organización, 422 si se intenta prender lo apagado por el ADMIN o subir por encima de su `pdf_max_pages` |
| `GET`/`PUT /admin/notebook/settings` suman `pdf_enabled` y `pdf_max_pages` | Lo de la organización |

Errores en RFC 7807 con el catálogo vigente. Permisos: las rutas del alumno usan `llm.conversation.read` /
`llm.conversation.write`; `notebook/settings`, `llm.course-agent.*`; `/admin/notebook/settings`, los de ADMIN.

## 8. Migraciones (V330)

| Cambio | Para |
|---|---|
| `notebook_sources.kind` suma `'PDF'` al `CHECK` (patrón de V273) | Fuente PDF |
| Tabla `llm.notebook_summary_plans` (`message_id` PK, FK a `agent_chat_messages` con `ON DELETE CASCADE`; `organization_id`, `course_cohort_id`, `learner_id`, `plan JSONB`, `version INT`, `updated_at`) | Plan por versión de resumen (D1) |
| Tabla `llm.notebook_pdf_jobs` (`id`, `source_id` FK cascada, dueño y cohorte, `message_id` nullable con `SET NULL`, `plan_snapshot`, `config`, `selection` en `JSONB`, `state`, `attempts`, `next_attempt_at`, `claim_token`, `claimed_until`, `failure_code`, `idempotency_key` único por alumno, `request_id`, `traceparent`, fechas) e índice de reclamo | Worker (D5, D11) |
| Tabla `llm.notebook_source_files` (`source_id` PK FK cascada, `media_type`, `bytes BYTEA`, `size_bytes`, `page_count`) | Descarga (D9) |
| `notebook_course_settings` suma `pdf_enabled BOOLEAN` y `pdf_max_pages INT CHECK (> 0)`, nullables | D14 |
| `notebook_platform_settings` suma `pdf_enabled BOOLEAN NOT NULL DEFAULT false` y `pdf_max_pages INT NOT NULL DEFAULT 10 CHECK (> 0)` | D14 |

Respecto de lo aprobado antes, **sale** el cambio al `CHECK` de `reply_kind` (ya no hay `'plan'`) y el plan pasa de
`conversation_id` a `message_id`. Q11 no cambia el esquema: bajar `max_files` con la key de la organización es una regla
de edición. Las filas existentes no cambian. Retención: el archivo vive lo que la fuente (sumar a
`04-seguridad-datos-y-cumplimiento/02-datos-retencion-y-terminos.md`).

## 9. Diseño de frontend (`2026-PIV-TPI-FE`)

> **Mock:** [`22-maqueta-cuaderno-resumen-pdf/index.html`](22-maqueta-cuaderno-resumen-pdf/index.html), estático, con los
> estilos del UI-KIT `@2026-p4-fe/ui` 0.21.0 copiados en `kit/`. Cuatro pantallas: chat y plan, modal «Crear PDF», Mis
> fuentes y configuración del docente. Todos los componentes e íconos (`download` incluido) ya existen en el kit oficial `@2026-p4-fe/ui` y en los componentes existentes del FE, sin requerir nuevos componentes ni issues al UI-Kit.

- **Panel ancho (R3):** cuando la conversación tiene un resumen, `course-notebook-page` pasa de `19rem | 1fr` a
  `minmax(24rem, 32rem) | 1fr` (`[class.is-summarizing]`); `notebook-sources-panel` suma la pestaña «Resumen» (`notebook-summary-panel`)
  en su `GenericTabs` junto a «Del curso» y «Mías», y en `is-narrow` dentro del `GenericDrawer` existente.
- **`notebook-summary-panel`:** muestra el borrador del último resumen (Markdown seguro vía `GenericMarkdownPreview` o render sanitizado), su plan gestionado con `GenericReorderList` y `GenericReorderItemActions` (secciones reordenables con arrastre y teclado, renombrar, quitar), nivel con `GenericSegmented`, chips de foco y exclusión con `GenericTagInput` / `GenericBadge`, aviso en `uncovered` con `GenericBadge tone="warning"`, «Basado en N fuentes», `GenericCallout tone="info"` de edición sin costo, y el botón `GenericButton` («Crear PDF»).
- **Alfiler:** el 📌 de cada `summary` se mantiene con el `GenericButton` actual (`save-as-note`, directo a nota). Los mensajes no tienen botón de PDF.
- **`notebook-pdf-modal`:** diálogo con `GenericModal` (`size="lg"`), inputs con `GenericInput` (nombre, hojas), `GenericSegmented` (página, letra), `GenericCheckbox` (portada, índice, fuentes), `GenericTagInput` (etiquetas), resumen de costo e impacto en cupo con `GenericDataList`, y confirmación con `GenericButton`. Se abre desde «Crear PDF» del panel o con `/pdf`.
- **Chat:** `notebook-chat` intercepta `/pdf` en el compositor de preguntas.
- **Fuentes:** `notebook-source-item` existente adaptado para `kind: 'pdf'`: en estados `queued` y `running` muestra `GenericBadge` (`tone="gold"`) con `GenericSpinner` y `GenericProgress`; en `ready` expone hojas y el botón `GenericButton` con `icon="download"` para descarga directa por `HttpClient` (Blob con token); en `failed` mantiene el `GenericCallout` de error con reintento. Opciones en `GenericDropdown`.
- **Configuración docente:** `cohort-ai-notebook-page` suma una `GenericSectionCard` («Resúmenes en PDF») con `GenericSwitch` (`pdf_enabled`) y `GenericInput` numérico (`pdf_max_pages`), editables según `pdf_editable`. ADMIN gestiona los mismos dos campos.
- Cumple todas las reglas de AGENTS.md §4.A (standalone, signals, OnPush, control flow nativo, `inject()`, estilos encapsulados, sin componentes duplicados, FORBIDDEN #11).

## 10. Fases

| Fase | Contenido | Migración / contrato | Depende de |
|---|---|---|---|
| **F13 — Plan en el resumen** | `SummaryPlan`, `<plan>` en el turno de resumen, plan anterior en las versiones, rutas del plan, retoque a mano | V330 (planes) · 4.129.0 | — |
| **F14 — PDF y descarga** | Pedido, costo, D10/D13/D14, worker, maquetador, fuente `PDF`, descarga, borrado al archivar | V330 (resto) · 4.129.0 | F13 |
| **F15 — FE y cierre** | Panel ancho con «Crear PDF», `notebook-pdf-modal`, `/pdf`, ítem y descarga, configuración; registro en `docs/registro/`; gate | — | Contrato |

**Pruebas por fase**

- F13: validación de `SummaryPlan`; `SummaryPlanReply` con JSON válido, inválido, ausente e inyectado; un resumen sin
  plan sigue guardándose como nota; el turno que no es resumen no cambia (regresión); retoque con `version` vieja o
  sobre un resumen que no es el último → 409; aislamiento; IT con Postgres (cascada al borrar mensajes y conversación).
- F14: D14 con las dos keys; `pdf_max_pages`; lugar en `max_files`; costo, reserva y liberación; un trabajo activo;
  `Idempotency-Key`; worker con modelo simulado (orden, sin material, guardas, reintento, `FAILED`, renovación del
  reclamo); maquetador (hojas, WinAnsi, nombre); descarga 200 / 404 / 409 con cabeceras; texto indexado citable;
  `save-as-note` sin cambios; IT; `OpenApiContractTest`.
- F15: panel, «Crear PDF» solo en el panel (los mensajes no lo muestran; el 📌 sigue guardando la nota), modal ( 2xx, 404, 409, 422, 429, 5xx), `/pdf`, descarga, configuración.
- En todas: gate de AGENTS.md §6.D con cobertura ≥ 90 % y E2E con `compose.yaml` (resumen, retoque, PDF con el
  proveedor fake, descarga).

## 11. Riesgos

| Riesgo | Mitigación |
|---|---|
| El modelo no devuelve el plan válido | El resumen se publica igual y se puede guardar como nota; el panel invita a pedirlo de nuevo; métrica `plan/invalid` |
| Costo alto por PDF largo | Con la key del curso: `pdf_max_pages`, interacciones por hojas y reserva; con la key propia, lo paga el alumno y cuenta contra su techo antiabuso (Q10); un trabajo activo; presupuesto de `AGENT` |
| El PDF «inventa» para llegar a las hojas | Nunca se rellena; modo estricto por sección; citas |
| Usar el plan para sacarle el rol al profesor | Núcleo no negociable, plan como dato, `UntrustedTextScreen`, capas 4, 6 y 6b sobre cada tramo |
| Archivos en la base | PDF de texto; cantidad acotada por `max_files`; borrado con la fuente y al archivar; métrica de bytes por cohorte |
| Eco: resumir un PDF generado | Marca `generated`, aviso en el panel |

## 12. Decisiones

**Cerradas (2026-11-22)**

| # | Pregunta | Decisión |
|---|---|---|
| Q1 | Costo del PDF | `ceil(hojas / 2)` interacciones + créditos por costo real; con key propia, su key (D12) |
| Q2 | Migraciones y contrato | Aprobados (V330, 4.129.0), con los ajustes de §8 por la evolución del resumen |
| Q3 | Motor de render | PDFBox (D8) |
| Q4 | ¿El docente limita el PDF? | Sí, con cualquier key; con la de la organización solo restringe (D14) |
| Q5 | ¿Cuenta para el tope de fuentes propias? | Sí, ocupa un lugar de `max_files` (D10) |
| Q6 | ¿Retoque a mano del plan? | Sí, mínimo (D3) |
| Q7 | Hojas máximas | Con la key del curso, las del docente; con la key propia, sin máximo del producto (D13) |
| Q8 | ¿Se indexa el PDF? | Sí, desde el Markdown (D9) |
| — | ¿Modo plan aparte o evolución del resumen? | Evolución del resumen (D1) |
| — | ¿Dónde aparece «Crear PDF»? | Solo en el panel y con `/pdf`; el 📌 sigue siendo solo nota (D4) |

**Cerradas en la segunda ronda (2026-11-22, todas con la opción recomendada)**

| # | Pregunta | Decisión |
|---|---|---|
| Q9 | Un llamado al modelo no escribe muchas hojas, y el plan tiene hasta 10 secciones | **A.** El worker parte cada sección en tramos de ~1,5 hojas, un llamado por tramo, con el final del tramo anterior como contexto. No cambia el plan que acordó el alumno |
| Q10 | Con la key propia, la búsqueda, la indexación y la moderación las paga la plataforma | **A.** El PDF cuenta `ceil(hojas / 2)` contra el techo antiabuso diario de la key propia (`student-key-daily-ceiling`, 300); al llegar, el 429 de siempre con `params.lane: STUDENT_KEY` |
| Q11 | Con la key de la organización, la cantidad de PDFs (`max_files`) la decidía el ADMIN | **A.** Misma excepción que D14: con esa key el docente puede **bajar** `max_files`, no subirlo (422 `field=max_files`). Se expone `files_editable` en `notebook/settings`. Sin cambio de esquema |
| Q12 | La guarda técnica de 100 hojas con la key propia | **A.** `limits.pdf_technical_max_pages` en el contrato; el modal no la muestra y solo avisa al pasarla («máximo técnico: 100 hojas por PDF») |
| Q13 | Costo de reintentar un PDF que falló | **A.** Se cobra de nuevo: al fallar se liberó la reserva y solo se liquidó el costo real |
| Q14 | Errores de hojas | **A.** Pasar el máximo del docente o la guarda técnica responde 422 `VALIDATION_ERROR` con `field=pages` y `params.max` |

## 13. Fuera de alcance

Imágenes, diagramas o tablas maquetadas dentro del PDF; plantillas de diseño elegibles; otros formatos (Word,
presentación); editar el PDF ya generado (se genera otro desde un resumen); compartirlo con el docente u otros
alumnos; generar desde la burbuja o las menciones; guardar el original de las fuentes subidas.

## 14. Notas de implementación del backend (2026-11-22)

Detalle y evidencia en el [registro](../../registro/2026-11-22-cuaderno-resumen-pdf.md). Diferencias con lo diseñado:

| # | Diseño | Implementado | Por qué |
|---|---|---|---|
| 1 | Plan inválido → resumen sin plan | Plan de respaldo con los subtítulos del resumen; sin subtítulos, sin plan | El resumen casi siempre puede ir a PDF aunque el modelo falle el JSON |
| 2 | Indexar el Markdown generado | Se indexa el propio PDF con la ingesta de siempre | Las citas apuntan a la página real y no se duplica el troceo ni el saneado |
| 3 | Campos nuevos en `/settings` | Sub-recurso `/settings/pdf` y `/admin/notebook/settings/pdf` | Se editan con otra regla que el resto de la sección; `/settings` no cambia |
| 4 | `files_editable` en `/settings` (Q11) | `max_files` en `/settings/pdf`; con la key de la institución, el valor más bajo del docente rige | Misma columna, una sola regla de edición para lo que limita el PDF |
| 5 | Estado «generando» | `QUEUED` con `next_attempt_at = infinity` mientras se genera | Sin tocar el `CHECK` de estados de la fuente |
| 6 | — | Con la política cortada, los límites del PDF tampoco se editan | Mismo criterio que el resto de la sección |

Configuración (`application.yml`): `llm.agent.notebook.pdf.enabled` (apagado), `technical-max-pages` (100),
`default-max-pages` (10), `invocation-timeout-ms` (60000), `worker-delay-ms` (5000).
