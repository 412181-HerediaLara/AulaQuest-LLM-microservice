-- M4 (fase 3, base): baja lógica de las activaciones de la key personal y columnas para lo que sigue
-- (términos, tope por alumno con período). Decisión 16: ningún DELETE borra filas de un recurso; se
-- desactiva y queda quién, cuándo y por qué. Este archivo solo cambia el esquema: no hay lógica nueva.
--
-- Una activación desactivada se conserva y puede haber otra nueva del mismo docente, curso y uso (reactivar
-- o reemplazar), así que la clave primaria deja de ser (owner, course, function): pasa a un id propio y la
-- unicidad "una habilitada" la dan índices parciales WHERE enabled.

DO $$
BEGIN
  IF '${existing_data_organization_id}' !~ '^[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}$' THEN
    RAISE EXCEPTION 'EXISTING_DATA_ORGANIZATION_ID no es un UUID: definilo antes de desplegar';
  END IF;
END $$;

-- 1. Columnas nuevas. organization_id ya existe desde V196 (la completa un trigger desde el curso).
ALTER TABLE llm.personal_key_course_activation
  ADD COLUMN id                  UUID NOT NULL DEFAULT gen_random_uuid(),
  ADD COLUMN student_cap_usd     NUMERIC(12,4) CHECK (student_cap_usd IS NULL OR student_cap_usd >= 0),
  ADD COLUMN student_cap_period  VARCHAR(16),
  ADD COLUMN terms_version       VARCHAR(64),
  ADD COLUMN terms_accepted_at   TIMESTAMPTZ,
  ADD COLUMN deactivated_at      TIMESTAMPTZ,
  ADD COLUMN deactivated_by      UUID,
  ADD COLUMN deactivation_reason VARCHAR(500);

ALTER TABLE llm.personal_key_course_activation
  ADD CONSTRAINT personal_key_course_activation_cap_period_check
    CHECK (student_cap_period IS NULL OR student_cap_period IN ('MONTH', 'WEEK', 'COURSE')),
  ADD CONSTRAINT personal_key_course_activation_cap_with_period_check
    CHECK (student_cap_usd IS NULL OR student_cap_period IS NOT NULL);

-- 2. Las activaciones ya deshabilitadas (V259 las apagó con un NOTICE) quedan con la marca de baja.
UPDATE llm.personal_key_course_activation
   SET deactivated_at = updated_at,
       deactivation_reason = 'Desactivada antes de registrar la baja lógica'
 WHERE NOT enabled AND deactivated_at IS NULL;

-- 3. Organización: la del curso; un curso sin fila en course_organizations es de la organización por
-- defecto (misma regla que V259). Después queda obligatoria: el trigger de V223 ya la exigía en cada INSERT.
UPDATE llm.personal_key_course_activation a
   SET organization_id = coalesce(
         (SELECT o.organization_id FROM llm.course_organizations o WHERE o.course_id = a.course_cohort_id),
         '${existing_data_organization_id}'::uuid)
 WHERE a.organization_id IS NULL;
ALTER TABLE llm.personal_key_course_activation ALTER COLUMN organization_id SET NOT NULL;

-- 4. Clave primaria propia y unicidad solo entre las habilitadas.
ALTER TABLE llm.personal_key_course_activation DROP CONSTRAINT personal_key_course_activation_pkey;
ALTER TABLE llm.personal_key_course_activation ADD PRIMARY KEY (id);
CREATE UNIQUE INDEX personal_key_course_activation_one_enabled_per_owner_idx
  ON llm.personal_key_course_activation (owner_user_id, course_cohort_id, function) WHERE enabled;

-- 5. EMBEDDING como uso admitido (C8, solo el esquema).
ALTER TABLE llm.personal_key_course_activation
  DROP CONSTRAINT personal_key_course_activation_function_check;
ALTER TABLE llm.personal_key_course_activation
  ADD CONSTRAINT personal_key_course_activation_function_check
  CHECK (function IN ('generator', 'tutor', 'moderator', 'authoring', 'practical_grader',
    'open_answer_grader', 'agent', 'evaluator', 'embedding'));

