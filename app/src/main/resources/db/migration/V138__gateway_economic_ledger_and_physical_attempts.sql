-- Infraestructura económica interna. No crea tarifas, pagadores ni presupuesto operativo.
-- V138 libre en develop y PRs #174/#177/#182 al 2026-10-15; revalidar antes de integrar.
CREATE TABLE llm.gateway_economic_accounts (
  id UUID PRIMARY KEY,
  kind VARCHAR(16) NOT NULL CHECK (kind IN ('STUDENT','COURSE')),
  course_cohort_id UUID NOT NULL,
  student_id UUID,
  cutoff TIMESTAMPTZ NOT NULL,
  historical_debit_usd NUMERIC(12,4) NOT NULL CHECK (historical_debit_usd >= 0),
  evidence_reference VARCHAR(128) NOT NULL CHECK (length(trim(evidence_reference)) > 0),
  created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
  CHECK ((kind = 'STUDENT' AND student_id IS NOT NULL) OR (kind = 'COURSE' AND student_id IS NULL))
);
CREATE UNIQUE INDEX gateway_economic_accounts_identity
  ON llm.gateway_economic_accounts (kind, course_cohort_id, student_id) NULLS NOT DISTINCT;

CREATE TABLE llm.gateway_economic_operations (
  id UUID PRIMARY KEY,
  account_id UUID NOT NULL REFERENCES llm.gateway_economic_accounts(id),
  caller VARCHAR(64) NOT NULL,
  operation VARCHAR(64) NOT NULL,
  idempotency_key UUID NOT NULL,
  fingerprint CHAR(64) NOT NULL CHECK (fingerprint ~ '^[a-f0-9]{64}$'),
  function_key VARCHAR(32) NOT NULL,
  tariff_version VARCHAR(128) NOT NULL,
  amount_usd NUMERIC(12,4) NOT NULL CHECK (amount_usd > 0),
  domain VARCHAR(32) NOT NULL,
  attributed_user_id UUID,
  request_id VARCHAR(128) NOT NULL,
  traceparent VARCHAR(255) NOT NULL,
  state VARCHAR(16) NOT NULL CHECK (state IN ('HELD','EXPOSED','CONFIRMED','RELEASED')),
  claim_token UUID NOT NULL,
  generation BIGINT NOT NULL CHECK (generation > 0),
  lease_expires_at TIMESTAMPTZ NOT NULL,
  winning_attempt_id UUID,
  resolution_reference VARCHAR(128),
  created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
  UNIQUE (caller, operation, idempotency_key),
  CHECK ((state IN ('HELD','EXPOSED') AND resolution_reference IS NULL)
    OR (state IN ('CONFIRMED','RELEASED') AND resolution_reference IS NOT NULL)),
  CHECK (winning_attempt_id IS NULL OR state = 'CONFIRMED')
);
CREATE INDEX gateway_economic_operations_account ON llm.gateway_economic_operations(account_id, state);
CREATE INDEX gateway_economic_operations_pending ON llm.gateway_economic_operations(lease_expires_at, id)
  WHERE state IN ('HELD','EXPOSED');

