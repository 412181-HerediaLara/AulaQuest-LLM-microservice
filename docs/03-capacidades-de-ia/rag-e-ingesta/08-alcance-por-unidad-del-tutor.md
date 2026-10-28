# Nota de capacidad — Alcance de material por unidad en el Tutor

> Especificación funcional y técnica de la regla de filtrado RAG por unidad pedagógica
> para el Tutor Inteligente (HU 11990 · Tarea 11999 · FR-010).

## 1. Metadatos

- **Capacidad:** Tutor Inteligente / RAG (Recuperación y Contexto).
- **Servicio:** `llm-service` (Tema 07).
- **Épica / Historia:** G03 — Tutor / HU 11990 (`hu-11990`).
- **Contratos:**
  - OpenAPI: **4.27.0** (`docs/contracts/llm-service.openapi.yaml`).
  - AsyncAPI de material: **1.8.0** (`docs/contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml`).
- **Migración de persistencia:** **V191** (`V191__rag_material_unit_scope.sql`).
- **Estado:** implementado y documentado.
- **Ficha de registro:** [`docs/registro/2026-10-21-tutor-rag-alcance-por-unidad.md`](../../registro/2026-10-21-tutor-rag-alcance-por-unidad.md).

---

## 2. Contexto y problema

Hasta la incorporación de esta regla, la recuperación de fragmentos del Tutor Inteligente se realizaba sobre la totalidad del material indexado para la cohorte del curso (`course_cohort_id`). Esto presentaba un problema pedagógico relevante:

- Un alumno resolviendo un desafío práctico perteneciente a la **Unidad 1** podía recibir explicaciones, pistas o fragmentos conceptuales extraídos de documentos de la **Unidad 4** o unidades posteriores si coincidían semánticamente con su consulta.
- El campo `unit` provisto originalmente por el microservicio de Cursos (`courses-service`) es texto libre descriptivo (por ejemplo, el nombre asignado por el docente a la sección) y no provee un orden numérico confiable para discriminar la secuencia pedagógica.
- Aunque Cursos publicaba el identificador de sección (`course_section_id`), `llm-service` no lo persistía en sus estructuras de material ni disponía de la jerarquía ni del orden numérico de la unidad.

El objetivo de esta capacidad es acotar la búsqueda contextual de modo que el Tutor use exclusivamente el material de la unidad en la que se encuentra el alumno y de las unidades anteriores, sin adelantar contenidos.

---

## 3. La regla de alcance por unidad

Cuando el alumno formula una pregunta al Tutor durante un desafío práctico, el contexto RAG se filtra bajo las siguientes premisas:

1. **Unidad actual y anteriores:**
   Si el pedido incluye la sección del desafío (`course_section_id`), el Tutor resuelve el orden numérico de la unidad correspondiente (`maxUnitOrder`). En la búsqueda vectorial (vínculos de `llm.rag_material_documents` con la unidad de cada material en `llm.rag_material_sections`), únicamente se recuperan fragmentos cuyo orden de unidad sea menor o igual al orden resuelto (`unit_order <= maxUnitOrder`), además del material general sin unidad.
2. **Material sin unidad siempre visible:**
   Los materiales que cuelgan del curso en general (sin sección de unidad asignada o con `unit_order IS NULL`) se consideran transversales y están siempre visibles y disponibles para todas las unidades.
3. **Documento compartido toma el menor orden:**
   Si un documento físico indexado está vinculado a múltiples materiales de distintas unidades (por ejemplo, utilizado tanto en la Unidad 1 como en la Unidad 3), se adopta el **menor orden** entre sus vínculos activos (`min(s.unit_order)`). De este modo, el material resulta accesible desde la primera unidad pedagógica en que se necesita.
4. **Un vínculo sin unidad hace visible al documento:**
   Si un documento físico cuenta con varios vínculos activos en la cohorte y al menos uno de ellos no posee unidad asignada (`unit_order IS NULL`), el documento se mantiene visible para cualquier consulta de cualquier unidad (`having bool_and(s.unit_order is not null)`).
5. **Mayor orden ante órdenes distintos para una misma sección:**
   Si para una misma sección existieran inconsistencias temporales o múltiples vínculos activos con distinto `unit_order` (por ejemplo, ante un reordenamiento de contenidos en Cursos aún no convergente), `llm-service` resuelve el orden tomando el **mayor** (`max(unit_order)`), garantizando la opción más permisiva para no privar al estudiante de material pertinente.

---

## 4. Quién manda cada dato (Fronteras arquitectónicas)

