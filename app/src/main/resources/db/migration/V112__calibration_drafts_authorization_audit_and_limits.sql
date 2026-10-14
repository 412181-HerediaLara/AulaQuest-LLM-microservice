-- V92__calibration_drafts_authorization_audit_and_limits.sql
-- course_id = curso_cohorte_id. Base propia llm; no consulta otras bases.

-- 1) Auditoría extendida (D-12, D-13, D-14, D-139, D-149)
ALTER TABLE audit_events
  ADD COLUMN IF NOT EXISTS course_id UUID,
  ADD COLUMN IF NOT EXISTS challenge_id UUID,
  ADD COLUMN IF NOT EXISTS calibration_run_id UUID,
  ADD COLUMN IF NOT EXISTS actor_role VARCHAR(32),
  ADD COLUMN IF NOT EXISTS reason_code VARCHAR(64),
  ADD COLUMN IF NOT EXISTS event_version INTEGER NOT NULL DEFAULT 1,
  ADD COLUMN IF NOT EXISTS payload_sha256 VARCHAR(64);

DO $$ BEGIN
  ALTER TABLE audit_events
    ADD CONSTRAINT audit_events_payload_sha256_ck
    CHECK (payload_sha256 IS NULL OR payload_sha256 ~ '^[0-9a-f]{64}$');
EXCEPTION WHEN duplicate_object THEN NULL; END $$;

CREATE INDEX IF NOT EXISTS audit_events_course_time_idx
  ON audit_events (course_id, occurred_at DESC);
CREATE INDEX IF NOT EXISTS audit_events_run_time_idx
  ON audit_events (calibration_run_id, occurred_at DESC);
CREATE INDEX IF NOT EXISTS audit_events_action_time_idx
  ON audit_events (action, occurred_at DESC);

-- 2) Drafts (D-147, D-148, D-149, D-152)
CREATE TABLE llm.calibration_drafts (
  draft_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  course_id UUID NOT NULL,
  challenge_id UUID,
  target_type VARCHAR(16) NOT NULL
    CHECK (target_type IN ('COURSE', 'CHALLENGE')),
  created_by_user_id UUID NOT NULL,
  state VARCHAR(16) NOT NULL DEFAULT 'DRAFT'
    CHECK (state IN ('DRAFT', 'CONSUMED', 'ABANDONED')),
  baseline JSONB NOT NULL DEFAULT '{}'::jsonb,
  revision BIGINT NOT NULL DEFAULT 0 CHECK (revision >= 0),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  consumed_at TIMESTAMPTZ,
  CHECK ((target_type = 'COURSE' AND challenge_id IS NULL)
      OR (target_type = 'CHALLENGE' AND challenge_id IS NOT NULL)),
  CHECK ((state = 'CONSUMED') = (consumed_at IS NOT NULL))
);
CREATE INDEX calibration_drafts_course_state_idx
  ON llm.calibration_drafts (course_id, state, updated_at DESC);
CREATE INDEX calibration_drafts_creator_time_idx
  ON llm.calibration_drafts (created_by_user_id, updated_at DESC);

CREATE TABLE llm.calibration_draft_skills (
  draft_id UUID NOT NULL REFERENCES llm.calibration_drafts(draft_id) ON DELETE RESTRICT,
  skill_version_id UUID NOT NULL
    REFERENCES llm.evaluator_skill_versions(skill_version_id) ON DELETE RESTRICT,
  execution_order INTEGER NOT NULL CHECK (execution_order >= 0),
  selected_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (draft_id, skill_version_id),
  UNIQUE (draft_id, execution_order)
);

CREATE TABLE llm.calibration_draft_resources (
  draft_id UUID NOT NULL REFERENCES llm.calibration_drafts(draft_id) ON DELETE RESTRICT,
  resource_kind VARCHAR(24) NOT NULL
    CHECK (resource_kind IN ('RUBRIC', 'GOLDEN_SET', 'CHALLENGE')),
  resource_id UUID NOT NULL,
  resource_version_id UUID,
  selected_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (draft_id, resource_kind),
  UNIQUE (draft_id, resource_kind, resource_id, resource_version_id)
);

-- 3) Límites versionados: extensión temporal de calibration_policies (D-27, D-28, decisión del dueño: Opción B)
ALTER TABLE llm.calibration_policies
  ADD COLUMN IF NOT EXISTS max_skill_count INTEGER CHECK (max_skill_count >= 0),
  ADD COLUMN IF NOT EXISTS max_skill_bytes BIGINT CHECK (max_skill_bytes >= 0),
  ADD COLUMN IF NOT EXISTS max_context_tokens BIGINT CHECK (max_context_tokens >= 0),
  ADD COLUMN IF NOT EXISTS max_requests_per_window INTEGER CHECK (max_requests_per_window >= 0),
  ADD COLUMN IF NOT EXISTS window_seconds INTEGER CHECK (window_seconds > 0),
  ADD COLUMN IF NOT EXISTS effective_from TIMESTAMPTZ NOT NULL DEFAULT now(),
  ADD COLUMN IF NOT EXISTS effective_to TIMESTAMPTZ,
  ADD COLUMN IF NOT EXISTS changed_by_user_id UUID,
  ADD COLUMN IF NOT EXISTS reason VARCHAR(500);

DO $$ BEGIN
  ALTER TABLE llm.calibration_policies
    ADD CONSTRAINT calibration_policies_effective_ck
    CHECK (effective_to IS NULL OR effective_to > effective_from);
EXCEPTION WHEN duplicate_object THEN NULL; END $$;

-- La UNIQUE(course_id) original (V83) asumía una fila para siempre; se reemplaza por
-- "una fila vigente por scope", igual patrón que gateway_budget_policies (V85). No se borra
-- ninguna fila: la vigente queda con effective_to IS NULL.
ALTER TABLE llm.calibration_policies DROP CONSTRAINT IF EXISTS calibration_policies_course_id_key;
DROP INDEX IF EXISTS calibration_policies_global_uq;

CREATE UNIQUE INDEX IF NOT EXISTS calibration_policies_current_scope_uq
  ON llm.calibration_policies (COALESCE(course_id, '00000000-0000-0000-0000-000000000000'::uuid))
  WHERE effective_to IS NULL;
CREATE INDEX IF NOT EXISTS calibration_policies_scope_time_idx
  ON llm.calibration_policies (course_id, effective_from DESC);

-- 4) Vínculo draft -> run y motivo de falla terminal (D-156)
ALTER TABLE llm.calibration_runs
  ADD COLUMN IF NOT EXISTS calibration_draft_id UUID
    REFERENCES llm.calibration_drafts(draft_id) ON DELETE RESTRICT,
  ADD COLUMN IF NOT EXISTS failure_code VARCHAR(64),
  ADD COLUMN IF NOT EXISTS failure_reason_code VARCHAR(64);
CREATE INDEX calibration_runs_draft_idx
  ON llm.calibration_runs (calibration_draft_id);
