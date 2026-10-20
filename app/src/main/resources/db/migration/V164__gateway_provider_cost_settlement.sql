-- Approved G03 individual-budget plan: prospective provider-cost settlement.
-- V162 belongs to RAG PR #245; V163 is integrated RAG DEFERRED_NO_AI. Historical SQL is unchanged.
ALTER TABLE llm.gateway_economic_operations
  ADD COLUMN settlement_mode VARCHAR(16) NOT NULL DEFAULT 'FIXED'
    CHECK (settlement_mode IN ('FIXED', 'PROVIDER_COST')),
  ALTER COLUMN tariff_version DROP NOT NULL,
  ALTER COLUMN amount_usd DROP NOT NULL;
ALTER TABLE llm.gateway_economic_operations
  ADD CONSTRAINT gateway_economic_terms_mode CHECK (
    (settlement_mode = 'FIXED' AND tariff_version IS NOT NULL AND amount_usd IS NOT NULL AND amount_usd > 0)
    OR (settlement_mode = 'PROVIDER_COST' AND tariff_version IS NULL AND amount_usd IS NULL));

CREATE TABLE llm.gateway_economic_requests (
  id UUID PRIMARY KEY,
  account_id UUID NOT NULL REFERENCES llm.gateway_economic_accounts(id),
  caller VARCHAR(64) NOT NULL,
  operation VARCHAR(64) NOT NULL,
  idempotency_key UUID NOT NULL,
  fingerprint CHAR(64) NOT NULL CHECK (fingerprint ~ '^[a-f0-9]{64}$'),
  domain VARCHAR(32) NOT NULL,
  attributed_user_id UUID,
  request_id VARCHAR(200) NOT NULL,
  traceparent VARCHAR(255) NOT NULL,
  claim_token UUID NOT NULL,
  initial_reserve_usd NUMERIC(24,8) NOT NULL CHECK (initial_reserve_usd >= 0),
  remaining_reserve_usd NUMERIC(24,8) NOT NULL CHECK (remaining_reserve_usd >= 0),
  minimum_available_usd NUMERIC(24,8) NOT NULL CHECK (minimum_available_usd >= 0),
  deadline TIMESTAMPTZ NOT NULL,
  closed_at TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
  UNIQUE (caller, operation, idempotency_key),
  CHECK (closed_at IS NULL OR remaining_reserve_usd = 0)
);
CREATE INDEX gateway_economic_requests_pending ON llm.gateway_economic_requests(deadline, id)
  WHERE closed_at IS NULL;
ALTER TABLE llm.gateway_economic_operations
  ADD COLUMN billing_request_id UUID REFERENCES llm.gateway_economic_requests(id),
  ADD CONSTRAINT gateway_economic_request_mode CHECK (
    (settlement_mode = 'FIXED' AND billing_request_id IS NULL)
    OR (settlement_mode = 'PROVIDER_COST' AND billing_request_id IS NOT NULL));
CREATE INDEX gateway_economic_operations_request ON llm.gateway_economic_operations(billing_request_id)
  WHERE billing_request_id IS NOT NULL;

CREATE TABLE llm.gateway_economic_attempt_balances (
  attempt_id UUID PRIMARY KEY REFERENCES llm.ai_call_log(id),
  request_id UUID NOT NULL REFERENCES llm.gateway_economic_requests(id),
  reserved_usd NUMERIC(24,8) NOT NULL CHECK (reserved_usd >= 0),
  held_usd NUMERIC(24,8) NOT NULL CHECK (held_usd >= 0 AND held_usd <= reserved_usd)
);
CREATE INDEX gateway_economic_attempt_balances_request ON llm.gateway_economic_attempt_balances(request_id);
CREATE TABLE llm.gateway_economic_entries (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  account_id UUID NOT NULL REFERENCES llm.gateway_economic_accounts(id),
  attempt_id UUID NOT NULL REFERENCES llm.gateway_economic_attempt_balances(attempt_id),
  evidence_reference VARCHAR(128) NOT NULL,
  delta_usd NUMERIC(24,8) NOT NULL,
  cost_quality VARCHAR(16) NOT NULL CHECK (cost_quality IN ('CALCULATED', 'ESTIMATED', 'PARTIAL')),
  created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
  UNIQUE (attempt_id, evidence_reference)
);
CREATE INDEX gateway_economic_entries_account ON llm.gateway_economic_entries(account_id);
CREATE TRIGGER gateway_economic_entries_append_only BEFORE UPDATE OR DELETE ON llm.gateway_economic_entries
  FOR EACH ROW EXECUTE FUNCTION llm.prevent_mutation();

