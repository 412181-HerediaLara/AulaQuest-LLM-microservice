-- Each outbox event can carry the organization of the aggregate it reports (the owner of its
-- course), published as the optional envelope member and Kafka header organization_id.
-- There is no default and no fallback: when the course has no registered owner the event keeps
-- organization_id NULL instead of being rejected or assigned to a tenant.
ALTER TABLE llm.event_outbox
  ADD COLUMN organization_id UUID;

COMMENT ON COLUMN llm.event_outbox.organization_id IS
  'Organization that owns the event (owner of its course); NULL when the owner is not registered.';
