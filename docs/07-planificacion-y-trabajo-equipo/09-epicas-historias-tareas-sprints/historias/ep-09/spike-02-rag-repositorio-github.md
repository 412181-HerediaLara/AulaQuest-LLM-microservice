# G03 — Spike: ingesta de material teórico alojado en repositorios de GitHub (links → extracción → embeddings → índice)

- **ID interno:** LLM-EP09-SPIKE-02 *(provisorio, a confirmar)*
- **Épica:** EP-09 · RAG y consulta de material (F3)
- **Taiga:** *(a asignar)*
- **Tipo:** Spike (enabler; no acredita la **V** de INVEST como funcionalidad de usuario)
- **Sprint:** *(a definir en Planning)* · **Estimación (plan):** ~15 h · **Puntos sugeridos (Fibonacci):** 5
- **Dependencias:** se relaciona con LLM-EP09-H01 (ingesta/indexado), H02 (consulta con citas), H05 (fallos y dead-letter) y H09 (operación de material). No bloquea a ninguna.
- **Insumo:** spike [`06 — RAG sobre material teórico en repositorios de GitHub`](../../../../03-capacidades-de-ia/rag-e-ingesta/06-spike-rag-repositorio-github.md)
- **Referente de producto:** *(a completar en Planning)*

---

## Descripción (Como / Quiero / Para)

- **Como:** equipo de ingeniería de `llm-service` y docentes que publican material teórico en repositorios de GitHub
- **Quiero:** determinar cómo ingerir, extraer, fragmentar, embeber e indexar material teórico alojado en repositorios de GitHub **y archivos Markdown editables desde Cursos** —organizados en carpetas/unidades— reutilizando el pipeline RAG vigente
- **Para:** que ese material quede disponible para consulta con citas verificables (`repo · ruta · sección · commit` o `archivo · sección · versión`) sin duplicar el pipeline, sin romper los contratos vigentes y con una decisión de diseño registrada

---

## Notas / Observaciones

- **Reglas de negocio:**
  - Un repositorio **no es un `LINK`**: `LINK` es una sola página HTML extraída con Jsoup a profundidad 0; un repo es un árbol de archivos con revisiones. Reutilizarlo como si fuera lo mismo produce citas ambiguas y pérdida de contenido.
  - El material teórico se identifica por **`course_cohort_id` + `content_id` + `version`**, igual que el resto del material; el repositorio es solo el **origen**.
  - La **revisión indexada** debe quedar fijada (commit SHA). Una rama es un puntero móvil y no sirve como identidad de versión.
  - El **Markdown suelto** se carga desde el editor de Cursos y se trata como `FILE` con `media_type = text/markdown`; el editor, los permisos y el guardado son de Cursos, no de `llm-service`.
  - Toda edición de un material genera una **versión nueva** (monotónica) y una baja es **lógica**; no se reutilizan números ni se borra físicamente.
  - Las **carpetas del repo** aportan la ruta de cita; `unit`/`topic` aportan el filtro pedagógico. La **nomenclatura es obligatoria** en el alta (`NN-slug`, kebab-case, unidad real del curso): si no cumple, no se publica. Solo un modo `LEGACY` explícito acepta repos existentes no conformes.
  - Solo se indexa **material autorizado**. La licencia del repositorio y la autorización del docente son condiciones de admisión, no un detalle posterior.
  - El spike **no implementa** el origen nuevo en producción, **no crea tablas, migraciones ni dependencias** y **no modifica contratos** OpenAPI/AsyncAPI. Si la decisión implica trabajo, nace una historia nueva.
- **Pregunta guía:** ¿cuál es la forma más simple, segura y barata de convertir un enlace a un repositorio de GitHub en material RAG consultable, conservando la trazabilidad archivo/revisión y reutilizando chunking, embeddings y pgvector sin tocar sus contratos?
- **Validaciones:**
  - Todo ensayo se hace sobre **repositorios reales autorizados** (públicos o privados con token de lectura de alcance mínimo).
  - Cada alternativa se evalúa con los mismos criterios: fidelidad de extracción, calidad de citas, costo, latencia, complejidad operativa, seguridad, versionado y comportamiento sin IA.
  - Toda cifra lleva fuente y fecha o queda marcada `(a medir)`.
