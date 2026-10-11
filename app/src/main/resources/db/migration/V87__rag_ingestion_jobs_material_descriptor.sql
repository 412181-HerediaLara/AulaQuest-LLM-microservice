-- HU #3964 (LLM-EP09-H05 · tarea #7601 / T15): descriptor de material por
-- referencia autorizada en la cola interna de ingesta.
--
-- El contrato con Tema 02 (llm-service-courses-service-material-ingestion)
-- entrega el archivo por URL prefirmada y exige que el worker, más tarde,
-- valide integridad y metadatos. Esos datos llegan en el evento y deben
-- sobrevivir hasta el worker: se persisten en la cola.
--
-- Reutilización sin columna nueva: materialId → content_id; la URL prefirmada
-- (object.uri, efímera) → url. Las 5 columnas nuevas son aditivas y nullable:
-- los trabajos existentes siguen siendo válidos. Además (NO aditivo) se quita
-- el NOT NULL de url para poder purgar la URL prefirmada al cerrar el job.
ALTER TABLE llm.rag_ingestion_jobs
  ADD COLUMN IF NOT EXISTS object_ref TEXT,
  ADD COLUMN IF NOT EXISTS content_hash VARCHAR(64),
  ADD COLUMN IF NOT EXISTS media_type VARCHAR(64),
  ADD COLUMN IF NOT EXISTS size_bytes BIGINT,
  ADD COLUMN IF NOT EXISTS file_name TEXT;

-- La URL prefirmada (object.uri) es un secreto y vence en 30 min: se purga al
-- cerrar el job (SUCCEEDED / DEAD_LETTER / FAILED). Esta columna deja de ser
-- NOT NULL — cambio no aditivo — para admitir NULL.
ALTER TABLE llm.rag_ingestion_jobs ALTER COLUMN url DROP NOT NULL;