CREATE TABLE llm.gateway_economic_initializations (
  account_id UUID PRIMARY KEY REFERENCES llm.gateway_economic_accounts(id),
  status VARCHAR(16) NOT NULL CHECK (status IN ('PENDING_POOL', 'READY')),
  initial_amount_usd NUMERIC(12,4) NOT NULL CHECK (initial_amount_usd >= 0),
  allocation_id UUID REFERENCES llm.student_ai_allocation(id),
  created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
  CHECK ((status = 'READY' AND allocation_id IS NOT NULL) OR (status = 'PENDING_POOL' AND allocation_id IS NULL))
);
ALTER TABLE llm.student_ai_allocation
  ADD COLUMN actor_service VARCHAR(64),
  ADD COLUMN request_caller VARCHAR(64),
  ADD COLUMN credit_delta_usd NUMERIC(12,4) CHECK (credit_delta_usd >= 0),
  ALTER COLUMN created_by DROP NOT NULL,
  DROP CONSTRAINT student_ai_allocation_source_check,
  ADD CONSTRAINT student_ai_allocation_source_check
    CHECK (source IN ('ADMIN_POOL', 'PROFESSOR_ASSIGNMENT', 'AUTO_INITIAL', 'ADMIN_TOP_UP', 'PROFESSOR_TOP_UP')),
  ADD CONSTRAINT student_ai_allocation_actor CHECK (
    (source = 'AUTO_INITIAL' AND created_by IS NULL AND actor_service = 'llm-service')
    OR (source <> 'AUTO_INITIAL' AND created_by IS NOT NULL AND actor_service IS NULL)),
  ADD CONSTRAINT student_ai_allocation_credit_metadata CHECK (
    source NOT IN ('ADMIN_TOP_UP', 'PROFESSOR_TOP_UP')
    OR (request_caller IS NOT NULL AND length(trim(request_caller)) > 0 AND credit_delta_usd IS NOT NULL AND credit_delta_usd > 0));
CREATE UNIQUE INDEX gateway_student_top_up_idempotency
  ON llm.student_ai_allocation(created_by, request_caller, idempotency_key)
  WHERE source IN ('ADMIN_TOP_UP', 'PROFESSOR_TOP_UP');

-- One projection over the canonical ledger, not a second balance authority.
CREATE VIEW llm.gateway_economic_account_usage AS
SELECT a.id AS account_id, a.kind, a.course_cohort_id, a.student_id, a.historical_debit_usd,
  coalesce(f.settled, 0) + coalesce(e.settled, 0) AS settled_usd,
  coalesce(f.held, 0) + coalesce(r.held, 0) + coalesce(p.held, 0) AS reserved_usd,
  a.historical_debit_usd + coalesce(f.settled, 0) + coalesce(e.settled, 0)
    + coalesce(f.held, 0) + coalesce(r.held, 0) + coalesce(p.held, 0) AS committed_usd