Para esta regla, `llm-service` **no consulta a Cursos en el momento de la pregunta**: el llamador y los eventos suministran los datos necesarios. (El @agente sí lee la estructura de secciones de Cursos por el API Gateway, con `GatewayCourseSectionsClient`; hoy Identity no otorga los scopes `course.sections.read` y `course.restrictions.read`, así que derivar la unidad de esa estructura dependería de otro equipo igual que el evento.)

```
[ Desafío Práctico ] ──( HTTP POST /interactions + course_section_id )──> [ llm-service: Tutor ]
                                                                                   │
                                                                           (resuelve orden)
                                                                                   │
[ Cursos (courses-service) ] ──( Kafka: COURSE_MATERIAL_PUBLISHED )────────> [ llm-service: Ingesta ]
  - course_section_id                                                       (guarda sección, unidad
  - unit_section_id                                                          y orden en
  - unit_order                                                               rag_material_sections)
```

- **Desafío práctico (`practical-challenges`):**
  Envía el campo opcional `course_section_id` (UUID) en el cuerpo del pedido `POST /api/llm/v1/tutor/interactions` dentro de `TutorInteractionInput`.
  El intento lo crea el Motor (Tema 03), que recibe del roadmap el `nodeId`, no la sección. El `sectionId` del front es el de Roadmap; la sección de Cursos es su `courseSectionId`, que solo existe si la sección refleja una de Cursos. Por eso el dato baja Roadmap → Motor → Desafío práctico al crear el intento.
- **Cursos (`courses-service`):**
  En el evento Kafka `COURSE_MATERIAL_PUBLISHED`, suministra los metadatos de ubicación:
  - `course_section_id` (UUID): sección directa a la que pertenece el material.
  - `unit_section_id` (UUID): identificador de la sección de primer nivel (unidad raíz).
  - `unit_order` (Integer ≥ 0): posición u orden numérico de la unidad en el programa del curso.

---

## 5. Compatibilidad y resiliencia (Cero 5xx)

El mecanismo está diseñado con retrocompatibilidad estricta y tolerancia a fallos:

- **Sin sección (`course_section_id` ausente o nulo):**
  Si el cliente no envía la sección (por ejemplo, clientes legados o llamados donde no aplica un desafío puntual), el Tutor conserva su comportamiento previo y busca en todo el material de la cohorte.
- **Sección desconocida:**
  Si el identificador de sección enviado no coincide con ningún material indexado de la cohorte en `llm-service`, se asume que no hay orden determinable y la búsqueda se ejecuta sobre todo el material del curso.
- **Falla de persistencia al resolver el orden:**
  Si ocurre una falla transitoria de base de datos o timeout al resolver el orden de la sección en `TutorRagContextService`, la excepción es capturada de forma defensiva, se emite un log de advertencia `WARN` con el identificador de cohorte y tipo de excepción (sin filtrar datos sensibles ni el mensaje del alumno), y la búsqueda prosigue sin filtro sobre todo el curso, evitando retornar HTTP 5xx.
- **Idempotencia:**
  El campo `course_section_id` se incorpora a la huella de idempotencia (`TutorInteractionService.Request.fingerprint()`) únicamente cuando está presente, asegurando que las huellas de solicitudes previas sin sección se mantengan idénticas.

---

## 6. Persistencia y contratos

### 6.1. Contratos actualizados
- **OpenAPI 4.27.0** ([`llm-service.openapi.yaml`](../../contracts/llm-service.openapi.yaml)):
  Se adiciona el campo opcional `course_section_id` (formato UUID) en el esquema `TutorInteractionInput`. Un valor que no sea UUID es rechazado con código 400 ProblemDetail (RFC 7807) por la infraestructura estándar de validación.
- **AsyncAPI de material 1.8.0** ([`llm-service-courses-service-material-ingestion.asyncapi.yaml`](../../contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml)):
  Se agregan los campos opcionales `course_section_id`, `unit_section_id` y `unit_order` en el payload de `CourseMaterialPublishedEvent`.

### 6.2. Persistencia (Migración Flyway V191)
La migración `V191__rag_material_unit_scope.sql` es puramente aditiva y no realiza operaciones destructivas ni backfills:
- Añade `unit_section_id` (UUID, nullable) y `unit_order` (INTEGER ≥ 0, nullable) a `llm.rag_material_sections`, la tabla de V180 que ya guarda el `course_section_id` de cada material (cohorte + `content_id`) para el @agente. La sección no se duplica: tutor y agente leen la misma fila.
- La ubicación no pasa por la cola de ingesta (`rag_ingestion_jobs` y `RagIngestionJob.Source` no cambian): `MaterialSectionRecorder` la guarda al recibir `COURSE_MATERIAL_PUBLISHED`, igual que la sección de V180.
- Crea índices por cohorte y sección, y por cohorte y sección de unidad, para resolver el orden (`MaterialSectionRepository.findUnitOrder`).

