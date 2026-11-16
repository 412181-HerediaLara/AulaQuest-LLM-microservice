-- Procedencia de cada nota de referencia del golden set (TEACHER, TARGET o MODEL_ACCEPTED)
-- y clave de idempotencia para crear un borrador de calibración desde un bundle.
-- Aditiva: las filas existentes quedan con TEACHER por cada clave de dimensión.

CREATE OR REPLACE FUNCTION llm.valid_score_sources(value JSONB) RETURNS BOOLEAN LANGUAGE sql IMMUTABLE AS $$
  SELECT jsonb_typeof(value) = 'object'
    AND NOT EXISTS (
      SELECT 1
      FROM jsonb_each_text(value) AS e(score_key, source)
      WHERE e.source NOT IN ('TEACHER', 'TARGET', 'MODEL_ACCEPTED')
    )
$$;

ALTER TABLE llm.golden_set_cases
  ADD COLUMN score_sources JSONB NOT NULL DEFAULT '{}'::jsonb
  CHECK (llm.valid_score_sources(score_sources));

UPDATE llm.golden_set_cases AS c
SET score_sources = COALESCE(
  (SELECT jsonb_object_agg(k.score_key, 'TEACHER')
   FROM jsonb_object_keys(c.reference_scores) AS k(score_key)),
  '{}'::jsonb)
WHERE jsonb_typeof(c.reference_scores) = 'object';

ALTER TABLE llm.calibration_drafts
  ADD COLUMN creation_idempotency_key UUID,
  ADD COLUMN creation_request_hash VARCHAR(64);

CREATE UNIQUE INDEX calibration_drafts_creation_key_uidx
  ON llm.calibration_drafts (course_id, creation_idempotency_key)
  WHERE creation_idempotency_key IS NOT NULL;
