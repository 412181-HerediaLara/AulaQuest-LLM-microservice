-- V51__published_evaluations.sql
-- Evaluaciones publicadas del intento, append-only, con la trazabilidad de versión
-- que exige que una evaluación congelada se pueda reconstruir después.

CREATE TABLE llm.published_evaluations (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  attempt_id UUID NOT NULL,
  course_cohort_id UUID NOT NULL,
  learner_id UUID NOT NULL,
  rubric_version_id UUID NOT NULL REFERENCES llm.rubric_version_v2(id) ON DELETE RESTRICT,
  rubric_kind VARCHAR(32) NOT NULL
    CHECK (rubric_kind IN ('DEFAULT_INSTITUTIONAL', 'MODULAR_CUSTOM')),
  provider VARCHAR(80) NOT NULL,
  model_version_id VARCHAR(160) NOT NULL,
  prompt_version VARCHAR(160) NOT NULL DEFAULT '',
  policy_version VARCHAR(32) NOT NULL DEFAULT '',
  evaluated_content_hash CHAR(64) NOT NULL,
  score SMALLINT NOT NULL CHECK (score >= 0 AND score <= 100),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Un intento se evalúa una sola vez. La unicidad va acá, no en el código: es la
-- garantía que impide que dos consumidores del mismo cierre publiquen dos puntajes.
CREATE UNIQUE INDEX uq_published_evaluations_attempt
  ON llm.published_evaluations (attempt_id);

CREATE INDEX idx_published_evaluations_learner
  ON llm.published_evaluations (learner_id, created_at DESC);

CREATE TABLE llm.published_evaluation_dimensions (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  evaluation_id UUID NOT NULL
    REFERENCES llm.published_evaluations(id) ON DELETE RESTRICT,
  dimension_key VARCHAR(64) NOT NULL,
  label VARCHAR(160) NOT NULL DEFAULT '',
  weight NUMERIC(5,2) NOT NULL CHECK (weight >= 0 AND weight <= 100),
  display_order SMALLINT NOT NULL,
  score SMALLINT NOT NULL CHECK (score >= 0 AND score <= 100),
  CONSTRAINT uq_published_evaluation_dimension
    UNIQUE (evaluation_id, dimension_key)
);

CREATE INDEX idx_published_evaluation_dimensions_evaluation
  ON llm.published_evaluation_dimensions (evaluation_id, display_order);

CREATE OR REPLACE FUNCTION llm.prevent_evaluation_mutation() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  RAISE EXCEPTION 'Una evaluación publicada no se edita ni se borra (evaluation_id=%)',
    OLD.id USING ERRCODE = 'check_violation';
END;
$$;

CREATE TRIGGER published_evaluations_append_only
  BEFORE UPDATE OR DELETE ON llm.published_evaluations
  FOR EACH ROW EXECUTE FUNCTION llm.prevent_evaluation_mutation();

CREATE TRIGGER published_evaluation_dimensions_append_only
  BEFORE UPDATE OR DELETE ON llm.published_evaluation_dimensions
  FOR EACH ROW EXECUTE FUNCTION llm.prevent_evaluation_mutation();
