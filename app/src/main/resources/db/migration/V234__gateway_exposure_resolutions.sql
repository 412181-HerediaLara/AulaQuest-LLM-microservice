-- V234: resolución administrativa de operaciones PROVIDER_COST que quedaron EXPOSED sin usage.
-- (Aplica después de V225; V226–V233 están tomadas por las ramas feature/modos-por-funcion-*.)
--
-- Un despacho facturable que termina por timeout (u otro fallo posterior a la autorización) sin
-- conteos del proveedor deja la operación EXPOSED y su reserva retenida sin cierre posible: el
-- worker de recuperación nunca resuelve dinero EXPOSED y la liquidación exige ambos conteos.
--
-- Esta tabla registra, de forma inmutable y una sola vez por operación, la decisión explícita de un
-- administrador de liberar esa retención como pérdida/riesgo asumido por la institución. No es una
-- confirmación de costo cero del proveedor ni crea consumo para el alumno: la incertidumbre original
-- (ai_call_log, eventos, balances) se conserva intacta.

CREATE TABLE llm.gateway_economic_exposure_resolutions (
  id UUID PRIMARY KEY,
  operation_id UUID NOT NULL UNIQUE REFERENCES llm.gateway_economic_operations(id),
  account_id UUID NOT NULL REFERENCES llm.gateway_economic_accounts(id),
  request_id UUID NOT NULL REFERENCES llm.gateway_economic_requests(id),
  decision VARCHAR(32) NOT NULL CHECK (decision IN ('INSTITUTIONAL_LOSS')),
  released_usd NUMERIC(24,8) NOT NULL CHECK (released_usd >= 0),
  expected_generation BIGINT NOT NULL CHECK (expected_generation >= 1),
  actor_user_id UUID NOT NULL,
  reason VARCHAR(500) NOT NULL CHECK (length(trim(reason)) > 0),
  evidence_reference VARCHAR(200) NOT NULL CHECK (length(trim(evidence_reference)) > 0),
  idempotency_key UUID NOT NULL UNIQUE,
  fingerprint VARCHAR(64) NOT NULL CHECK (fingerprint ~ '^[0-9a-f]{64}$'),
  correlation_request_id VARCHAR(100),
  traceparent VARCHAR(100),
  created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX gateway_exposure_resolutions_account ON llm.gateway_economic_exposure_resolutions(account_id, created_at);

CREATE TRIGGER gateway_exposure_resolution_immutable BEFORE UPDATE OR DELETE
  ON llm.gateway_economic_exposure_resolutions
  FOR EACH ROW EXECUTE FUNCTION llm.prevent_mutation();

-- Una resolución solo puede registrarse sobre una operación PROVIDER_COST de su misma cuenta y request.
CREATE FUNCTION llm.gateway_exposure_resolution_owner_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM llm.gateway_economic_operations o
    WHERE o.id = NEW.operation_id AND o.account_id = NEW.account_id
      AND o.settlement_mode = 'PROVIDER_COST' AND o.billing_request_id = NEW.request_id
  ) THEN
    RAISE EXCEPTION 'exposure resolution must target its provider-cost operation';
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER gateway_exposure_resolution_owner_guard BEFORE INSERT
  ON llm.gateway_economic_exposure_resolutions
  FOR EACH ROW EXECUTE FUNCTION llm.gateway_exposure_resolution_owner_guard();

-- Defensa en profundidad: una evidencia tardía de un intento cuya operación ya fue resuelta como
-- pérdida institucional nunca genera un débito posterior al alumno. Solo bloquea débitos
-- (delta_usd > 0): una reversión o corrección futura sigue siendo posible. La carrera con la
-- evidencia se resuelve en código (lock del balance antes de liquidar); esto es el respaldo.
CREATE FUNCTION llm.gateway_entry_after_resolution_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.delta_usd > 0 AND EXISTS (
    SELECT 1 FROM llm.ai_call_log l
    JOIN llm.gateway_economic_exposure_resolutions r ON r.operation_id = l.economic_operation_id
    WHERE l.id = NEW.attempt_id
  ) THEN
    RAISE EXCEPTION 'economic entry after an exposure resolution';
  END IF;
  RETURN NEW;
END;
$$;
-- WHEN evita invocar la función en el camino caliente salvo para débitos.
CREATE TRIGGER gateway_entry_after_resolution_guard BEFORE INSERT ON llm.gateway_economic_entries
  FOR EACH ROW WHEN (NEW.delta_usd > 0) EXECUTE FUNCTION llm.gateway_entry_after_resolution_guard();
