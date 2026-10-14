-- V85: cola durable, política de reintentos, snapshots y reservas de cuota.
-- Integración de Fase 4 (Carril A) renumerada desde V47. Incremental sobre
-- V79-V81/V51/V84; no modifica migraciones aplicadas.

CREATE TABLE IF NOT EXISTS llm.evaluation_profile_snapshots (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  course_id UUID NOT NULL,
  profile_hash VARCHAR(128) NOT NULL,
  profile_version VARCHAR(128) NOT NULL,
  profile_content JSONB NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

ALTER TABLE llm.deferred_evaluations
  ADD COLUMN IF NOT EXISTS evaluation_kind VARCHAR(32) NOT NULL DEFAULT 'AI_USAGE',
  ADD COLUMN IF NOT EXISTS evaluation_profile_snapshot_id UUID,
  ADD COLUMN IF NOT EXISTS resume_epoch INTEGER NOT NULL DEFAULT 0,
  ADD COLUMN IF NOT EXISTS lease_id UUID,
  ADD COLUMN IF NOT EXISTS lease_until TIMESTAMPTZ,
  ADD COLUMN IF NOT EXISTS next_attempt_at TIMESTAMPTZ,
  ADD COLUMN IF NOT EXISTS last_attempt_at TIMESTAMPTZ,
  ADD COLUMN IF NOT EXISTS last_failure_at TIMESTAMPTZ,
  ADD COLUMN IF NOT EXISTS completed_at TIMESTAMPTZ,
  ADD COLUMN IF NOT EXISTS resumed_by_user_id UUID,
  ADD COLUMN IF NOT EXISTS resumed_at TIMESTAMPTZ,
  ADD COLUMN IF NOT EXISTS resume_reason VARCHAR(500),
  ADD CONSTRAINT deferred_evaluations_kind_ck
    CHECK (evaluation_kind IN ('AI_USAGE')),
  ADD CONSTRAINT deferred_evaluations_epoch_ck
    CHECK (resume_epoch >= 0);

ALTER TABLE llm.deferred_evaluations
  DROP CONSTRAINT IF EXISTS deferred_evaluations_state_check,
  ADD CONSTRAINT deferred_evaluations_state_v47_ck
    CHECK (state IN ('DEFERRED', 'QUEUED', 'RUNNING', 'RETRY_WAIT',
                     'RETRY_EXHAUSTED', 'COMPLETED'));

ALTER TABLE llm.deferred_evaluations
  ALTER COLUMN transcript DROP NOT NULL,
  ADD CONSTRAINT deferred_evaluations_transcript_state_ck
    CHECK ((state IN ('COMPLETED', 'RETRY_EXHAUSTED') AND transcript IS NULL)
        OR (state NOT IN ('COMPLETED', 'RETRY_EXHAUSTED') AND transcript IS NOT NULL));

ALTER TABLE llm.deferred_evaluations
  ADD CONSTRAINT deferred_evaluations_profile_snapshot_fk
    FOREIGN KEY (evaluation_profile_snapshot_id)
    REFERENCES llm.evaluation_profile_snapshots(id) ON DELETE RESTRICT;

CREATE UNIQUE INDEX IF NOT EXISTS deferred_evaluations_attempt_kind_uq
  ON llm.deferred_evaluations (attempt_id, evaluation_kind);
CREATE INDEX IF NOT EXISTS deferred_evaluations_claim_idx
  ON llm.deferred_evaluations (state, next_attempt_at, lease_until, created_at);
CREATE INDEX IF NOT EXISTS deferred_evaluations_cohort_pending_idx
  ON llm.deferred_evaluations (course_cohort_id, state, created_at)
  WHERE state <> 'COMPLETED';

CREATE TABLE IF NOT EXISTS llm.deferred_evaluation_failures (
  failure_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  attempt_id UUID NOT NULL REFERENCES llm.deferred_evaluations(attempt_id) ON DELETE RESTRICT,
  resume_epoch INTEGER NOT NULL CHECK (resume_epoch >= 0),
  attempt_number INTEGER NOT NULL CHECK (attempt_number >= 1),
  reason_code VARCHAR(64) NOT NULL,
  occurred_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  next_attempt_at TIMESTAMPTZ,
  lease_id UUID,
  request_id VARCHAR(128),
  traceparent VARCHAR(255),
  UNIQUE (attempt_id, resume_epoch, attempt_number)
);
CREATE INDEX IF NOT EXISTS deferred_evaluation_failures_attempt_idx
  ON llm.deferred_evaluation_failures (attempt_id, occurred_at DESC);

CREATE TABLE IF NOT EXISTS llm.deferred_evaluation_resumptions (
  resumption_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  attempt_id UUID NOT NULL REFERENCES llm.deferred_evaluations(attempt_id) ON DELETE RESTRICT,
  previous_epoch INTEGER NOT NULL CHECK (previous_epoch >= 0),
  new_epoch INTEGER NOT NULL CHECK (new_epoch = previous_epoch + 1),
  admin_user_id UUID NOT NULL,
  reason VARCHAR(500) NOT NULL,
  idempotency_key VARCHAR(128) NOT NULL,
  request_id VARCHAR(128) NOT NULL,
  traceparent VARCHAR(255),
  resumed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (attempt_id, new_epoch),
  UNIQUE (idempotency_key)
);

CREATE TABLE IF NOT EXISTS llm.deferred_evaluation_policies (
  policy_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  evaluation_kind VARCHAR(32) NOT NULL CHECK (evaluation_kind IN ('AI_USAGE')),
  max_retries INTEGER NOT NULL DEFAULT 5 CHECK (max_retries >= 0),
  backoff_base_seconds INTEGER NOT NULL DEFAULT 300 CHECK (backoff_base_seconds > 0),
  backoff_max_seconds INTEGER NOT NULL DEFAULT 14400 CHECK (backoff_max_seconds >= backoff_base_seconds),
  effective_from TIMESTAMPTZ NOT NULL DEFAULT now(),
  effective_to TIMESTAMPTZ,
  changed_by_user_id UUID,
  reason VARCHAR(500) NOT NULL,
  request_id VARCHAR(128),
  traceparent VARCHAR(255),
  CHECK (effective_to IS NULL OR effective_to > effective_from)
);
CREATE UNIQUE INDEX IF NOT EXISTS deferred_evaluation_policies_current_uq
  ON llm.deferred_evaluation_policies (evaluation_kind) WHERE effective_to IS NULL;
INSERT INTO llm.deferred_evaluation_policies
  (evaluation_kind, max_retries, backoff_base_seconds, backoff_max_seconds, reason)
VALUES ('AI_USAGE', 5, 300, 14400, 'V47 default D-117')
ON CONFLICT DO NOTHING;

CREATE TABLE IF NOT EXISTS llm.gateway_budget_policies (
  policy_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  function_key VARCHAR(32) NOT NULL,
  period_kind VARCHAR(16) NOT NULL DEFAULT 'UTC_DAY' CHECK (period_kind = 'UTC_DAY'),
  max_calls BIGINT NOT NULL CHECK (max_calls >= 0),
  max_tokens BIGINT NOT NULL CHECK (max_tokens >= 0),
  max_cost_usd NUMERIC(18,6) NOT NULL CHECK (max_cost_usd >= 0),
  effective_from TIMESTAMPTZ NOT NULL DEFAULT now(),
  effective_to TIMESTAMPTZ,
  changed_by_user_id UUID,
  reason VARCHAR(500) NOT NULL,
  request_id VARCHAR(128),
  traceparent VARCHAR(255),
  CHECK (effective_to IS NULL OR effective_to > effective_from)
);
CREATE UNIQUE INDEX IF NOT EXISTS gateway_budget_policies_current_uq
  ON llm.gateway_budget_policies (function_key, period_kind) WHERE effective_to IS NULL;

CREATE TABLE IF NOT EXISTS llm.gateway_budget_reservations (
  reservation_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  function_key VARCHAR(32) NOT NULL,
  period_start DATE NOT NULL,
  owner_user_id UUID NOT NULL,
  calibration_run_id UUID,
  course_cohort_id UUID NOT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'HELD'
    CHECK (status IN ('HELD', 'CONSUMED', 'RELEASED', 'EXPIRED')),
  reserved_calls INTEGER NOT NULL DEFAULT 1 CHECK (reserved_calls > 0),
  reserved_tokens BIGINT NOT NULL CHECK (reserved_tokens >= 0),
  reserved_cost_usd NUMERIC(18,6) NOT NULL CHECK (reserved_cost_usd >= 0),
  consumed_calls INTEGER NOT NULL DEFAULT 0 CHECK (consumed_calls >= 0),
  consumed_tokens BIGINT NOT NULL DEFAULT 0 CHECK (consumed_tokens >= 0),
  consumed_cost_usd NUMERIC(18,6) NOT NULL DEFAULT 0 CHECK (consumed_cost_usd >= 0),
  held_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  lease_until TIMESTAMPTZ,
  finalized_at TIMESTAMPTZ,
  request_id VARCHAR(128),
  traceparent VARCHAR(255),
  CHECK (status = 'HELD' OR finalized_at IS NOT NULL)
);
CREATE INDEX IF NOT EXISTS gateway_budget_reservations_aggregate_idx
  ON llm.gateway_budget_reservations (function_key, period_start, status);
CREATE UNIQUE INDEX IF NOT EXISTS gateway_budget_one_run_per_user_uq
  ON llm.gateway_budget_reservations (owner_user_id, function_key, period_start)
  WHERE status = 'HELD' AND function_key = 'EVALUATOR';
CREATE UNIQUE INDEX IF NOT EXISTS gateway_budget_run_idempotency_uq
  ON llm.gateway_budget_reservations (calibration_run_id)
  WHERE calibration_run_id IS NOT NULL;