-- ai_call_log sigue siendo el único hecho de consumo físico. NULL expresa desconocido.
ALTER TABLE llm.ai_call_log ALTER COLUMN input_tokens DROP NOT NULL;
ALTER TABLE llm.ai_call_log ALTER COLUMN output_tokens DROP NOT NULL;
ALTER TABLE llm.ai_call_log ALTER COLUMN cost_usd DROP NOT NULL;
ALTER TABLE llm.ai_call_log ALTER COLUMN cost_usd TYPE NUMERIC(24,8);
ALTER TABLE llm.ai_call_log
  ADD COLUMN economic_operation_id UUID REFERENCES llm.gateway_economic_operations(id),
  ADD COLUMN gateway_operation_id UUID,
  ADD COLUMN dispatch_deadline TIMESTAMPTZ,
  ADD COLUMN attempt_sequence INTEGER,
  ADD COLUMN deployment_id UUID,
  ADD COLUMN attempt_state VARCHAR(16) NOT NULL DEFAULT 'LEGACY'
    CHECK (attempt_state IN ('LEGACY','AUTHORIZED','OBSERVED','UNKNOWN')),
  ADD COLUMN usage_quality VARCHAR(16) NOT NULL DEFAULT 'LEGACY'
    CHECK (usage_quality IN ('LEGACY','REPORTED','ESTIMATED','UNKNOWN')),
  ADD COLUMN cost_quality VARCHAR(16) NOT NULL DEFAULT 'LEGACY'
    CHECK (cost_quality IN ('LEGACY','CALCULATED','ESTIMATED','UNKNOWN')),
  ADD COLUMN price_input_per_1k NUMERIC(12,6) CHECK (price_input_per_1k >= 0),
  ADD COLUMN price_output_per_1k NUMERIC(12,6) CHECK (price_output_per_1k >= 0),
  ADD COLUMN price_source VARCHAR(128),
  ADD COLUMN price_effective_from TIMESTAMPTZ,
  ADD COLUMN observed_at TIMESTAMPTZ,
  ADD CONSTRAINT gateway_physical_identity CHECK (
    (attempt_state = 'LEGACY' AND economic_operation_id IS NULL AND gateway_operation_id IS NULL AND attempt_sequence IS NULL
      AND usage_quality = 'LEGACY' AND cost_quality = 'LEGACY') OR
    (attempt_state <> 'LEGACY' AND gateway_operation_id IS NOT NULL AND dispatch_deadline IS NOT NULL
      AND attempt_sequence IS NOT NULL AND attempt_sequence > 0
      AND (economic_operation_id IS NULL OR economic_operation_id = gateway_operation_id)
      AND usage_quality <> 'LEGACY' AND cost_quality <> 'LEGACY')),
  ADD CONSTRAINT gateway_physical_usage CHECK (usage_quality = 'LEGACY'
    OR (usage_quality = 'UNKNOWN' AND input_tokens IS NULL AND output_tokens IS NULL)
    OR (usage_quality IN ('REPORTED','ESTIMATED') AND (input_tokens IS NOT NULL OR output_tokens IS NOT NULL))),
  ADD CONSTRAINT gateway_physical_cost CHECK (cost_quality = 'LEGACY'
    OR (cost_quality = 'UNKNOWN' AND cost_usd IS NULL)
    OR (cost_quality IN ('CALCULATED','ESTIMATED') AND cost_usd IS NOT NULL)),
  ADD CONSTRAINT gateway_physical_price CHECK (
    (price_input_per_1k IS NULL AND price_output_per_1k IS NULL AND price_source IS NULL AND price_effective_from IS NULL)
    OR (price_input_per_1k IS NOT NULL AND price_output_per_1k IS NOT NULL
      AND price_source IS NOT NULL AND price_effective_from IS NOT NULL));
CREATE UNIQUE INDEX gateway_physical_sequence ON llm.ai_call_log(gateway_operation_id, attempt_sequence)
  WHERE gateway_operation_id IS NOT NULL;
CREATE UNIQUE INDEX gateway_physical_in_flight ON llm.ai_call_log(gateway_operation_id)
  WHERE attempt_state = 'AUTHORIZED';
ALTER TABLE llm.ai_call_log ADD CONSTRAINT gateway_physical_logical_identity UNIQUE (id, economic_operation_id);
ALTER TABLE llm.gateway_economic_operations ADD CONSTRAINT gateway_economic_winning_attempt
  FOREIGN KEY (winning_attempt_id, id) REFERENCES llm.ai_call_log(id, economic_operation_id);

-- Auditoría de transiciones, no otra tabla de consumo o liquidación física.
CREATE TABLE llm.gateway_economic_events (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  operation_id UUID REFERENCES llm.gateway_economic_operations(id),
  attempt_id UUID REFERENCES llm.ai_call_log(id),
  event_type VARCHAR(32) NOT NULL,
  generation BIGINT NOT NULL,
  reference VARCHAR(128) NOT NULL,
  occurred_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
  CHECK (operation_id IS NOT NULL OR attempt_id IS NOT NULL)
);
CREATE INDEX gateway_economic_events_operation ON llm.gateway_economic_events(operation_id, occurred_at);
CREATE TRIGGER gateway_economic_accounts_immutable BEFORE UPDATE OR DELETE ON llm.gateway_economic_accounts
  FOR EACH ROW EXECUTE FUNCTION llm.prevent_mutation();
