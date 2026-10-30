-- Published evaluations and their review markers belong to the organization that
-- owns the evaluated course cohort. The columns have no default and no fallback; rows
-- written without organization context keep NULL so populated databases upgrade
-- without a backfill.
ALTER TABLE llm.published_evaluations
  ADD COLUMN organization_id UUID;

CREATE INDEX idx_published_evaluations_organization_learner
  ON llm.published_evaluations (organization_id, learner_id, created_at DESC);

CREATE INDEX idx_published_evaluations_organization_course
  ON llm.published_evaluations (organization_id, course_cohort_id, created_at DESC);

ALTER TABLE llm.evaluation_review_flags
  ADD COLUMN organization_id UUID;

CREATE INDEX idx_evaluation_review_flags_organization_course
  ON llm.evaluation_review_flags (organization_id, course_cohort_id);

COMMENT ON COLUMN llm.published_evaluations.organization_id IS
  'Owning organization of the evaluated course cohort.';

COMMENT ON COLUMN llm.evaluation_review_flags.organization_id IS
  'Owning organization of the flagged evaluation.';