-- 6. Los índices "uno por curso" de V175 y V187 pasan a parciales WHERE enabled, y se suma el de EMBEDDING.
DROP INDEX llm.personal_key_course_activation_one_tutor_idx;
DROP INDEX llm.personal_key_course_activation_one_moderator_idx;
DROP INDEX llm.personal_key_course_activation_one_authoring_idx;
DROP INDEX llm.personal_key_course_activation_one_practical_grader_idx;
DROP INDEX llm.personal_key_course_activation_one_open_answer_grader_idx;
DROP INDEX llm.personal_key_course_activation_one_agent_idx;
DROP INDEX llm.personal_key_course_activation_one_evaluator_idx;

CREATE UNIQUE INDEX personal_key_course_activation_one_tutor_idx
  ON llm.personal_key_course_activation (course_cohort_id) WHERE function = 'tutor' AND enabled;
CREATE UNIQUE INDEX personal_key_course_activation_one_moderator_idx
  ON llm.personal_key_course_activation (course_cohort_id) WHERE function = 'moderator' AND enabled;
CREATE UNIQUE INDEX personal_key_course_activation_one_authoring_idx
  ON llm.personal_key_course_activation (course_cohort_id) WHERE function = 'authoring' AND enabled;
CREATE UNIQUE INDEX personal_key_course_activation_one_practical_grader_idx
  ON llm.personal_key_course_activation (course_cohort_id) WHERE function = 'practical_grader' AND enabled;
CREATE UNIQUE INDEX personal_key_course_activation_one_open_answer_grader_idx
  ON llm.personal_key_course_activation (course_cohort_id) WHERE function = 'open_answer_grader' AND enabled;
CREATE UNIQUE INDEX personal_key_course_activation_one_agent_idx
  ON llm.personal_key_course_activation (course_cohort_id) WHERE function = 'agent' AND enabled;
CREATE UNIQUE INDEX personal_key_course_activation_one_evaluator_idx
  ON llm.personal_key_course_activation (course_cohort_id) WHERE function = 'evaluator' AND enabled;
CREATE UNIQUE INDEX personal_key_course_activation_one_embedding_idx
  ON llm.personal_key_course_activation (course_cohort_id) WHERE function = 'embedding' AND enabled;

-- 7. Quitar un modelo con activaciones ya no las arrastra: el servicio las desactiva antes de archivarlo.
ALTER TABLE llm.personal_key_course_activation
  DROP CONSTRAINT personal_key_course_activation_model_deployment_id_fkey;
ALTER TABLE llm.personal_key_course_activation
  ADD CONSTRAINT personal_key_course_activation_model_deployment_id_fkey
  FOREIGN KEY (model_deployment_id) REFERENCES llm.model_deployments(id) ON DELETE RESTRICT;

-- 8. Historial de activaciones, solo de inserción (prevent_mutation de V1, como V91).
CREATE TABLE llm.personal_key_activation_events (
  id                  UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
  event_type          VARCHAR(24) NOT NULL
    CHECK (event_type IN ('ACTIVATED', 'REPLACED', 'DEACTIVATED', 'AUTO_DEACTIVATED', 'CAP_CHANGED')),
  organization_id     UUID        NOT NULL,
  course_cohort_id    UUID        NOT NULL,
  function            VARCHAR(32) NOT NULL,
  owner_user_id       UUID        NOT NULL,
  model_deployment_id UUID,
  actor_user_id       UUID,
  reason              VARCHAR(500),
  occurred_at         TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX personal_key_activation_events_course_idx
  ON llm.personal_key_activation_events (course_cohort_id, function, occurred_at DESC);
CREATE TRIGGER personal_key_activation_events_append_only
  BEFORE UPDATE OR DELETE ON llm.personal_key_activation_events
  FOR EACH ROW EXECUTE FUNCTION prevent_mutation();
