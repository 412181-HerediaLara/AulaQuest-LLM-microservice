-- Approved G03 plan: additive provenance, no activation or provider funds.
CREATE TABLE llm.credit_economy_cohorts (
  course_cohort_id UUID PRIMARY KEY,
  organization_id UUID NOT NULL,
  mode VARCHAR(16) NOT NULL DEFAULT 'TRACKING' CHECK (mode IN ('TRACKING','MANAGED')),
  version BIGINT NOT NULL DEFAULT 1 CHECK (version > 0),
  transition_reference VARCHAR(200),
  checkpoint_reference VARCHAR(200) NOT NULL CHECK (length(trim(checkpoint_reference)) > 0),
  opening_snapshot JSONB NOT NULL,
  opening_fingerprint VARCHAR(32) NOT NULL CHECK (opening_fingerprint = md5(opening_snapshot::text)),
  created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
  UNIQUE (course_cohort_id, organization_id),
  CHECK (mode <> 'MANAGED' OR (transition_reference IS NOT NULL AND length(trim(transition_reference)) > 0))
);

CREATE FUNCTION llm.credit_checkpoint_identity_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP='DELETE' THEN
    RAISE EXCEPTION 'credit checkpoint is immutable' USING ERRCODE='23514';
  END IF;
  IF ROW(NEW.course_cohort_id,NEW.organization_id,NEW.checkpoint_reference,NEW.opening_snapshot,
      NEW.opening_fingerprint,NEW.created_at) IS DISTINCT FROM
     ROW(OLD.course_cohort_id,OLD.organization_id,OLD.checkpoint_reference,OLD.opening_snapshot,
      OLD.opening_fingerprint,OLD.created_at) THEN
    RAISE EXCEPTION 'credit checkpoint identity is immutable' USING ERRCODE='23514';
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER credit_checkpoint_identity BEFORE UPDATE OR DELETE ON llm.credit_economy_cohorts
  FOR EACH ROW EXECUTE FUNCTION llm.credit_checkpoint_identity_guard();

CREATE TABLE llm.credit_funding_policies (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  organization_id UUID NOT NULL,
  kind VARCHAR(16) NOT NULL CHECK (kind IN ('COHORT','BACKING_GROUP')),
  subject_id UUID NOT NULL,
  limit_usd NUMERIC(24,8) NOT NULL CHECK (limit_usd >= 0),
  evidence_reference VARCHAR(200) NOT NULL CHECK (length(trim(evidence_reference)) > 0),
  created_by UUID NOT NULL,
  version BIGINT NOT NULL DEFAULT 1 CHECK (version > 0),
  UNIQUE (organization_id, kind, subject_id),
  UNIQUE (id, organization_id)
);

-- Private association: unrelated API keys are never inferred to be independent accounts.
ALTER TABLE llm.provider_credentials ADD COLUMN credit_backing_policy_id UUID
  REFERENCES llm.credit_funding_policies(id);

CREATE TABLE llm.credit_funding_sources (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  course_cohort_id UUID NOT NULL,
  organization_id UUID NOT NULL,
  kind VARCHAR(16) NOT NULL CHECK (kind IN ('ADMIN','TEACHER','LEGACY_UNKNOWN')),
  responsible_user_id UUID,
  credential_id UUID REFERENCES llm.provider_credentials(id),
  credential_revision VARCHAR(64),
  backing_policy_id UUID,
  requested_usd NUMERIC(12,4) NOT NULL CHECK (requested_usd >= 0),
  approval VARCHAR(16) NOT NULL CHECK (approval IN ('PENDING','APPROVED','REJECTED','CANCELLED')),
  backing VARCHAR(16) NOT NULL CHECK (backing IN ('ACTIVE','FROZEN','REVIEW_REQUIRED','RETIRED')),
  evidence_reference VARCHAR(200) NOT NULL,
  funded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
  fifo_sequence BIGINT GENERATED ALWAYS AS IDENTITY UNIQUE,
  version BIGINT NOT NULL DEFAULT 1 CHECK (version > 0),
  FOREIGN KEY (course_cohort_id, organization_id)
    REFERENCES llm.credit_economy_cohorts(course_cohort_id, organization_id),
  UNIQUE (id, course_cohort_id),
  FOREIGN KEY (backing_policy_id, organization_id) REFERENCES llm.credit_funding_policies(id, organization_id),
  CHECK (kind <> 'TEACHER' OR (responsible_user_id IS NOT NULL AND credential_id IS NOT NULL
    AND credential_revision IS NOT NULL))
);
CREATE UNIQUE INDEX credit_one_legacy_source ON llm.credit_funding_sources(course_cohort_id)
  WHERE kind = 'LEGACY_UNKNOWN';
CREATE INDEX credit_sources_cohort ON llm.credit_funding_sources(course_cohort_id,approval,funded_at,fifo_sequence);
CREATE INDEX credit_sources_policy ON llm.credit_funding_sources(backing_policy_id,organization_id)
  WHERE kind='TEACHER' AND approval IN ('PENDING','APPROVED');

