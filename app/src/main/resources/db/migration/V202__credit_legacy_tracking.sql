-- Approved additive checkpoint and transactional tracking. No cohort is enrolled here.
CREATE FUNCTION llm.credit_positions_match(p_course UUID) RETURNS BOOLEAN LANGUAGE sql AS $$
  WITH latest AS (
    SELECT DISTINCT ON(student_id) student_id,allocated_usd FROM llm.student_ai_allocation
    WHERE course_cohort_id=p_course ORDER BY student_id,created_at DESC,id DESC
  ), students AS (
    SELECT student_id FROM latest UNION SELECT student_id FROM llm.gateway_economic_account_usage
    WHERE course_cohort_id=p_course AND kind='STUDENT'
  ), expected AS (
    SELECT 'STUDENT' kind,s.student_id subject,coalesce(l.allocated_usd,0) allocation,
      coalesce(u.historical_debit_usd+u.settled_usd,0) consumption,coalesce(u.reserved_usd,0) reservation
    FROM students s LEFT JOIN latest l USING(student_id)
    LEFT JOIN llm.gateway_economic_account_usage u ON u.course_cohort_id=p_course AND u.student_id=s.student_id
    UNION ALL
    SELECT 'COURSE',p_course,0,coalesce(sum(historical_debit_usd+settled_usd),0),coalesce(sum(reserved_usd),0)
    FROM llm.gateway_economic_account_usage WHERE course_cohort_id=p_course AND kind='COURSE'
  ), actual AS (
    SELECT CASE WHEN student_id IS NULL THEN 'COURSE' ELSE 'STUDENT' END kind,
      coalesce(student_id,p_course) subject,sum(allocated_usd) allocation,
      sum(consumed_usd) consumption,sum(reserved_usd) reservation
    FROM llm.credit_lot_positions WHERE course_cohort_id=p_course AND cap_id IS NULL
    GROUP BY student_id
  ) SELECT
    (SELECT coalesce(sum(funding_usd),0) FROM llm.credit_lot_positions WHERE course_cohort_id=p_course)
      = coalesce((SELECT total_usd FROM llm.course_ai_budget WHERE course_cohort_id=p_course ORDER BY version DESC LIMIT 1),0)
    AND NOT EXISTS (SELECT 1 FROM expected e FULL JOIN actual a USING(kind,subject)
      WHERE coalesce(e.allocation,0)<>coalesce(a.allocation,0)
        OR coalesce(e.consumption,0)<>coalesce(a.consumption,0)
        OR coalesce(e.reservation,0)<>coalesce(a.reservation,0));
$$;

