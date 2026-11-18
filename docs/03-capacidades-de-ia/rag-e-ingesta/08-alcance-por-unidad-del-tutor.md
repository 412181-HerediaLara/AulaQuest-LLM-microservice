# Nota de capacidad — Alcance de material por unidad en el Tutor

> Especificación funcional y técnica de la regla de filtrado RAG por unidad pedagógica
> para el Tutor Inteligente y la bienvenida (HU 11990 · Tarea 11999 · FR-010).

## 1. Metadatos

- **Capacidad:** Tutor Inteligente / RAG (Recuperación y Contexto).
- **Servicio:** `llm-service` (Tema 07).
- **Épica / Historia:** G03 — Tutor / HU 11990 (`hu-11990`).
- **Contratos:**
  - OpenAPI: **4.37.0** (`docs/contracts/llm-service.openapi.yaml`).
  - AsyncAPI de material: **1.8.0** (`docs/contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml`).
- **Migración de persistencia:** **V191** (`V191__rag_material_unit_scope.sql`).
- **Estado:** implementado y documentado.
- **Ficha de registro:** [`docs/registro/2026-10-31-tutor-unidad-desde-secciones.md`](../../registro/2026-10-31-tutor-unidad-desde-secciones.md).

---

## 2. Contexto y problema

Hasta la incorporación de esta regla, la recuperación de fragmentos del Tutor Inteligente se realizaba sobre la totalidad del material indexado para la cohorte del curso (`course_cohort_id`). Esto presentaba un problema pedagógico relevante:

- Un alumno resolviendo un desafío práctico perteneciente a la **Unidad 1** podía recibir explicaciones, pistas o fragmentos conceptuales extraídos de documentos de la **Unidad 4** o unidades posteriores si coincidían semánticamente con su consulta.
- El campo `unit` provisto originalmente por el microservicio de Cursos (`courses-service`) es texto libre descriptivo (por ejemplo, el nombre asignado por el docente a la sección) y no provee un orden numérico confiable para discriminar la secuencia pedagógica.
- La resolución basada en el árbol de `/sections` de Cursos (`parent_section_id` y `order_index`, leídos por el Gateway) resuelve la unidad pedagógica (sección raíz) y su orden relativo sin depender de metadatos manuales en eventos de ingesta.

El objetivo de esta capacidad es acotar la búsqueda contextual de modo que el Tutor y su mensaje de bienvenida usen exclusivamente el material de la unidad en la que se encuentra el alumno y de las unidades anteriores, sin adelantar contenidos.

---

## 3. La regla de alcance por unidad

Cuando el alumno formula una pregunta al Tutor durante un desafío práctico o abre una conversación con bienvenida:

1. **Unidad actual y anteriores:**
   Si el pedido incluye la sección del desafío (`course_section_id`), el servicio resuelve las secciones activas de la unidad del desafío y de las unidades anteriores (con todos sus descendientes / sub-secciones). Las raíces (secciones con `parent_section_id IS NULL`) se ordenan por `order_index` por `order_index` ascendente, con los nulos al final y desempate por `id`, así que nunca hace falta caer a todo el curso por un orden ambiguo. Se consideran solo las secciones activas; la visibilidad no se mira a propósito, así que una unidad oculta pero activa entra en el alcance (a diferencia del filtro público del @agente, que sí la respeta). El alcance incluye todas las unidades hasta la unidad raíz del desafío inclusive, y sus sub-secciones.
2. **Material sin sección o subido directo:**
   Los documentos activos de la cohorte sin enlaces y sin sección conocida fuera del alcance, o con un enlace activo cuyo material no tiene fila en `llm.rag_material_sections`, o tiene `course_section_id` nulo, están siempre incluidos en el alcance.
3. **Documento compartido con varios enlaces:**
   Si un documento físico indexado cuenta con varios enlaces activos en la cohorte, entra si al menos uno de sus enlaces pertenece a una sección dentro del alcance de la unidad o carece de sección asignada.
4. **Material de unidades posteriores excluido:**
   Los documentos cuyo único material asociado pertenezca exclusivamente a secciones de unidades posteriores quedan excluidos del contexto RAG del tutor y de la lista de bienvenida.
