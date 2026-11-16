-- Excepciones completas por curso; la fila de organización sigue siendo el default.
CREATE TABLE llm.course_function_policy (
  organization_id UUID NOT NULL,
  course_cohort_id UUID NOT NULL,
  function VARCHAR(32) NOT NULL,
  mode VARCHAR(24) NOT NULL,
  fallback_to_org BOOLEAN NOT NULL DEFAULT true,
  fallback_cap_usd NUMERIC(12,4),
  fallback_cap_period VARCHAR(8),
  ai_hold_hours INTEGER NOT NULL DEFAULT 72,
  pending_mode VARCHAR(24),
  pending_effective_at TIMESTAMPTZ,
  pending_requested_by UUID,
  pending_requested_at TIMESTAMPTZ,
  pending_removal BOOLEAN NOT NULL DEFAULT false,
  active BOOLEAN NOT NULL DEFAULT true,
  deactivated_at TIMESTAMPTZ,
  deactivated_by UUID,
  deactivation_reason VARCHAR(500),
  version INTEGER NOT NULL DEFAULT 1,
  updated_by UUID,
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CONSTRAINT course_function_policy_pkey PRIMARY KEY (organization_id, course_cohort_id, function),
  CONSTRAINT course_function_policy_function_chk CHECK (function NOT LIKE 'social_moderation%' AND function <> 'agent'),
  CONSTRAINT course_function_policy_mode_chk CHECK (mode IN ('ORGANIZATION', 'TEACHER_KEY_ONLY', 'OFF')),
  CONSTRAINT course_function_policy_cap_chk
    CHECK (fallback_cap_usd IS NULL OR (fallback_to_org AND fallback_cap_usd > 0 AND fallback_cap_period IS NOT NULL)),
  CONSTRAINT course_function_policy_cap_period_chk
    CHECK (fallback_cap_period IS NULL OR (fallback_cap_usd IS NOT NULL AND fallback_cap_period IN ('MONTH', 'WEEK', 'COURSE'))),
  CONSTRAINT course_function_policy_hold_chk CHECK (ai_hold_hours > 0),
  CONSTRAINT course_function_policy_pending_mode_chk
    CHECK (pending_mode IS NULL OR pending_mode IN ('ORGANIZATION', 'TEACHER_KEY_ONLY', 'OFF')),
  CONSTRAINT course_function_policy_pending_all_or_none_chk
    CHECK ((pending_mode IS NULL) = (pending_effective_at IS NULL)
       AND (pending_mode IS NULL) = (pending_requested_by IS NULL)
       AND (pending_mode IS NULL) = (pending_requested_at IS NULL)),
  CONSTRAINT course_function_policy_pending_removal_chk CHECK (NOT pending_removal OR pending_mode IS NOT NULL),
  CONSTRAINT course_function_policy_deactivation_chk
    CHECK (active OR deactivated_at IS NOT NULL),
  CONSTRAINT course_function_policy_version_chk CHECK (version >= 1)
);

CREATE INDEX course_function_policy_due_idx ON llm.course_function_policy (pending_effective_at)
  WHERE pending_mode IS NOT NULL;
CREATE INDEX course_function_policy_active_function_idx
  ON llm.course_function_policy (organization_id, function, course_cohort_id) WHERE active;

ALTER TABLE llm.function_availability_policy_history ADD COLUMN course_cohort_id UUID;
ALTER TABLE llm.function_availability_policy_history
  DROP CONSTRAINT function_availability_policy_history_action_chk;
ALTER TABLE llm.function_availability_policy_history
  ADD CONSTRAINT function_availability_policy_history_action_chk
  CHECK (action IN ('CHANGED', 'SCHEDULED', 'APPLIED', 'CANCELLED', 'REMOVED'));
DROP INDEX llm.function_availability_policy_history_function_idx;
CREATE INDEX function_availability_policy_history_function_idx
  ON llm.function_availability_policy_history (organization_id, function, course_cohort_id, seq);
