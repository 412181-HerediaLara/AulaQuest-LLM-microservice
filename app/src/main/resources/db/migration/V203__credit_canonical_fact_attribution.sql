-- Canonical financial facts only. Physical costs are not another financial authority.
CREATE VIEW llm.credit_canonical_facts AS
SELECT a.course_cohort_id,a.kind,a.student_id,'OPENING'::text reference_type,a.id reference_id,
  a.historical_debit_usd consumption_usd,0::numeric reservation_usd,a.cutoff occurred_at,
  a.evidence_reference::text request_id,NULL::text traceparent,NULL::uuid parent_reference
FROM llm.gateway_economic_accounts a
UNION ALL
SELECT a.course_cohort_id,a.kind,a.student_id,'FIXED',o.id,
  CASE WHEN o.state='CONFIRMED' THEN o.amount_usd ELSE 0 END,
  CASE WHEN o.state IN ('HELD','EXPOSED') THEN o.amount_usd ELSE 0 END,
  o.created_at,o.request_id,o.traceparent,NULL::uuid
FROM llm.gateway_economic_operations o JOIN llm.gateway_economic_accounts a ON a.id=o.account_id
WHERE o.settlement_mode='FIXED'
UNION ALL
SELECT a.course_cohort_id,a.kind,a.student_id,'REQUEST',r.id,0,r.remaining_reserve_usd,
  r.created_at,r.request_id,r.traceparent,NULL::uuid
FROM llm.gateway_economic_requests r JOIN llm.gateway_economic_accounts a ON a.id=r.account_id
UNION ALL
SELECT a.course_cohort_id,a.kind,a.student_id,'ATTEMPT',b.attempt_id,
  coalesce(e.consumption,0),b.held_usd,l.occurred_at,r.request_id,r.traceparent,b.request_id
FROM llm.gateway_economic_attempt_balances b JOIN llm.gateway_economic_requests r ON r.id=b.request_id
JOIN llm.gateway_economic_accounts a ON a.id=r.account_id JOIN llm.ai_call_log l ON l.id=b.attempt_id
LEFT JOIN (SELECT attempt_id,sum(delta_usd) consumption FROM llm.gateway_economic_entries GROUP BY attempt_id) e
  ON e.attempt_id=b.attempt_id;

ALTER TABLE llm.credit_economy_cohorts ADD COLUMN attribution_ready BOOLEAN NOT NULL DEFAULT false;
CREATE INDEX credit_postings_reference ON llm.credit_postings(course_cohort_id,reference_type,reference_id,dimension,lot_id);
CREATE INDEX credit_postings_command ON llm.credit_postings(command_id,dimension,reference_type,reference_id);

CREATE VIEW llm.credit_source_positions AS
WITH totals AS (
  SELECT source_id,sum(funding_usd) funding,
    coalesce(sum(allocated_usd) FILTER(WHERE student_id IS NOT NULL OR cap_id IS NOT NULL),0) assigned,
    coalesce(sum(consumed_usd+consumption_coverage_usd) FILTER(WHERE student_id IS NULL AND cap_id IS NULL),0) course_consumed,
    coalesce(sum(reserved_usd+reservation_coverage_usd) FILTER(WHERE student_id IS NULL AND cap_id IS NULL),0) course_reserved
  FROM llm.credit_lot_positions GROUP BY source_id
), excess AS (
  SELECT source_id,sum(greatest(consumed+reserved-allocated,0)) student_excess,
    sum(greatest(consumed-allocated,0)) consumption_excess FROM
    (SELECT source_id,student_id,sum(allocated_usd) allocated,sum(consumed_usd+consumption_coverage_usd) consumed,
      sum(reserved_usd+reservation_coverage_usd) reserved FROM llm.credit_lot_positions
     WHERE student_id IS NOT NULL GROUP BY source_id,student_id) accounts GROUP BY source_id
)
SELECT s.id source_id,s.course_cohort_id,s.organization_id,s.kind,s.approval,s.backing,
  coalesce(t.funding,0) funding_usd,coalesce(t.assigned,0) assigned_usd,
  coalesce(t.course_consumed,0) course_consumed_usd,coalesce(t.course_reserved,0) course_reserved_usd,
  coalesce(e.student_excess,0) student_excess_usd,
  coalesce(e.consumption_excess,0) consumption_excess_usd,
  coalesce(t.funding,0)-coalesce(t.assigned,0)-coalesce(t.course_consumed,0)
    -coalesce(e.consumption_excess,0) signed_consumable_usd,
  coalesce(t.funding,0)-coalesce(t.assigned,0)-coalesce(t.course_consumed,0)
    -coalesce(t.course_reserved,0)-coalesce(e.student_excess,0) signed_free_usd
FROM llm.credit_funding_sources s LEFT JOIN totals t ON t.source_id=s.id LEFT JOIN excess e ON e.source_id=s.id;

