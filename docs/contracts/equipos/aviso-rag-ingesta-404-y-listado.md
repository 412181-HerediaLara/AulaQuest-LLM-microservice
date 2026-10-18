# Aviso a consumidores — operación de la ingesta RAG: 403 pasa a 404 y el listado incluye versiones inactivas

> **Para:** front compartido (Angular) e interfaz docente (`labs/angular/RAG-interfaz`). **Fecha:** 2026-10-07.
> **HU:** #4008 (LLM-EP09-H09, "Monitoreo y operación de la ingesta").

**Qué cambia**

1. `GET /api/llm/rag/documents/{id}/quality-report`, `POST /api/llm/rag/documents/{id}/activate` y
   `POST /api/llm/rag/jobs/{id}/retry` responden **404** (antes 403) cuando el recurso es de otra
   cohorte o el llamador no es docente de ella. No se distingue de "no existe" para no filtrar que el
   material existe. `activate` agrega `409` (versión retirada, sin fragmentos o más vieja que la activa)
   y `retry` mantiene `409` si el trabajo no está en `FAILED`.
2. `GET /api/llm/rag/documents?course_cohort_id=…` devuelve las versiones **activas e inactivas** no
   retiradas (las inactivas esperan activación por Shadow Indexing). Antes devolvía solo las activas.
3. `GET /api/llm/rag/documents` y `GET /api/llm/rag/jobs` **siguen en 403** para quien no es docente de
   la cohorte: la cohorte viaja en el query, así que no hay existencia que ocultar.
4. Los nombres `uploaded_at`, `file_name` y `pending_chunks` se siguen emitiendo (deprecados) junto a
   `created_at`, `filename` y `pending_reindex_chunks`.

**Qué tienen que hacer**

- En esos tres endpoints, tratar el `404` como "no disponible para vos" y no esperar un `403`.
- En la lista de documentos, filtrar por `active` si la pantalla solo debe mostrar las versiones vigentes;
  usar `version` y `active` para distinguir las pendientes de activación.
- Migrar a los nombres nuevos cuando puedan; los deprecados se retiran en una versión posterior del
  contrato, con aviso.

**Contrato:** [OpenAPI](../llm-service.openapi.yaml) (`/rag/documents`, `/rag/documents/{id}/quality-report`,
`/rag/documents/{id}/activate`, `/rag/jobs/{id}/retry`) y
[operación y contrato de ingesta](../../03-capacidades-de-ia/rag-e-ingesta/03-operacion-y-contrato-de-ingesta.md).
