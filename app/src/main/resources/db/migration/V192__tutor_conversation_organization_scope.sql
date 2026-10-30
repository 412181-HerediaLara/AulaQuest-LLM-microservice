-- Scope tutor conversation roots to the Gateway organization. The column has no default:
-- a row written without organization context keeps NULL instead of landing in a tenant.
-- There is no backfill and no fallback: legacy rows from a populated database stay NULL.
ALTER TABLE llm.conversations
  ADD COLUMN organization_id UUID;

CREATE INDEX conversations_organization_learner_idx
  ON llm.conversations (organization_id, learner_id, created_at DESC);

CREATE INDEX conversations_organization_course_idx
  ON llm.conversations (organization_id, course_cohort_id, created_at DESC);

COMMENT ON COLUMN llm.conversations.organization_id IS
  'Organization that owns this conversation; children inherit scope through conversation_id.';
