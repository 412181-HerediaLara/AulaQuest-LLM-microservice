-- Huella del pedido que creó una corrida institucional: permite detectar una Idempotency-Key
-- reutilizada con otro contenido. Es opcional; las corridas anteriores quedan sin huella.
ALTER TABLE llm.calibration_runs ADD COLUMN request_hash VARCHAR(64);