- **Datos obligatorios:**
  - Al menos **dos repositorios de muestra**: uno pequeño y curado (por ejemplo, un repo de apuntes en Markdown) y uno mediano con estructura `docs/` y archivos mixtos (`.md`, `.pdf`, imágenes).
  - Un **set de preguntas de recuperación** etiquetado con `archivo + sección` esperada.
  - La **URL canónica**, la **rama o tag** y el **commit SHA** fijado para cada corrida.
- **Performance (tiempos, volumen, límites):**
  - Medir: tiempo total de ingesta por repo, cantidad de archivos descargados, bytes transferidos, cantidad de chunks y de llamadas de embedding, latencia P50/P95 de la extracción y **recall@K** sobre el set de preguntas `(a medir)`.
  - Fijar límites explícitos: tamaño máximo de repo, cantidad máxima de archivos, tamaño máximo por archivo, cantidad máxima de páginas/chunks por material.
  - Considerar los límites de la API de GitHub (requests/hora por token y por IP) y el costo de embeddings por documento.
- **Seguridad (roles, permisos, datos sensibles):**
  - El fetch pasa por el **AI Gateway/guarda de salida** existente (`OutboundUrlGuard`): solo `https`, host permitido (`github.com`, `api.github.com`, `raw.githubusercontent.com`, `codeload.github.com`), sin IPs privadas ni redirecciones fuera de la allowlist.
  - Si se admiten repos privados, el token es **de lectura, por repositorio y rotable**; nunca se registra en logs, jobs, dead-letter ni eventos.
  - Se rechazan rutas con *path traversal*, archivos binarios no soportados y repositorios con contenido malicioso o instrucciones embebidas (el pipeline ya marca `instruction_suspect`).
  - Aislamiento estricto por `course_cohort_id`; un material de una cohorte no puede recuperarse desde otra.
- **Accesibilidad (WCAG / teclado / lectores):** no aplica al spike.
- **Otros:**
  - `pgvector` ya está habilitado (`V28__tutor_conversations_and_rag.sql`); el spike **no asume** más soporte que el que fijan las migraciones vigentes.
  - El pipeline actual admite `FILE`, `LINK` y `VIDEO`; no existe `text/markdown` como tipo propio ni parser Markdown dedicado, y `rag_chunks` no guarda ruta de archivo ni revisión.
  - **Antecedentes:** [`01 — Almacenamiento e ingesta`](../../../../03-capacidades-de-ia/rag-e-ingesta/01-almacenamiento-e-ingesta.md), [`03 — Operación y contrato de ingesta`](../../../../03-capacidades-de-ia/rag-e-ingesta/03-operacion-y-contrato-de-ingesta.md), [`04 — RAG comparado`](../../../../03-capacidades-de-ia/rag-e-ingesta/04-spike-automatizacion-de-rag.md) y [`05 — Spec de ampliación del contrato de material`](../../../../03-capacidades-de-ia/rag-e-ingesta/05-spec-ampliacion-contrato-material.md).

---

## Criterios de Aceptación (CA)

- [x] **CA1:** el informe compara las alternativas de obtención del repositorio (API de contenidos, `raw`, tarball/zipball, clon superficial) bajo los mismos criterios, y recomienda una con su alternativa de fallback.
- [x] **CA2:** se corrió una prueba de punta a punta sobre al menos un repositorio real que produjo chunks consultables con cita `repo · ruta · sección` y commit SHA, y se registraron volumen, latencia y costo o su marca `(a medir)`.
- [x] **CA3:** el informe define la política de **selección de contenido** (qué archivos se indexan y qué se excluye), el **chunking de Markdown**, el tratamiento de PDFs, imágenes y código dentro del repo, y deja constancia de que la **nomenclatura de carpetas no bloquea** la publicación (selección interna de `llm-service`).
- [x] **CA4:** el informe define el **modelo de versión e idempotencia** (rama → commit SHA, reingesta por commit nuevo, no duplicación del mismo commit) y lo verifica con una corrida repetida.
- [x] **CA5:** el informe explicita la **integración con el contrato vigente** (nuevo `source_type` vs. reutilizar `LINK`, endpoint HTTP vs. evento de Cursos), el impacto en migraciones `CHECK`, OpenAPI/AsyncAPI y las aprobaciones necesarias. **Resuelto:** contrato v1.6.0 acordado en la issue #220.
- [x] **CA6 (negativo):** la prueba no usó datos sensibles, no expuso tokens en logs ni eventos, no envió material fuera del entorno sin aprobación y no creó tablas, migraciones, dependencias ni contratos.
- [x] **CA7:** el ciclo **alta/edición/baja** del Markdown editable queda **descartado** por decisión de Tema 02 (G2 = NO). Se documenta que no hay editor, que `FILE`/`LINK`/`VIDEO` mantienen `version = 1` y que `supersedes_version` no existe.
- [x] **CA8:** si la decisión requiere trabajo, quedan **propuestas** las historias de implementación, **sin cargarlas** en Taiga.

