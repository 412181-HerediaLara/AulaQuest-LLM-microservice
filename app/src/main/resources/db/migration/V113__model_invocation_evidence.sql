-- WP10-B / D-159 / D-166. Aditiva: usa el snapshot de perfil existente en V85.
CREATE TABLE llm.model_invocation_evidence (
  evidence_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  invocation_id UUID NOT NULL,
  course_id UUID NOT NULL,
  evaluation_id UUID,
  calibration_run_id UUID,
  evaluation_profile_snapshot_id UUID NOT NULL
    REFERENCES llm.evaluation_profile_snapshots(id) ON DELETE RESTRICT,
  profile_hash VARCHAR(64) NOT NULL CHECK (profile_hash ~ '^[0-9a-f]{64}$'),
  schema_version VARCHAR(32) NOT NULL,
  deployment_id VARCHAR(128) NOT NULL,
  request_hash VARCHAR(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
  response_hash VARCHAR(64) NOT NULL CHECK (response_hash ~ '^[0-9a-f]{64}$'),
  validation_status VARCHAR(16) NOT NULL CHECK (validation_status IN ('VALIDATED', 'REJECTED')),
  failure_code VARCHAR(64),
  occurred_at TIMESTAMPTZ NOT NULL,
  request_id VARCHAR(128) NOT NULL,
  traceparent VARCHAR(255),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CHECK (evaluation_id IS NOT NULL OR calibration_run_id IS NOT NULL),
  CHECK ((validation_status = 'VALIDATED' AND failure_code IS NULL)
      OR (validation_status = 'REJECTED' AND failure_code IS NOT NULL))
);

CREATE UNIQUE INDEX model_invocation_evidence_invocation_uq
  ON llm.model_invocation_evidence (invocation_id);
CREATE INDEX model_invocation_evidence_course_time_idx
  ON llm.model_invocation_evidence (course_id, occurred_at);
CREATE INDEX model_invocation_evidence_profile_idx
  ON llm.model_invocation_evidence (evaluation_profile_snapshot_id);
