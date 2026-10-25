# Tutor — Alcance de material RAG por unidad del desafío

Fecha: 2026-10-21. Épica «G03 — Tutor» (HU 11990 · Tarea 11999 · FR-010).
Rama: `feature/tutor-rag-unit-scope` (base `origin/develop`).
Contratos: OpenAPI 4.26.0 (aditivo) y AsyncAPI 1.8.0 de material (aditivo).
Migración Flyway: `V191__rag_material_unit_scope.sql` (aditiva).

---

## Decisión anterior

El Tutor consultaba indistintamente la totalidad del material indexado para la cohorte del curso (`course_cohort_id`). Un alumno en la Unidad 1 podía recibir fragmentos explicativos o respuestas basados en material de la Unidad 4 o unidades avanzadas si coincidían semánticamente con la consulta. El campo `unit` provisto por Cursos era texto libre no estructurado y el orden numérico de la unidad no se informaba ni se almacenaba en `llm-service`.

---

## Motivo

Pedagógicamente, adelantar conceptos, explicaciones o código de unidades posteriores perjudica la progresión didáctica y el aprendizaje autónomo del estudiante. El Tutor debe acotarse a los contenidos correspondientes a la unidad del desafío en curso y a las unidades previas ya superadas. La sección del desafío la suministra el llamador (Desafío práctico) y la unidad y su orden los publica Cursos en `COURSE_MATERIAL_PUBLISHED`. `llm-service` no consulta a Cursos al responder: el @agente ya lee la estructura de secciones por el API Gateway, pero Identity todavía no otorga esos scopes. La unidad y el orden se guardan junto a la sección que V180 ya registraba por material (`llm.rag_material_sections`), sin duplicarla ni pasarla por la cola de ingesta.

---

## Regla vigente

1. **Unidad actual y anteriores:** Cuando el pedido a `POST /api/llm/v1/tutor/interactions` incluye `course_section_id`, el Tutor resuelve el orden numérico de la unidad (`maxUnitOrder`). La búsqueda RAG excluye documentos cuyo orden de unidad sea superior a dicho valor.
2. **Material sin unidad:** Fragmentos y documentos generales sin unidad (`unit_order IS NULL`) permanecen siempre visibles para todas las unidades.
3. **Documento compartido:** Si un documento está asociado a materiales de distintas unidades, adopta el menor orden entre sus vínculos activos (`min(s.unit_order)`), resultando visible desde la primera unidad que lo referencia.
4. **Vínculo sin unidad en documento compartido:** Si un documento cuenta con al menos un vínculo activo sin unidad, se mantiene visible para todas las unidades (`having bool_and(s.unit_order is not null)`).
5. **Mayor orden ante discrepancias:** Si existen múltiples vínculos activos con distinto `unit_order` para una misma sección, se toma el mayor (`max(unit_order)`).
6. **Compatibilidad retroactiva:** Sin `course_section_id`, o si la sección es desconocida, la búsqueda se ejecuta sobre todo el curso sin filtrar.
7. **Tolerancia a fallos:** Ante una falla de base de datos al resolver el orden, la excepción se captura en `TutorRagContextService`, se registra una advertencia en el log (sin datos sensibles ni texto del alumno) y la búsqueda continúa sobre todo el curso sin fallar con HTTP 5xx.
8. **Idempotencia:** `course_section_id` se incorpora a la huella de idempotencia solo cuando está presente.
9. **Apagado por defecto:** `llm.rag.unit-scope.enabled=false` (`LLM_RAG_UNITSCOPE_ENABLED`). Apagado, el Tutor ignora `course_section_id` y busca en todo el curso; se enciende cuando Cursos y Desafío práctico envíen los datos.

---

## Límites conocidos

- **Sub-unidad sin material propio:** Si un desafío se sitúa en una sub-unidad que carece de materiales indexados propios con orden, no es posible determinar la unidad; el Tutor aplica el fallback seguro y busca en todo el curso.
- **Material ya indexado:** El material publicado antes de la migración no tiene unidad ni orden (`NULL` o sin fila en `rag_material_sections`), por lo que se mantiene visible para todas las unidades hasta que Cursos lo republique.
- **Calidad de datos en Cursos:** El filtrado depende de la correcta asignación de secciones y órdenes por parte de Cursos; datos inconsistentes en origen impactarán directamente en la delimitación del contenido.

---

## Fuentes

- HU 11990 de Taiga (Tarea 11999 · FR-010).
- Especificación técnica: `001-tutor-rag-unit-scope/spec.md` y `research.md`.
- Contrato OpenAPI 4.26.0: [`docs/contracts/llm-service.openapi.yaml`](../contracts/llm-service.openapi.yaml).
- Contrato AsyncAPI 1.8.0: [`docs/contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml`](../contracts/equipos/llm-service-courses-service-material-ingestion.asyncapi.yaml).
- Migración Flyway: `app/src/main/resources/db/migration/V191__rag_material_unit_scope.sql`.

---

## Documentos corregidos

- [`docs/03-capacidades-de-ia/rag-e-ingesta/08-alcance-por-unidad-del-tutor.md`](../03-capacidades-de-ia/rag-e-ingesta/08-alcance-por-unidad-del-tutor.md) (nota de capacidad creada).
- [`docs/03-capacidades-de-ia/rag-e-ingesta/README.md`](../03-capacidades-de-ia/rag-e-ingesta/README.md) (índice actualizado con la nota).
- Este registro y su correspondiente entrada en [`docs/registro/README.md`](README.md).
- Borradores de issues no abiertos para Tema 04, Tema 02 y Tema 01 en [`docs/contracts/equipos/`](../contracts/equipos/) (ver §8 de la nota).

Documentos históricos relacionados:
- [`docs/03-capacidades-de-ia/rag-e-ingesta/01-almacenamiento-e-ingesta.md`](../03-capacidades-de-ia/rag-e-ingesta/01-almacenamiento-e-ingesta.md).
- [`docs/03-capacidades-de-ia/rag-e-ingesta/06-spec-integracion-multiformato-indexado-embeddings.md`](../03-capacidades-de-ia/rag-e-ingesta/06-spec-integracion-multiformato-indexado-embeddings.md).

---

## Responsable

- Decisión y especificación técnica: Equipo `llm-service` (Tema 07) / Cátedra PIV.

---

## Evidencia de prueba

- `PgVectorStoreAdapterIT`: búsqueda vectorial acotada por `maxUnitOrder`, documentos compartidos con menor orden y visibilidad de material sin unidad.
- `MaterialSectionUnitScopeIT`: unidad y orden en `rag_material_sections`, reemplazo de la ubicación completa al republicar (la unidad ausente se borra; el backfill de solo sección la conserva), vínculos activos y resolución de orden por cohorte y sección.
- `TutorRagContextServiceTest`: resolución de orden de unidad, flag apagada (ignora la sección), sobrecargas sin sección y captura defensiva de excepciones de persistencia sin HTTP 5xx.
- `TutorInteractionHttpTest`: recepción de `course_section_id` opcional en `POST /api/llm/v1/tutor/interactions`, huella de idempotencia y validación de formato UUID (400 ProblemDetail).
- `CourseMaterialListenerSectionTest`: unidad y orden del evento guardados con la sección; valores inválidos ignorados sin dead-letter.
- Gate y smoke: ver PR.
