-- Each outbox event carries the organization of the aggregate it reports (the owner of its
-- course), published as the optional envelope member and Kafka header organization_id.
-- NULL is allowed only for the platform-wide event types listed in the CHECK; a course event
-- without a registered owner is rejected.
ALTER TABLE llm.event_outbox
  ADD COLUMN organization_id UUID;

ALTER TABLE llm.event_outbox
  ADD CONSTRAINT event_outbox_org_or_platform_ck CHECK (
    organization_id IS NOT NULL
    OR event_type IN ('EVALUATOR_UNAVAILABLE', 'EVALUATOR_RECOVERED', 'PARAMETER_CATALOG_DECLARED',
                      'CALIBRATION_RECALIBRATION_REQUIRED'));

COMMENT ON COLUMN llm.event_outbox.organization_id IS
  'Organization that owns the event (owner of its course); NULL only for platform-wide events.';
