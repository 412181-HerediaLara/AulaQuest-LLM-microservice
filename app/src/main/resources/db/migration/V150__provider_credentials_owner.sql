-- HU 10110 ("Mis keys"): dueño de las keys con alcance USER. Las keys GLOBAL (admin) y COURSE
-- (las que ya existen por curso) no cambian. La ruta del Vault de una key USER es
-- tpi/g03/llm-providers/users/{owner}/{id}; secret_ref ya guarda la ruta completa.
ALTER TABLE llm.provider_credentials
  ADD COLUMN owner_user_id UUID;

ALTER TABLE llm.provider_credentials
  DROP CONSTRAINT provider_credentials_scope_chk;

ALTER TABLE llm.provider_credentials
  ADD CONSTRAINT provider_credentials_scope_chk CHECK (
    (scope = 'GLOBAL' AND course_cohort_id IS NULL AND owner_user_id IS NULL)
    OR (scope = 'COURSE' AND course_cohort_id IS NOT NULL AND owner_user_id IS NULL)
    OR (scope = 'USER' AND owner_user_id IS NOT NULL AND course_cohort_id IS NULL));

CREATE INDEX provider_credentials_owner_idx
  ON llm.provider_credentials (owner_user_id) WHERE scope = 'USER';
