-- V80: immutable skill artifacts, version-addressed usage and favorites.
-- course_id is the platform's curso_cohorte_id partition key by explicit decision.
-- V1..V43 and relocated V79 remain untouched for compatibility and rollback during rollout.

CREATE TABLE llm.evaluator_skill_artifacts (
  artifact_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  skill_key VARCHAR(64) NOT NULL UNIQUE
    REFERENCES llm.evaluator_skills(skill_key) ON DELETE RESTRICT,
  artifact_type VARCHAR(32) NOT NULL DEFAULT 'MARKDOWN'
    CHECK (artifact_type = 'MARKDOWN'),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE llm.evaluator_skill_versions (
  skill_version_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  artifact_id UUID NOT NULL
    REFERENCES llm.evaluator_skill_artifacts(artifact_id) ON DELETE RESTRICT,
  version_number INTEGER NOT NULL CHECK (version_number >= 1),
  content_markdown TEXT NOT NULL,
  content_hash VARCHAR(64) NOT NULL
    CHECK (content_hash ~ '^[0-9a-f]{64}$'),
  state VARCHAR(32) NOT NULL DEFAULT 'AVAILABLE'
    CHECK (state IN ('AVAILABLE', 'UNDER_REVIEW', 'ARCHIVED', 'SUSPENDED',
                     'DISABLED', 'SECURITY_FAILED')),
  created_by_user_id UUID,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  published_at TIMESTAMPTZ,
  source_skill_version_id UUID
    REFERENCES llm.evaluator_skill_versions(skill_version_id) ON DELETE RESTRICT,
  UNIQUE (artifact_id, version_number)
);

CREATE INDEX evaluator_skill_versions_artifact_state_idx
  ON llm.evaluator_skill_versions (artifact_id, state, version_number DESC);
CREATE INDEX evaluator_skill_versions_hash_idx
  ON llm.evaluator_skill_versions (content_hash);

CREATE TABLE llm.evaluator_skill_attachments (
  attachment_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  course_id UUID NOT NULL,
  challenge_id UUID,
  skill_version_id UUID NOT NULL
    REFERENCES llm.evaluator_skill_versions(skill_version_id) ON DELETE RESTRICT,
  is_active BOOLEAN NOT NULL DEFAULT true,
  execution_order INTEGER NOT NULL DEFAULT 0 CHECK (execution_order >= 0),
  attached_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  detached_at TIMESTAMPTZ,
  CHECK ((is_active = true AND detached_at IS NULL)
      OR (is_active = false AND detached_at IS NOT NULL))
);

CREATE UNIQUE INDEX evaluator_skill_attachment_course_version_uq
  ON llm.evaluator_skill_attachments (course_id, skill_version_id)
  WHERE challenge_id IS NULL AND is_active = true;
CREATE UNIQUE INDEX evaluator_skill_attachment_challenge_version_uq
  ON llm.evaluator_skill_attachments (course_id, challenge_id, skill_version_id)
  WHERE challenge_id IS NOT NULL AND is_active = true;
CREATE INDEX evaluator_skill_attachments_scope_idx
  ON llm.evaluator_skill_attachments (course_id, challenge_id, is_active, execution_order);

CREATE TABLE llm.calibration_skill_snapshots (
  snapshot_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  calibration_run_id UUID NOT NULL
    REFERENCES llm.calibration_runs(id) ON DELETE RESTRICT,
  skill_version_id UUID NOT NULL
    REFERENCES llm.evaluator_skill_versions(skill_version_id) ON DELETE RESTRICT,
  skill_key VARCHAR(64) NOT NULL,
  version_number INTEGER NOT NULL CHECK (version_number >= 1),
  display_name VARCHAR(120) NOT NULL,
  content_markdown TEXT NOT NULL,
  content_hash VARCHAR(64) NOT NULL CHECK (content_hash ~ '^[0-9a-f]{64}$'),
  execution_order INTEGER NOT NULL CHECK (execution_order >= 0),
  captured_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (calibration_run_id, skill_version_id),
  UNIQUE (snapshot_id, calibration_run_id)
);
CREATE INDEX calibration_skill_snapshots_run_order_idx
  ON llm.calibration_skill_snapshots (calibration_run_id, execution_order);

CREATE TABLE llm.evaluator_skill_usage_history (
  usage_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  skill_version_id UUID NOT NULL
    REFERENCES llm.evaluator_skill_versions(skill_version_id) ON DELETE RESTRICT,
  course_id UUID NOT NULL,
  challenge_id UUID,
  calibration_run_id UUID
    REFERENCES llm.calibration_runs(id) ON DELETE RESTRICT,
  attempt_id UUID,
  usage_kind VARCHAR(32) NOT NULL
    CHECK (usage_kind IN ('ATTACHMENT', 'CALIBRATION', 'EVALUATION', 'LEGACY_UNKNOWN')),
  snapshot_hash VARCHAR(64) CHECK (snapshot_hash IS NULL OR snapshot_hash ~ '^[0-9a-f]{64}$'),
  used_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  request_id VARCHAR(128),
  traceparent VARCHAR(255),
  UNIQUE NULLS NOT DISTINCT
    (skill_version_id, course_id, challenge_id, calibration_run_id, attempt_id, usage_kind)
);
CREATE INDEX evaluator_skill_usage_course_time_idx
  ON llm.evaluator_skill_usage_history (course_id, used_at DESC);
CREATE INDEX evaluator_skill_usage_challenge_idx
  ON llm.evaluator_skill_usage_history (course_id, challenge_id, used_at DESC);
CREATE INDEX evaluator_skill_usage_version_idx
  ON llm.evaluator_skill_usage_history (skill_version_id, used_at DESC);

CREATE TABLE llm.evaluator_skill_version_favorites (
  user_id UUID NOT NULL,
  skill_version_id UUID NOT NULL
    REFERENCES llm.evaluator_skill_versions(skill_version_id) ON DELETE RESTRICT,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  migrated_from_v44 BOOLEAN NOT NULL DEFAULT false,
  PRIMARY KEY (user_id, skill_version_id)
);
CREATE INDEX evaluator_skill_version_favorites_user_idx
  ON llm.evaluator_skill_version_favorites (user_id, created_at DESC);

CREATE TABLE llm.evaluator_skill_version_state_history (
  state_change_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  skill_version_id UUID NOT NULL
    REFERENCES llm.evaluator_skill_versions(skill_version_id) ON DELETE RESTRICT,
  previous_state VARCHAR(32),
  new_state VARCHAR(32) NOT NULL,
  actor_user_id UUID,
  reason_code VARCHAR(64) NOT NULL,
  request_id VARCHAR(128),
  traceparent VARCHAR(255),
  changed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CHECK (previous_state IS NULL OR previous_state IN
    ('AVAILABLE', 'UNDER_REVIEW', 'ARCHIVED', 'SUSPENDED', 'DISABLED', 'SECURITY_FAILED')),
  CHECK (new_state IN
    ('AVAILABLE', 'UNDER_REVIEW', 'ARCHIVED', 'SUSPENDED', 'DISABLED', 'SECURITY_FAILED'))
);
CREATE INDEX evaluator_skill_state_history_version_time_idx
  ON llm.evaluator_skill_version_state_history (skill_version_id, changed_at DESC);

CREATE TABLE llm.evaluator_skill_replacements (
  replacement_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  failed_calibration_run_id UUID NOT NULL
    REFERENCES llm.calibration_runs(id) ON DELETE RESTRICT,
  old_skill_version_id UUID NOT NULL
    REFERENCES llm.evaluator_skill_versions(skill_version_id) ON DELETE RESTRICT,
  new_skill_version_id UUID NOT NULL
    REFERENCES llm.evaluator_skill_versions(skill_version_id) ON DELETE RESTRICT,
  requested_by_user_id UUID NOT NULL,
  requested_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CHECK (old_skill_version_id <> new_skill_version_id),
  UNIQUE (failed_calibration_run_id, old_skill_version_id)
);

INSERT INTO llm.evaluator_skill_artifacts (skill_key, artifact_type)
SELECT s.skill_key, 'MARKDOWN'
FROM llm.evaluator_skills s;

INSERT INTO llm.evaluator_skill_versions
    (artifact_id, version_number, content_markdown, content_hash, state,
     created_by_user_id, published_at)
SELECT a.artifact_id,
       GREATEST(s.version, 1),
       s.system_instruction,
       CASE WHEN s.content_hash ~ '^[0-9a-f]{64}$'
            THEN s.content_hash
            ELSE encode(digest(convert_to(s.system_instruction, 'UTF8'), 'sha256'), 'hex')
       END,
       CASE WHEN s.state IN ('AVAILABLE', 'UNDER_REVIEW', 'ARCHIVED', 'SUSPENDED',
                             'DISABLED', 'SECURITY_FAILED') THEN s.state
            ELSE 'AVAILABLE' END,
       s.author_id,
       s.published_at
FROM llm.evaluator_skills s
JOIN llm.evaluator_skill_artifacts a ON a.skill_key = s.skill_key;

-- Never silently map a corrupt V79 favorite to a different version.
DO $$
BEGIN
  IF EXISTS (
    SELECT 1
    FROM llm.evaluator_skill_favorites f
    LEFT JOIN llm.evaluator_skill_artifacts a ON a.skill_key = f.skill_key
    LEFT JOIN llm.evaluator_skill_versions v
      ON v.artifact_id = a.artifact_id AND v.version_number = GREATEST(f.version, 1)
    WHERE v.skill_version_id IS NULL
  ) THEN
    RAISE EXCEPTION 'V80 cannot resolve a legacy evaluator skill favorite to an exact version';
  END IF;
END $$;

INSERT INTO llm.evaluator_skill_version_favorites
    (user_id, skill_version_id, created_at, migrated_from_v44)
SELECT f.user_id, v.skill_version_id, f.created_at, true
FROM llm.evaluator_skill_favorites f
JOIN llm.evaluator_skill_artifacts a ON a.skill_key = f.skill_key
JOIN llm.evaluator_skill_versions v
  ON v.artifact_id = a.artifact_id AND v.version_number = GREATEST(f.version, 1);

-- Preserve active and inactive V79 course associations at their exact version/order.
INSERT INTO llm.evaluator_skill_attachments
    (course_id, skill_version_id, is_active, execution_order, detached_at)
SELECT c.course_id, v.skill_version_id, c.is_active, s.execution_order,
       CASE WHEN c.is_active THEN NULL ELSE now() END
FROM llm.course_evaluator_skills c
JOIN llm.evaluator_skills s ON s.skill_key = c.skill_key
JOIN llm.evaluator_skill_artifacts a ON a.skill_key = s.skill_key
JOIN llm.evaluator_skill_versions v
  ON v.artifact_id = a.artifact_id AND v.version_number = GREATEST(s.version, 1);
