-- Authorized additive B8 increment. NULL deliberately preserves legacy pools;
-- it never authorizes new direct-purchase reservations.
ALTER TABLE llm.credit_market_caps ADD COLUMN package_credits BIGINT
  CHECK (package_credits > 0 AND package_credits <= 9999999999990 AND package_credits % 10 = 0);

-- A definition can be installed once. Neither capacity changes nor closure
-- may move the commercial identity or reinterpret its package.
CREATE FUNCTION llm.credit_market_package_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP='DELETE' THEN
    IF OLD.package_credits IS NOT NULL THEN
      RAISE EXCEPTION 'Immutable market package' USING ERRCODE='23514';
    END IF;
    RETURN OLD;
  END IF;
  IF OLD.package_credits IS NOT NULL AND
    ROW(NEW.package_credits,NEW.id,NEW.organization_id,NEW.course_cohort_id,NEW.offer_reference,NEW.kind)
      IS DISTINCT FROM
    ROW(OLD.package_credits,OLD.id,OLD.organization_id,OLD.course_cohort_id,OLD.offer_reference,OLD.kind)
  THEN
    RAISE EXCEPTION 'Immutable market package' USING ERRCODE='23514';
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER credit_market_package_immutable BEFORE UPDATE OR DELETE ON llm.credit_market_caps
  FOR EACH ROW EXECUTE FUNCTION llm.credit_market_package_immutable();
