-- Calibración #3999 (benchmark RAG 2026-10-16, cohorte 0b72e02a, 14 casos,
-- multilingual-e5-base ONNX): 7/7 relevantes, 5/7 abstenciones correctas.
-- Promueve a default de fábrica la política ya aplicada en producción por la API de
-- administración (PUT /api/llm/admin/rag/support-policy, V56), para que toda base nueva
-- (local, otro server, reset) arranque calibrada y no con min_score = -1.
-- Solo pisa la fila si ningún ADMIN la editó (updated_by_user_id IS NULL): en producción ya
-- está editada por API y esta migración no la cambia; si un ADMIN la editó, para volver al
-- default lo hace a mano por la API (Flyway corre una sola vez, no la revierte en cada arranque).
-- No toca updated_at: la fila sigue siendo "valores iniciales, nunca editados".
-- OJO: el umbral está calibrado para onnx-local/multilingual-e5-base; al cambiar el proveedor
-- de embeddings hay que recalibrar (ADR-026: el umbral no se traslada entre proveedores).
UPDATE llm.rag_support_settings
SET min_score = 0.818, top_k = 8, min_chunks = 2
WHERE id = 1 AND updated_by_user_id IS NULL;