CREATE FUNCTION llm.credit_facts_match(p_course UUID) RETURNS boolean LANGUAGE sql AS $$
  WITH actual AS (
    SELECT p.reference_type,p.reference_id,CASE WHEN l.student_id IS NULL THEN 'COURSE' ELSE 'STUDENT' END kind,
      coalesce(l.student_id,p_course) subject,
      coalesce(sum(p.delta_usd) FILTER(WHERE p.dimension='CONSUMPTION'),0) consumed,
      coalesce(sum(p.delta_usd) FILTER(WHERE p.dimension='RESERVATION'),0) reserved
    FROM llm.credit_postings p JOIN llm.credit_lots l ON l.id=p.lot_id WHERE p.course_cohort_id=p_course
      AND p.reference_type IN ('OPENING','FIXED','REQUEST','ATTEMPT') AND p.dimension IN ('CONSUMPTION','RESERVATION')
    GROUP BY p.reference_type,p.reference_id,l.student_id
  ), expected AS (SELECT f.*,coalesce(student_id,p_course) subject FROM llm.credit_canonical_facts f WHERE course_cohort_id=p_course)
  SELECT NOT EXISTS(SELECT 1 FROM actual a FULL JOIN expected e USING(reference_type,reference_id,kind,subject)
    WHERE coalesce(a.consumed,0)<>coalesce(e.consumption_usd,0) OR coalesce(a.reserved,0)<>coalesce(e.reservation_usd,0));
$$;

CREATE FUNCTION llm.credit_ready_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF OLD.attribution_ready AND NOT NEW.attribution_ready THEN
    RAISE EXCEPTION 'credit attribution cannot revert to consolidated tracking' USING ERRCODE='23514';
  END IF;
  IF NEW.attribution_ready AND NOT OLD.attribution_ready AND NOT llm.credit_facts_match(NEW.course_cohort_id) THEN
    RAISE EXCEPTION 'credit attribution opening does not reconcile canonical facts' USING ERRCODE='23514';
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER credit_ready BEFORE UPDATE OF attribution_ready ON llm.credit_economy_cohorts
  FOR EACH ROW EXECUTE FUNCTION llm.credit_ready_guard();

CREATE OR REPLACE FUNCTION llm.credit_command_projections_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NOT EXISTS(SELECT 1 FROM llm.credit_economy_cohorts WHERE course_cohort_id=NEW.course_cohort_id AND mode='MANAGED')
    AND NOT EXISTS(SELECT 1 FROM llm.credit_funding_sources WHERE course_cohort_id=NEW.course_cohort_id
      AND approval='APPROVED' AND kind<>'LEGACY_UNKNOWN') THEN RETURN NEW; END IF;
  IF NOT llm.credit_positions_match(NEW.course_cohort_id) OR
    (EXISTS(SELECT 1 FROM llm.credit_economy_cohorts WHERE course_cohort_id=NEW.course_cohort_id AND attribution_ready)
      AND NOT llm.credit_facts_match(NEW.course_cohort_id)) THEN
    RAISE EXCEPTION 'credit journal does not match canonical financial facts' USING ERRCODE='23514';
  END IF;
  IF EXISTS(SELECT 1 FROM llm.credit_postings WHERE command_id=NEW.id
    AND dimension IN ('CONSUMPTION_COVERAGE','RESERVATION_COVERAGE')
    GROUP BY dimension,reference_type,reference_id HAVING sum(delta_usd)<>0) THEN
    RAISE EXCEPTION 'credit coverage must conserve financial capacity' USING ERRCODE='23514';
  END IF;
  IF EXISTS(SELECT 1 FROM llm.credit_funding_sources s
    LEFT JOIN LATERAL (SELECT coalesce(sum(p.delta_usd) FILTER(WHERE p.dimension='FUNDING'),0) funding,
        coalesce(sum(p.delta_usd) FILTER(WHERE p.dimension='RETIREMENT'),0) retirement
      FROM llm.credit_lots l JOIN llm.credit_postings p ON p.lot_id=l.id WHERE l.source_id=s.id) position ON true
    WHERE s.course_cohort_id=NEW.course_cohort_id AND s.kind<>'LEGACY_UNKNOWN' AND s.approval='APPROVED'
      AND (position.funding<0 OR position.retirement<0 OR position.funding+position.retirement<>s.requested_usd)) THEN
    RAISE EXCEPTION 'credit funding source does not reconcile' USING ERRCODE='23514';
  END IF;
  RETURN NEW;
END;
$$;

