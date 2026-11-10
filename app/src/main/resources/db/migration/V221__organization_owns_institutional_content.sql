-- PR 3 del aislamiento por organización, punto 1: contenido institucional.
-- Misma excepción a tpi-adopt-organizations que V218 (registrada en el PR y avisada a
-- Identidad y Usuarios): lo existente sin curso pasa a la organización del placeholder.
-- El contenido de catálogo (M5) queda con organization_id NULL y es de solo lectura.
-- Nunca hay un UUID de organización escrito acá. Todo corre en la transacción de Flyway.

DO $$
BEGIN
  IF '${existing_data_organization_id}' !~ '^[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}$' THEN
    RAISE EXCEPTION 'EXISTING_DATA_ORGANIZATION_ID no es un UUID: definilo antes de desplegar';
  END IF;
END $$;

-- 1. Perfil institucional: uno por organización (hoy es una fila única con id boolean).
ALTER TABLE llm.institutional_calibration_profiles ADD COLUMN organization_id UUID;
UPDATE llm.institutional_calibration_profiles SET organization_id = '${existing_data_organization_id}'::uuid;
ALTER TABLE llm.institutional_calibration_profiles
  ALTER COLUMN organization_id SET NOT NULL,
  DROP CONSTRAINT institutional_calibration_profiles_pkey,
  DROP COLUMN id,
  ADD CONSTRAINT institutional_calibration_profiles_pkey PRIMARY KEY (organization_id);

-- 2. Skills: el catálogo (NULL) son las cuatro sembradas por V42; el resto es de TUP.
ALTER TABLE llm.evaluator_skills ADD COLUMN organization_id UUID;
UPDATE llm.evaluator_skills SET organization_id = '${existing_data_organization_id}'::uuid
 WHERE skill_key NOT IN ('code_quality', 'test_runner', 'student_autonomy', 'architecture_linter');
CREATE INDEX evaluator_skills_organization_idx ON llm.evaluator_skills (organization_id);

-- 3. Etiquetas: CENTRAL queda de catálogo (NULL); CUSTOM pasa a TUP. El nombre es único por organización.
ALTER TABLE llm.evaluator_skill_catalog_tags ADD COLUMN organization_id UUID;
UPDATE llm.evaluator_skill_catalog_tags SET organization_id = '${existing_data_organization_id}'::uuid
 WHERE tag_type = 'CUSTOM';
ALTER TABLE llm.evaluator_skill_catalog_tags
  DROP CONSTRAINT evaluator_skill_catalog_tags_normalized_name_key,
  ADD CONSTRAINT evaluator_skill_catalog_tags_org_name_uq
    UNIQUE NULLS NOT DISTINCT (organization_id, normalized_name);

-- 4. Adopción del curso: la organización del curso; un curso sin registrar es de TUP (sección 4.4).
ALTER TABLE llm.course_institutional_adoption ADD COLUMN organization_id UUID;
UPDATE llm.course_institutional_adoption a
   SET organization_id = coalesce(
         (SELECT o.organization_id FROM llm.course_organizations o WHERE o.course_id = a.course_id),
         '${existing_data_organization_id}'::uuid);
ALTER TABLE llm.course_institutional_adoption ALTER COLUMN organization_id SET NOT NULL;
CREATE INDEX course_institutional_adoption_org_idx
  ON llm.course_institutional_adoption (organization_id, course_id, decided_at DESC);

-- 5. Familias de rúbricas y golden sets: ya tienen la columna (V196), sin NOT NULL.
--    Cursos sin registrar y familias PLATFORM pasan a TUP. Catálogo: solo la plantilla de V14.
UPDATE llm.rubric_families f
   SET organization_id = coalesce(
         (SELECT o.organization_id FROM llm.course_organizations o WHERE o.course_id = f.course_id),
         '${existing_data_organization_id}'::uuid)
 WHERE f.organization_id IS NULL AND f.scope = 'COURSE';
UPDATE llm.rubric_families SET organization_id = '${existing_data_organization_id}'::uuid
 WHERE organization_id IS NULL AND scope = 'PLATFORM'
   AND id <> '10000000-0000-0000-0000-000000000001';
ALTER TABLE llm.rubric_families
  ADD CONSTRAINT rubric_families_organization_chk CHECK (organization_id IS NOT NULL OR scope = 'PLATFORM');
CREATE UNIQUE INDEX rubric_families_catalog_name_uq ON llm.rubric_families (name)
  WHERE scope = 'PLATFORM' AND organization_id IS NULL AND deleted_at IS NULL;

UPDATE llm.golden_set_families f
   SET organization_id = coalesce(
         (SELECT o.organization_id FROM llm.course_organizations o WHERE o.course_id = f.course_id),
         '${existing_data_organization_id}'::uuid)
 WHERE f.organization_id IS NULL;
ALTER TABLE llm.golden_set_families ALTER COLUMN organization_id SET NOT NULL;

-- 6. Trabajos de autoría institucional: el dueño era el curso simbólico 0000...; ahora es la organización.
UPDATE llm.evaluator_authoring_jobs
   SET course_cohort_id = '${existing_data_organization_id}'::uuid,
       organization_id = coalesce(organization_id, '${existing_data_organization_id}'::uuid)
 WHERE course_cohort_id = '00000000-0000-0000-0000-000000000000';

-- 7. Corridas institucionales sin organización: la de la key de su modelo; si no, TUP (sección 4.4).
UPDATE llm.calibration_runs r
   SET organization_id = coalesce(
         (SELECT c.organization_id FROM llm.model_deployments d
            JOIN llm.provider_credentials c ON c.id = d.credential_id
           WHERE d.id = r.model_deployment_id),
         '${existing_data_organization_id}'::uuid)
 WHERE r.stage = 'PLATFORM' AND r.course_id IS NULL AND r.organization_id IS NULL;
