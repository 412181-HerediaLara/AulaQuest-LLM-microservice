-- LLM authoring copilot: durable ChangeSet requests and the validated ChangeSet.
-- It does not reuse generation_requests (questions and files are different flows).
-- Function/domain constraints are closed: they are widened in a new migration
-- without editing already applied V82, V139, V169, V170 or V177.

ALTER TABLE llm.function_model_config DROP CONSTRAINT function_model_config_function_check;
ALTER TABLE llm.function_model_config ADD CONSTRAINT function_model_config_function_check
  CHECK (function IN ('tutor', 'evaluator', 'moderator', 'generator', 'embedding',
    'social_moderation', 'practical_grader', 'authoring'));

ALTER TABLE llm.course_function_model_config
  DROP CONSTRAINT course_function_model_config_function_check;
ALTER TABLE llm.course_function_model_config
  ADD CONSTRAINT course_function_model_config_function_check
  CHECK (function IN ('tutor', 'evaluator', 'moderator', 'embedding', 'practical_grader',
    'authoring'));

ALTER TABLE llm.ai_call_log DROP CONSTRAINT ai_call_log_domain_check;
ALTER TABLE llm.ai_call_log ADD CONSTRAINT ai_call_log_domain_check
  CHECK (domain IN ('tutor', 'agent', 'personalized_challenge', 'evaluator', 'rag',
    'moderation', 'generator', 'open_answer_grader', 'platform', 'unattributed',
    'practical_grader', 'authoring'));

CREATE TABLE llm.authoring_requests (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  course_cohort_id UUID NOT NULL,
  challenge_id UUID NOT NULL,
  requested_by UUID NOT NULL,
  idempotency_key VARCHAR(200) NOT NULL,
  payload_sha256 VARCHAR(64) NOT NULL,
  base_revision VARCHAR(200) NOT NULL,
  snapshot_sha256 VARCHAR(64) NOT NULL,
  instruction TEXT NOT NULL,
  snapshot JSONB NOT NULL,
  status VARCHAR(12) NOT NULL DEFAULT 'PENDING'
    CHECK (status IN ('PENDING', 'GENERATING', 'READY', 'FAILED', 'EXPIRED')),
  attempt_count INTEGER NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
  next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  claimed_at TIMESTAMPTZ,
  lease_until TIMESTAMPTZ,
  claim_token UUID,
  request_id VARCHAR(200),
  traceparent VARCHAR(80),
  failure_code VARCHAR(64),
  failure_detail_safe TEXT,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  finished_at TIMESTAMPTZ,
  CONSTRAINT authoring_requests_idempotency_uk
    UNIQUE (course_cohort_id, requested_by, idempotency_key),
  CHECK (status <> 'FAILED' OR failure_code IS NOT NULL)
);

CREATE INDEX authoring_requests_claim_idx
  ON llm.authoring_requests (status, next_attempt_at, lease_until);
CREATE INDEX authoring_requests_owner_idx
  ON llm.authoring_requests (course_cohort_id, requested_by, created_at DESC);

CREATE TABLE llm.authoring_changesets (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  request_id UUID NOT NULL UNIQUE REFERENCES llm.authoring_requests(id) ON DELETE CASCADE,
  schema_version INTEGER NOT NULL CHECK (schema_version = 1),
  content JSONB NOT NULL,
  content_sha256 VARCHAR(64) NOT NULL,
  model_deployment_id UUID REFERENCES llm.model_deployments(id) ON DELETE RESTRICT,
  provider VARCHAR(64),
  model VARCHAR(128),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
