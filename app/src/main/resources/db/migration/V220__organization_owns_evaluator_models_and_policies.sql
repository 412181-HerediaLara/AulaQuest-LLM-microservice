-- PR 3 del aislamiento por organización, punto 5: el evaluador es por organización.
-- model_deployments no tenía organización propia (la tomaba de su key). Se guarda en la fila
-- para poder indexar por ella. Nunca hay un UUID de organización escrito acá.
-- (El punto 6 agrega a este mismo archivo las políticas, antes de mergear.)

-- 1. Columna, rellenada con la organización de la key de cada deployment.
ALTER TABLE llm.model_deployments ADD COLUMN organization_id UUID;
UPDATE llm.model_deployments d SET organization_id = c.organization_id
  FROM llm.provider_credentials c WHERE c.id = d.credential_id;

-- 2. Las filas nuevas la toman de su key: el código no la escribe a mano.
CREATE FUNCTION llm.fill_deployment_organization_id() RETURNS trigger AS $$
BEGIN
  IF NEW.credential_id IS NOT NULL THEN
    NEW.organization_id := (SELECT organization_id FROM llm.provider_credentials WHERE id = NEW.credential_id);
  END IF;
  RETURN NEW;
END $$ LANGUAGE plpgsql;
CREATE TRIGGER fill_deployment_organization_id BEFORE INSERT OR UPDATE OF credential_id
  ON llm.model_deployments FOR EACH ROW EXECUTE FUNCTION llm.fill_deployment_organization_id();

-- 3. Los tres índices únicos globales pasan a ser por organización.
--    NULLS NOT DISTINCT: los deployments heredados sin key (organization_id NULL) siguen
--    compitiendo entre sí como hasta ahora.
DROP INDEX llm.model_deployments_one_global_evaluator_active;
CREATE UNIQUE INDEX model_deployments_one_evaluator_active_per_org
  ON llm.model_deployments (organization_id) NULLS NOT DISTINCT WHERE evaluator_state = 'ACTIVE';

DROP INDEX llm.model_deployments_one_calibration_target;
CREATE UNIQUE INDEX model_deployments_one_calibration_target_per_org
  ON llm.model_deployments (organization_id) NULLS NOT DISTINCT WHERE calibration_target;

DROP INDEX llm.model_deployments_active_candidate_slot_unique;
CREATE UNIQUE INDEX model_deployments_active_candidate_slot_per_org
  ON llm.model_deployments (organization_id, candidate_slot) NULLS NOT DISTINCT
  WHERE candidate_slot IS NOT NULL AND candidate_archived_at IS NULL;

-- ===== Punto 6: políticas por organización =====
-- Las filas existentes son de TUP (placeholder de Flyway). Las demás organizaciones usan el
-- valor por defecto del código (M5). Nunca hay un UUID de organización escrito acá.
DO $$
BEGIN
  IF '${existing_data_organization_id}' !~ '^[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}$' THEN
    RAISE EXCEPTION 'EXISTING_DATA_ORGANIZATION_ID no es un UUID: definilo antes de desplegar';
  END IF;
END $$;

-- 1. RAG: una fila por organización (hoy una sola, con id = 1).
ALTER TABLE llm.rag_support_settings ADD COLUMN organization_id UUID;
UPDATE llm.rag_support_settings SET organization_id = '${existing_data_organization_id}'::uuid;
ALTER TABLE llm.rag_support_settings
  ALTER COLUMN organization_id SET NOT NULL,
  DROP CONSTRAINT rag_support_settings_pkey,
  DROP COLUMN id,
  ADD CONSTRAINT rag_support_settings_pkey PRIMARY KEY (organization_id);

-- 2. Reintentos diferidos: la política vigente es una por organización y tipo.
ALTER TABLE llm.deferred_evaluation_policies ADD COLUMN organization_id UUID;
UPDATE llm.deferred_evaluation_policies SET organization_id = '${existing_data_organization_id}'::uuid;
ALTER TABLE llm.deferred_evaluation_policies ALTER COLUMN organization_id SET NOT NULL;
DROP INDEX llm.deferred_evaluation_policies_current_uq;
CREATE UNIQUE INDEX deferred_evaluation_policies_current_uq
  ON llm.deferred_evaluation_policies (organization_id, evaluation_kind) WHERE effective_to IS NULL;

