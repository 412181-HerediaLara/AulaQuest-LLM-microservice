# Política de respaldo del RAG: default calibrado de fábrica (V142)

Fecha: 2026-10-16. Épica EP-09 (RAG). Tarea #3999. Rama `feature/rag-support-policy-default`.

## Decisión anterior

La migración `V56` sembraba la política de respaldo con valores **permisivos** (`min_score = -1`,
`top_k = 8`, `min_chunks = 1`) a la espera de calibrar. El umbral calibrado (`min_score = 0.818`,
`top_k = 8`, `min_chunks = 2`) se había aplicado **solo en producción** por la API de
administración (`PUT /api/llm/admin/rag/support-policy`), así que cualquier base **nueva** (local,
otro server, un reset) arrancaba permisiva.

## Motivo

En una cohorte de prueba (`0b72e02a-ab4c-41d8-bf86-b8cab76aaf22`) con material de una sola materia
(Angular), una pregunta sobre otro tema (el kernel de Linux) hizo subir
`llm_tutor_retrievals_total{result="used"}`: con `min_score = -1` todo fragmento recuperado cuenta
y entra al prompt. El modelo lo ignoró en ese caso, pero con material de varias materias el tutor
puede mezclar o inventar.

## Regla vigente

- La migración **`V142__rag_support_policy_calibrated_defaults.sql`** promueve a default de fábrica
  `min_score = 0.818`, `top_k = 8`, `min_chunks = 2`, con la guarda `updated_by_user_id IS NULL`:
  **solo pisa la fila si ningún ADMIN la editó**. En producción la fila ya está editada por API, así
  que no cambia nada; no se toca `updated_at` (la fila sigue siendo «valores iniciales, nunca
  editados»).
- El **seed de laboratorio** (`RagSupportLabDefaultsSeed`, perfiles `dev`/`test` con el proveedor
  `fake`) baja `min_score` a `-1` **y `min_chunks` a `1`** (nunca `top_k`) y solo si nadie editó la
  fila: en laboratorio queda `-1 / 8 / 1`, permisivo. Con embeddings fake la similitud es ~0, así
  que `min_chunks = 2` haría abstenerse a cualquier cohorte de laboratorio con un único fragmento
  (lo evidenció `AgentMentionIdempotencyIT`, que indexa un fragmento).
- El umbral está calibrado para **`onnx-local` / `multilingual-e5-base`**. Al cambiar el proveedor
  de embeddings hay que **recalibrar** ([ADR-026](../00-gobierno-y-evolucion/adr/ADR-026-proveedor-embeddings-rag-gemini.md):
  el umbral no se traslada entre proveedores).

## Reconciliación `0.82` vs `0.818`

El valor canónico es **`0.818`**: es el que eligió el benchmark real de 14 casos y el que estaba
aplicado en producción. La tabla de
[`calibracion-umbral.md`](../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-09/calibracion-umbral.md)
propone `0.82` porque su grilla barre `min_score` con paso `0,01` (no puede representar `0.818`) y
corre sobre el corpus **sintético** (`DRAFT_PENDING_CATEDRA`), que es una fuente de evidencia
distinta. No se editaron esos documentos: los regenera `RagQualityCalibrationIT`, que se mantiene en
el harness histórico (`top_k = 8`, `min_chunks = 1`).

## Fuentes

- `app/src/main/resources/db/migration/V56__rag_support_settings.sql`
- `app/src/main/resources/db/migration/V142__rag_support_policy_calibrated_defaults.sql`
- `app/.../domain/rag/SupportPolicy.java`, `app/.../adapter/out/persistence/RagSupportSettingsRepository.java`
- `app/.../configuration/RagSupportLabDefaultsSeed.java`
- Benchmark RAG de #3999 (14 casos, `multilingual-e5-base` ONNX).

## Documentos corregidos

- `docs/06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-05/tutor-como-funciona.md`
  (límite «umbral actual `-1`» y la fila «Encender la Capa 3»).
- Este registro y su fila en `docs/registro/README.md`.

Documentos **históricos relacionados** (no editados por ser autogenerados):
`ep-09/calibracion-umbral.md`, `ep-09/reporte-benchmark.md`.

## Responsable

Decisión: la dueña del RAG (Tema 07). Implementación: equipo `llm-service`.

## Evidencia

- `RagSupportPolicyDefaultMigrationIT`: base nueva → `0.818 / 8 / 2` con `updated_by_user_id` nulo;
  con la fila editada por un ADMIN, el SQL real de la migración **no la pisa**.
- `RagSupportPolicyIT`: el seed de laboratorio deja la fila en `-1 / 8 / 1` sin pisar una edición.
- Gate `./mvnw verify` + `jacoco:report` (≥ 90 %) desde la raíz del worktree.
