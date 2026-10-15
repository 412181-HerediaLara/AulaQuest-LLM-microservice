-- Activa los campos de resiliencia ya definidos en V105-V107 y corrige los
-- CREATE TABLE IF NOT EXISTS de V99, que no añadieron columnas a V63.
ALTER TABLE llm.evaluator_incidents
  ADD COLUMN IF NOT EXISTS error_details TEXT;

UPDATE llm.deferred_evaluation_policies
   SET max_retries = 1
 WHERE max_retries < 1;

ALTER TABLE llm.deferred_evaluation_policies
  DROP CONSTRAINT IF EXISTS deferred_evaluation_policies_max_retries_check,
  ADD CONSTRAINT deferred_evaluation_policies_max_retries_positive_ck
    CHECK (max_retries > 0);

-- El reproceso de skills puede iniciarse como operación automatizada sin un usuario admin.
ALTER TABLE llm.deferred_evaluation_resumptions
  ALTER COLUMN admin_user_id DROP NOT NULL;

UPDATE llm.deferred_evaluations
   SET next_attempt_at = COALESCE(next_attempt_at, next_retry_at)
 WHERE next_attempt_at IS NULL AND next_retry_at IS NOT NULL;

CREATE INDEX IF NOT EXISTS deferred_evaluations_lease_expiry_idx
  ON llm.deferred_evaluations (lease_until)
 WHERE state = 'RUNNING';
