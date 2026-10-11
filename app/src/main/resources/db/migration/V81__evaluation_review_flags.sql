-- V81__evaluation_review_flags.sql
-- Marca de revisión de un intento (US #5002, tareas #5028 y #5029): qué señales de intento de
-- influir en la nota se detectaron en su transcripción. Tabla aparte y append-only: las
-- evaluaciones publicadas (V51, V66) no admiten columnas nuevas y un intento puede estar marcado
-- antes de tener nota. Guarda solo nombres de señal, nunca texto del alumno.

CREATE TABLE IF NOT EXISTS llm.evaluation_review_flags (
  attempt_id UUID PRIMARY KEY,
  course_cohort_id UUID NOT NULL,
  signals TEXT[] NOT NULL CHECK (cardinality(signals) > 0),
  flagged_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_evaluation_review_flags_cohort
  ON llm.evaluation_review_flags (course_cohort_id);

CREATE TRIGGER evaluation_review_flags_append_only
  BEFORE UPDATE OR DELETE ON llm.evaluation_review_flags
  FOR EACH ROW EXECUTE FUNCTION prevent_mutation();

CREATE TRIGGER evaluation_review_flags_no_truncate
  BEFORE TRUNCATE ON llm.evaluation_review_flags
  FOR EACH STATEMENT EXECUTE FUNCTION llm.prevent_evaluation_truncate();
