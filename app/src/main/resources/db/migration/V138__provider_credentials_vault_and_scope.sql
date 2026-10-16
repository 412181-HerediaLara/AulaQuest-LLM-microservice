-- ADR-027: las API keys de proveedores viven en el Vault de la plataforma y cada credencial tiene
-- alcance global o de un curso. Las filas existentes quedan GLOBAL y LOCAL (cifradas con
-- LLM_CREDENTIALS_MASTER_KEY) hasta que llm-service las migra al Vault al arrancar.

CREATE TYPE llm.provider_secret_source AS ENUM ('LOCAL', 'VAULT');
CREATE TYPE llm.provider_credential_scope AS ENUM ('GLOBAL', 'COURSE');

ALTER TABLE llm.provider_credentials
  ADD COLUMN scope llm.provider_credential_scope NOT NULL DEFAULT 'GLOBAL',
  ADD COLUMN course_cohort_id UUID,
  ADD COLUMN secret_source llm.provider_secret_source NOT NULL DEFAULT 'LOCAL',
  ADD COLUMN secret_ref VARCHAR(255),
  ADD COLUMN secret_version INTEGER,
  ADD COLUMN rotated_at TIMESTAMPTZ,
  ADD COLUMN updated_at TIMESTAMPTZ,
  ADD COLUMN updated_by_user_id UUID,
  ALTER COLUMN encrypted_secrets DROP NOT NULL,
  ALTER COLUMN secret_nonce DROP NOT NULL;

ALTER TABLE llm.provider_credentials
  ADD CONSTRAINT provider_credentials_scope_chk CHECK (
    (scope = 'GLOBAL' AND course_cohort_id IS NULL)
    OR (scope = 'COURSE' AND course_cohort_id IS NOT NULL)),
  ADD CONSTRAINT provider_credentials_secret_source_chk CHECK (
    (secret_source = 'LOCAL' AND encrypted_secrets IS NOT NULL AND secret_nonce IS NOT NULL
      AND secret_ref IS NULL AND secret_version IS NULL)
    OR (secret_source = 'VAULT' AND secret_ref IS NOT NULL AND secret_version IS NOT NULL
      AND encrypted_secrets IS NULL AND secret_nonce IS NULL));

-- El nombre y la URL repetidos los controla la API (409), no la base: en el servidor ya conviven dos
-- credenciales de Groq con la misma URL y los datos existentes pueden repetir nombres.
CREATE INDEX provider_credentials_course_idx
  ON llm.provider_credentials (course_cohort_id) WHERE scope = 'COURSE';
CREATE INDEX provider_credentials_local_secret_idx
  ON llm.provider_credentials (id) WHERE secret_source = 'LOCAL';

-- Quién paga cada llamada: la credencial y su alcance (ADR-027 §10). Nulas en el histórico.
ALTER TABLE llm.ai_call_log
  ADD COLUMN credential_id UUID,
  ADD COLUMN credential_scope llm.provider_credential_scope;