CREATE FUNCTION llm.credit_command_projections_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM llm.credit_funding_sources WHERE course_cohort_id=NEW.course_cohort_id
      AND approval='APPROVED' AND kind<>'LEGACY_UNKNOWN') THEN RETURN NEW; END IF;
  IF NOT llm.credit_positions_match(NEW.course_cohort_id) THEN
    RAISE EXCEPTION 'credit journal does not match canonical ledger' USING ERRCODE='23514';
  END IF;
  IF EXISTS (SELECT 1 FROM llm.credit_funding_sources s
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
CREATE CONSTRAINT TRIGGER credit_command_projections AFTER INSERT ON llm.credit_commands
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION llm.credit_command_projections_guard();

CREATE FUNCTION llm.credit_track_snapshot(p_course UUID, p_kind TEXT, p_reference UUID,
  p_request TEXT, p_trace TEXT) RETURNS void LANGUAGE plpgsql AS $$
DECLARE owner_id UUID; source_id UUID; command_id UUID; checkpoint_time TIMESTAMPTZ;
  total NUMERIC; target RECORD; position RECORD; selected_lot UUID; dimension_name TEXT;
  target_amount NUMERIC; previous_amount NUMERIC; inserted UUID;
BEGIN
  SELECT organization_id, created_at INTO owner_id, checkpoint_time
    FROM llm.credit_economy_cohorts WHERE course_cohort_id = p_course;
  IF NOT FOUND THEN RETURN; END IF;
  PERFORM pg_advisory_xact_lock(hashtextextended(p_course::text,0));
  IF EXISTS (SELECT 1 FROM llm.credit_economy_cohorts WHERE course_cohort_id=p_course AND mode='MANAGED')
    OR EXISTS (SELECT 1 FROM llm.credit_funding_sources
    WHERE course_cohort_id=p_course AND kind <> 'LEGACY_UNKNOWN' AND approval='APPROVED') THEN
    -- A source-aware command must post its provenance before updating the canonical projection.
    IF NOT llm.credit_positions_match(p_course) THEN
      RAISE EXCEPTION 'source-aware economic writer required' USING ERRCODE='23514';
    END IF;
    RETURN;
  END IF;
  SELECT id INTO STRICT source_id FROM llm.credit_funding_sources
    WHERE course_cohort_id=p_course AND kind='LEGACY_UNKNOWN';
  SELECT coalesce((SELECT total_usd FROM llm.course_ai_budget WHERE course_cohort_id=p_course
    ORDER BY version DESC LIMIT 1),0) INTO total;
  FOR target IN
    SELECT NULL::uuid student_id, total funding, 0::numeric allocation,
      coalesce((SELECT historical_debit_usd+settled_usd FROM llm.gateway_economic_account_usage
        WHERE course_cohort_id=p_course AND kind='COURSE'),0) consumption,
      coalesce((SELECT reserved_usd FROM llm.gateway_economic_account_usage
        WHERE course_cohort_id=p_course AND kind='COURSE'),0) reservation
    UNION ALL
    SELECT ids.student_id, 0::numeric, coalesce(a.allocated_usd,0),
      coalesce(u.historical_debit_usd+u.settled_usd,0),coalesce(u.reserved_usd,0)
    FROM (SELECT student_id FROM llm.student_ai_allocation WHERE course_cohort_id=p_course
      UNION SELECT student_id FROM llm.gateway_economic_accounts WHERE course_cohort_id=p_course AND kind='STUDENT') ids
    LEFT JOIN LATERAL (SELECT allocated_usd FROM llm.student_ai_allocation
      WHERE course_cohort_id=p_course AND student_id=ids.student_id ORDER BY created_at DESC,id DESC LIMIT 1) a ON true
    LEFT JOIN llm.gateway_economic_account_usage u ON u.course_cohort_id=p_course AND u.student_id=ids.student_id
  LOOP
    INSERT INTO llm.credit_lots(course_cohort_id,source_id,student_id,acquisition,fifo_at)
      VALUES(p_course,source_id,target.student_id,'LEGACY_UNKNOWN',checkpoint_time) ON CONFLICT DO NOTHING;
    SELECT id INTO STRICT selected_lot FROM llm.credit_lots WHERE course_cohort_id=p_course
      AND student_id IS NOT DISTINCT FROM target.student_id AND acquisition='LEGACY_UNKNOWN';
    FOR dimension_name,target_amount IN SELECT 'FUNDING',target.funding UNION ALL SELECT 'ALLOCATION',target.allocation
      UNION ALL SELECT 'CONSUMPTION',target.consumption UNION ALL SELECT 'RESERVATION',target.reservation
    LOOP
      SELECT coalesce(sum(delta_usd),0) INTO previous_amount FROM llm.credit_postings
        WHERE credit_postings.lot_id=selected_lot AND dimension=dimension_name;
      IF previous_amount = target_amount THEN CONTINUE; END IF;
      -- A single operation can legitimately revisit the same position after an adjustment.
      -- Replays are no-ops above; transition identity must not conflate distinct adjustments.
      command_id := gen_random_uuid();
      inserted := NULL;
      INSERT INTO llm.credit_commands(id,course_cohort_id,organization_id,operation,caller_service,
        idempotency_key,fingerprint,request_id,traceparent,actor_user_id,result)
      VALUES(command_id,p_course,owner_id,'tracking.'||p_kind,'llm-service',command_id,command_id::text,
        coalesce(p_request,nullif(current_setting('llm.credit_request',true),''),command_id::text),
        coalesce(p_trace,nullif(current_setting('llm.credit_trace',true),''),'00-'||replace(command_id::text,'-','')||'-0000000000000001-01'),
        nullif(current_setting('llm.credit_actor',true),'')::uuid,
        jsonb_build_object('reference',p_reference,'dimension',dimension_name,'from_usd',previous_amount::text,
          'to_usd',target_amount::text,'actor_kind','INTERNAL_TRACKER'))
      ON CONFLICT DO NOTHING RETURNING id INTO inserted;
      IF inserted IS NULL THEN
        RAISE EXCEPTION 'tracking transition replay without matching position' USING ERRCODE='23514';
      END IF;
      INSERT INTO llm.credit_postings(command_id,course_cohort_id,lot_id,dimension,delta_usd,reference_type,reference_id)
        VALUES(command_id,p_course,selected_lot,dimension_name,target_amount-previous_amount,p_kind,p_reference);
    END LOOP;
  END LOOP;
END;
$$;

CREATE FUNCTION llm.credit_import_cohort(p_course UUID,p_organization UUID,p_evidence TEXT,
  p_request TEXT,p_trace TEXT) RETURNS void LANGUAGE plpgsql AS $$
DECLARE existing RECORD; snapshot_total NUMERIC; opening JSONB;
BEGIN
  IF p_evidence IS NULL OR length(trim(p_evidence))=0 OR p_request IS NULL OR p_trace IS NULL THEN
    RAISE EXCEPTION 'checkpoint requires evidence and correlation' USING ERRCODE='23514';
  END IF;
  PERFORM pg_advisory_xact_lock(hashtextextended(p_course::text,0));
  IF NOT EXISTS (SELECT 1 FROM llm.course_organizations WHERE course_id=p_course AND organization_id=p_organization) THEN
    RAISE EXCEPTION 'unverified course organization' USING ERRCODE='23514';
  END IF;
  SELECT * INTO existing FROM llm.credit_economy_cohorts WHERE course_cohort_id=p_course;
  IF FOUND THEN
    IF existing.organization_id <> p_organization OR existing.checkpoint_reference <> p_evidence THEN
      RAISE EXCEPTION 'checkpoint identity conflict' USING ERRCODE='23514';
    END IF;
    RETURN;
  END IF;
  SELECT coalesce((SELECT total_usd FROM llm.course_ai_budget WHERE course_cohort_id=p_course
    ORDER BY version DESC LIMIT 1),0) INTO snapshot_total;
  SELECT jsonb_build_object(
    'budget', (SELECT to_jsonb(b) FROM llm.course_ai_budget b WHERE b.course_cohort_id=p_course ORDER BY version DESC LIMIT 1),
    'allocations', coalesce((SELECT jsonb_agg(to_jsonb(a) ORDER BY a.student_id) FROM
      (SELECT DISTINCT ON(student_id) * FROM llm.student_ai_allocation WHERE course_cohort_id=p_course
       ORDER BY student_id,created_at DESC,id DESC) a),'[]'::jsonb),
    'ledger_accounts', coalesce((SELECT jsonb_agg(to_jsonb(u) ORDER BY u.account_id)
      FROM llm.gateway_economic_account_usage u WHERE u.course_cohort_id=p_course),'[]'::jsonb)
    ) INTO opening;
  INSERT INTO llm.credit_economy_cohorts(course_cohort_id,organization_id,checkpoint_reference,opening_snapshot,opening_fingerprint)
    VALUES(p_course,p_organization,p_evidence,opening,md5(opening::text));
  INSERT INTO llm.credit_funding_sources(course_cohort_id,organization_id,kind,requested_usd,approval,backing,evidence_reference)
    VALUES(p_course,p_organization,'LEGACY_UNKNOWN',snapshot_total,'APPROVED','ACTIVE',p_evidence);
  PERFORM llm.credit_track_snapshot(p_course,'CHECKPOINT',p_course,p_request,p_trace);
END;
$$;

CREATE FUNCTION llm.credit_track_ledger_write() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE data JSONB; course UUID; account UUID; request UUID; reference UUID;
BEGIN
  data := to_jsonb(NEW);
  reference := coalesce((data->>'id')::uuid,(data->>'attempt_id')::uuid);
  course := (data->>'course_cohort_id')::uuid;
  account := (data->>'account_id')::uuid;
  IF course IS NULL AND account IS NOT NULL THEN
    SELECT course_cohort_id INTO course FROM llm.gateway_economic_accounts WHERE id=account;
  END IF;
  IF course IS NULL AND TG_TABLE_NAME='gateway_economic_attempt_balances' THEN
    request := (data->>'request_id')::uuid;
    SELECT a.course_cohort_id INTO course FROM llm.gateway_economic_requests r
      JOIN llm.gateway_economic_accounts a ON a.id=r.account_id WHERE r.id=request;
  END IF;
  IF course IS NOT NULL THEN
    PERFORM llm.credit_track_snapshot(course,TG_TABLE_NAME,reference,data->>'request_id',data->>'traceparent');
  END IF;
  RETURN NEW;
END;
$$;

CREATE TRIGGER credit_track_budget AFTER INSERT ON llm.course_ai_budget
  FOR EACH ROW EXECUTE FUNCTION llm.credit_track_ledger_write();
CREATE TRIGGER credit_track_allocation AFTER INSERT ON llm.student_ai_allocation
  FOR EACH ROW EXECUTE FUNCTION llm.credit_track_ledger_write();
CREATE TRIGGER credit_track_account AFTER INSERT ON llm.gateway_economic_accounts
  FOR EACH ROW EXECUTE FUNCTION llm.credit_track_ledger_write();
CREATE TRIGGER credit_track_operation AFTER INSERT OR UPDATE ON llm.gateway_economic_operations
  FOR EACH ROW EXECUTE FUNCTION llm.credit_track_ledger_write();
CREATE TRIGGER credit_track_request AFTER INSERT OR UPDATE ON llm.gateway_economic_requests
  FOR EACH ROW EXECUTE FUNCTION llm.credit_track_ledger_write();
CREATE TRIGGER credit_track_attempt_balance AFTER INSERT OR UPDATE ON llm.gateway_economic_attempt_balances
  FOR EACH ROW EXECUTE FUNCTION llm.credit_track_ledger_write();
CREATE TRIGGER credit_track_entry AFTER INSERT ON llm.gateway_economic_entries
  FOR EACH ROW EXECUTE FUNCTION llm.credit_track_ledger_write();
