-- #7611 · Respaldo en base de la idempotencia de resultados de material.
--
-- Hasta ahora la garantía "un único MATERIAL_INDEXED / MATERIAL_INDEXING_FAILED por
-- (material, versión)" vivía sólo en la aplicación (RagIngestionFailureReporter), sin
-- respaldo en el esquema: dos transacciones concurrentes del mismo resultado podían
-- insertar ambas. Esta migración:
--   1) deduplica filas ya existentes (por reprocesos previos), conservando una por
--      (event_type, message_key, payload->>'version'), priorizando una ya publicada
--      y, si no, la más antigua;
--   2) crea un índice único parcial para que la base rechace el segundo resultado.
-- El código acompaña con `ON CONFLICT DO NOTHING` en EventOutboxRepository.insert.

WITH ranked AS (
  SELECT event_id,
         row_number() OVER (
           PARTITION BY event_type, message_key, (payload ->> 'version')
           ORDER BY (published_at IS NULL) ASC, created_at ASC, event_id ASC
         ) AS rn
  FROM llm.event_outbox
  WHERE event_type IN ('MATERIAL_INDEXED', 'MATERIAL_INDEXING_FAILED')
)
DELETE FROM llm.event_outbox
WHERE event_id IN (SELECT event_id FROM ranked WHERE rn > 1);

CREATE UNIQUE INDEX event_outbox_unique_material_result
  ON llm.event_outbox (event_type, message_key, ((payload ->> 'version')))
  WHERE event_type IN ('MATERIAL_INDEXED', 'MATERIAL_INDEXING_FAILED');