> **Resolución (2026-10-24):** issue #220. Tema 02 confirmó el origen `REPOSITORY` y descartó el
> editor de Markdown y la nomenclatura obligatoria. El contrato quedó en **v1.6.0** (principal
> **v9.13.0**) y el registro del cambio está en
> [`docs/registro/2026-10-24-contrato-ingesta-repositorio-1.6.0.md`](../../../../registro/2026-10-24-contrato-ingesta-repositorio-1.6.0.md).

---

## BDD

**Característica:** el equipo decide con evidencia cómo convertir un enlace a un repositorio de GitHub en material RAG consultable, con citas trazables y sin romper el pipeline vigente.

### Escenario 0 — Comparación con la misma vara

- **Dado:** las alternativas de obtención y los criterios acordados
- **Cuando:** se prueban con los mismos repositorios de muestra y el mismo set de preguntas
- **Entonces:** el informe muestra resultados comparables (archivos, chunks, latencia, costo, calidad de cita) y toda celda sin medir queda marcada `(a medir)`

### Escenarios de obtención

**Escenario A1 — Repo público por enlace**
- **Dado:** un enlace a un repositorio público con material teórico en Markdown
- **Cuando:** se resuelve la URL canónica y se obtiene el árbol de archivos de la rama indicada
- **Entonces:** se identifican los archivos indexables y se fija el commit SHA de la corrida

**Escenario A2 — Subdirectorio y rama/tag**
- **Dado:** un enlace con subdirectorio (`/tree/<ref>/docs`) o un tag
- **Cuando:** se ingiere
- **Entonces:** solo se indexa el subconjunto indicado y la cita conserva la ruta relativa al repo

**Escenario A3 — Repo inexistente o sin permiso**
- **Dado:** una URL que no existe o un repo privado sin token válido
- **Cuando:** se intenta obtener
- **Entonces:** el job falla con un código clasificable (`OBJECT_NOT_FOUND` / `SOURCE_REJECTED`) y **no** reintenta indefinidamente

**Escenario A4 — Límite de la API**
- **Dado:** un repositorio grande o una cuota de API agotada (`429`)
- **Cuando:** se ingiere
- **Entonces:** se aplica backoff y el job queda en un estado reintentable, o se rechaza por límite con motivo explícito

### Escenarios de extracción e indexado

**Escenario B1 — Markdown con estructura**
- **Dado:** un `README.md` y documentos `.md` con títulos
- **Cuando:** se extraen y fragmentan
- **Entonces:** cada chunk conserva archivo, encabezado de sección y texto; la cita permite ubicarlo sin ambigüedad

**Escenario B2 — Documentos binarios dentro del repo**
- **Dado:** un repo que contiene PDFs o documentos de oficina
- **Cuando:** se ingiere
- **Entonces:** se delega en el extractor vigente (`DocumentExtractionPort`) y se respetan los mismos límites y validaciones de firma que en `FILE`

**Escenario B3 — Contenido no indexable**
- **Dado:** un repo con binarios, `node_modules`, imágenes sueltas y archivos fuera de la allowlist
- **Cuando:** se seleccionan archivos
- **Entonces:** se excluyen con un registro de motivos y el material no falla por eso

**Escenario B4 — Consulta con cita**
- **Dado:** el material ya indexado en una cohorte
- **Cuando:** un alumno consulta sobre un tema del repo
- **Entonces:** la respuesta cita `repo · ruta · sección · commit` y se abstiene si no hay fragmento que supere el umbral

