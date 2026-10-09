-- V79__evaluation_appeals.sql
-- Apelaciones del alumno sobre una evaluación publicada (US #4424). Append-only: el estado
-- (OPEN, RESOLVED, REJECTED) se deriva de la corrección que la resuelve, nada se actualiza.
-- No reutiliza la apelación de moderación (V31): es otro agregado.

CREATE TABLE llm.evaluation_appeals (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  evaluation_id UUID NOT NULL
    REFERENCES llm.published_evaluations(id) ON DELETE RESTRICT,
  attempt_id UUID NOT NULL,
  course_cohort_id UUID NOT NULL,
  learner_id UUID NOT NULL,
  reason VARCHAR(2000) NOT NULL CHECK (length(btrim(reason)) > 0),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Una apelación por evaluación. La garantía vive en la base, no en el código: dos pedidos
-- concurrentes del mismo alumno no pueden registrar dos apelaciones.
CREATE UNIQUE INDEX uq_evaluation_appeals_evaluation
  ON llm.evaluation_appeals (evaluation_id);

CREATE INDEX idx_evaluation_appeals_course
  ON llm.evaluation_appeals (course_cohort_id, created_at DESC);

CREATE TRIGGER evaluation_appeals_append_only
  BEFORE UPDATE OR DELETE ON llm.evaluation_appeals
  FOR EACH ROW EXECUTE FUNCTION llm.prevent_evaluation_mutation();

CREATE TRIGGER evaluation_appeals_no_truncate
  BEFORE TRUNCATE ON llm.evaluation_appeals
  FOR EACH STATEMENT EXECUTE FUNCTION llm.prevent_evaluation_truncate();
