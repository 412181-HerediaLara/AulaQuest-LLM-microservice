-- Published evaluations and their review markers belong to the organization that
-- owns the evaluated course cohort. Existing rows remain with the legacy TUP tenant.
ALTER TABLE llm.published_evaluations
  ADD COLUMN organization_id UUID;

UPDATE llm.published_evaluations
SET organization_id = '00000000-0000-4000-8000-000000000001'
WHERE organization_id IS NULL;

ALTER TABLE llm.published_evaluations
  ALTER COLUMN organization_id SET NOT NULL;

CREATE INDEX idx_published_evaluations_organization_learner
  ON llm.published_evaluations (organization_id, learner_id, created_at DESC);

CREATE INDEX idx_published_evaluations_organization_course
  ON llm.published_evaluations (organization_id, course_cohort_id, created_at DESC);

ALTER TABLE llm.evaluation_review_flags
  ADD COLUMN organization_id UUID;

UPDATE llm.evaluation_review_flags
SET organization_id = '00000000-0000-4000-8000-000000000001'
WHERE organization_id IS NULL;

ALTER TABLE llm.evaluation_review_flags
  ALTER COLUMN organization_id SET NOT NULL;

CREATE INDEX idx_evaluation_review_flags_organization_course
  ON llm.evaluation_review_flags (organization_id, course_cohort_id);

COMMENT ON COLUMN llm.published_evaluations.organization_id IS
  'Owning organization; existing evaluations were assigned to the legacy TUP tenant.';

COMMENT ON COLUMN llm.evaluation_review_flags.organization_id IS
  'Owning organization; existing review flags were assigned to the legacy TUP tenant.';