CREATE TABLE llm.credit_commands (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  course_cohort_id UUID NOT NULL REFERENCES llm.credit_economy_cohorts(course_cohort_id),
  organization_id UUID NOT NULL,
  operation VARCHAR(100) NOT NULL,
  caller_service VARCHAR(120) NOT NULL,
  actor_user_id UUID,
  idempotency_key UUID NOT NULL,
  fingerprint VARCHAR(200) NOT NULL,
  request_id VARCHAR(200) NOT NULL,
  traceparent VARCHAR(255) NOT NULL,
  result JSONB NOT NULL,
  recorded_transaction BIGINT NOT NULL DEFAULT txid_current(),
  created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
  FOREIGN KEY (course_cohort_id, organization_id)
    REFERENCES llm.credit_economy_cohorts(course_cohort_id, organization_id),
  UNIQUE NULLS NOT DISTINCT (organization_id, operation, caller_service, actor_user_id, idempotency_key),
  UNIQUE (id, course_cohort_id)
);

CREATE TABLE llm.credit_market_caps (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  course_cohort_id UUID NOT NULL REFERENCES llm.credit_economy_cohorts(course_cohort_id),
  organization_id UUID NOT NULL,
  authorized_by UUID NOT NULL,
  offer_reference VARCHAR(200) NOT NULL,
  kind VARCHAR(16) NOT NULL CHECK (kind IN ('DIRECT','AUCTION')),
  state VARCHAR(16) NOT NULL CHECK (state IN ('OPEN','CLOSING','CLOSED')),
  version BIGINT NOT NULL DEFAULT 1 CHECK (version > 0),
  FOREIGN KEY (course_cohort_id, organization_id)
    REFERENCES llm.credit_economy_cohorts(course_cohort_id, organization_id),
  UNIQUE (id, course_cohort_id),
  UNIQUE (organization_id, course_cohort_id, offer_reference)
);

CREATE TABLE llm.credit_market_orders (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  course_cohort_id UUID NOT NULL,
  organization_id UUID NOT NULL,
  cap_id UUID NOT NULL,
  caller_service VARCHAR(120) NOT NULL,
  order_reference VARCHAR(200) NOT NULL,
  student_id UUID NOT NULL,
  amount_usd NUMERIC(12,4) NOT NULL CHECK (amount_usd > 0),
  acquisition VARCHAR(20) NOT NULL CHECK (acquisition IN ('DIRECT_PURCHASE','AUCTION')),
  state VARCHAR(24) NOT NULL CHECK (state IN ('RESERVED','DELIVERED','REJECTED','CANCELLED','RECONCILIATION_REQUIRED')),
  evidence_reference VARCHAR(200),
  result JSONB,
  version BIGINT NOT NULL DEFAULT 1 CHECK (version > 0),
  FOREIGN KEY (cap_id, course_cohort_id) REFERENCES llm.credit_market_caps(id, course_cohort_id),
  FOREIGN KEY (course_cohort_id, organization_id)
    REFERENCES llm.credit_economy_cohorts(course_cohort_id, organization_id),
  UNIQUE (id, course_cohort_id),
  UNIQUE (organization_id, caller_service, order_reference)
);

CREATE TABLE llm.credit_lots (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  course_cohort_id UUID NOT NULL REFERENCES llm.credit_economy_cohorts(course_cohort_id),
  source_id UUID NOT NULL,
  parent_id UUID,
  student_id UUID,
  cap_id UUID,
  order_id UUID,
  acquisition VARCHAR(20) NOT NULL CHECK (acquisition IN ('FREE','DIRECT_PURCHASE','AUCTION','LEGACY_UNKNOWN')),
  fifo_at TIMESTAMPTZ NOT NULL,
  fifo_sequence BIGINT GENERATED ALWAYS AS IDENTITY UNIQUE,
  origin_funding_sequence BIGINT NOT NULL,
  origin_allocation_sequence BIGINT NOT NULL,
  FOREIGN KEY (source_id, course_cohort_id) REFERENCES llm.credit_funding_sources(id, course_cohort_id),
  FOREIGN KEY (cap_id, course_cohort_id) REFERENCES llm.credit_market_caps(id, course_cohort_id),
  FOREIGN KEY (order_id, course_cohort_id) REFERENCES llm.credit_market_orders(id, course_cohort_id),
  UNIQUE (id, course_cohort_id),
  FOREIGN KEY (parent_id, course_cohort_id) REFERENCES llm.credit_lots(id, course_cohort_id),
  CHECK (student_id IS NULL OR cap_id IS NULL),
  CHECK (acquisition NOT IN ('DIRECT_PURCHASE','AUCTION') OR (order_id IS NOT NULL AND student_id IS NOT NULL))
);
CREATE UNIQUE INDEX credit_legacy_student_lot ON llm.credit_lots(course_cohort_id, student_id)
  NULLS NOT DISTINCT WHERE acquisition = 'LEGACY_UNKNOWN';
CREATE UNIQUE INDEX credit_source_course_root ON llm.credit_lots(source_id)
  WHERE student_id IS NULL AND cap_id IS NULL AND order_id IS NULL;

