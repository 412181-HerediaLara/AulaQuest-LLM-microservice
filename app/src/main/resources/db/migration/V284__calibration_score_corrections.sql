-- Corrección de puntajes sin perder el trabajo (aditiva).
-- 1) Una corrida puede derivarse de otra: la derivada apunta a su original y
--    reutiliza las salidas guardadas. Motivo nuevo SCORE_CORRECTION.
-- 2) Se guardan las repeticiones válidas de cada caso (para reusar la salida y
--    detectar casos inestables). Las corridas anteriores quedan con NULL.
-- 3) rerun_case_orders: casos (por case_order) que la derivada debe volver a
--    evaluar con el proveedor; el resto reusa las medianas de la original.

ALTER TABLE llm.calibration_runs DROP CONSTRAINT IF EXISTS calibration_runs_reason_check;
ALTER TABLE llm.calibration_runs
  ADD CONSTRAINT calibration_runs_reason_check
  CHECK (reason IN ('MANUAL', 'MONTHLY', 'MODEL_CHANGED', 'SCORE_CORRECTION'));

ALTER TABLE llm.calibration_runs
  ADD COLUMN parent_run_id UUID REFERENCES llm.calibration_runs(id) ON DELETE RESTRICT,
  ADD COLUMN rerun_case_orders INTEGER[];

CREATE INDEX calibration_runs_parent_run_idx
  ON llm.calibration_runs (parent_run_id)
  WHERE parent_run_id IS NOT NULL;

ALTER TABLE llm.calibration_case_results
  ADD COLUMN repetition_scores JSONB
  CHECK (repetition_scores IS NULL OR jsonb_typeof(repetition_scores) = 'array');
