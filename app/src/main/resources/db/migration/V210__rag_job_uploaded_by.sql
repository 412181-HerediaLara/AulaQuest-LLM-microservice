-- Usuario que subió el material, para trazar el trabajo de ingesta.
-- No interviene en el costo ni en el consumo de las llamadas.
ALTER TABLE llm.rag_ingestion_jobs
  ADD COLUMN IF NOT EXISTS uploaded_by UUID;
