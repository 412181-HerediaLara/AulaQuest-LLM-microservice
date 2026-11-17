-- Cuaderno del alumno (SDD 18, F2): fuentes propias del alumno, privadas y por curso.
-- Solo tablas nuevas: no cambia ninguna existente. Los fragmentos viven aparte de
-- rag_chunks para que ningún consumidor del RAG del curso (tutor, generador,
-- corrector, menciones) pueda recuperar material de un alumno.

CREATE TABLE llm.notebook_sources (
  id               UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
  organization_id  UUID         NOT NULL,
  course_cohort_id UUID         NOT NULL,
  learner_id       UUID         NOT NULL,
  kind             VARCHAR(8)   NOT NULL CHECK (kind IN ('FILE', 'LINK', 'VIDEO')),
  name             VARCHAR(255) NOT NULL,
  source_url       TEXT,
  media_type       VARCHAR(127),
  size_bytes       BIGINT,
  content_hash     VARCHAR(64)  NOT NULL,
  state            VARCHAR(8)   NOT NULL DEFAULT 'QUEUED'
                     CHECK (state IN ('QUEUED', 'RUNNING', 'READY', 'FAILED')),
  failure_code     VARCHAR(64),
  attempts         INT          NOT NULL DEFAULT 0,
  next_attempt_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
  claim_token      UUID,
  claimed_until    TIMESTAMPTZ,
  chunk_count      INT          NOT NULL DEFAULT 0,
  embedding_model  VARCHAR(120),
  request_id       VARCHAR(128),
  traceparent      VARCHAR(55),
  created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
  updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Una misma fuente (mismo contenido o misma dirección) no se suma dos veces al cuaderno.
CREATE UNIQUE INDEX notebook_sources_owner_hash_idx
  ON llm.notebook_sources (course_cohort_id, learner_id, content_hash);
CREATE INDEX notebook_sources_owner_idx
  ON llm.notebook_sources (course_cohort_id, learner_id, created_at);
CREATE INDEX notebook_sources_claim_idx
  ON llm.notebook_sources (state, next_attempt_at) WHERE state IN ('QUEUED', 'RUNNING');

CREATE TABLE llm.notebook_source_chunks (
  id               UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
  source_id        UUID         NOT NULL REFERENCES llm.notebook_sources (id) ON DELETE CASCADE,
  course_cohort_id UUID         NOT NULL,
  learner_id       UUID         NOT NULL,
  page_number      INT          NOT NULL,
  chunk_index      INT          NOT NULL,
  content          TEXT         NOT NULL,
  embedding        vector(768),
  content_tsv      tsvector GENERATED ALWAYS AS (to_tsvector('spanish', content)) STORED
);
CREATE INDEX notebook_source_chunks_source_idx ON llm.notebook_source_chunks (source_id);
CREATE INDEX notebook_source_chunks_owner_idx
  ON llm.notebook_source_chunks (course_cohort_id, learner_id);
CREATE INDEX notebook_source_chunks_hnsw_idx
  ON llm.notebook_source_chunks USING hnsw (embedding vector_cosine_ops)
  WITH (m = 16, ef_construction = 64);
CREATE INDEX notebook_source_chunks_tsv_idx ON llm.notebook_source_chunks USING GIN (content_tsv);

-- Los bytes de un archivo esperan acá hasta que el worker lo lee; se borran al terminar.
CREATE TABLE llm.notebook_source_uploads (
  source_id UUID  PRIMARY KEY REFERENCES llm.notebook_sources (id) ON DELETE CASCADE,
  bytes     BYTEA NOT NULL
);

CREATE TABLE llm.notebook_labels (
  id               UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
  organization_id  UUID         NOT NULL,
  course_cohort_id UUID         NOT NULL,
  learner_id       UUID         NOT NULL,
  name             VARCHAR(60)  NOT NULL,
  color            VARCHAR(16),
  created_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX notebook_labels_owner_name_idx
  ON llm.notebook_labels (course_cohort_id, learner_id, lower(name));

CREATE TABLE llm.notebook_source_labels (
  source_id UUID NOT NULL REFERENCES llm.notebook_sources (id) ON DELETE CASCADE,
  label_id  UUID NOT NULL REFERENCES llm.notebook_labels (id) ON DELETE CASCADE,
  PRIMARY KEY (source_id, label_id)
);