**Escenario B5 — Estructura inválida**
- **Dado:** un repo con una carpeta `pure con papas/` o un archivo `Apuntes finales (2).md`
- **Cuando:** el docente intenta publicarlo
- **Entonces:** el preflight lo rechaza con `path + código + mensaje`, no se emite el evento y no se indexa nada; corregir el nombre y reintentar es suficiente

### Escenarios de versión e idempotencia

**Escenario C1 — Mismo commit, dos corridas**
- **Dado:** un material ya indexado en el commit `X`
- **Cuando:** se reintenta la misma ingesta para el mismo commit
- **Entonces:** no se duplican chunks ni se crea una versión nueva

**Escenario C2 — Commit nuevo**
- **Dado:** el repositorio avanzó de `X` a `Y`
- **Cuando:** se publica una versión nueva del material
- **Entonces:** se indexa `Y`, queda como versión activa y la versión anterior se retira de forma auditada

**Escenario C3 — Rama móvil**
- **Dado:** un enlace que apunta a `main`
- **Cuando:** se ingiere dos veces en momentos distintos
- **Entonces:** la identidad de cada corrida es el commit resuelto, no el nombre de la rama

**Escenario C4 — Edición de Markdown**
- **Dado:** un material Markdown indexado en la versión `n`
- **Cuando:** el docente lo edita y Cursos publica `n+1` con `content_hash` nuevo
- **Entonces:** se indexa `n+1`, queda activa y la versión `n` se retira con auditoría; si el hash no cambió, no se reindexa

**Escenario C5 — Baja y restauración**
- **Dado:** un material indexado
- **Cuando:** Cursos publica `COURSE_MATERIAL_RETIRED` y luego el docente lo restaura
- **Entonces:** la baja es lógica (no se borran chunks ni auditoría) y la restauración entra como versión nueva, no reutiliza el número anterior

**Escenario C6 — Subcarpetas y unidades**
- **Dado:** un repo con `docs/01-fundamentos/` y `docs/02-arquitectura/`
- **Cuando:** se ingiere y se consulta filtrando por la unidad 2
- **Entonces:** solo se recuperan chunks de esa carpeta y la cita conserva la ruta relativa

### Escenarios de cierre

**Escenario D1 — Decisión registrada**
- **Dado:** el informe terminado
- **Cuando:** el equipo lo revisa
- **Entonces:** queda una recomendación explícita de obtención, selección, metadata, versión e integración, con sus condiciones de revisión

**Escenario D2 — Trabajo derivado (sin cargar)**
- **Dado:** una decisión que implica implementar
- **Cuando:** se cierra el spike
- **Entonces:** quedan propuestas las historias nuevas, sin cargarlas en Taiga

**Escenario D3 (negativo) — Sin fuga ni cambios de esquema**
- **Dado:** los repositorios y las corridas del spike
- **Cuando:** se audita
- **Entonces:** no hay tokens, claves ni datos personales en logs/eventos; no se creó ninguna tabla, migración, dependencia ni contrato

---

## Prototipo

- **Capturas:** no aplica.
- **Mock API / Swagger:** no aplica; el informe incluye diagramas de flujo (mermaid), la comparación de mecanismos de obtención y el diseño de puertos/metadata propuesto, sin contratos desplegados.
- **Script de apoyo:** *(a definir)* un script descartable de extracción para medir volumen y tiempos, fuera del código de producción.

---

## Estimación / Prioridad

- **Puntos sugeridos (Fibonacci):** 5, a confirmar en Planning Poker
- **Prioridad (MoSCoW):** Should — habilitaría una fuente de material teórico muy usada por la cátedra, pero el RAG ya funciona con `FILE`/`LINK`/`VIDEO` y no se bloquea sin esto.
- **INVEST:**
  - **Independiente:** no bloquea historias existentes; informa a H01/H02/H09.
  - **Negociable:** la lista de repositorios de muestra y los formatos admitidos se ajustan con el equipo.
  - **Valiosa:** evita copiar material a mano y habilita citas verificables sobre repos reales.
  - **Estimable:** 6 tareas de una jornada o menos, ~15 h.
  - **Pequeña:** cabe en un sprint (timebox).
  - **Testeable:** cada CA y cada escenario se responde con sí o no.

