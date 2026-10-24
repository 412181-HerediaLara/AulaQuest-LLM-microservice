-- Saldo aproximado por key (2026-10-23): el saldo de una key se lleva como un saldo que se
-- descuenta. Una corrección (SET) fija el saldo de la key en ese momento y el consumo se cuenta
-- desde ahí; una recarga (TOP_UP) le suma un monto. Las filas que ya existen eran el total
-- vigente, así que quedan como corrección.
ALTER TABLE llm.ai_provider_funds
  ADD COLUMN movement VARCHAR(8) NOT NULL DEFAULT 'SET';

-- Orden de inserción del movimiento: desempata los que comparten created_at sin depender del UUID.
ALTER TABLE llm.ai_provider_funds
  ADD COLUMN seq BIGSERIAL NOT NULL;

ALTER TABLE llm.ai_provider_funds
  ADD CONSTRAINT ai_provider_funds_movement_check CHECK (movement IN ('SET', 'TOP_UP'));

-- Una recarga es siempre de una key: el saldo por proveedor no se lleva más.
ALTER TABLE llm.ai_provider_funds
  ADD CONSTRAINT ai_provider_funds_top_up_needs_key CHECK (movement = 'SET' OR credential_id IS NOT NULL);

-- El consumo de una key desde su última corrección. Reemplaza el índice de una sola columna de
-- V152: este sirve también para acotar por rango de fecha.
DROP INDEX IF EXISTS llm.ai_call_log_credential_idx;
CREATE INDEX ai_call_log_credential_time_idx
  ON llm.ai_call_log (credential_id, occurred_at) WHERE credential_id IS NOT NULL;
