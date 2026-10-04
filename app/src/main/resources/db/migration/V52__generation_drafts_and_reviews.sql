-- EP-11·H03: borradores de evaluación generados, preguntas por versión y registro de revisión.
-- Tres tablas nuevas: no toca ninguna tabla anterior.
-- Las columnas de fuente son una copia, sin clave foránea a rag_documents ni rag_chunks.

CREATE TABLE generation_drafts (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  generation_request_id UUID NOT NULL REFERENCES generation_requests(id),
  course_cohort_id UUID NOT NULL,
  version INTEGER NOT NULL,
  status VARCHAR(12) NOT NULL CHECK (status IN ('IN_REVIEW', 'APPROVED')),
  based_on_version INTEGER,
  created_by UUID NOT NULL,
  prompt_version VARCHAR(64),
  provider VARCHAR(64),
  model VARCHAR(160),
  input_tokens BIGINT,
  output_tokens BIGINT,
  model_calls INTEGER,
  approved_by UUID,
  approved_at TIMESTAMPTZ,
  approved_count INTEGER,
  discarded_count INTEGER,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CONSTRAINT generation_drafts_version_uk UNIQUE (generation_request_id, version),
  CHECK ((status = 'APPROVED') = (approved_at IS NOT NULL))
);

CREATE UNIQUE INDEX generation_drafts_in_review_uk
  ON generation_drafts (generation_request_id) WHERE status = 'IN_REVIEW';

CREATE INDEX generation_drafts_cohort_idx
  ON generation_drafts (course_cohort_id, generation_request_id);

CREATE TABLE generation_draft_questions (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  draft_id UUID NOT NULL REFERENCES generation_drafts(id),
  course_cohort_id UUID NOT NULL,
  position INTEGER NOT NULL,
  question_type VARCHAR(20) NOT NULL,
  difficulty VARCHAR(10) NOT NULL,
  statement TEXT,
  answer JSONB,
  review_status VARCHAR(12) NOT NULL CHECK (review_status IN ('PENDING', 'APPROVED', 'DISCARDED')),
  edited BOOLEAN NOT NULL DEFAULT false,
  regenerations_used INTEGER NOT NULL DEFAULT 0 CHECK (regenerations_used BETWEEN 0 AND 3),
  failure_reasons JSONB,
  source_fragment_id UUID NOT NULL,
  source_document_id UUID NOT NULL,
  source_document_name VARCHAR(255) NOT NULL,
  source_page_number INTEGER NOT NULL,
  source_chunk_index INTEGER NOT NULL,
  source_text TEXT NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CONSTRAINT generation_draft_questions_position_uk UNIQUE (draft_id, position),
  CHECK (review_status <> 'APPROVED' OR statement IS NOT NULL)
);

CREATE TABLE generation_review_events (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  draft_id UUID NOT NULL REFERENCES generation_drafts(id),
  question_id UUID,
  course_cohort_id UUID NOT NULL,
  actor_id UUID NOT NULL,
  action VARCHAR(24) NOT NULL CHECK (action IN (
    'EDITED', 'DISCARDED', 'APPROVED', 'RESTORED', 'REGENERATED', 'SET_APPROVED', 'VERSION_CREATED'
  )),
  before_state JSONB,
  after_state JSONB,
  request_id VARCHAR(200),
  traceparent VARCHAR(80),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX generation_review_events_draft_idx
  ON generation_review_events (draft_id, created_at);