FROM llm.gateway_economic_accounts a
LEFT JOIN (
  SELECT account_id, sum(amount_usd) FILTER (WHERE state = 'CONFIRMED') AS settled,
    sum(amount_usd) FILTER (WHERE state IN ('HELD', 'EXPOSED')) AS held
  FROM llm.gateway_economic_operations WHERE settlement_mode = 'FIXED' GROUP BY account_id
) f ON f.account_id = a.id
LEFT JOIN (
  SELECT account_id, sum(delta_usd) AS settled FROM llm.gateway_economic_entries GROUP BY account_id
) e ON e.account_id = a.id
LEFT JOIN (
  SELECT account_id, sum(remaining_reserve_usd) AS held FROM llm.gateway_economic_requests GROUP BY account_id
) r ON r.account_id = a.id
LEFT JOIN (
  SELECT r.account_id, sum(p.held_usd) AS held FROM llm.gateway_economic_attempt_balances p
    JOIN llm.gateway_economic_requests r ON r.id = p.request_id GROUP BY r.account_id
) p ON p.account_id = a.id;

CREATE FUNCTION llm.gateway_economic_mode_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF ROW(NEW.settlement_mode, NEW.billing_request_id) IS DISTINCT FROM ROW(OLD.settlement_mode, OLD.billing_request_id) THEN
    RAISE EXCEPTION 'economic settlement mode and request are immutable';
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER gateway_economic_mode_guard BEFORE UPDATE ON llm.gateway_economic_operations
  FOR EACH ROW EXECUTE FUNCTION llm.gateway_economic_mode_guard();

CREATE FUNCTION llm.gateway_economic_request_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN RAISE EXCEPTION 'economic requests cannot be deleted'; END IF;
  IF ROW(NEW.id, NEW.account_id, NEW.caller, NEW.operation, NEW.idempotency_key, NEW.fingerprint,
      NEW.domain, NEW.attributed_user_id, NEW.request_id, NEW.traceparent, NEW.claim_token,
      NEW.initial_reserve_usd, NEW.minimum_available_usd, NEW.deadline, NEW.created_at)
    IS DISTINCT FROM ROW(OLD.id, OLD.account_id, OLD.caller, OLD.operation, OLD.idempotency_key, OLD.fingerprint,
      OLD.domain, OLD.attributed_user_id, OLD.request_id, OLD.traceparent, OLD.claim_token,
      OLD.initial_reserve_usd, OLD.minimum_available_usd, OLD.deadline, OLD.created_at) THEN
    RAISE EXCEPTION 'economic request identity and terms are immutable';
  END IF;
  IF OLD.closed_at IS NOT NULL THEN RAISE EXCEPTION 'economic request is closed'; END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER gateway_economic_request_guard BEFORE UPDATE OR DELETE ON llm.gateway_economic_requests
  FOR EACH ROW EXECUTE FUNCTION llm.gateway_economic_request_guard();

CREATE FUNCTION llm.gateway_economic_attempt_balance_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN RAISE EXCEPTION 'attempt balances cannot be deleted'; END IF;
  IF TG_OP = 'UPDATE' THEN
    IF ROW(NEW.attempt_id, NEW.request_id, NEW.reserved_usd)
      IS DISTINCT FROM ROW(OLD.attempt_id, OLD.request_id, OLD.reserved_usd) THEN
      RAISE EXCEPTION 'attempt balance identity is immutable';
    END IF;
  ELSIF NOT EXISTS (
    SELECT 1 FROM llm.ai_call_log l JOIN llm.gateway_economic_operations o ON o.id = l.economic_operation_id
    WHERE l.id = NEW.attempt_id AND o.settlement_mode = 'PROVIDER_COST' AND o.billing_request_id = NEW.request_id
      AND l.price_source IS NOT NULL AND NEW.held_usd = NEW.reserved_usd
  ) THEN
    RAISE EXCEPTION 'attempt balance must belong to its provider-cost request';
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER gateway_economic_attempt_balance_guard BEFORE INSERT OR UPDATE OR DELETE ON llm.gateway_economic_attempt_balances
  FOR EACH ROW EXECUTE FUNCTION llm.gateway_economic_attempt_balance_guard();

CREATE FUNCTION llm.gateway_economic_entry_owner_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM llm.gateway_economic_attempt_balances b
    JOIN llm.gateway_economic_requests r ON r.id = b.request_id
    WHERE b.attempt_id = NEW.attempt_id AND r.account_id = NEW.account_id
  ) THEN RAISE EXCEPTION 'economic entry must use the physical attempt payer'; END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER gateway_economic_entry_owner_guard BEFORE INSERT ON llm.gateway_economic_entries
  FOR EACH ROW EXECUTE FUNCTION llm.gateway_economic_entry_owner_guard();

