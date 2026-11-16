-- M1 (fase 1a, aislamiento entre organizaciones): una key personal (scope USER) pertenece a una sola
-- organización, y es la del curso donde se usa. Regla del plan "Organización de las keys USER":
--   * con activaciones habilitadas en una sola organización, esa;
--   * con activaciones en dos, la de la activación más reciente, y las de la otra se desactivan;
--   * sin activaciones, queda sin organización: la completa PersonalCredentialOrganizationBackfill
--     con lo que dice Usuarios, y mientras tanto no se puede activar.
-- La organización de una activación es la de su curso; un curso sin fila en course_organizations es de
-- la organización por defecto (misma regla que EventOutboxRepository.ORGANIZATION_OF_COURSE_SQL y V218).
-- Baja lógica: no se borra ninguna fila. Las columnas de baja (quién, cuándo, por qué) llegan con M4;
-- hasta entonces la desactivación es enabled = false y queda registrada con RAISE NOTICE.
-- Todavía NO hay CHECK sobre el estado de la key: es M3.

DO $$
BEGIN
  IF '${existing_data_organization_id}' !~ '^[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}$' THEN
    RAISE EXCEPTION 'EXISTING_DATA_ORGANIZATION_ID no es un UUID: definilo antes de desplegar';
  END IF;
END $$;

-- 1. Keys USER sin organización con activaciones habilitadas: la de la activación más reciente.
UPDATE llm.provider_credentials k
   SET organization_id = latest.organization_id
  FROM (
    SELECT DISTINCT ON (d.credential_id)
           d.credential_id,
           coalesce(
             (SELECT o.organization_id FROM llm.course_organizations o WHERE o.course_id = a.course_cohort_id),
             '${existing_data_organization_id}'::uuid) AS organization_id
      FROM llm.personal_key_course_activation a
      JOIN llm.model_deployments d ON d.id = a.model_deployment_id
     WHERE a.enabled
     ORDER BY d.credential_id, a.updated_at DESC, a.course_cohort_id, a.function
  ) latest
 WHERE k.id = latest.credential_id
   AND k.scope = 'USER'
   AND k.organization_id IS NULL;

-- 2. Las activaciones habilitadas de otra organización que la de su key se desactivan (la fila queda).
DO $$
DECLARE
  moved RECORD;
BEGIN
  FOR moved IN
    WITH off AS (
      UPDATE llm.personal_key_course_activation a
         SET enabled = false, updated_at = now()
        FROM llm.model_deployments d, llm.provider_credentials k
       WHERE d.id = a.model_deployment_id
         AND k.id = d.credential_id
         AND k.scope = 'USER'
         AND k.organization_id IS NOT NULL
         AND a.enabled
         AND coalesce(
               (SELECT o.organization_id FROM llm.course_organizations o WHERE o.course_id = a.course_cohort_id),
               '${existing_data_organization_id}'::uuid) <> k.organization_id
      RETURNING a.owner_user_id, a.course_cohort_id, a.function, k.id AS credential_id, k.organization_id
    )
    SELECT * FROM off
  LOOP
    RAISE NOTICE 'V259: activación % del curso % (docente %) desactivada: la key % es de la organización %',
      moved.function, moved.course_cohort_id, moved.owner_user_id, moved.credential_id, moved.organization_id;
  END LOOP;
END $$;
