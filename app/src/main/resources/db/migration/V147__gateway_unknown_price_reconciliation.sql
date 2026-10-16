-- Solo reconciliación física interna: no modifica cargos, tarifas ni presupuesto operativo.
ALTER TABLE llm.ai_call_log ADD COLUMN price_resolution_reference VARCHAR(128)
  CHECK (price_resolution_reference IS NULL OR length(trim(price_resolution_reference)) > 0);
ALTER TABLE llm.ai_call_log ADD CONSTRAINT gateway_physical_price_resolution
  CHECK (price_resolution_reference IS NULL OR (price_source IS NOT NULL AND price_effective_from <= occurred_at));

ALTER TABLE llm.ai_call_log ADD CONSTRAINT gateway_physical_price_effective
  CHECK (price_source IS NULL OR price_effective_from <= occurred_at);

CREATE OR REPLACE FUNCTION llm.gateway_physical_identity_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF OLD.attempt_state = 'LEGACY' THEN
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
  END IF;
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'economic physical attempts cannot be deleted';
  END IF;
  IF ROW(NEW.id, NEW.economic_operation_id, NEW.gateway_operation_id, NEW.attempt_sequence,
      NEW.function_key, NEW.provider, NEW.model, NEW.deployment_id, NEW.domain, NEW.course_cohort_id,
      NEW.user_id, NEW.occurred_at, NEW.request_id, NEW.traceparent)
    IS DISTINCT FROM ROW(OLD.id, OLD.economic_operation_id, OLD.gateway_operation_id, OLD.attempt_sequence,
      OLD.function_key, OLD.provider, OLD.model, OLD.deployment_id, OLD.domain, OLD.course_cohort_id,
      OLD.user_id, OLD.occurred_at, OLD.request_id, OLD.traceparent) THEN
    RAISE EXCEPTION 'economic physical identity is immutable';
  END IF;
  IF ROW(NEW.price_input_per_1k, NEW.price_output_per_1k, NEW.price_source, NEW.price_effective_from,
      NEW.price_resolution_reference) IS DISTINCT FROM
    ROW(OLD.price_input_per_1k, OLD.price_output_per_1k, OLD.price_source, OLD.price_effective_from,
      OLD.price_resolution_reference) THEN
    IF NOT (OLD.price_source IS NULL AND NEW.price_source IS NOT NULL
      AND OLD.price_resolution_reference IS NULL AND NEW.price_resolution_reference IS NOT NULL
      AND NEW.price_effective_from <= OLD.occurred_at) THEN
      RAISE EXCEPTION 'known physical price is immutable; unknown price requires historical evidence';
    END IF;
  END IF;
  IF NEW.attempt_state = 'LEGACY' THEN
    RAISE EXCEPTION 'economic attempt cannot become legacy';
  END IF;
  RETURN NEW;
END;
$$;
