-- HU #3989 (tarea 3996): estado FAILED para un trabajo de ingesta recuperable,
-- distinto de DEAD_LETTER (terminal). Permite reintentar sin perder el trabajo.
ALTER TABLE rag_ingestion_jobs DROP CONSTRAINT rag_ingestion_jobs_state_check;
ALTER TABLE rag_ingestion_jobs ADD CONSTRAINT rag_ingestion_jobs_state_check
  CHECK (state IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED', 'DEAD_LETTER'));
CREATE INDEX IF NOT EXISTS rag_ingestion_jobs_failed_idx
  ON rag_ingestion_jobs (updated_at) WHERE state = 'FAILED';
