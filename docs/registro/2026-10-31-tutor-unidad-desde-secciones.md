# Tutor — Alcance de material por unidad resuelto desde secciones de Cursos

Fecha: 2026-10-31. Épica «G03 — Tutor» (HU 11990 · Tarea 11999 · FR-010).
Rama: `feature/tutor-unit-scope-sections` (base `origin/develop`).
Contratos: OpenAPI 4.36.0 (aditivo) y AsyncAPI 1.8.0 de material.
Migración Flyway: ninguna (aditivo sobre `rag_material_sections`, `rag_material_documents` y `rag_documents`).

---

## Decisión anterior

En la implementación inicial (2026-10-21, OpenAPI 4.27.0, V191), el Tutor intentaba resolver el orden de la unidad leyendo `unit_order` de `llm.rag_material_sections`, campo persistido al recibir el evento `COURSE_MATERIAL_PUBLISHED`. Esto presentaba limitaciones operativas: requería que Cursos publicara metadatos de unidad y orden en cada evento, no resolvía sub-secciones sin material propio, y un reordenamiento de unidades en Cursos exigía republicar todo el material.

---

## Motivo

Para evitar adelantar contenidos de unidades posteriores sin depender de la republicación de eventos por parte de Cursos, se adopta la lectura del árbol de secciones (`/sections`) que Cursos ya expone a través del API Gateway (`parent_section_id`, `order_index`, `is_active`, `is_visible`). `llm-service` infiere la unidad raíz navegando los ancestros activos, ordena las unidades por `order_index` ?nico y no nulo, y usa todo el curso ante ?ndices nulos o duplicados, e incluye todas las secciones de las unidades anteriores y de la unidad del desafío inclusive. Asimismo, se incorpora `course_section_id` a la creación de conversaciones (`POST /api/llm/v1/tutor/conversations`) para que el mensaje inicial de bienvenida respete el mismo alcance.

---

## Regla vigente

1. **Unidad actual y anteriores:** Con `llm.rag.unit-scope.enabled=true` y `course_section_id` conocido, el tutor y el mensaje de bienvenida usan las secciones de la unidad del desafío y las de las unidades anteriores (con todos sus descendientes / sub-secciones).
2. **Material sin sección:** Documentos activos sin enlaces y sin sección conocida fuera del alcance, o con enlaces activos cuyo material no tiene fila en `llm.rag_material_sections` o tiene `course_section_id` nulo, permanecen siempre visibles.
3. **Documento con varios enlaces:** Un documento físico indexado con varios enlaces entra si al menos uno de sus enlaces pertenece a una sección dentro del alcance permitido.
4. **Resiliencia y degradación segura:** Sin flag, sin sección, con sección desconocida o si Cursos falla, se utiliza todo el material del curso sin emitir HTTP 5xx.
5. **Caché acotada:** Las secciones de Cursos se cachean por cohorte en `TutorUnitScope` con TTL configurable (`llm.rag.unit-scope.sections-cache-ttl-seconds: 60`). Una falla de Cursos se cachea por el TTL como lista vacía para no penalizar el tiempo de respuesta en cada turno.
6. **Timeouts acotados:** El cliente HTTP hacia Cursos (`GatewayCourseSectionsClient`) acota conexión y lectura (`llm.courses.sections-timeout-ms: 1000`) sin seguir redirecciones.
7. **Idempotencia:** `course_section_id` se incorpora a la huella de idempotencia solo cuando está presente, preservando validez de claves previas.
8. **Mensaje de bienvenida sin material en la unidad:** Si el curso tiene material indexado pero ninguno entra en la unidad del desafío, la bienvenida emite `noUnitMaterial` informando que para esa unidad aún no hay material de referencia y responderá sin él.

---

## Límites conocidos

- **Secciones aún no sincronizadas:** Si un desafío se ubica en una sección recién creada en Roadmap que todavía no existe en Cursos, el servicio degrada a todo el curso.
- **`unit_order` remanente:** Las columnas `unit_section_id` y `unit_order` de V191 y los métodos de `RagUnitOrderQueryPort` / `PgVectorStoreAdapter` quedan sin tocar por compatibilidad hacia atrás, pero sin uso en el flujo del tutor.

---

## Fuentes

- HU 11990 de Taiga (Tarea 11999 · FR-010).
- Especificación técnica: `D:\TUP-TP\orquestacion\unit-scope-issues\spec-impl.md`.
- Contrato OpenAPI 4.36.0: [`docs/contracts/llm-service.openapi.yaml`](../contracts/llm-service.openapi.yaml).
- Nota de capacidad: [`docs/03-capacidades-de-ia/rag-e-ingesta/08-alcance-por-unidad-del-tutor.md`](../03-capacidades-de-ia/rag-e-ingesta/08-alcance-por-unidad-del-tutor.md).

---

## Documentos corregidos

- [`docs/03-capacidades-de-ia/rag-e-ingesta/08-alcance-por-unidad-del-tutor.md`](../03-capacidades-de-ia/rag-e-ingesta/08-alcance-por-unidad-del-tutor.md) (§2 a §8 actualizados).
- [`docs/contracts/equipos/tema-05-issue-seccion-del-intento-para-el-tutor.md`](../contracts/equipos/tema-05-issue-seccion-del-intento-para-el-tutor.md) (actualizado para OpenAPI 4.36.0 y bienvenida).
- [`docs/contracts/llm-service.openapi.yaml`](../contracts/llm-service.openapi.yaml) (versión 4.36.0).
- Este registro y su índice en [`docs/registro/README.md`](README.md).

---

## Responsable

- Implementación y arquitectura: Equipo `llm-service` (Tema 07) / Cátedra PIV.

---

## Evidencia de prueba

- `CourseUnitsTest`: raíz, sub-sección, última y primera unidad, empates y `orderIndex` nulo, inactiva, desconocida, ciclo, padre faltante.
- `TutorUnitScopeTest`: flag apagado sin llamar a Cursos, caché y vencimiento, falla cacheada, sección desconocida, tope de caché.
- `TutorRagContextServiceTest`: integración con alcance, sin alcance y lista vacía.
- `TutorWelcomeTest`: bienvenida con alcance, sin alcance, lista vacía y material fuera de unidad en los tres idiomas.
- `GatewayCourseSectionsClientTest`: lectura de `order_index`, método `sections(cohort)` y manejo de fallas.
- `ConversationControllerTest`: endpoints 201 con/sin sección, 400 por valor inválido, idempotencia.
- `MaterialSectionUnitScopeIT`: `unitScopeDocuments` con enlace en unidad, posterior, sin sección, sin fila, subido directo y compartido.