-- 3. Retención de moderación: única por organización.
ALTER TABLE llm.moderation_retention_policies ADD COLUMN organization_id UUID;
UPDATE llm.moderation_retention_policies SET organization_id = '${existing_data_organization_id}'::uuid;
ALTER TABLE llm.moderation_retention_policies
  ALTER COLUMN organization_id SET NOT NULL,
  DROP CONSTRAINT uq_moderation_retention_policy,
  ADD CONSTRAINT uq_moderation_retention_policy UNIQUE (organization_id, incident_type, severity);

-- 4. Golden y política de moderación, versionados por organización. Son append-only
--    (prevent_mutation): ADD COLUMN con DEFAULT rellena sin disparar el trigger.
ALTER TABLE llm.moderation_golden_versions ADD COLUMN organization_id UUID NOT NULL DEFAULT '${existing_data_organization_id}'::uuid;
ALTER TABLE llm.moderation_golden_version_cases ADD COLUMN organization_id UUID NOT NULL DEFAULT '${existing_data_organization_id}'::uuid;
ALTER TABLE llm.moderation_exam_results ADD COLUMN organization_id UUID NOT NULL DEFAULT '${existing_data_organization_id}'::uuid;
ALTER TABLE llm.moderation_policy_versions ADD COLUMN organization_id UUID NOT NULL DEFAULT '${existing_data_organization_id}'::uuid;
ALTER TABLE llm.moderation_policy_activations ADD COLUMN organization_id UUID NOT NULL DEFAULT '${existing_data_organization_id}'::uuid;
ALTER TABLE llm.moderation_golden_versions ALTER COLUMN organization_id DROP DEFAULT;
ALTER TABLE llm.moderation_golden_version_cases ALTER COLUMN organization_id DROP DEFAULT;
ALTER TABLE llm.moderation_exam_results ALTER COLUMN organization_id DROP DEFAULT;
ALTER TABLE llm.moderation_policy_versions ALTER COLUMN organization_id DROP DEFAULT;
ALTER TABLE llm.moderation_policy_activations ALTER COLUMN organization_id DROP DEFAULT;

ALTER TABLE llm.moderation_policy_activations
  DROP CONSTRAINT moderation_policy_activations_policy_version_fkey,
  DROP CONSTRAINT moderation_policy_activations_previous_version_fkey,
  DROP CONSTRAINT moderation_policy_activations_idempotency_key_key;
ALTER TABLE llm.moderation_policy_versions
  DROP CONSTRAINT moderation_policy_versions_golden_version_fkey,
  DROP CONSTRAINT moderation_policy_versions_parent_version_fkey;
ALTER TABLE llm.moderation_exam_results DROP CONSTRAINT moderation_exam_results_golden_version_fkey;
ALTER TABLE llm.moderation_golden_version_cases
  DROP CONSTRAINT moderation_golden_version_cases_golden_version_fkey,
  DROP CONSTRAINT moderation_golden_version_cases_pkey;
ALTER TABLE llm.moderation_golden_versions DROP CONSTRAINT moderation_golden_versions_parent_version_fkey;
ALTER TABLE llm.moderation_policy_versions DROP CONSTRAINT moderation_policy_versions_pkey;
ALTER TABLE llm.moderation_golden_versions DROP CONSTRAINT moderation_golden_versions_pkey;

ALTER TABLE llm.moderation_golden_versions
  ADD CONSTRAINT moderation_golden_versions_pkey PRIMARY KEY (organization_id, version),
  ADD CONSTRAINT moderation_golden_versions_parent_fkey FOREIGN KEY (organization_id, parent_version)
    REFERENCES llm.moderation_golden_versions (organization_id, version);