---

## 7. Límites conocidos y consideraciones de datos

1. **Sub-unidad sin material propio:**
   Si un desafío práctico se ubica en una sub-unidad o sub-sección que no posee ningún material indexado con su respectivo orden, `llm-service` no puede inferir a qué unidad pertenece ni cuál es su orden. En este escenario, la regla de seguridad establece una búsqueda sobre **todo el curso**.
2. **Materiales ya indexados previamente:**
   El material indexado antes de la migración V191 carece de `unit_section_id` y `unit_order` (`NULL`, o sin fila en `rag_material_sections`; el backfill de secciones del agente completa solo la sección, no la unidad). En consecuencia, es considerado material general del curso y permanece visible para todas las unidades hasta que Cursos republique el material con los nuevos metadatos.
3. **Inconsistencias o datos sucios en Cursos:**
   Si en Cursos se clasifica material en secciones erróneas (por ejemplo, apuntes de la Unidad 3 asociados a la Unidad 1 o descripciones anómalas), el filtro de `llm-service` actuará conforme a los metadatos suministrados en el evento. La exactitud del filtro depende de la rigurosidad de los datos de origen.
4. **Sacar un material de una unidad (republicación):**
   Un evento con `course_section_id` (aunque sea `null`) trae la ubicación completa: `course_section_id`, `unit_section_id` y `unit_order` se reemplazan juntos y la unidad que no viene (o viene inválida) se borra. Si Cursos mueve un material de una unidad a la raíz del curso, la republicación sin unidad lo vuelve visible para todas las unidades. Si el evento no trae `course_section_id`, no se toca nada (regla de V180). El backfill de secciones del agente sigue escribiendo solo la sección y conserva la unidad, porque no la conoce.
5. **Seguridad y confidencialidad:**
   La consulta, el filtrado y el registro de advertencias se ejecutan sin almacenar ni exponer prompts de sistema, soluciones de desafíos ni credenciales de API.

---

## 8. Activación y pendientes con otros equipos

La funcionalidad queda **apagada** (`llm.rag.unit-scope.enabled=false`, variable
`LLM_RAG_UNITSCOPE_ENABLED` en `compose.yaml`, `compose.server.yaml` y `compose.mesh.yaml`). Se
prende cuando los otros equipos manden los datos y pase una prueba de punta a punta con un evento de
Cursos y una pregunta al tutor con sección.

**Decisión pendiente (se revisa con la rama ya mergeada en `develop`): de dónde sale la unidad.**

| | Opción A — evento de Cursos (implementada) | Opción B — árbol de `/sections` |
|---|---|---|
| Dato | `unit_section_id` y `unit_order` en `COURSE_MATERIAL_PUBLISHED` | `parent_section_id` y `order_index` leídos por el Gateway |
| Equipos | Tema 03 + Tema 04 + Tema 02 | Tema 03 + Tema 04 + Tema 01 |
| Reordenar unidades | Cursos republica el material afectado | Se toma solo |
| Material ya publicado | Cursos lo republica una vez | Cubierto si ya tiene sección (V180) |
| Costo en llm-service | Ninguno extra | Consulta a Cursos con caché; se sacan V191 y la AsyncAPI 1.8.0 |

Borradores de issues (**no abiertos**, revisados contra `develop` de los otros equipos el 2026-10-28):

- [Tema 03 — sección de Cursos del nodo al crear el intento](../../contracts/equipos/tema-03-issue-seccion-del-nodo-para-el-intento.md) (hace falta en las dos opciones).
- [Tema 04 — sección del intento en las preguntas al tutor](../../contracts/equipos/tema-04-issue-seccion-del-intento-para-el-tutor.md) (hace falta en las dos opciones).
- [Tema 02 — unidad y orden del material](../../contracts/equipos/tema-02-issue-unidad-y-orden-del-material.md) (opción A).
- [Tema 01 — scopes de secciones para llm-service](../../contracts/equipos/tema-01-issue-scopes-secciones-para-el-tutor.md) (opción B).

Estado en producción (server 2, 2026-10-25, solo lectura): V189; 27 materiales activos en 9
cohortes, 16 sin sección conocida y ninguno con unidad.
