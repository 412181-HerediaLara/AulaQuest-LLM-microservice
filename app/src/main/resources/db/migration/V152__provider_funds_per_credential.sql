-- Decisión del 16/10 (tarea 10131): con varias keys del mismo proveedor ("Groq A" y "Groq B"),
-- los fondos se declaran por key. Las cargas por proveedor que ya existen quedan con credential_id
-- nulo y siguen valiendo para el saldo por proveedor.
ALTER TABLE llm.ai_provider_funds
  ADD COLUMN credential_id UUID REFERENCES llm.provider_credentials(id);

CREATE INDEX ai_provider_funds_credential_latest_idx
  ON llm.ai_provider_funds (credential_id, created_at DESC) WHERE credential_id IS NOT NULL;

CREATE INDEX ai_call_log_credential_idx
  ON llm.ai_call_log (credential_id) WHERE credential_id IS NOT NULL;
