-- PR 2 del aislamiento por organización: modelos, topes y fondos.
-- Excepción a tpi-adopt-organizations (registrada en el PR y avisada a
-- Identidad y Usuarios): hay datos de TUP que conservar, así que las filas
-- existentes sin curso pasan a la organización del placeholder. Nunca hay un
-- UUID escrito acá. Todo corre en la transacción de Flyway.

DO $$
BEGIN
  IF '${existing_data_organization_id}' !~ '^[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}$' THEN
    RAISE EXCEPTION 'EXISTING_DATA_ORGANIZATION_ID no es un UUID: definilo antes de desplegar';
  END IF;
  IF EXISTS (SELECT 1 FROM llm.provider_credentials WHERE scope = 'GLOBAL' AND organization_id IS NULL) THEN
    RAISE EXCEPTION 'Hay keys GLOBAL sin organización: falta el UPDATE del paso 6 del PR 1';
  END IF;
END $$;

-- Keys de curso: la organización del curso; un curso sin registrar es de TUP (sección 4.4).
UPDATE llm.provider_credentials c
   SET organization_id = coalesce(
         (SELECT o.organization_id FROM llm.course_organizations o WHERE o.course_id = c.course_cohort_id),
         '${existing_data_organization_id}'::uuid)
 WHERE c.scope = 'COURSE' AND c.organization_id IS NULL;

DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM llm.provider_credentials
              WHERE state = 'ACTIVE' AND scope <> 'USER'
              GROUP BY organization_id, course_cohort_id, lower(display_name) HAVING count(*) > 1) THEN
    RAISE EXCEPTION 'Hay keys activas con el mismo nombre en una organización: renombrá una antes de desplegar';
  END IF;
END $$;

ALTER TABLE llm.provider_credentials
  ADD CONSTRAINT provider_credentials_organization_chk CHECK (scope = 'USER' OR organization_id IS NOT NULL);
-- El mismo alcance que nameTaken(): activas, por curso o global, sin mayúsculas.
CREATE UNIQUE INDEX provider_credentials_name_per_organization_uq
  ON llm.provider_credentials (organization_id, course_cohort_id, lower(display_name)) NULLS NOT DISTINCT
  WHERE state = 'ACTIVE' AND scope <> 'USER';

-- Configuración de modelos por función: una por organización.
ALTER TABLE llm.function_model_backups DROP CONSTRAINT function_model_backups_function_fkey;

ALTER TABLE llm.function_model_config ADD COLUMN organization_id UUID;
UPDATE llm.function_model_config SET organization_id = '${existing_data_organization_id}'::uuid;
ALTER TABLE llm.function_model_config
  ALTER COLUMN organization_id SET NOT NULL,
  DROP CONSTRAINT function_model_config_pkey,
  ADD CONSTRAINT function_model_config_pkey PRIMARY KEY (organization_id, function);

ALTER TABLE llm.function_model_backups ADD COLUMN organization_id UUID;
UPDATE llm.function_model_backups SET organization_id = '${existing_data_organization_id}'::uuid;
DROP INDEX llm.function_model_backups_function_priority_idx;
ALTER TABLE llm.function_model_backups
  ALTER COLUMN organization_id SET NOT NULL,
  DROP CONSTRAINT function_model_backups_pkey,
  DROP CONSTRAINT function_model_backups_function_model_deployment_id_key,
  ADD CONSTRAINT function_model_backups_pkey PRIMARY KEY (organization_id, function, priority),
  ADD CONSTRAINT function_model_backups_deployment_uq UNIQUE (organization_id, function, model_deployment_id),
  ADD CONSTRAINT function_model_backups_function_fkey FOREIGN KEY (organization_id, function)
    REFERENCES llm.function_model_config (organization_id, function) ON DELETE CASCADE;

ALTER TABLE llm.function_fallback_deployments ADD COLUMN organization_id UUID;
UPDATE llm.function_fallback_deployments SET organization_id = '${existing_data_organization_id}'::uuid;
ALTER TABLE llm.function_fallback_deployments
  ALTER COLUMN organization_id SET NOT NULL,
  DROP CONSTRAINT function_fallback_deployments_pkey,
  ADD CONSTRAINT function_fallback_deployments_pkey PRIMARY KEY (organization_id, function, priority);

-- Auditoría de cambio de proveedor e incidentes del evaluador.
ALTER TABLE llm.provider_switch_audit ADD COLUMN organization_id UUID;
UPDATE llm.provider_switch_audit SET organization_id = '${existing_data_organization_id}'::uuid;
ALTER TABLE llm.provider_switch_audit ALTER COLUMN organization_id SET NOT NULL;
CREATE INDEX provider_switch_audit_organization_idx ON llm.provider_switch_audit (organization_id, occurred_at DESC);

ALTER TABLE llm.evaluator_incidents ADD COLUMN organization_id UUID;
UPDATE llm.evaluator_incidents SET organization_id = '${existing_data_organization_id}'::uuid;
ALTER TABLE llm.evaluator_incidents ALTER COLUMN organization_id SET NOT NULL;
DROP INDEX llm.uq_evaluator_incidents_open;
CREATE UNIQUE INDEX uq_evaluator_incidents_open ON llm.evaluator_incidents (organization_id) WHERE status = 'OPEN';

-- Topes diarios (ajuste, M5): la fila de la organización manda; sin fila rige application.yml.
ALTER TABLE llm.gateway_budget_policies ADD COLUMN organization_id UUID;
UPDATE llm.gateway_budget_policies SET organization_id = '${existing_data_organization_id}'::uuid;
ALTER TABLE llm.gateway_budget_policies ALTER COLUMN organization_id SET NOT NULL;
DROP INDEX llm.gateway_budget_policies_current_uq;
CREATE UNIQUE INDEX gateway_budget_policies_current_uq
  ON llm.gateway_budget_policies (organization_id, function_key, period_kind) WHERE effective_to IS NULL;

-- Fondos: los de una key heredan su organización; los viejos sin key son de TUP.
ALTER TABLE llm.ai_provider_funds ADD COLUMN organization_id UUID;
UPDATE llm.ai_provider_funds f
   SET organization_id = coalesce(
         (SELECT c.organization_id FROM llm.provider_credentials c WHERE c.id = f.credential_id),
         '${existing_data_organization_id}'::uuid);
ALTER TABLE llm.ai_provider_funds ALTER COLUMN organization_id SET NOT NULL;
DROP INDEX llm.ai_provider_funds_latest_idx;
CREATE INDEX ai_provider_funds_latest_idx ON llm.ai_provider_funds (organization_id, provider_key, created_at DESC);