CREATE FUNCTION llm.credit_lot_origin() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE parent RECORD; funding RECORD;
BEGIN
  IF NEW.parent_id IS NOT NULL THEN
    SELECT * INTO STRICT parent FROM llm.credit_lots WHERE id=NEW.parent_id AND course_cohort_id=NEW.course_cohort_id;
    NEW.fifo_at := parent.fifo_at;
    NEW.origin_funding_sequence := parent.origin_funding_sequence;
    NEW.origin_allocation_sequence := CASE WHEN parent.student_id IS NOT DISTINCT FROM NEW.student_id
      AND parent.cap_id IS NOT DISTINCT FROM NEW.cap_id THEN parent.origin_allocation_sequence ELSE NEW.fifo_sequence END;
  ELSE
    SELECT * INTO STRICT funding FROM llm.credit_funding_sources WHERE id=NEW.source_id AND course_cohort_id=NEW.course_cohort_id;
    NEW.fifo_at := funding.funded_at;
    NEW.origin_funding_sequence := funding.fifo_sequence;
    NEW.origin_allocation_sequence := NEW.fifo_sequence;
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER credit_lot_origin BEFORE INSERT ON llm.credit_lots
  FOR EACH ROW EXECUTE FUNCTION llm.credit_lot_origin();

CREATE TABLE llm.credit_postings (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  command_id UUID NOT NULL,
  course_cohort_id UUID NOT NULL,
  lot_id UUID NOT NULL,
  dimension VARCHAR(24) NOT NULL CHECK (dimension IN
    ('FUNDING','ALLOCATION','CONSUMPTION','RESERVATION','RETIREMENT','CONSUMPTION_COVERAGE','RESERVATION_COVERAGE')),
  delta_usd NUMERIC(24,8) NOT NULL,
  reference_type VARCHAR(100) NOT NULL,
  reference_id UUID NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
  sequence BIGINT GENERATED ALWAYS AS IDENTITY UNIQUE,
  FOREIGN KEY (lot_id, course_cohort_id) REFERENCES llm.credit_lots(id, course_cohort_id),
  FOREIGN KEY (command_id, course_cohort_id) REFERENCES llm.credit_commands(id, course_cohort_id),
  UNIQUE (id,course_cohort_id)
);
ALTER TABLE llm.credit_postings ADD COLUMN related_posting_id UUID,
  ADD CONSTRAINT credit_posting_related_tenant FOREIGN KEY(related_posting_id,course_cohort_id)
    REFERENCES llm.credit_postings(id,course_cohort_id);
CREATE INDEX credit_postings_position ON llm.credit_postings(lot_id, dimension);
CREATE INDEX credit_postings_related ON llm.credit_postings(related_posting_id,dimension);
CREATE FUNCTION llm.credit_posting_command_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM llm.credit_commands c WHERE c.id=NEW.command_id
      AND c.course_cohort_id=NEW.course_cohort_id AND c.recorded_transaction=txid_current()) THEN
    RAISE EXCEPTION 'cannot append to a completed credit command' USING ERRCODE='23514';
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER credit_posting_command BEFORE INSERT ON llm.credit_postings
  FOR EACH ROW EXECUTE FUNCTION llm.credit_posting_command_guard();
CREATE INDEX credit_lots_fifo ON llm.credit_lots(course_cohort_id, student_id, fifo_at, fifo_sequence);
CREATE INDEX credit_lots_source ON llm.credit_lots(source_id,course_cohort_id);
CREATE TRIGGER credit_postings_immutable BEFORE UPDATE OR DELETE ON llm.credit_postings
  FOR EACH ROW EXECUTE FUNCTION llm.prevent_mutation();
CREATE TRIGGER credit_commands_immutable BEFORE UPDATE OR DELETE ON llm.credit_commands
  FOR EACH ROW EXECUTE FUNCTION llm.prevent_mutation();
CREATE TRIGGER credit_lots_immutable BEFORE UPDATE OR DELETE ON llm.credit_lots
  FOR EACH ROW EXECUTE FUNCTION llm.prevent_mutation();

CREATE VIEW llm.credit_lot_positions AS
SELECT l.*, coalesce(sum(p.delta_usd) FILTER (WHERE p.dimension = 'FUNDING'),0) AS funding_usd,
  coalesce(sum(p.delta_usd) FILTER (WHERE p.dimension = 'ALLOCATION'),0) AS allocated_usd,
  coalesce(sum(p.delta_usd) FILTER (WHERE p.dimension = 'CONSUMPTION'),0) AS consumed_usd,
  coalesce(sum(p.delta_usd) FILTER (WHERE p.dimension = 'RESERVATION'),0) AS reserved_usd,
  coalesce(sum(p.delta_usd) FILTER (WHERE p.dimension = 'CONSUMPTION_COVERAGE'),0) AS consumption_coverage_usd,
  coalesce(sum(p.delta_usd) FILTER (WHERE p.dimension = 'RESERVATION_COVERAGE'),0) AS reservation_coverage_usd
FROM llm.credit_lots l LEFT JOIN llm.credit_postings p ON p.lot_id = l.id
GROUP BY l.id;
