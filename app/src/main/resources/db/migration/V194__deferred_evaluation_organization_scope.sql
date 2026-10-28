-- Deferred attempts belong to the organization that submitted the evaluated work.
-- The column has no default; a row written without organization context keeps NULL,
-- so there is no backfill and populated databases upgrade without a fallback.
ALTER TABLE llm.deferred_evaluations
  ADD COLUMN organization_id UUID;

CREATE INDEX idx_deferred_evaluations_organization_course_state
  ON llm.deferred_evaluations (organization_id, course_cohort_id, state, created_at DESC);

COMMENT ON COLUMN llm.deferred_evaluations.organization_id IS
  'Owning organization of the submitted work.';
