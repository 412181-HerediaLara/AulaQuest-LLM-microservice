-- V79: Grupo A - Catálogo de Skills (versión, autoría, visibilidad, favoritos, etiquetas, clonado)
-- y Resiliencia del evaluador / gateway (fallbacks, conmutación, incidentes, evaluaciones diferidas).

ALTER TABLE llm.evaluator_skills
  ADD COLUMN IF NOT EXISTS author_id UUID,
  ADD COLUMN IF NOT EXISTS version INT NOT NULL DEFAULT 1,
  ADD COLUMN IF NOT EXISTS visibility VARCHAR(16) NOT NULL DEFAULT 'PUBLIC' CHECK (visibility IN ('PUBLIC', 'PRIVATE')),
  ADD COLUMN IF NOT EXISTS state VARCHAR(32) NOT NULL DEFAULT 'AVAILABLE',
  ADD COLUMN IF NOT EXISTS published_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  ADD COLUMN IF NOT EXISTS content_hash VARCHAR(64) NOT NULL DEFAULT '',
  ADD COLUMN IF NOT EXISTS execution_order INT NOT NULL DEFAULT 0,
  ADD COLUMN IF NOT EXISTS cloned_from_skill_key VARCHAR(64),
  ADD COLUMN IF NOT EXISTS cloned_from_version INT,
  ADD COLUMN IF NOT EXISTS is_audit_flagged BOOLEAN NOT NULL DEFAULT false;

CREATE TABLE IF NOT EXISTS llm.evaluator_skill_favorites (
  user_id UUID NOT NULL,
  skill_key VARCHAR(64) NOT NULL REFERENCES llm.evaluator_skills(skill_key) ON DELETE CASCADE,
  version INT NOT NULL DEFAULT 1,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (user_id, skill_key)
);

CREATE TABLE IF NOT EXISTS llm.evaluator_skill_tags (
  skill_key VARCHAR(64) NOT NULL REFERENCES llm.evaluator_skills(skill_key) ON DELETE CASCADE,
  tag VARCHAR(64) NOT NULL,
  tag_type VARCHAR(16) NOT NULL DEFAULT 'CUSTOM' CHECK (tag_type IN ('CENTRAL', 'CUSTOM')),
  PRIMARY KEY (skill_key, tag)
);

CREATE TABLE IF NOT EXISTS llm.function_fallback_deployments (
  function VARCHAR(32) NOT NULL CHECK (function IN ('tutor', 'evaluator', 'moderator', 'generator')),
  priority INT NOT NULL CHECK (priority >= 1),
  model_deployment_id UUID NOT NULL REFERENCES llm.model_deployments(id) ON DELETE CASCADE,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (function, priority)
);

CREATE TABLE IF NOT EXISTS llm.provider_switch_audit (
  id UUID PRIMARY KEY,
  function VARCHAR(32) NOT NULL,
  direction VARCHAR(16) NOT NULL CHECK (direction IN ('FALLBACK', 'RECOVERY')),
  previous_deployment_id UUID,
  new_deployment_id UUID NOT NULL,
  reason TEXT NOT NULL,
  occurred_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS llm.evaluator_incidents (
  id UUID PRIMARY KEY,
  status VARCHAR(32) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'RESOLVED')),
  reason_code VARCHAR(64) NOT NULL,
  deployment_id UUID,
  error_details TEXT,
  opened_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  resolved_at TIMESTAMPTZ
);

CREATE TABLE IF NOT EXISTS llm.deferred_evaluations (
  attempt_id UUID PRIMARY KEY,
  course_cohort_id UUID NOT NULL,
  learner_id UUID NOT NULL,
  transcript JSONB NOT NULL,
  retry_count INT NOT NULL DEFAULT 0,
  max_retries INT NOT NULL DEFAULT 5,
  state VARCHAR(32) NOT NULL DEFAULT 'QUEUED' CHECK (state IN ('QUEUED', 'RUNNING', 'DEFERRED', 'RETRY_EXHAUSTED', 'COMPLETED')),
  last_reason VARCHAR(64),
  next_retry_at TIMESTAMPTZ,
  incident_id UUID REFERENCES llm.evaluator_incidents(id) ON DELETE SET NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS deferred_evaluations_state_idx ON llm.deferred_evaluations(state, next_retry_at);
CREATE INDEX IF NOT EXISTS deferred_evaluations_cohort_idx ON llm.deferred_evaluations(course_cohort_id);