---

## Dependencias / Impactos

- **Servicios involucrados:** M1 (AI Gateway) para embeddings y salida HTTP; M2 (RAG) para ingesta; Tema 02 si el material se publica como evento `COURSE_MATERIAL_PUBLISHED`.
- **Módulos afectados (solo diseño en este spike):** `app/.../domain/rag`, `application/service`, `application/worker`, `infrastructure/rag`, migraciones Flyway, `docs/contracts/llm-service.openapi.yaml`, `docs/contracts/llm-service.asyncapi.yaml` y el contrato bilateral con Cursos.
- **Otros equipos / aprobaciones:** equipo del RAG (contrato de consumidor), Tema 02 (si el origen se declara como material publicado), quien gobierne los ADR y quien apruebe dependencias nuevas (cliente GitHub, parser Markdown).
- **Impacto en datos / migraciones:** **sí lo habría** al implementar: ampliar los `CHECK` de `source_type` en `rag_documents` y `rag_ingestion_jobs`, y decidir si se agregan columnas de ruta/revisión o un `metadata JSONB`. El spike **no las crea**; las propone y pide aprobación.
- **Riesgos y mitigación:**
  - Citas ambiguas en repos con muchos archivos → metadata de ruta/revisión por chunk.
  - Rate limit o repos gigantes → límites, selección por ruta/extensión y reingesta incremental.
  - Token con demasiado alcance o filtrado en logs → token de lectura por repo, redacción y auditoría.
  - Contenido no autorizado o licencia incompatible → autorización explícita del docente y registro de licencia.
  - Acoplarse a un proveedor → puerto `RepositoryExtractionPort` con adaptador GitHub intercambiable.

---

## Tareas hijas (Taiga)

| Tarea | Resumen | Tipo | h | Dep. | CA / Esc. | Estado |
|---|---|---|---:|---|---|---|
| **T1** *(ref a asignar)* | Acordar criterios, repos de muestra, set de preguntas y límites | Investigación / Análisis | 2 | — | CA1, CA2 · Esc. 0 | ⚪ Pendiente |
| **T2** *(ref a asignar)* | Evaluar mecanismos de obtención (API, raw, tarball, clon) | Investigación / Documentación | 3 | T1 | CA1 · A1–A4 | ⚪ Pendiente |
| **T3** *(ref a asignar)* | Definir selección de contenido, chunking de Markdown, subcarpetas y nomenclatura | Investigación / Diseño | 3 | T1 | CA3 · B1–B3, C6 | ⚪ Pendiente |
| **T4** *(ref a asignar)* | Diseñar metadata de cita y modelo de versión por commit/edición | Diseño / Análisis | 2 | T2, T3 | CA2, CA4, CA7 · B4, C1–C5 | ⚪ Pendiente |
| **T5** *(ref a asignar)* | Diseñar integración con el contrato vigente (repo + Markdown editable) y la seguridad (SSRF/token) | Diseño / Análisis | 3 | T2–T4 | CA5, CA7 · A3, A4 | ⚪ Pendiente |
| **T6** *(ref a asignar)* | Redactar el informe, el dictamen y proponer historias | Documentación | 2 | T2–T5 | CA2, CA6, CA7 · D1–D3 | ⚪ Pendiente |
| **Total** | | | **15** | | | |

> Las tareas se desglosan en el documento insumo [`06`](../../../../03-capacidades-de-ia/rag-e-ingesta/06-spike-rag-repositorio-github.md) §11 (plan de medición) y §12 (decisiones abiertas). Las historias derivadas quedarán propuestas en §13, sin cargar en Taiga.

---

## Fuera del alcance

- No implementa el origen `REPOSITORY` en producción, ni el adaptador de GitHub, ni el worker.
- No crea tablas, migraciones, columnas ni dependencias; no modifica contratos OpenAPI/AsyncAPI.
- No define la UI de carga de links ni el **editor de Markdown**: el editor y la fuente de verdad pertenecen a Cursos / frontend compartido. `llm-service` solo consume sus eventos.
- No ingiere repos privados de alumnos ni código de exámenes; el alcance es **material teórico autorizado**.
- No adopta un proveedor de embeddings nuevo: se reutiliza el vigente (768 dimensiones).
