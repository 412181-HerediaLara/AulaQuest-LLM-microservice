ALTER TABLE llm.credit_market_orders DROP CONSTRAINT credit_market_orders_state_check;
ALTER TABLE llm.credit_market_orders ADD CONSTRAINT credit_market_orders_state_check
  CHECK (state IN ('RESERVED','DELIVERED','REJECTED','CANCELLED','RECONCILIATION_REQUIRED','CLOSED_UNDELIVERED'));

CREATE TABLE llm.credit_market_order_dispositions (
  order_id UUID PRIMARY KEY,
  course_cohort_id UUID NOT NULL,
  command_id UUID NOT NULL UNIQUE,
  kind VARCHAR(32) NOT NULL CHECK (kind IN ('CLOSED_UNDELIVERED','WITHDRAWN_AFTER_DELIVERY')),
  hold_id VARCHAR(120) NOT NULL,
  cause VARCHAR(200) NOT NULL,
  decided_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
  FOREIGN KEY (order_id,course_cohort_id) REFERENCES llm.credit_market_orders(id,course_cohort_id),
  FOREIGN KEY (command_id,course_cohort_id) REFERENCES llm.credit_commands(id,course_cohort_id)
);

CREATE TRIGGER credit_market_disposition_immutable BEFORE UPDATE OR DELETE ON llm.credit_market_order_dispositions
  FOR EACH ROW EXECUTE FUNCTION llm.prevent_mutation();

ALTER TABLE llm.student_ai_allocation DROP CONSTRAINT student_ai_allocation_source_check,
  DROP CONSTRAINT student_ai_allocation_actor,
  ADD CONSTRAINT student_ai_allocation_source_check CHECK (source IN
    ('ADMIN_POOL','PROFESSOR_ASSIGNMENT','AUTO_INITIAL','ADMIN_TOP_UP','PROFESSOR_TOP_UP','MARKET_PURCHASE','MARKET_WITHDRAWAL')),
  ADD CONSTRAINT student_ai_allocation_actor CHECK (
    (source='AUTO_INITIAL' AND created_by IS NULL AND actor_service='llm-service')
    OR (source IN ('MARKET_PURCHASE','MARKET_WITHDRAWAL') AND created_by IS NULL AND actor_service IS NOT NULL
        AND btrim(actor_service)<>'')
    OR (source NOT IN ('AUTO_INITIAL','MARKET_PURCHASE','MARKET_WITHDRAWAL') AND created_by IS NOT NULL AND actor_service IS NULL));

CREATE FUNCTION llm.credit_market_disposed_lot_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.dimension='ALLOCATION' AND NEW.delta_usd>0 AND EXISTS (
    SELECT 1 FROM llm.credit_lots l JOIN llm.credit_market_order_dispositions d ON d.order_id=l.order_id
    WHERE l.id=NEW.lot_id AND l.course_cohort_id=NEW.course_cohort_id
  ) THEN
    RAISE EXCEPTION 'disposed order rights cannot be restored' USING ERRCODE='23514';
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER credit_market_disposed_lot BEFORE INSERT ON llm.credit_postings
  FOR EACH ROW EXECUTE FUNCTION llm.credit_market_disposed_lot_guard();

ALTER TABLE llm.credit_funding_sources ADD COLUMN restricted_at TIMESTAMPTZ;
CREATE FUNCTION llm.credit_source_restriction_time() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.backing='ACTIVE' THEN
    NEW.restricted_at := NULL;
  ELSIF OLD.backing='ACTIVE' AND NEW.backing IN ('REVIEW_REQUIRED','FROZEN') THEN
    NEW.restricted_at := clock_timestamp();
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER credit_source_restriction_time BEFORE UPDATE OF backing ON llm.credit_funding_sources
  FOR EACH ROW EXECUTE FUNCTION llm.credit_source_restriction_time();
