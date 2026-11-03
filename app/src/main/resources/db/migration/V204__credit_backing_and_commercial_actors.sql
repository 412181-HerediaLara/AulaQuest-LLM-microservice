-- Own internal contracts only. No external service identity or commercial protocol is provisioned.
ALTER TABLE llm.student_ai_allocation
  DROP CONSTRAINT student_ai_allocation_source_check,
  DROP CONSTRAINT student_ai_allocation_actor,
  ADD CONSTRAINT student_ai_allocation_source_check CHECK
    (source IN ('ADMIN_POOL','PROFESSOR_ASSIGNMENT','AUTO_INITIAL','ADMIN_TOP_UP','PROFESSOR_TOP_UP','MARKET_PURCHASE')) NOT VALID,
  ADD CONSTRAINT student_ai_allocation_actor CHECK (
    (source='AUTO_INITIAL' AND created_by IS NULL AND actor_service='llm-service')
    OR (source='MARKET_PURCHASE' AND created_by IS NULL AND actor_service IS NOT NULL AND btrim(actor_service)<>'')
    OR (source NOT IN ('AUTO_INITIAL','MARKET_PURCHASE') AND created_by IS NOT NULL AND actor_service IS NULL)) NOT VALID;
-- NOT VALID skips the full scan under ACCESS EXCLUSIVE: both predicates only widen V165, so every
-- existing row already satisfies them. V206 builds the purchase index and V207 validates both
-- constraints with a lock that does not block reads or writes.

ALTER TABLE llm.credit_funding_sources ADD COLUMN restriction_reason VARCHAR(40)
  CHECK (restriction_reason IN ('BACKING_INVALID','CREDENTIAL_CHANGED','ECONOMIC_REVIEW'));
CREATE INDEX credit_funding_credential ON llm.credit_funding_sources(credential_id,course_cohort_id)
  WHERE kind='TEACHER' AND approval='APPROVED';

CREATE FUNCTION llm.credit_credential_review() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE affected RECORD; command UUID;
BEGIN
  IF ROW(NEW.provider_key,NEW.public_configuration,NEW.secret_version,NEW.rotated_at,NEW.state,NEW.owner_user_id,NEW.credit_backing_policy_id)
    IS NOT DISTINCT FROM
    ROW(OLD.provider_key,OLD.public_configuration,OLD.secret_version,OLD.rotated_at,OLD.state,OLD.owner_user_id,OLD.credit_backing_policy_id)
    THEN RETURN NEW; END IF;
  -- The credential row is locked first by its existing owner command. No Vault call occurs here.
  FOR affected IN SELECT DISTINCT s.course_cohort_id,s.organization_id FROM llm.credit_funding_sources s
    WHERE s.credential_id=NEW.id AND s.approval='APPROVED' AND s.backing='ACTIVE' ORDER BY s.course_cohort_id
  LOOP
    PERFORM pg_advisory_xact_lock(hashtextextended(affected.course_cohort_id::text,0));
    command := gen_random_uuid();
    INSERT INTO llm.credit_commands(id,course_cohort_id,organization_id,operation,caller_service,idempotency_key,
      fingerprint,request_id,traceparent,result)
      VALUES(command,affected.course_cohort_id,affected.organization_id,'funding.credential.review','llm-service',command,
        command::text,command::text,'00-'||replace(command::text,'-','')||'-0000000000000001-01',
        jsonb_build_object('credential',NEW.id,'reason','CREDENTIAL_CHANGED'));
    UPDATE llm.credit_funding_sources SET backing='REVIEW_REQUIRED',restriction_reason='CREDENTIAL_CHANGED',version=version+1
      WHERE credential_id=NEW.id AND course_cohort_id=affected.course_cohort_id AND approval='APPROVED' AND backing='ACTIVE';
  END LOOP;
  RETURN NEW;
END;
$$;
CREATE TRIGGER credit_credential_review AFTER UPDATE ON llm.provider_credentials
  FOR EACH ROW EXECUTE FUNCTION llm.credit_credential_review();
