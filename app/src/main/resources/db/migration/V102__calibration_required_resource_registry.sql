CREATE TABLE llm.calibration_required_resources (
  resource_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  resource_type VARCHAR(16) NOT NULL CHECK (resource_type IN ('COURSE', 'CHALLENGE')),
  external_resource_id UUID NOT NULL,
  course_cohort_id UUID NOT NULL,
  source_active BOOLEAN NOT NULL DEFAULT true,
  requires_calibration BOOLEAN NOT NULL DEFAULT false,
  source_version BIGINT NOT NULL CHECK (source_version >= 1),
  last_source_event_id UUID,
  registered_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  deactivated_at TIMESTAMPTZ,
  reactivated_at TIMESTAMPTZ,
  UNIQUE (resource_type, external_resource_id, course_cohort_id),
  CHECK (resource_type = 'COURSE' OR external_resource_id <> course_cohort_id)
);

CREATE INDEX calibration_required_resources_current_idx
  ON llm.calibration_required_resources
     (course_cohort_id, source_active, requires_calibration, resource_type);

CREATE TABLE llm.calibration_required_resource_activity (
  activity_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  resource_id UUID NOT NULL REFERENCES llm.calibration_required_resources(resource_id)
    ON DELETE RESTRICT,
  source_active BOOLEAN NOT NULL,
  requires_calibration BOOLEAN NOT NULL,
  source_version BIGINT NOT NULL CHECK (source_version >= 1),
  event_id UUID,
  request_id VARCHAR(128),
  traceparent VARCHAR(255),
  changed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (resource_id, source_version)
);

CREATE INDEX calibration_required_resource_activity_time_idx
  ON llm.calibration_required_resource_activity(resource_id, changed_at DESC);

CREATE TABLE llm.calibration_required_resource_sync_batches (
  sync_batch_id UUID PRIMARY KEY,
  snapshot_version BIGINT NOT NULL CHECK (snapshot_version >= 1),
  received_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  request_id VARCHAR(128) NOT NULL,
  traceparent VARCHAR(255),
  item_count INTEGER NOT NULL CHECK (item_count >= 0),
  applied_count INTEGER NOT NULL CHECK (applied_count >= 0),
  rejected_count INTEGER NOT NULL CHECK (rejected_count >= 0),
  UNIQUE (snapshot_version)
);

CREATE INDEX calibration_required_resource_sync_batches_time_idx
  ON llm.calibration_required_resource_sync_batches(received_at DESC);
