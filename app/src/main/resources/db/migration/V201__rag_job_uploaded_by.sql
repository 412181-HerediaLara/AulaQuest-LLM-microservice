-- Atribución del usuario que subió el material para auditoría de llamadas RAG.
ALTER TABLE llm.rag_ingestion_jobs
  ADD COLUMN IF NOT EXISTS uploaded_by UUID;
