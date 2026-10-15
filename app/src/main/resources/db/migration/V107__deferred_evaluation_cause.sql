-- V57 (Carril A): causa tipada de diferimiento de D-162.
-- Integración de Fase 4 renumerada desde V49. Incremental sobre V55/V56; no
-- modifica ninguna migración aplicada. Al integrar el carril A se renumera a
-- V57 (secuencia A V55-V57).

ALTER TABLE llm.deferred_evaluations
  ADD COLUMN IF NOT EXISTS deferral_cause VARCHAR(48);

ALTER TABLE llm.deferred_evaluations
  ADD CONSTRAINT deferred_evaluations_cause_ck
    CHECK (deferral_cause IS NULL OR deferral_cause IN (
      'CALIBRATION_UNAVAILABLE',
      'EVALUATOR_UNAVAILABLE',
      'CALIBRATION_RECALIBRATION_REQUIRED',
      'PROFILE_SECURITY_SUSPENDED'));
