-- V91: verificaciones periódicas de calibración. V50 ya pertenece a
-- generation_requests.sql en esta rama; se usa el siguiente número libre.

CREATE TABLE IF NOT EXISTS llm.verification_policies (
  policy_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  course_cohort_id UUID NOT NULL,
  enabled BOOLEAN NOT NULL DEFAULT TRUE,
  interval_seconds BIGINT NOT NULL CHECK (interval_seconds BETWEEN 60 AND 31536000),
  next_due_at TIMESTAMPTZ,
  last_run_at TIMESTAMPTZ,
  updated_by_user_id UUID NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (course_cohort_id)
);

CREATE TABLE IF NOT EXISTS llm.calibration_verification_windows (
  verification_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  course_cohort_id UUID NOT NULL,
  activation_id UUID NOT NULL,
  deployment_id UUID,
  window_key VARCHAR(96) NOT NULL,
  origin VARCHAR(16) NOT NULL CHECK (origin IN ('SCHEDULED', 'MANUAL')),
  requested_by_user_id UUID,
  reason VARCHAR(500),
  state VARCHAR(32) NOT NULL DEFAULT 'QUEUED'
    CHECK (state IN ('QUEUED', 'RUNNING', 'PASSED', 'FAILED_TOLERANCE',
                     'FAILED_OPERATIONAL', 'CANCELLED')),
  lease_owner VARCHAR(128),
  lease_until TIMESTAMPTZ,
  attempt_count INTEGER NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
  next_retry_at TIMESTAMPTZ,
  requested_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  started_at TIMESTAMPTZ,
  finished_at TIMESTAMPTZ,
  last_error_code VARCHAR(64),
  CHECK (origin = 'SCHEDULED' OR (reason IS NOT NULL AND length(btrim(reason)) > 0)),
  UNIQUE (activation_id, window_key)
);

CREATE INDEX IF NOT EXISTS calibration_verification_windows_claim_idx
  ON llm.calibration_verification_windows (state, next_retry_at, requested_at);
CREATE INDEX IF NOT EXISTS calibration_verification_windows_course_idx
  ON llm.calibration_verification_windows (course_cohort_id, requested_at DESC);
CREATE INDEX IF NOT EXISTS calibration_verification_windows_lease_idx
  ON llm.calibration_verification_windows (lease_until)
  WHERE state = 'RUNNING';

CREATE TABLE IF NOT EXISTS llm.calibration_verification_results (
  result_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  verification_id UUID NOT NULL REFERENCES llm.calibration_verification_windows(verification_id)
    ON DELETE RESTRICT,
  course_cohort_id UUID NOT NULL,
  activation_id UUID NOT NULL,
  calibration_run_id UUID REFERENCES llm.calibration_runs(id) ON DELETE RESTRICT,
  deployment_id UUID,
  provider_fingerprint VARCHAR(255),
  observed_provider VARCHAR(120),
  observed_model VARCHAR(160),
  observed_model_version VARCHAR(160),
  result VARCHAR(32) NOT NULL CHECK (result IN ('PASSED', 'FAILED_TOLERANCE', 'FAILED_OPERATIONAL')),
  calibration_validity VARCHAR(32) NOT NULL CHECK (calibration_validity IN
    ('VALID', 'VERIFICATION_PENDING', 'RECALIBRATION_REQUIRED',
     'NO_CALIBRATED_PROVIDER_UNAVAILABLE', 'SECURITY_SUSPENDED', 'NO_ACTIVE')),
  evaluator_availability VARCHAR(16) NOT NULL CHECK (evaluator_availability IN ('AVAILABLE', 'UNAVAILABLE')),
  metric_summary JSONB NOT NULL DEFAULT '{}'::jsonb CHECK (jsonb_typeof(metric_summary) = 'object'),
  safe_reason_code VARCHAR(64),
  observed_at TIMESTAMPTZ NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (verification_id),
  CHECK (provider_fingerprint IS NULL OR length(provider_fingerprint) <= 255)
);

CREATE INDEX IF NOT EXISTS calibration_verification_results_course_idx
  ON llm.calibration_verification_results (course_cohort_id, created_at DESC);
CREATE INDEX IF NOT EXISTS calibration_verification_results_deployment_idx
  ON llm.calibration_verification_results (deployment_id, observed_at DESC);

CREATE TABLE IF NOT EXISTS llm.calibration_verification_audit (
  audit_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  course_cohort_id UUID NOT NULL,
  verification_id UUID REFERENCES llm.calibration_verification_windows(verification_id)
    ON DELETE RESTRICT,
  actor_user_id UUID,
  action VARCHAR(32) NOT NULL CHECK (action IN ('POLICY_ENABLED', 'POLICY_DISABLED',
    'MANUAL_REQUESTED', 'SCHEDULED_REQUESTED', 'STATE_CHANGED', 'FALLBACK_SWITCH', 'RECOVERY')),
  previous_state VARCHAR(64),
  new_state VARCHAR(64),
  reason VARCHAR(500),
  request_id VARCHAR(128) NOT NULL,
  traceparent VARCHAR(255),
  occurred_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CHECK (reason IS NULL OR length(btrim(reason)) > 0)
);

CREATE INDEX IF NOT EXISTS calibration_verification_audit_course_time_idx
  ON llm.calibration_verification_audit (course_cohort_id, occurred_at DESC);

CREATE TABLE IF NOT EXISTS llm.evaluator_availability_snapshots (
  snapshot_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  deployment_id UUID,
  course_cohort_id UUID,
  availability VARCHAR(16) NOT NULL CHECK (availability IN ('AVAILABLE', 'UNAVAILABLE')),
  reason_code VARCHAR(64) NOT NULL,
  incident_id UUID REFERENCES llm.evaluator_incidents(id) ON DELETE RESTRICT,
  observed_at TIMESTAMPTZ NOT NULL,
  request_id VARCHAR(128) NOT NULL,
  traceparent VARCHAR(255)
);

CREATE INDEX IF NOT EXISTS evaluator_availability_snapshots_lookup_idx
  ON llm.evaluator_availability_snapshots (deployment_id, observed_at DESC);
