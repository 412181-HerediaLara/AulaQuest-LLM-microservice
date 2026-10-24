-- Origen REPOSITORY y metadata de archivo/revisión para la cita del RAG.
-- Propuesta del SDD 07 (G0.2). Las columnas son nullable para no romper los
-- materiales FILE/LINK/VIDEO ya indexados.

ALTER TABLE llm.rag_documents DROP CONSTRAINT rag_documents_source_type_check;
ALTER TABLE llm.rag_documents ADD CONSTRAINT rag_documents_source_type_check
  CHECK (source_type IN ('FILE', 'LINK', 'VIDEO', 'REPOSITORY'));

ALTER TABLE llm.rag_ingestion_jobs DROP CONSTRAINT rag_ingestion_jobs_source_type_check;
ALTER TABLE llm.rag_ingestion_jobs ADD CONSTRAINT rag_ingestion_jobs_source_type_check
  CHECK (source_type IN ('FILE', 'LINK', 'VIDEO', 'REPOSITORY'));

ALTER TABLE llm.rag_ingestion_jobs
  ADD COLUMN source_ref VARCHAR(255),
  ADD COLUMN source_path TEXT,
  ADD COLUMN license VARCHAR(64);

ALTER TABLE llm.rag_documents
  ADD COLUMN source_revision VARCHAR(64),
  ADD COLUMN license VARCHAR(64);

ALTER TABLE llm.rag_chunks
  ADD COLUMN source_path TEXT,
  ADD COLUMN source_revision VARCHAR(64);

CREATE INDEX rag_chunks_source_path_idx ON llm.rag_chunks (document_id, source_path);
