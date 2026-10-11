-- V80__evaluation_corrections.sql
-- Correcciones del docente sobre una evaluación publicada (US #4424). Append-only: la
-- evaluación original (V51, V66) no se toca; la nota vigente es el new_score de la última
-- corrección CORRECTED. UPHELD deja constancia de que el docente revisó y la mantuvo.

CREATE TABLE llm.evaluation_corrections (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  evaluation_id UUID NOT NULL
    REFERENCES llm.published_evaluations(id) ON DELETE RESTRICT,
  appeal_id UUID REFERENCES llm.evaluation_appeals(id) ON DELETE RESTRICT,
  attempt_id UUID NOT NULL,
  course_cohort_id UUID NOT NULL,
  teacher_id UUID NOT NULL,
  origin VARCHAR(32) NOT NULL
    CHECK (origin IN ('APPEAL', 'AUDIT_SAMPLE', 'LOW_CONFIDENCE')),
  outcome VARCHAR(16) NOT NULL CHECK (outcome IN ('CORRECTED', 'UPHELD')),
  previous_score SMALLINT NOT NULL CHECK (previous_score >= 0 AND previous_score <= 100),
  new_score SMALLINT NOT NULL CHECK (new_score >= 0 AND new_score <= 100),
  previous_dimensions JSONB NOT NULL CHECK (jsonb_typeof(previous_dimensions) = 'array'),
  new_dimensions JSONB NOT NULL CHECK (jsonb_typeof(new_dimensions) = 'array'),
  reason VARCHAR(2000) NOT NULL CHECK (length(btrim(reason)) > 0),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  -- La corrección por apelación referencia la apelación; las demás, no.
  CONSTRAINT ck_evaluation_corrections_origin_appeal
    CHECK ((origin = 'APPEAL') = (appeal_id IS NOT NULL)),
  -- Mantener la nota no cambia ni la nota ni las dimensiones.
  CONSTRAINT ck_evaluation_corrections_upheld
    CHECK (outcome <> 'UPHELD'
           OR (new_score = previous_score AND new_dimensions = previous_dimensions))
);

-- Una apelación se resuelve una sola vez.
CREATE UNIQUE INDEX uq_evaluation_corrections_appeal
  ON llm.evaluation_corrections (appeal_id) WHERE appeal_id IS NOT NULL;

CREATE INDEX idx_evaluation_corrections_evaluation
  ON llm.evaluation_corrections (evaluation_id, created_at DESC);

CREATE TRIGGER evaluation_corrections_append_only
  BEFORE UPDATE OR DELETE ON llm.evaluation_corrections
  FOR EACH ROW EXECUTE FUNCTION llm.prevent_evaluation_mutation();

CREATE TRIGGER evaluation_corrections_no_truncate
  BEFORE TRUNCATE ON llm.evaluation_corrections
  FOR EACH STATEMENT EXECUTE FUNCTION llm.prevent_evaluation_truncate();
