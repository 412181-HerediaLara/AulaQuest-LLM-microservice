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
