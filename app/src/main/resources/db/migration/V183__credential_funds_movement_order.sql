-- Saldo aproximado por key (2026-10-24): orden de inserción de los movimientos e índices.
-- V182 ya está publicada en la rama, así que este ajuste va en una migración nueva para no
-- cambiar su checksum.

-- Desempata los movimientos sin depender del reloj de la aplicación ni del UUID.
ALTER TABLE llm.ai_provider_funds
  ADD COLUMN seq BIGSERIAL NOT NULL;

-- Backfill determinista de las filas que ya existían: conserva el orden histórico por created_at.
WITH ordered AS (
  SELECT id, row_number() OVER (ORDER BY created_at, id) AS position
  FROM llm.ai_provider_funds
)
UPDATE llm.ai_provider_funds f
SET seq = ordered.position
FROM ordered
WHERE f.id = ordered.id;

-- El índice de V182 no sirve para leer por (credential_id, created_at): ya existe el de V152.
DROP INDEX IF EXISTS llm.ai_provider_funds_credential_movement_idx;

-- El compuesto de V182 reemplaza al índice de una sola columna de V152.
DROP INDEX IF EXISTS llm.ai_call_log_credential_idx;