5. **`unit_order` queda sin uso para el filtro:**
   La columna `unit_order` de `llm.rag_material_sections` (V191) queda sin uso para la delimitación del alcance del tutor, resolviéndose el orden directamente desde la jerarquía y orden de secciones leída de Cursos.

---

## 4. Quién manda cada dato (Fronteras arquitectónicas)

`llm-service` consulta la estructura de secciones de Cursos por el API Gateway (`GET /api/course/course-cohorts/{id}/sections` con scope `course.sections.read`) y la cachea por cohorte (`TutorUnitScope`, TTL default 60 s). Con caché fría, si Cursos tarda más que el presupuesto de recuperación, ese turno responde sin material; la búsqueda continúa y llena la caché para el siguiente turno.

```
[ Desafíos Prácticos (Tema 05) ] ──( POST /interactions /conversations + course_section_id )──> [ llm-service: Tutor ]
                                                                                                      │
                                                                                               (GET /sections)
                                                                                                      ↓
                                                                                          [ Cursos (courses-service) ]
```

- **Desafíos Prácticos (Tema 05, `practical-challenges`):**
  Envía el campo opcional `course_section_id` (UUID) en el cuerpo del pedido `POST /api/llm/tutor/interactions` dentro de `TutorInteractionInput`, y en `POST /api/llm/tutor/conversations` dentro de `CreateConversationRequest`. Hasta que llegue, el operador no debe esperar filtrado por unidad.
  El intento lo crea el Motor (Tema 03), que recibe del roadmap el `nodeId`, no la sección. El `sectionId` del front es el de Roadmap; la sección de Cursos es su `courseSectionId`, que solo existe si la sección refleja una de Cursos. Por eso el dato baja Roadmap → Motor → Desafíos Prácticos al crear el intento.
- **Cursos (`courses-service`):**
  Provee las secciones de la cohorte vía `/sections` con `id`, `parent_section_id`, `is_active`, `is_visible` y `order_index`.

---

## 5. Compatibilidad y resiliencia (Cero 5xx)

El mecanismo está diseñado con retrocompatibilidad estricta y tolerancia a fallos:

- **Sin sección (`course_section_id` ausente o nulo):**
  Si el cliente no envía la sección (por ejemplo, clientes legados o llamados donde no aplica un desafío puntual), el Tutor y la bienvenida conservan su comportamiento previo y buscan en todo el material de la cohorte.
- **Sección desconocida o inactiva:**
  Si el identificador de sección enviado no coincide con ninguna sección activa de la cohorte en Cursos, o presenta ciclos o padres faltantes, se asume que no hay orden determinable y la búsqueda se ejecuta sobre todo el material del curso.
- **Falla de Cursos o persistencia:**
  Si ocurre una falla transitoria de red, timeout o base de datos al consultar Cursos o resolver documentos, la excepción es capturada de forma defensiva, se emite un log de advertencia `WARN` con el identificador de cohorte y tipo de excepción (sin filtrar datos sensibles ni el mensaje del alumno), la falla de Cursos se cachea por el TTL como lista vacía para no demorar turnos sucesivos, y la búsqueda prosigue sin filtro sobre todo el curso, evitando retornar HTTP 5xx.
- **Idempotencia:**
  El campo `course_section_id` se incorpora a la huella de idempotencia (`TutorInteractionService.Request.fingerprint()` y `ConversationService.CreateRequest`) únicamente cuando está presente, asegurando que las huellas de solicitudes previas sin sección se mantengan idénticas.

---

## 6. Persistencia y contratos

### 6.1. Contratos actualizados
- **OpenAPI, desde la 4.37.0** ([`llm-service.openapi.yaml`](../../contracts/llm-service.openapi.yaml)):
  Se adiciona el campo opcional `course_section_id` (formato UUID) en los esquemas `CreateConversationRequest` y `TutorInteractionInput`. Un valor que no sea UUID es rechazado con código 400 ProblemDetail (RFC 7807) por la infraestructura estándar de validación.
