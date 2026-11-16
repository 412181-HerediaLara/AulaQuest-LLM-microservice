-- M5 (parte de deferred_evaluations), fase 4a del plan de modos por función (ADR-032): una evaluación que la
-- política de la organización no deja servir (función en OFF, TEACHER_KEY_ONLY sin key usable, o la key del docente
-- sin servir y sin respaldo) queda diferida con su causa y espera hasta ai_hold_until; vencido el plazo pasa a
-- RETRY_EXHAUSTED (corrección manual) sin reintentos consumidos.
--
-- Aditiva: las filas existentes conservan sus valores y ai_hold_until queda NULL (sin retención de política).
-- V262 hizo lo mismo con inference_operations (prácticos).
--
-- Rollback manual (solo si ninguna fila usa los valores nuevos):
--   DROP INDEX llm.deferred_evaluations_ai_hold_idx;
--   ALTER TABLE llm.deferred_evaluations DROP CONSTRAINT deferred_evaluations_ai_hold_state_ck;
--   ALTER TABLE llm.deferred_evaluations DROP COLUMN ai_hold_until;
--   (y volver deferred_evaluations_cause_ck a la lista de V107)
ALTER TABLE llm.deferred_evaluations
  DROP CONSTRAINT deferred_evaluations_cause_ck;
ALTER TABLE llm.deferred_evaluations
  ADD CONSTRAINT deferred_evaluations_cause_ck
    CHECK (deferral_cause IS NULL OR deferral_cause IN (
      'CALIBRATION_UNAVAILABLE',
      'EVALUATOR_UNAVAILABLE',
      'CALIBRATION_RECALIBRATION_REQUIRED',
      'PROFILE_SECURITY_SUSPENDED',
      'TEACHER_KEY_UNAVAILABLE',
      'FUNCTION_OFF',
      'FUNCTION_REQUIRES_TEACHER_KEY'));

ALTER TABLE llm.deferred_evaluations
  ADD COLUMN ai_hold_until TIMESTAMPTZ;
ALTER TABLE llm.deferred_evaluations
  ADD CONSTRAINT deferred_evaluations_ai_hold_state_ck
    CHECK (ai_hold_until IS NULL OR state IN ('DEFERRED', 'RUNNING'));

CREATE INDEX deferred_evaluations_ai_hold_idx
  ON llm.deferred_evaluations (ai_hold_until)
  WHERE state = 'DEFERRED' AND ai_hold_until IS NOT NULL;

COMMENT ON COLUMN llm.deferred_evaluations.ai_hold_until IS
  'Hasta cuándo espera una evaluación que la política retiene (ai_hold_hours de la organización). Solo en DEFERRED sin próxima fecha; al vencer pasa a RETRY_EXHAUSTED.';
