-- Variante de V28 para PostgreSQL SIN la extensión pgvector (p. ej. la plantilla
-- `postgres:16-alpine` del mesh compartido). Es la misma V28 de
-- db/rag/pgvector/ sin lo que exige `vector`: la extensión, la columna
-- rag_chunks.embedding y el índice HNSW. Así el resto (tutor, rag_documents, el CHECK de
-- function_model_config y V29+) migra igual y el servicio arranca con RAG deshabilitado.
--
-- Qué variante corre la decide RagMigrationLocationCustomizer al arrancar: si V28 ya está en
-- la historia, la que coincide con su descripción; si no, según pg_available_extensions.
-- Cuando la base tenga pgvector, PgVectorSchemaCallback (afterMigrate) agrega la extensión, la
-- columna y el índice de forma idempotente, sin nueva migración ni cambio de código.
-- La V28 original no se editó: está aplicada en entornos con pgvector y cambiar su contenido
-- rompería el checksum.

CREATE TABLE conversations (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  course_cohort_id UUID NOT NULL,
  learner_id UUID NOT NULL,
  challenge_id UUID,
  titulo VARCHAR(255) NOT NULL,
  estado VARCHAR(20) NOT NULL DEFAULT 'ABIERTA',
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX conversations_learner_idx ON conversations (learner_id, created_at DESC);
CREATE INDEX conversations_course_idx ON conversations (course_cohort_id, created_at DESC);

CREATE TABLE messages (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  conversation_id UUID NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
  rol VARCHAR(10) NOT NULL CHECK (rol IN ('alumno', 'tutor')),
  contenido TEXT NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX messages_conversation_idx ON messages (conversation_id, created_at);

CREATE TABLE rag_documents (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  course_cohort_id UUID NOT NULL,
  file_name VARCHAR(255) NOT NULL,
  file_size_bytes BIGINT NOT NULL,
  page_count INT NOT NULL,
  chunk_count INT NOT NULL,
  uploaded_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  preview_text TEXT,
  pdf_bytes BYTEA,
  active BOOLEAN NOT NULL DEFAULT true
);
CREATE INDEX rag_documents_course_idx ON rag_documents (course_cohort_id, uploaded_at DESC);

-- Sin la columna `embedding vector(768)` ni el índice HNSW: los agrega PgVectorSchemaCallback
-- cuando la extensión esté disponible.
CREATE TABLE rag_chunks (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  document_id UUID NOT NULL REFERENCES rag_documents(id) ON DELETE CASCADE,
  document_name VARCHAR(255) NOT NULL,
  page_number INT NOT NULL,
  chunk_index INT NOT NULL,
  content TEXT NOT NULL
);
CREATE INDEX rag_chunks_document_idx ON rag_chunks (document_id);

ALTER TABLE function_model_config DROP CONSTRAINT function_model_config_function_check;
ALTER TABLE function_model_config ADD CONSTRAINT function_model_config_function_check
  CHECK (function IN ('tutor', 'evaluator', 'moderator', 'generator', 'embedding'));
