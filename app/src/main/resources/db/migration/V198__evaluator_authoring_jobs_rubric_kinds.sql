-- Armado simplificado de rúbrica (modo A): la validación previa barata (RUBRIC_PREFLIGHT) y la
-- propuesta de niveles y golden set (RUBRIC_BUNDLE_PROPOSAL) usan la misma cola del asistente.
-- Solo amplía el CHECK de V171; no toca filas ni otras columnas.
ALTER TABLE llm.evaluator_authoring_jobs
  DROP CONSTRAINT evaluator_authoring_jobs_kind_check;
ALTER TABLE llm.evaluator_authoring_jobs
  ADD CONSTRAINT evaluator_authoring_jobs_kind_check
  CHECK (kind IN ('PROMPT_DRAFT', 'GOLDEN_SET_PROPOSAL',
                  'RUBRIC_PREFLIGHT', 'RUBRIC_BUNDLE_PROPOSAL'));
