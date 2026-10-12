-- HU #3964 (T33): metadata pedagógica opcional del descriptor de material.
--
-- Los valores permanecen en el documento dueño y los chunks los consultan por
-- JOIN con rag_documents. No hay backfill ni restricciones nuevas: los
-- materiales anteriores y los descriptores sin metadata conservan NULL.
ALTER TABLE llm.rag_ingestion_jobs
  ADD COLUMN IF NOT EXISTS unit TEXT,
  ADD COLUMN IF NOT EXISTS topic TEXT;

ALTER TABLE llm.rag_documents
  ADD COLUMN IF NOT EXISTS unit TEXT,
  ADD COLUMN IF NOT EXISTS topic TEXT;
