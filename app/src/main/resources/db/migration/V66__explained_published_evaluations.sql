-- V66__explained_published_evaluations.sql
-- US #4423: cada evaluación publicada guarda la confianza del evaluador, el prompt efectivo con el que
-- se calculó, la traza, una justificación breve por dimensión y la transcripción evaluada. Todo
-- append-only, igual que la V51: una evaluación publicada no se edita ni se borra.

-- Nulables: las evaluaciones publicadas antes de la US #4423 no tienen estos datos.
ALTER TABLE llm.published_evaluations
  ADD COLUMN IF NOT EXISTS confidence NUMERIC(3,2)
    CHECK (confidence IS NULL OR (confidence >= 0 AND confidence <= 1)),
  ADD COLUMN IF NOT EXISTS effective_prompt TEXT,
  -- La traza de la operación que evaluó (X-Request-Id y traceparent W3C).
  ADD COLUMN IF NOT EXISTS request_id VARCHAR(200),
  ADD COLUMN IF NOT EXISTS traceparent VARCHAR(55);

CREATE TABLE IF NOT EXISTS llm.published_evaluation_justifications (
  evaluation_id UUID NOT NULL,
  dimension_key VARCHAR(64) NOT NULL,
  justification VARCHAR(280) NOT NULL CHECK (length(btrim(justification)) > 0),
  PRIMARY KEY (evaluation_id, dimension_key),
  CONSTRAINT fk_justification_dimension
    FOREIGN KEY (evaluation_id, dimension_key)
    REFERENCES llm.published_evaluation_dimensions (evaluation_id, dimension_key)
    ON DELETE RESTRICT
);

-- La transcripción evaluada es la que ve el alumno (CA4). Queda sujeta a la revisión jurídica pendiente.
CREATE TABLE IF NOT EXISTS llm.published_evaluation_transcripts (
  evaluation_id UUID PRIMARY KEY
    REFERENCES llm.published_evaluations (id) ON DELETE RESTRICT,
  transcript JSONB NOT NULL
);

-- Las tablas nuevas no tienen columna id: el mensaje usa evaluation_id.
CREATE OR REPLACE FUNCTION llm.prevent_evaluation_detail_mutation() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  RAISE EXCEPTION 'Una evaluación publicada no se edita ni se borra (evaluation_id=%)',
    OLD.evaluation_id USING ERRCODE = 'check_violation';
END;
$$;

CREATE TRIGGER published_evaluation_justifications_append_only
  BEFORE UPDATE OR DELETE ON llm.published_evaluation_justifications
  FOR EACH ROW EXECUTE FUNCTION llm.prevent_evaluation_detail_mutation();

CREATE TRIGGER published_evaluation_transcripts_append_only
  BEFORE UPDATE OR DELETE ON llm.published_evaluation_transcripts
  FOR EACH ROW EXECUTE FUNCTION llm.prevent_evaluation_detail_mutation();

-- TRUNCATE no dispara los triggers por fila: sin esto vaciaría las tablas pese a la inmutabilidad.
-- Se cubren las cuatro tablas append-only, también las de la V51.
CREATE OR REPLACE FUNCTION llm.prevent_evaluation_truncate() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  RAISE EXCEPTION 'Una evaluación publicada no se puede vaciar (tabla %)', TG_TABLE_NAME
    USING ERRCODE = 'check_violation';
END;
$$;

CREATE TRIGGER published_evaluations_no_truncate
  BEFORE TRUNCATE ON llm.published_evaluations
  FOR EACH STATEMENT EXECUTE FUNCTION llm.prevent_evaluation_truncate();

CREATE TRIGGER published_evaluation_dimensions_no_truncate
  BEFORE TRUNCATE ON llm.published_evaluation_dimensions
  FOR EACH STATEMENT EXECUTE FUNCTION llm.prevent_evaluation_truncate();

CREATE TRIGGER published_evaluation_justifications_no_truncate
  BEFORE TRUNCATE ON llm.published_evaluation_justifications
  FOR EACH STATEMENT EXECUTE FUNCTION llm.prevent_evaluation_truncate();

CREATE TRIGGER published_evaluation_transcripts_no_truncate
  BEFORE TRUNCATE ON llm.published_evaluation_transcripts
  FOR EACH STATEMENT EXECUTE FUNCTION llm.prevent_evaluation_truncate();