-- Once provider-cost commitments exist, turning admission OFF cannot erase their
-- funding through an older administrative writer. Same authority and same course lock.
CREATE FUNCTION llm.gateway_economic_allocation_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE previous_amount NUMERIC; committed NUMERIC;
BEGIN
  PERFORM pg_advisory_xact_lock(hashtextextended(NEW.course_cohort_id::text, 0));
  SELECT u.committed_usd INTO committed FROM llm.gateway_economic_account_usage u
    WHERE u.kind = 'STUDENT' AND u.course_cohort_id = NEW.course_cohort_id AND u.student_id = NEW.student_id
      AND EXISTS (SELECT 1 FROM llm.gateway_economic_requests r WHERE r.account_id = u.account_id);
  IF committed IS NULL THEN RETURN NEW; END IF;
  SELECT allocated_usd INTO previous_amount FROM llm.student_ai_allocation
    WHERE course_cohort_id = NEW.course_cohort_id AND student_id = NEW.student_id ORDER BY created_at DESC, id DESC LIMIT 1;
  IF NEW.allocated_usd < coalesce(previous_amount, 0) AND NEW.allocated_usd < committed THEN
    RAISE EXCEPTION 'allocation reduction would erase financial commitments';
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER gateway_economic_allocation_guard BEFORE INSERT ON llm.student_ai_allocation
  FOR EACH ROW EXECUTE FUNCTION llm.gateway_economic_allocation_guard();

CREATE FUNCTION llm.gateway_economic_pool_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE previous_total NUMERIC; allocated NUMERIC; own_commitment NUMERIC; student_excess NUMERIC;
BEGIN
  PERFORM pg_advisory_xact_lock(hashtextextended(NEW.course_cohort_id::text, 0));
  IF NOT EXISTS (SELECT 1 FROM llm.gateway_economic_requests r JOIN llm.gateway_economic_accounts a ON a.id = r.account_id
      WHERE a.course_cohort_id = NEW.course_cohort_id) THEN RETURN NEW; END IF;
  SELECT total_usd INTO previous_total FROM llm.course_ai_budget WHERE course_cohort_id = NEW.course_cohort_id
    ORDER BY version DESC LIMIT 1;
  IF NEW.total_usd >= coalesce(previous_total, 0) THEN RETURN NEW; END IF;
  SELECT coalesce(sum(allocated_usd), 0) INTO allocated FROM (
    SELECT DISTINCT ON (student_id) allocated_usd FROM llm.student_ai_allocation
    WHERE course_cohort_id = NEW.course_cohort_id ORDER BY student_id, created_at DESC, id DESC) s;
  SELECT coalesce(sum(committed_usd), 0) INTO own_commitment FROM llm.gateway_economic_account_usage
    WHERE course_cohort_id = NEW.course_cohort_id AND kind = 'COURSE';
  SELECT coalesce(sum(greatest(u.committed_usd - coalesce(s.allocated_usd, 0), 0)), 0) INTO student_excess
    FROM llm.gateway_economic_account_usage u LEFT JOIN LATERAL (
      SELECT allocated_usd FROM llm.student_ai_allocation
      WHERE course_cohort_id = u.course_cohort_id AND student_id = u.student_id
      ORDER BY created_at DESC, id DESC LIMIT 1) s ON true
    WHERE u.course_cohort_id = NEW.course_cohort_id AND u.kind = 'STUDENT';
  IF NEW.total_usd < allocated + own_commitment + student_excess THEN
    RAISE EXCEPTION 'pool reduction would erase financial commitments';
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER gateway_economic_pool_guard BEFORE INSERT ON llm.course_ai_budget
  FOR EACH ROW EXECUTE FUNCTION llm.gateway_economic_pool_guard();
