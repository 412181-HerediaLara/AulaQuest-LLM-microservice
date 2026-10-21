-- Scope tutor conversation roots to the Gateway organization without changing
-- ownership or payload semantics for the single-organization TUP deployment.
ALTER TABLE llm.conversations
  ADD COLUMN organization_id UUID;

UPDATE llm.conversations
SET organization_id = '00000000-0000-4000-8000-000000000001'
WHERE organization_id IS NULL;

ALTER TABLE llm.conversations
  ALTER COLUMN organization_id SET NOT NULL;

CREATE INDEX conversations_organization_learner_idx
  ON llm.conversations (organization_id, learner_id, created_at DESC);

CREATE INDEX conversations_organization_course_idx
  ON llm.conversations (organization_id, course_cohort_id, created_at DESC);

COMMENT ON COLUMN llm.conversations.organization_id IS
  'Organization that owns this conversation; children inherit scope through conversation_id.';
