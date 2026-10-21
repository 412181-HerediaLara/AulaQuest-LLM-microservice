-- Deferred attempts belong to the organization that submitted the evaluated work.
-- Existing rows remain assigned to the legacy TUP tenant.
ALTER TABLE llm.deferred_evaluations
  ADD COLUMN organization_id UUID;

UPDATE llm.deferred_evaluations
SET organization_id = '00000000-0000-4000-8000-000000000001'
WHERE organization_id IS NULL;

ALTER TABLE llm.deferred_evaluations
  ALTER COLUMN organization_id SET NOT NULL;

CREATE INDEX idx_deferred_evaluations_organization_course_state
  ON llm.deferred_evaluations (organization_id, course_cohort_id, state, created_at DESC);

COMMENT ON COLUMN llm.deferred_evaluations.organization_id IS
  'Owning organization; existing deferred evaluations were assigned to the legacy TUP tenant.';
