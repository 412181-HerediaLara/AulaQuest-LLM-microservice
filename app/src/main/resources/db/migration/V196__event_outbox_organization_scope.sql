-- Each outbox event carries the organization of the aggregate it reports (the owner of its
-- course), published as the optional envelope member and Kafka header organization_id.
-- NULL marks a platform-wide event with no organization. Idempotent on purpose: databases
-- that ran an earlier, unversioned copy of this change already have the column as NOT NULL.
ALTER TABLE llm.event_outbox
  ADD COLUMN IF NOT EXISTS organization_id UUID;

ALTER TABLE llm.event_outbox
  ALTER COLUMN organization_id DROP NOT NULL;

COMMENT ON COLUMN llm.event_outbox.organization_id IS
  'Organization that owns the event (owner of its course); NULL for platform-wide events.';