- **AsyncAPI de material 1.8.0** ([`llm-service-courses-service-material-ingestion.asyncapi.yaml`](../../contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml)):
  Conserva los campos opcionales `course_section_id`, `unit_section_id` y `unit_order` en el payload de `CourseMaterialPublishedEvent`.

### 6.2. Persistencia
- La tabla `llm.rag_material_sections` (V180, V191) se mantiene sin cambios: la columna `course_section_id` se sigue vinculando con `llm.rag_material_documents` en `MaterialSectionRepository.unitScopeDocuments`.
- La columna `unit_order` se sigue escribiendo al ingerir el material, pero ya no se lee: se retiraron `RagUnitOrderQueryPort`, `MaterialSectionRepository.findUnitOrder` y `VectorStorePort.searchTopKUpToUnit`, que quedaron sin llamadas al pasar a la estructura de secciones de Cursos.

---

## 7. Límites conocidos y consideraciones de datos

1. **Sub-unidad sin material propio:**
   Al resolverse la unidad navegando el árbol de secciones por `parent_section_id` hasta la raíz, cualquier sub-unidad activa se asocia correctamente a su unidad pedagógica raíz independientemente de si tiene materiales propios asignados.
2. **Material sin sección conocida:**
   El material indexado sin sección (`course_section_id IS NULL` o sin fila en `rag_material_sections`) es considerado material general del curso y permanece visible para todas las unidades.
3. **Inconsistencias en Cursos:**
   Si en Cursos se asigna un orden erróneo o padres faltantes, el árbol de secciones reflejará dichos datos. Si una sección apunta a un padre inexistente o forma ciclos, el filtro falla de forma segura devolviendo búsqueda sobre todo el curso.
4. **Seguridad y confidencialidad:**
   La consulta, el filtrado y el registro de advertencias se ejecutan sin almacenar ni exponer prompts de sistema, soluciones de desafíos ni credenciales de API.

---

## 8. Activación y pendientes con otros equipos

La funcionalidad queda **apagada** (`llm.rag.unit-scope.enabled=false`, variable
`LLM_RAG_UNITSCOPE_ENABLED` en `compose.yaml`, `compose.server.yaml` y `compose.mesh.yaml`). Se
prende cuando los otros equipos manden la sección del desafío y pase una prueba de punta a punta con
una pregunta al tutor con sección.

**Decisión (2026-10-31): la unidad se lee del árbol de `/sections` de Cursos** (`parent_section_id` y
`order_index`, por el Gateway), no del evento. **Implementada en OpenAPI 4.37.0:** §3 a §7 describen la
regla implementada, que resuelve la jerarquía desde `/sections`.

| | Evento de Cursos (descartada) | Árbol de `/sections` (elegida) |
|---|---|---|
| Dato | `unit_section_id` y `unit_order` en `COURSE_MATERIAL_PUBLISHED` | `parent_section_id` y `order_index` leídos por el Gateway |
| Equipos | Roadmap + Tema 03 + Tema 05 + Tema 02 | Roadmap + Tema 03 + Tema 05 |
| Reordenar unidades | Cursos republica el material afectado | Se toma solo |
| Material ya publicado | Cursos lo republica una vez | Cubierto si ya tiene sección conocida (V180) |
| Cambios en llm-service | Ninguno | `SectionItem` de `GatewayCourseSectionsClient` tiene que mapear `order_index`; consulta a Cursos con caché |

V191 y los campos de la AsyncAPI 1.8.0 quedan como están: son aditivos y sacarlos exigiría otra migración.

**Riesgo conocido:** `create` numera entre hermanos y `reorder` numera todas las secciones de la cohorte,
así que al mezclarlos una unidad nueva puede quedar antes de otra existente. Se reporta a Cursos, pero no
bloquea el filtro: se corrige reordenando.

Borradores de issues (**no abiertos**, revisados contra `develop` de los otros equipos el 2026-10-31):