ALTER TABLE llm.moderation_golden_version_cases
  ADD CONSTRAINT moderation_golden_version_cases_pkey PRIMARY KEY (organization_id, golden_version, case_ref),
  ADD CONSTRAINT moderation_golden_version_cases_golden_fkey FOREIGN KEY (organization_id, golden_version)
    REFERENCES llm.moderation_golden_versions (organization_id, version);
ALTER TABLE llm.moderation_exam_results
  ADD CONSTRAINT moderation_exam_results_golden_fkey FOREIGN KEY (organization_id, golden_version)
    REFERENCES llm.moderation_golden_versions (organization_id, version);
ALTER TABLE llm.moderation_policy_versions
  ADD CONSTRAINT moderation_policy_versions_pkey PRIMARY KEY (organization_id, version),
  ADD CONSTRAINT moderation_policy_versions_golden_fkey FOREIGN KEY (organization_id, golden_version)
    REFERENCES llm.moderation_golden_versions (organization_id, version),
  ADD CONSTRAINT moderation_policy_versions_parent_fkey FOREIGN KEY (organization_id, parent_version)
    REFERENCES llm.moderation_policy_versions (organization_id, version);
ALTER TABLE llm.moderation_policy_activations
  ADD CONSTRAINT moderation_policy_activations_policy_fkey FOREIGN KEY (organization_id, policy_version)
    REFERENCES llm.moderation_policy_versions (organization_id, version),
  ADD CONSTRAINT moderation_policy_activations_previous_fkey FOREIGN KEY (organization_id, previous_version)
    REFERENCES llm.moderation_policy_versions (organization_id, version),
  ADD CONSTRAINT moderation_policy_activations_idempotency_uq UNIQUE (organization_id, idempotency_key);

-- 5. Corpus de moderación: el caso es único por organización, dataset y referencia.
ALTER TABLE llm.moderation_corpus_cases ADD COLUMN organization_id UUID;
UPDATE llm.moderation_corpus_cases SET organization_id = '${existing_data_organization_id}'::uuid;
ALTER TABLE llm.moderation_corpus_cases
  ALTER COLUMN organization_id SET NOT NULL,
  DROP CONSTRAINT uq_moderation_corpus_case_ref,
  ADD CONSTRAINT uq_moderation_corpus_case_ref UNIQUE (organization_id, dataset, case_ref);
ALTER TABLE llm.moderation_corpus_audit ADD COLUMN organization_id UUID NOT NULL DEFAULT '${existing_data_organization_id}'::uuid;
ALTER TABLE llm.moderation_corpus_audit ALTER COLUMN organization_id DROP DEFAULT;
DROP INDEX llm.idx_moderation_corpus_audit_version;
CREATE INDEX idx_moderation_corpus_audit_version
  ON llm.moderation_corpus_audit (organization_id, corpus_version DESC, created_at DESC);

-- 6. Chat 1 a 1 del agente: la organización sale del curso, igual que en V196.
ALTER TABLE llm.agent_chat_messages ADD COLUMN organization_id UUID;
UPDATE llm.agent_chat_messages m
   SET organization_id = coalesce(
         (SELECT o.organization_id FROM llm.course_organizations o WHERE o.course_id = m.course_cohort_id),
         '${existing_data_organization_id}'::uuid);
CREATE INDEX agent_chat_messages_org_idx ON llm.agent_chat_messages (organization_id, course_cohort_id);
CREATE TRIGGER fill_organization_id BEFORE INSERT ON llm.agent_chat_messages
  FOR EACH ROW EXECUTE FUNCTION llm.fill_organization_id('course_cohort_id');

-- 7. Benchmark RAG: la clave de idempotencia de una corrida es única por organización.
DROP INDEX llm.rag_benchmark_runs_idempotency_key_idx;
CREATE UNIQUE INDEX rag_benchmark_runs_idempotency_key_idx
  ON llm.rag_benchmark_runs (organization_id, idempotency_key) WHERE idempotency_key IS NOT NULL;
