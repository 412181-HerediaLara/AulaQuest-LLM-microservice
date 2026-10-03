-- HU 4477 (EP-09): ingesta asíncrona de material del curso (archivos, enlaces web y videos)
-- al índice RAG, disparada por eventos de Tema 02 (courses.events).
-- Aditiva: las columnas nuevas son nullable (o con default), así que los documentos PDF
-- ya cargados siguen funcionando sin cambios. No se modifica ningún tipo ni se borra nada.

-- 1) Origen del material: un documento puede venir de un archivo en el almacenamiento de
--    Cursos (FILE), de una URL (LINK) o de un video con transcripción (VIDEO). `content_id`
--    es la identidad del material en Tema 02 y `version` su versión (Shadow Indexing).
ALTER TABLE rag_documents
  ADD COLUMN source_type VARCHAR(16) NOT NULL DEFAULT 'FILE',
  ADD COLUMN source_url TEXT,
  ADD COLUMN content_id VARCHAR(255),
  ADD COLUMN version INT NOT NULL DEFAULT 1;

ALTER TABLE rag_documents
  ADD CONSTRAINT rag_documents_source_type_check
  CHECK (source_type IN ('FILE', 'LINK', 'VIDEO'));

CREATE INDEX rag_documents_content_idx ON rag_documents (course_cohort_id, content_id)
  WHERE content_id IS NOT NULL;

-- 2) Cola interna de ingesta (patrón Postgres `FOR UPDATE SKIP LOCKED`, como pending_evaluations).
--    La Dead-Letter Queue es un estado terminal de esta misma tabla (DEAD_LETTER + last_error):
--    no hace falta una tabla aparte para cuatro campos. `url` es la fuente a descargar
--    (downloadUrl del FILE, URL externa del LINK, URL del video); `transcript_url` es el
--    endpoint de transcripción de Cursos para un VIDEO, si lo hubiera.
CREATE TABLE rag_ingestion_jobs (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  course_cohort_id UUID NOT NULL,
  content_id VARCHAR(255) NOT NULL,
  source_type VARCHAR(16) NOT NULL CHECK (source_type IN ('FILE', 'LINK', 'VIDEO')),
  url TEXT NOT NULL,
  transcript_url TEXT,
  version INT NOT NULL DEFAULT 1,
  state VARCHAR(16) NOT NULL DEFAULT 'QUEUED'
    CHECK (state IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'DEAD_LETTER')),
  attempts INT NOT NULL DEFAULT 0,
  next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  last_error TEXT,
  -- Resultado: documento indexado cuando el job termina en SUCCEEDED.
  document_id UUID REFERENCES rag_documents(id) ON DELETE SET NULL,
  -- Correlación obligatoria (AGENTS.md §2): trazabilidad del trabajo asíncrono.
  traceparent VARCHAR(56),
  request_id VARCHAR(64),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX rag_ingestion_jobs_claim_idx ON rag_ingestion_jobs (state, next_attempt_at);
