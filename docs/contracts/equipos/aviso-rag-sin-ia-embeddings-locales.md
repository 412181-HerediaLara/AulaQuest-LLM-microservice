# Aviso a consumidores — RAG en cursos sin IA con embeddings en proceso (OpenAPI 4.10.0)

> **Para:** Tema 02 (Cursos / `courses-service`) y Tema 12 (Backoffice / ADMIN).
> **Fecha:** 2026-10-22. **PR:** [#266](https://github.com/2026-P4-BE/tpi-llm/pull/266).
> **Contrato:** OpenAPI `llm-service.openapi.yaml` 4.10.0 (aditivo). **Sin** migraciones ni cambios de
> AsyncAPI.

**Qué cambia**

1. Con embeddings **en proceso** (`onnx-local`, costo 0), una cohorte **confirmada** sin IA ya no
   recibe `409 AI_DISABLED` en el RAG:
   - `POST /api/llm/rag/chat` responde `200` con síntesis extractiva (sin invocar modelos).
   - `POST /api/llm/rag/documents` (subida) indexa el material.
   - `POST /api/llm/admin/rag/benchmark/runs` ejecuta la medición.
   - `GET /api/llm/rag/documents` no tenía guarda de IA y sigue igual.
2. El `409 AI_DISABLED` **se conserva** para:
   - cohortes sin IA con embeddings de un proveedor **externo/pago** (siguen `DEFERRED_NO_AI`);
   - modo **`UNKNOWN`** (Courses no disponible, 404 o cohorte inexistente): fail-closed.
3. Ingesta: un material nuevo de una cohorte sin IA con `onnx-local` se indexa y publica
   `MATERIAL_INDEXED` con el `chunk_count` real (antes publicaba `0` y el trabajo quedaba diferido).

**Qué NO cambia**

- Schemas, campos, códigos de error existentes, scopes, identidades y eventos (`MATERIAL_INDEXED` /
  `MATERIAL_INDEXING_FAILED` conservan su forma).
- Un curso sin IA con embeddings externos: mismo 409 y mismo `MATERIAL_INDEXED {chunk_count: 0}`.

**Qué tienen que hacer**

- **Tema 12:** nada obligatorio. Si la UI usaba el `409` para mostrar “este curso no usa IA” y
  deshabilitar el RAG, conviene revisarlo para `onnx-local`: ahora verá `200` y contenido. Si hay
  tests/E2E que afirman `409` para esos cursos, actualizarlos.
- **Tema 02:** nada obligatorio. Solo tener en cuenta que:
  - el material de una cohorte sin IA con `onnx-local` ahora se indexa y el evento trae el conteo
    real;
  - los trabajos que **ya estaban diferidos** antes de este cambio conservan el `chunk_count: 0` que
    recibieron y **no** reciben un segundo evento al indexarse;
  - los diferidos que superan la ventana de staging (24 h) pasan a `DEAD_LETTER` localmente **sin
    evento**: el material necesita una versión nueva para volver a indexarse. Aplica también a
    cohortes con embeddings externos.

**Confirmación**

Antes del merge se necesita el OK de ambos equipos en el PR. Este aviso deja el cambio registrado en
[`docs/registro/2026-10-22-rag-sin-ia-embeddings-locales.md`](../../registro/2026-10-22-rag-sin-ia-embeddings-locales.md).
