-- Curso sin IA = cero LLM: un material publicado en una cohorte sin IA no se descarga ni se indexa.
-- El trabajo queda DEFERRED_NO_AI hasta que la cohorte tenga IA; su MATERIAL_INDEXED(0) ya se publicó.
ALTER TABLE llm.rag_ingestion_jobs DROP CONSTRAINT rag_ingestion_jobs_state_check;
ALTER TABLE llm.rag_ingestion_jobs ADD CONSTRAINT rag_ingestion_jobs_state_check
  CHECK (state IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED', 'DEAD_LETTER', 'DEFERRED_NO_AI'));
ALTER TABLE llm.rag_ingestion_jobs
  ADD COLUMN no_ai_result_reported BOOLEAN NOT NULL DEFAULT FALSE;
CREATE INDEX IF NOT EXISTS rag_ingestion_jobs_deferred_no_ai_idx
  ON llm.rag_ingestion_jobs (course_cohort_id, created_at) WHERE state = 'DEFERRED_NO_AI';