- [Roadmap — sección de Cursos del nodo en la respuesta del Gate](../../contracts/equipos/roadmap-issue-seccion-del-nodo-en-el-gate.md) (necesaria).
- [Tema 03 — sección de Cursos del nodo al crear el intento](../../contracts/equipos/tema-03-issue-seccion-del-nodo-para-el-intento.md) (necesaria).
- [Tema 05 — sección del intento en las preguntas al tutor](../../contracts/equipos/tema-05-issue-seccion-del-intento-para-el-tutor.md) (necesaria).
- [Tema 02 — orden de las secciones al crear después de reordenar](../../contracts/equipos/tema-02-issue-orden-de-secciones-al-crear.md) (defecto, no bloquea).
- [Tema 02 — unidad y orden del material](../../contracts/equipos/tema-02-issue-unidad-y-orden-del-material.md) (no se abre).
- [Tema 01 — scopes de secciones para llm-service](../../contracts/equipos/tema-01-issue-scopes-secciones-para-el-tutor.md) (no se abre: scopes ya otorgados).

Estado en producción (server 2, 2026-10-25, solo lectura): V189; 27 materiales activos en 9
cohortes, 16 sin sección conocida y ninguno con unidad.

## Selección de material

El alumno puede consultar `GET /api/llm/tutor/materials` y enviar `document_ids` en cada interacción. La selección se limita al material activo permitido por la cohorte y la sección, y no se persiste. Si se omite, se usa el alcance habitual.

## Exclusión de material de secciones no disponibles

Flag `llm.rag.section-availability.enabled` (variable `LLM_RAG_SECTION_AVAILABILITY_ENABLED`, apagado por defecto).
Camino por consulta HTTP a Cursos (PR #450). Encendido, el tutor y el generador del docente dejan de usar
documentos que están **solo** en secciones conocidas que Cursos deja fuera de su ventana. La tabla siguiente y
«Cursos no responde: fail-closed» describen solo este camino; el corte por eventos de más abajo lo complementa.

| Aspecto | Comportamiento |
|---|---|
| Tutor | Por alumno: ventana de fechas, grupo y completitud (`StudentMaterialScope.closedDocuments`). |
| Generador | Solo ventanas de fecha: no hay un alumno concreto (`SectionAvailabilityGeneratorMaterial`). Un documento cerrado no se ofrece, no se acepta como pedido y no aporta fragmentos. |
| Cuenta como cerrado | Documento activo cuyas secciones conocidas están todas no disponibles. |
| No cuenta | Documento sin sección conocida, subido directamente a llm, o con al menos otra sección abierta. |
| Cursos no responde | Fail-closed: toda sección conocida cuenta como cerrada. |
| Selección vacía | Si todo queda cerrado, el conjunto es vacío y `TutorRagContextPort` no busca en ningún documento. |
| Reapertura | Al volver a estar disponible la sección, el material se reabre sin reindexar. |

Nota operativa: con el generador en `llm.generator.material.source=rag` y el flag encendido, `PublicMaterialService`
debe existir como bean; si no, el arranque falla.

### Corte por eventos de Cursos (SDD 18)

Con el mismo flag, **todas** las lecturas del RAG dejan fuera además el material de una sección, o de su unidad,
que está fuera de la ventana que Cursos informó por `courses.events`. Detalle en
[`18-sdd-disponibilidad-rag-por-eventos.md`](18-sdd-disponibilidad-rag-por-eventos.md).

| Aspecto | Comportamiento |
|---|---|
| Fuente | `COURSE_SECTION_AVAILABILITY_CHANGED` y `available_from`/`available_until` de `COURSE_MATERIAL_PUBLISHED`, guardados en `llm.rag_section_availability` (V292). La ventana se guarda siempre, con el flag encendido o apagado. |
| Regla | Cerrado antes de `available_from` y desde `available_until`; un extremo nulo no limita. Vale igual para el alumno y para el generador del docente. |
| Dónde corta | `SectionAvailabilityFilter`: búsqueda vectorial y léxica, documentos activos (tutor, bienvenida, agente, listado de materiales), alcances por sección, generador y páginas. |
| Cursos no responde | No afecta: se compara contra `now()` en cada consulta, sin HTTP ni caché. |
| Lo que sigue por HTTP | Grupo y prerrequisito (`StudentMaterialScope`, `PublicMaterialService`), que no viajan en el evento. |
| No cubre | Ventanas de nodo de Roadmap, jerarquías de más de dos niveles y material sin sección conocida (queda abierto). |
