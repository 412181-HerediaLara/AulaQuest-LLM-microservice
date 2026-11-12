-- Fase 4c: calibración pagada por el docente (decisión 11, C13). La corrida guarda quién la paga: la
-- organización (lo de siempre) o la key personal del docente que la lanzó. Con TEACHER_KEY quedan el
-- dueño de la key y la versión de los términos que aceptó al lanzarla, porque la activación EVALUATOR
-- nace después, cuando se activa la corrida aprobada. Solo agrega columnas con default: las corridas
-- existentes son de la organización y no cambian.
ALTER TABLE llm.calibration_runs
  ADD COLUMN funding                VARCHAR(20) NOT NULL DEFAULT 'ORGANIZATION',
  ADD COLUMN personal_owner_user_id UUID,
  ADD COLUMN personal_terms_version VARCHAR(40);

ALTER TABLE llm.calibration_runs
  ADD CONSTRAINT calibration_runs_funding_ck CHECK (
    (funding = 'ORGANIZATION' AND personal_owner_user_id IS NULL AND personal_terms_version IS NULL)
    OR (funding = 'TEACHER_KEY' AND personal_owner_user_id IS NOT NULL AND personal_terms_version IS NOT NULL));
