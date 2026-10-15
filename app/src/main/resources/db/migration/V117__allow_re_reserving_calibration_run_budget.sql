DROP INDEX IF EXISTS llm.gateway_budget_run_idempotency_uq;

CREATE UNIQUE INDEX gateway_budget_run_idempotency_uq
  ON llm.gateway_budget_reservations (calibration_run_id)
  WHERE calibration_run_id IS NOT NULL AND status = 'HELD';
