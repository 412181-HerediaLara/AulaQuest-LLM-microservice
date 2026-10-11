-- V88__ai_provider_funds.sql
-- Fondos declarados por el administrador para cada proveedor de modelos (HU B, Fase 1 de consumo y
-- costo de IA). Append-only: cada carga agrega una fila y el monto vigente de un proveedor es la
-- mas reciente. amount_usd es el total aportado vigente, no un incremento. Agrega tambien un
-- indice para leer el consumo por proveedor desde llm.ai_call_log.

CREATE TABLE llm.ai_provider_funds (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  provider_key VARCHAR(64) NOT NULL,
  amount_usd NUMERIC(12,4) NOT NULL CHECK (amount_usd >= 0),
  reason VARCHAR(500) NOT NULL,
  created_by UUID NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX ai_provider_funds_latest_idx
  ON llm.ai_provider_funds (provider_key, created_at DESC);

CREATE INDEX ai_call_log_provider_time_idx
  ON llm.ai_call_log (provider, occurred_at);
