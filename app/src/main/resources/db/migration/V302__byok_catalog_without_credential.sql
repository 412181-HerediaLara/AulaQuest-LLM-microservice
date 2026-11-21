-- Proveedor BYOK sin credencial: lo crea el ADMIN (course_cohort_id nulo) o un PROFESOR (su curso).
CREATE TABLE llm.byok_provider (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  organization_id UUID NOT NULL,
  course_cohort_id UUID,
  provider VARCHAR(32) NOT NULL,
  label VARCHAR(80) NOT NULL,
  base_url VARCHAR(500) NOT NULL,
  known_id VARCHAR(32),
  created_by UUID NOT NULL,
  created_at TIMESTAMPTZ NOT NULL,
  removed_at TIMESTAMPTZ,
  CONSTRAINT byok_provider_id_chk CHECK (provider ~ '^[a-z0-9-]{1,32}$'),
  CONSTRAINT byok_provider_url_chk CHECK (base_url ~ '^https://'));

-- Un proveedor vigente por alcance (organización o curso); la baja es lógica.
CREATE UNIQUE INDEX byok_provider_scope_uq ON llm.byok_provider
  (organization_id, coalesce(course_cohort_id, '00000000-0000-0000-0000-000000000000'::uuid), provider)
  WHERE removed_at IS NULL;

ALTER TABLE llm.model_deployments ADD COLUMN byok_provider_id UUID REFERENCES llm.byok_provider(id) ON DELETE RESTRICT;
ALTER TABLE llm.model_deployments ADD COLUMN byok_course_cohort_id UUID;
ALTER TABLE llm.model_deployments ADD CONSTRAINT model_deployments_byok_catalog_chk CHECK (
  byok_provider_id IS NULL OR (credential_id IS NULL AND organization_id IS NOT NULL
    AND provider_key = 'openai-compatible'));
ALTER TABLE llm.model_deployments ADD CONSTRAINT model_deployments_byok_course_chk CHECK (
  byok_course_cohort_id IS NULL OR byok_provider_id IS NOT NULL);
CREATE INDEX model_deployments_byok_catalog_idx ON llm.model_deployments (organization_id, byok_provider_id)
  WHERE byok_provider_id IS NOT NULL;

ALTER TABLE llm.student_key_settings ADD COLUMN teachers_can_add BOOLEAN NOT NULL DEFAULT false;
