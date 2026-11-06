-- SDD 10: Ingesta RAG de secciones teóricas (source_type = 'SECTION').
-- 1. Ampliar el CHECK constraint en rag_documents y rag_ingestion_jobs.
ALTER TABLE llm.rag_documents DROP CONSTRAINT rag_documents_source_type_check;
ALTER TABLE llm.rag_documents ADD CONSTRAINT rag_documents_source_type_check
  CHECK (source_type IN ('FILE', 'LINK', 'VIDEO', 'REPOSITORY', 'SECTION'));

ALTER TABLE llm.rag_ingestion_jobs DROP CONSTRAINT rag_ingestion_jobs_source_type_check;
ALTER TABLE llm.rag_ingestion_jobs ADD CONSTRAINT rag_ingestion_jobs_source_type_check
  CHECK (source_type IN ('FILE', 'LINK', 'VIDEO', 'REPOSITORY', 'SECTION'));

-- 2. Columnas en la cola interna de ingesta para almacenar el contenido inline y su formato.
ALTER TABLE llm.rag_ingestion_jobs
  ADD COLUMN IF NOT EXISTS inline_content TEXT,
  ADD COLUMN IF NOT EXISTS inline_format VARCHAR(16);
