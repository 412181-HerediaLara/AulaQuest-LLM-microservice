-- V81: catalog ownership, tags, clone audit and context-budget metadata.
-- course_id is curso_cohorte_id. origin_incident_id remains opaque until V48.
CREATE TYPE llm.skill_tag_type AS ENUM ('CENTRAL', 'CUSTOM');
CREATE TABLE llm.evaluator_skill_catalog_courses (
  skill_version_id UUID NOT NULL REFERENCES llm.evaluator_skill_versions(skill_version_id) ON DELETE RESTRICT,
  course_id UUID NOT NULL,
  execution_order INTEGER NOT NULL DEFAULT 0 CHECK (execution_order >= 0),
  created_by_user_id UUID NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (skill_version_id, course_id)
);
CREATE INDEX evaluator_skill_catalog_courses_course_idx
  ON llm.evaluator_skill_catalog_courses (course_id, execution_order, skill_version_id);
CREATE TABLE llm.evaluator_skill_catalog_tags (
  tag_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  normalized_name VARCHAR(64) NOT NULL UNIQUE,
  display_name VARCHAR(64) NOT NULL,
  tag_type llm.skill_tag_type NOT NULL DEFAULT 'CUSTOM',
  created_by_user_id UUID,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE llm.evaluator_skill_version_tags (
  skill_version_id UUID NOT NULL REFERENCES llm.evaluator_skill_versions(skill_version_id) ON DELETE CASCADE,
  tag_id UUID NOT NULL REFERENCES llm.evaluator_skill_catalog_tags(tag_id) ON DELETE RESTRICT,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (skill_version_id, tag_id)
);
CREATE TABLE llm.evaluator_skill_clone_audits (
  audit_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  origin_skill_version_id UUID NOT NULL REFERENCES llm.evaluator_skill_versions(skill_version_id) ON DELETE RESTRICT,
  clone_skill_version_id UUID NOT NULL REFERENCES llm.evaluator_skill_versions(skill_version_id) ON DELETE RESTRICT,
  origin_incident_id UUID,
  flagged BOOLEAN NOT NULL DEFAULT true,
  actor_user_id UUID,
  request_id VARCHAR(128),
  traceparent VARCHAR(255),
  flagged_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE NULLS NOT DISTINCT (origin_skill_version_id, clone_skill_version_id, origin_incident_id)
);
ALTER TABLE llm.evaluator_skill_version_favorites
  ADD COLUMN visibility_at_favorite VARCHAR(16) NOT NULL DEFAULT 'PUBLIC',
  ADD COLUMN availability VARCHAR(32) NOT NULL DEFAULT 'AVAILABLE';
CREATE INDEX evaluator_skill_clone_audits_clone_idx
  ON llm.evaluator_skill_clone_audits (clone_skill_version_id, flagged_at DESC);