-- Local, transient transaction hints. Commit validation below remains mandatory.
CREATE FUNCTION llm.credit_queue_financial_fact(p_course UUID,p_table TEXT,p_data JSONB) RETURNS void LANGUAGE plpgsql AS $$
DECLARE kind TEXT; reference UUID; queued JSONB;
BEGIN
  kind := CASE p_table WHEN 'gateway_economic_accounts' THEN 'OPENING'
    WHEN 'gateway_economic_operations' THEN 'FIXED' WHEN 'gateway_economic_requests' THEN 'REQUEST'
    WHEN 'gateway_economic_attempt_balances' THEN 'ATTEMPT' WHEN 'gateway_economic_entries' THEN 'ATTEMPT' ELSE NULL END;
  IF kind IS NULL OR (p_table='gateway_economic_operations' AND p_data->>'settlement_mode'<>'FIXED') THEN RETURN; END IF;
  reference := CASE WHEN kind='ATTEMPT' THEN (p_data->>'attempt_id')::uuid ELSE (p_data->>'id')::uuid END;
  queued := coalesce(nullif(current_setting('llm.credit_changed',true),''),'[]')::jsonb;
  PERFORM set_config('llm.credit_changed',(queued||jsonb_build_array(jsonb_build_object(
    'course',p_course,'kind',kind,'reference',reference)))::text,true);
END;
$$;

CREATE FUNCTION llm.credit_financial_course(p_table TEXT,p_data JSONB) RETURNS uuid LANGUAGE plpgsql AS $$
DECLARE course UUID;
BEGIN
  course := (p_data->>'course_cohort_id')::uuid;
  IF course IS NULL AND p_data->>'account_id' IS NOT NULL THEN
    SELECT course_cohort_id INTO course FROM llm.gateway_economic_accounts WHERE id=(p_data->>'account_id')::uuid;
  END IF;
  IF course IS NULL AND p_table='gateway_economic_attempt_balances' THEN
    SELECT a.course_cohort_id INTO course FROM llm.gateway_economic_requests r
      JOIN llm.gateway_economic_accounts a ON a.id=r.account_id WHERE r.id=(p_data->>'request_id')::uuid;
  END IF;
  RETURN course;
END;
$$;

CREATE OR REPLACE FUNCTION llm.credit_track_ledger_write() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE data JSONB; course UUID; reference UUID;
BEGIN
  data := to_jsonb(NEW);
  course := llm.credit_financial_course(TG_TABLE_NAME,data);
  reference := coalesce((data->>'id')::uuid,(data->>'attempt_id')::uuid);
  IF course IS NULL THEN RETURN NEW; END IF;
  IF current_setting('llm.credit_writer',true)='LEDGER_V1'
      AND EXISTS(SELECT 1 FROM llm.credit_economy_cohorts WHERE course_cohort_id=course AND mode='MANAGED') THEN
    PERFORM llm.credit_queue_financial_fact(course,TG_TABLE_NAME,data);
  ELSE
    PERFORM llm.credit_track_snapshot(course,TG_TABLE_NAME,reference,data->>'request_id',data->>'traceparent');
  END IF;
  RETURN NEW;
END;
$$;

CREATE FUNCTION llm.credit_canonical_commit_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE course UUID;
BEGIN
  course := llm.credit_financial_course(TG_TABLE_NAME,to_jsonb(NEW));
  IF EXISTS(SELECT 1 FROM llm.credit_economy_cohorts WHERE course_cohort_id=course AND mode='MANAGED')
      AND (NOT llm.credit_positions_match(course) OR
        (EXISTS(SELECT 1 FROM llm.credit_economy_cohorts WHERE course_cohort_id=course AND attribution_ready)
          AND NOT llm.credit_facts_match(course))) THEN
    RAISE EXCEPTION 'financial mutation omitted credit provenance' USING ERRCODE='23514';
  END IF;
  RETURN NEW;
END;
$$;
CREATE CONSTRAINT TRIGGER credit_commit_budget AFTER INSERT ON llm.course_ai_budget
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION llm.credit_canonical_commit_guard();
CREATE CONSTRAINT TRIGGER credit_commit_allocation AFTER INSERT ON llm.student_ai_allocation
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION llm.credit_canonical_commit_guard();
CREATE CONSTRAINT TRIGGER credit_commit_account AFTER INSERT ON llm.gateway_economic_accounts
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION llm.credit_canonical_commit_guard();
CREATE CONSTRAINT TRIGGER credit_commit_operation AFTER INSERT OR UPDATE ON llm.gateway_economic_operations
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION llm.credit_canonical_commit_guard();
CREATE CONSTRAINT TRIGGER credit_commit_request AFTER INSERT OR UPDATE ON llm.gateway_economic_requests
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION llm.credit_canonical_commit_guard();
CREATE CONSTRAINT TRIGGER credit_commit_attempt AFTER INSERT OR UPDATE ON llm.gateway_economic_attempt_balances
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION llm.credit_canonical_commit_guard();
CREATE CONSTRAINT TRIGGER credit_commit_entry AFTER INSERT ON llm.gateway_economic_entries
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION llm.credit_canonical_commit_guard();