CREATE TRIGGER gateway_economic_events_immutable BEFORE UPDATE OR DELETE ON llm.gateway_economic_events
  FOR EACH ROW EXECUTE FUNCTION llm.prevent_mutation();


-- El importe y la identidad no se reescriben al cambiar de estado o reclamar un lease.
CREATE FUNCTION llm.gateway_economic_operation_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'economic operations cannot be deleted';
  END IF;
  IF ROW(NEW.id, NEW.account_id, NEW.caller, NEW.operation, NEW.idempotency_key, NEW.fingerprint,
      NEW.function_key, NEW.tariff_version, NEW.amount_usd, NEW.domain, NEW.attributed_user_id,
      NEW.request_id, NEW.traceparent, NEW.created_at)
    IS DISTINCT FROM ROW(OLD.id, OLD.account_id, OLD.caller, OLD.operation, OLD.idempotency_key, OLD.fingerprint,
      OLD.function_key, OLD.tariff_version, OLD.amount_usd, OLD.domain, OLD.attributed_user_id,
      OLD.request_id, OLD.traceparent, OLD.created_at) THEN
    RAISE EXCEPTION 'economic operation identity and terms are immutable';
  END IF;
  IF OLD.state IN ('CONFIRMED','RELEASED') THEN
    RAISE EXCEPTION 'economic operation is terminal';
  END IF;
  IF NOT ((OLD.state = 'HELD' AND NEW.state IN ('HELD','EXPOSED','RELEASED'))
    OR (OLD.state = 'EXPOSED' AND NEW.state IN ('EXPOSED','CONFIRMED','RELEASED'))) THEN
    RAISE EXCEPTION 'invalid economic transition';
  END IF;
  IF ROW(NEW.claim_token, NEW.generation) IS DISTINCT FROM ROW(OLD.claim_token, OLD.generation)
    AND NOT (OLD.state = 'HELD' AND NEW.state = 'HELD' AND OLD.lease_expires_at <= clock_timestamp()
      AND NEW.claim_token <> OLD.claim_token AND NEW.generation = OLD.generation + 1) THEN
    RAISE EXCEPTION 'invalid economic fencing transition';
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER gateway_economic_operation_guard BEFORE UPDATE OR DELETE ON llm.gateway_economic_operations
  FOR EACH ROW EXECUTE FUNCTION llm.gateway_economic_operation_guard();

-- Una observación tardía actualiza evidencia, nunca destino, correlación o precio aplicado.
CREATE FUNCTION llm.gateway_physical_identity_guard() RETURNS trigger LANGUAGE plpgsql AS $$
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
      NEW.user_id, NEW.occurred_at, NEW.request_id, NEW.traceparent, NEW.price_input_per_1k,
      NEW.price_output_per_1k, NEW.price_source, NEW.price_effective_from)
    IS DISTINCT FROM ROW(OLD.id, OLD.economic_operation_id, OLD.gateway_operation_id, OLD.attempt_sequence,
      OLD.function_key, OLD.provider, OLD.model, OLD.deployment_id, OLD.domain, OLD.course_cohort_id,
      OLD.user_id, OLD.occurred_at, OLD.request_id, OLD.traceparent, OLD.price_input_per_1k,
      OLD.price_output_per_1k, OLD.price_source, OLD.price_effective_from) THEN
    RAISE EXCEPTION 'economic physical identity and price are immutable';
  END IF;
  IF NEW.attempt_state = 'LEGACY' THEN
    RAISE EXCEPTION 'economic attempt cannot become legacy';
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER gateway_physical_identity_guard BEFORE UPDATE OR DELETE ON llm.ai_call_log
  FOR EACH ROW EXECUTE FUNCTION llm.gateway_physical_identity_guard();
