# SDD — Disponibilidad del material del RAG por eventos de Cursos

> **Estado:** IMPLEMENTADO en `fix/disponibilidad-rag-eventos` (2026-11-15), apagado por defecto; ver §12.
> **Fecha:** 2026-11-15 · **Servicio:** `llm-service` (Tema 07)
> **Extiende:** [`08-alcance-por-unidad-del-tutor.md`](08-alcance-por-unidad-del-tutor.md) (exclusión por
> consulta HTTP, PR #450) y [`10-sdd-ingesta-secciones-teoricas.md`](10-sdd-ingesta-secciones-teoricas.md).
> **Aprobado el 2026-11-15:** migración `V259`, renumerada `V292` (§5), consumo del evento (§4) y las decisiones D1 a D5 de §3.
> **Productor:** Cursos (Tema 02), tópico `courses.events`. No requiere cambios en otros servicios.
> **Revisado contra:** `tpi-course` `origin/develop` c4cdc79a, `tpi-roadmap` `origin/develop` 93e0f7e9 y
> `tpi-llm` c09eabc60, los tres al 2026-11-14.

## 1. Problema

Un docente configura una ventana de disponibilidad y espera que, fuera de ella, el material deje de
estar al alcance de la IA. Hoy no pasa: un PDF con una ventana de 2 minutos siguió siendo usable.

Regla pedida: **cuando la disponibilidad de un material termina (o todavía no empezó), ningún dominio
interno de `llm-service` puede leerlo** — tutor, bienvenida, agente, generador del docente ni listados.

## 2. Cómo se maneja la disponibilidad hoy

### 2.1 Quién guarda qué

| Servicio | Qué guarda | Granularidad |
|---|---|---|
| Cursos | `content_restriction_set`: condiciones `DATE`, `GROUP`, `SECTION_COMPLETED`, operador `ALL`/`ANY`, `on_unmet` `HIDDEN`/`LOCKED` | Sección y actividad. **No existe por `course_content`.** |
| Roadmap | `available_from`/`available_until` en `SectionEntity` y `NodeEntity`, interruptor `available`, excepción por alumno | Unidad y **nodo**. Un nodo `CONTENT` apunta al material por `content_id`. |
| llm-service | Nada. Recalcula la apertura de secciones leyendo Cursos por HTTP. | Sección |

- Roadmap lee de Cursos (secciones, restricciones, grupos, material) y nunca le escribe. La ventana del
  nodo no sale de su base: no hay evento que la lleve ni endpoint M2M que la exponga por `content_id`.
- El caso reportado es una ventana **de nodo de Roadmap**, por eso es invisible para Cursos y para llm.
- En Cursos, las restricciones de actividad se persisten pero `SectionRestrictionEvaluator` no las
  evalúa; el listado y la descarga de material aplican solo la restricción de la sección.

### 2.2 Lo que Cursos ya publica y llm ignora

En `courses.events`, contrato `llm-service-courses-service-material-ingestion.asyncapi.yaml` de Cursos:

- `COURSE_MATERIAL_PUBLISHED` trae `available_from` y `available_until`: la primera condición `DATE`
  de la **sección directa** del material.
- `COURSE_SECTION_AVAILABILITY_CHANGED` (`course_cohort_id`, `section_id`, `available_from`,
  `available_until`, `changed_at`) se emite al crear, editar o borrar la ventana de una sección y al
  clonar una cohorte. Ambos extremos nulos significan "sin ventana".
- `SectionAvailabilityReplayController` reemite las ventanas ya configuradas.

`CourseMaterialListener` descarta el segundo con un warning "tipo no soportado" y no lee los campos del
primero.

### 2.3 Lo ya implementado en llm (PR #450, 2026-11-09) y por qué no alcanza

Exclusión por consulta HTTP a Cursos (`GatewayCourseSectionsClient` → `PublicSections`):

| Camino | Filtro actual |
|---|---|
| Tutor del desafío (`TutorSectionAvailability`) | Por alumno, solo con el flag encendido |
| Chat 1 a 1 del agente (`StudentMaterialScope`) | Por alumno, sin flag |
| Generador (`SectionAvailabilityGeneratorMaterial`) | Solo ventanas vencidas, con el flag |
| `TutorWelcome`, listado de `TutorMaterials` | Ninguno |

Problemas detectados:

1. `LLM_RAG_SECTION_AVAILABILITY_ENABLED` vale `false` por defecto y no figura en `compose.server.yaml`,
   que solo pasa al contenedor las variables que lista.
2. Depende de los scopes `course.sections.read` y `course.restrictions.read`; al 2026-10-24 Users los
   rechazaba (ver `docs/contracts/equipos/tema-01-issue-scopes-secciones-para-el-tutor.md`). Sin ellos y
   con el flag encendido, el tutor excluye todo el material con sección.
3. La estructura se cachea 60 s por cohorte y nada la invalida.
4. La bienvenida y el listado de materiales no filtran.
5. `PublicSections.satisfied` exige todas las condiciones con `ALL`; Cursos trata varias condiciones
   `GROUP` como alternativas entre sí. llm cierra material que el alumno sí ve.
6. `SECTION_COMPLETED` siempre cierra, porque llm no conoce el progreso (intencional).

## 3. Decisiones

| # | Decisión | Recomendación | Estado |
|---|---|---|---|
| D1 | Fuente del dato | Eventos de Cursos, el mismo canal por el que llega el material | Acordado |
| D2 | Antes de `available_from` | Cerrado, igual que después del cierre | Acordado (2026-11-15) |
| D3 | Generador del docente | Aplicar la misma regla; cambia lo decidido el 2026-11-09 (solo vencidas) | Acordado (2026-11-15) |
| D4 | Flag | Reutilizar `llm.rag.section-availability.enabled` y sumarlo a `compose.server.yaml`, apagado por defecto | Acordado (2026-11-15) |
| D5 | Migración `V259` | Tabla nueva (§5) | Aprobada (2026-11-15) |
| D6 | Divergencia de grupos (§2.3.5) | Fuera de este cambio; reportarla aparte | **Pendiente**; no se tocó |

## 4. Diseño

```
Cursos ── courses.events ──► CourseMaterialListener
                                │  COURSE_SECTION_AVAILABILITY_CHANGED
                                │  COURSE_MATERIAL_PUBLISHED (available_from / available_until)
                                ▼
                     llm.rag_section_availability   (una fila por sección con ventana)
                                ▲
        predicado SQL único contra now(), aplicado en cada lectura del RAG
                                │
   vectorial · léxico · documentos · secciones · generador · páginas
```

- **Dominio (`domain/rag`):** un `record` con la regla de apertura — desde inclusivo, hasta exclusivo,
  extremos nulos sin límite. Sin Spring ni JDBC.
- **Puerto de salida y adaptador JDBC:** guarda solo si `changed_at` es más nuevo que el almacenado y
  deja la fila con ambos extremos nulos cuando ambos llegan nulos (SDD 19 D3):
  cuenta como abierta pero conserva `changed_at`, así un evento más viejo no resucita la ventana.
- **Listener:** atiende `COURSE_SECTION_AVAILABILITY_CHANGED` y siembra la ventana de
  `COURSE_MATERIAL_PUBLISHED` solo si la sección no tiene ninguna (ver §12). Conserva la idempotencia por
  `event_id`, la validación del envelope, la propagación de `traceparent`/`X-Request-Id` y el
  dead-letter existentes.
- **Filtro central:** un fragmento SQL compartido que cierra un documento cuando **todas** sus
  secciones conocidas están fuera de ventana (la regla de `CLOSED_DOCUMENTS`). Mira la sección del
  material y su unidad (`unit_section_id`). Se aplica en `PgVectorStoreAdapter`,
  `PgLexicalIndexAdapter`, `RagDocumentRepository`, `MaterialSectionRepository`,
  `JdbcGeneratorMaterialAdapter` y `RagPageRepository`.
- **Lo existente:** la parte de fechas de `StudentMaterialScope` y `PublicMaterialService` queda
  redundante. La consulta HTTP se conserva solo para grupo y prerrequisito.

Al evaluarse contra `now()` en cada consulta, el corte es al segundo y no hace falta un job ni caché.

## 5. Modelo de datos (migración `V292`, aprobada como `V259` el 2026-11-15)

Tabla `llm.rag_section_availability`:

| Columna | Tipo | Nota |
|---|---|---|
| `course_cohort_id` | `UUID NOT NULL` | Clave de partición |
| `course_section_id` | `UUID NOT NULL` | Sección de Cursos |
| `available_from` | `TIMESTAMPTZ` | Nulo = sin inicio |
| `available_until` | `TIMESTAMPTZ` | Nulo = sin cierre |
| `changed_at` | `TIMESTAMPTZ NOT NULL` | Del evento; descarta eventos viejos |
| `organization_id` | `UUID` | Mismo criterio que el resto de las tablas `rag_*` |

Clave primaria `(course_cohort_id, course_section_id)`. Sin fila = sin restricción. `V259` era el
siguiente número libre al 2026-11-15, pero `develop` la ocupó después (`V259__user_keys_organization.sql`) y
llegó hasta `V265`; al integrar `develop` la migración pasó a `V266` y, al ocuparla otra migración de `develop`, a `V271`; como `develop` también ocupó `V271` (`V271__notebook_sources.sql`), quedó en `V279`. Luego `develop` ocupó `V279`, `V280`, `V281`, `V282` y `V286`, así que quedó en `V292`, siempre sin cambiar su contenido.

## 6. Contratos

- **AsyncAPI:** llm pasa a consumir un evento que Cursos ya publica; no se pide nada a Cursos. Hay que
  registrarlo en los contratos de llm (cambio aditivo, confirmar antes de editar).
- **OpenAPI `/api/llm/**`:** sin cambios.

## 7. Plan de implementación

Rama `feature/rag-disponibilidad-por-eventos` desde `develop`.

1. Migración `V259` (tras aprobar D5).
2. `record` de dominio, puerto y adaptador JDBC.
3. Consumo de los dos eventos en `CourseMaterialListener`.
4. Fragmento SQL central en los seis adaptadores, detrás del flag (D4).
5. Retirar la evaluación de fechas redundante; conservar grupo y prerrequisito por HTTP.
6. Carga inicial: coordinar con Cursos la ejecución del reenvío.
7. Pruebas (§8).
8. Actualizar `08-alcance-por-unidad-del-tutor.md`, este SDD y el contrato.
9. Gate: `git diff --check`, `./mvnw clean compile`, `./mvnw verify`, `./mvnw jacoco:report` (≥ 90%).

## 8. Pruebas

- **Unitarias:** regla de ventana, con los bordes exactos de inicio y cierre.
- **Listener:** evento nuevo, duplicado, fuera de orden, ambos extremos nulos, sección desconocida y
  payload inválido a dead-letter.
- **Integración (Testcontainers):** cada adaptador filtrado, con documentos abiertos, cerrados, sin
  sección y con una sección abierta y otra cerrada.
- **Escenario real:** ventana de 2 minutos; verificar antes, durante y después en tutor, bienvenida,
  agente y generador, y el caso de error (evento inválido, Cursos caído no afecta el corte).

## 9. Límites y fuera de alcance

- **Por sección, no por recurso.** Un PDF cierra con su sección. La ventana del nodo de Roadmap sigue
  sin efecto en llm hasta que Cursos la conozca; como `available_from`/`available_until` ya viajan por
  material, ese día llm no cambia.
- **Grupo y prerrequisito** no viajan en el evento.
- **Jerarquías de más de dos niveles:** el evento trae solo la ventana de la sección directa; el filtro
  cubre la sección y su unidad.
- **Material sin sección conocida** (previo a `V180` o subido directo a llm) queda siempre abierto.
- **Excepciones por alumno de Roadmap** no se consideran.

## 10. Hallazgos en otros servicios (solo reportar, no corregir desde llm)

- **Roadmap:** `UnitMaterialService` (`GET /courses/{id}/materials`) no aplica la ventana de fechas del
  nodo; fuera de ella sigue devolviendo título y URL. Leído en código, no probado.
- **Cursos:** las restricciones de actividad se guardan y se exponen, pero no se evalúan.
- **Cursos:** su documentación dice que `ALL` exige todas las condiciones; el evaluador agrupa las
  `GROUP` como alternativas.

## 11. Handoff

**Estado al 2026-11-15:** investigación y diseño cerrados; **no se modificó código, migraciones ni
configuración** en ningún repo. Lo único creado es este documento.

**Para retomar:**

1. Cerrar D2, D3, D4 y D6 (§3) y obtener la aprobación explícita de `V259` (D5).
2. Reconfirmar que `V259` sigue libre y crear la rama desde `develop` actualizado.
3. Seguir §7 en orden, mostrando el SQL de la migración antes de crear el archivo.

**Sin verificar:**

- Valor real de `LLM_RAG_SECTION_AVAILABILITY_ENABLED` en el contenedor desplegado.
- Si Users ya otorga `course.sections.read` y `course.restrictions.read`.
- Quién puede invocar el reenvío de Cursos y con qué permisos.
- Los tests del PR #450 no se corrieron en esta revisión.
- El hueco de Roadmap (§10) no se probó contra un entorno.

**Estado de los repos locales:**

- `tpi-llm`: rama `feature/help-manual-markdown`, con cambios ajenos sin commitear en `compose.yaml` y
  `08-alcance-por-unidad-del-tutor.md` (documentan el flag) y la carpeta `docs/03-capacidades-de-ia/skills/`.
- `tpi-course`: checkout local 923 commits detrás de `origin/develop`; leer siempre `origin/develop`.
- `tpi-roadmap`: checkout local en `main` del 2026-10-28; leer `origin/develop`.

**Datos del caso reportado:** `rag_documents.id` e52c304f-d683-4972-81f0-28a7a143e531 · `content_id`
8ec666c1-8e13-4131-81c5-06870f67de9a · cohorte c914b155-d6ee-41cd-a03a-f500d2dfad5f · sección
7682d409-b29f-40c2-b06c-67c700ded28b (figuraba con `is_visible:false` y sin condiciones en Cursos).

## 12. Implementación (2026-11-15)

Rama `fix/disponibilidad-rag-eventos`. El §11 queda como registro del estado previo.

| Paso de §7 | Estado | Dónde |
|---|---|---|
| 1. Migración | Hecho | `V292__rag_section_availability.sql` (era `V259`, luego `V266` y `V271`, ver §5), con los triggers `fill_organization_id` y `zz_require_organization_id` del resto de las tablas `rag_*` |
| 2. Dominio, puerto y JDBC | Hecho | `SectionAvailabilityWindow`; `MaterialSectionPort.saveAvailability` en `MaterialSectionRepository` |
| 3. Consumo de eventos | Hecho | `SectionAvailabilityRecorder`, invocado desde `CourseMaterialListener` y `MaterialSectionRecorder` |
| 4. Filtro SQL central | Hecho | `SectionAvailabilityFilter` en los seis adaptadores, detrás del flag |
| 5. Retirar fechas por HTTP | **No hecho** | Ver abajo |
| 6. Carga inicial | **Pendiente, externo** | Cursos tiene que ejecutar el reenvío de ventanas |
| 7. Pruebas | Hecho, salvo el escenario real | `SectionAvailabilityWindowTest` (invariantes), `SectionAvailabilityFilterTest`, `CourseMaterialListenerAvailabilityTest`, `SectionAvailabilityIT` |
| 8. Documentación y contrato | Hecho | Este SDD, `08-alcance-por-unidad-del-tutor.md` y `llm-service.asyncapi.yaml` v9.24.0 |

Diferencias con el diseño de §4:

- **Puerto:** la ventana se guarda por `MaterialSectionPort` en vez de un puerto nuevo. El listener ya recibe ese
  puerto y su constructor está en el máximo de parámetros de Checkstyle.
- **`COURSE_MATERIAL_PUBLISHED` solo siembra la ventana; nunca la cambia ni la borra** (revisión del PR #505).
  `published_at` y `changed_at` no son el mismo reloj: con un upsert por `published_at`, un publish reprocesado con
  `published_at` T3 posterior a una baja en T2 revivía la ventana vieja. Ahora el publish inserta solo si la sección
  no tiene fila (`on conflict do nothing`) y con `changed_at = -infinity`, así que cualquier
  `COURSE_SECTION_AVAILABILITY_CHANGED` la reemplaza, aunque su `changed_at` sea anterior al `published_at`. Los
  cambios y las bajas llegan únicamente por `COURSE_SECTION_AVAILABILITY_CHANGED`. Solo guarda cuando trae sección y
  al menos un extremo: un evento sin los campos opcionales no puede abrir material por error. Supuesto: Cursos emite
  `COURSE_SECTION_AVAILABILITY_CHANGED` en cada alta, edición o baja de la ventana (§2.2); si una edición llegara solo
  en un publish, llm no la vería hasta el reenvío (`SectionAvailabilityReplayController`).
- **Una ventana inválida en `COURSE_MATERIAL_PUBLISHED` no frena la ingesta, pero queda visible:** warning y la
  métrica `llm.rag.section.availability.ignored`; el material se indexa sin restricción. No va a dead-letter porque el
  material es válido y reprocesarlo lo ingeriría de nuevo. En `COURSE_SECTION_AVAILABILITY_CHANGED` el mismo caso va a
  dead-letter (`invalid_section_availability`).
- **La unidad cierra a sus secciones:** un material queda cerrado si su sección **o** su unidad están fuera de
  ventana.
- **La ventana se guarda siempre**, aunque el flag esté apagado: al encenderlo los datos ya están.
- **Un fallo de base al guardar la ventana de `COURSE_MATERIAL_PUBLISHED` frena el mensaje entero.** El listener
  corre en una transacción y en Postgres un error la deja abortada, así que ingerir igual no es posible sin un
  savepoint. El error sube y `CourseMaterialKafkaConfiguration` reintenta o descarta el mensaje, como con el resto
  de los fallos de base del listener.
  **Riesgo aceptado:** si el guardado falla de forma persistente (p. ej. el trigger `zz_require_organization_id` no
  encuentra la organización del curso), el **material entero** no se ingesta: tras los reintentos el
  `COURSE_MATERIAL_PUBLISHED` va a dead-letter (`unprocessable`) y el alumno no ve ese material en la IA hasta que se
  corrija la causa y se reprocese. Se prefiere a ingerir material sin su ventana, que lo expondría fuera de fecha. Se
  detecta por `llm.rag.ingestion.events.rejected{reason="unprocessable"}` y la fila en `event_dead_letter`.

Paso 5, por qué no se hizo: `StudentMaterialScope` (chat del agente) evalúa las fechas sin flag. Con el flag de
eventos apagado por defecto, y sin la carga inicial de Cursos, quitar esa evaluación dejaría sin corte por fechas
lo que hoy sí se corta. La evaluación HTTP queda como estaba; es redundante con el flag encendido y no cambia el
resultado, salvo que una reapertura puede tardar hasta 60 s por la caché existente. Retirarla cuando el flag esté
encendido en el servidor y la carga inicial confirmada.

Commit previo en la rama (`4f182b8c8`, 2026-11-15): traía otra implementación parcial que se reemplazó para
cumplir este SDD. Su `V259` usaba `section_id` y `updated_at`, sin `changed_at` (§5), así que no descartaba
eventos viejos ni borraba la fila con ambos extremos nulos (§4); el corte restaba ids solo en el tutor y en el
generador (`putWindow`, `closedDocumentsByWindow`, `AvailabilityRecorder`), sin la unidad ni la bienvenida, el
agente y los listados. Sus cuatro casos de `AvailabilityRecorderTest` quedaron cubiertos por
`CourseMaterialListenerAvailabilityTest`. Se conservó su etiqueta de dead-letter. **Quien haya aplicado esa
`V259` en una base local tiene que recrearla**: el archivo cambió y Flyway rechaza el checksum. Lo mismo vale
para la `V259__rag_section_availability.sql` de esta rama, que ahora es `V292`: chocaba con la `V259`, la `V266`, la `V271`, la `V279` y la `V286` de `develop`.

Corregido por [`19-sdd-correcciones-revision-disponibilidad-rag.md`](19-sdd-correcciones-revision-disponibilidad-rag.md) (D3): la baja
deja una fila sin límites en vez de borrarla, de modo que un reenvío más viejo no la reabre.

Sin verificar: el escenario real de §8 (ventana de 2 minutos contra un entorno con Cursos y Kafka) y todo lo
listado como "Sin verificar" en §11.
