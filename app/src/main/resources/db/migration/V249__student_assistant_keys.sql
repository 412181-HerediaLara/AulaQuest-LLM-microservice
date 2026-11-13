-- BYOK del asistente del IDE (parte 1): la key del alumno, la política de cada
-- curso y el registro de qué credencial usó cada turno.
--
-- La credencial del alumno es una fila de llm.provider_credentials con alcance
-- STUDENT (el secreto vive en el Vault). Siempre tiene organización: la del
-- contexto del pedido, nunca la de un cuerpo. No hay DEFAULT ni relleno de filas
-- existentes: las tablas nacen vacías.

ALTER TABLE llm.provider_credentials DROP CONSTRAINT provider_credentials_scope_chk;
ALTER TABLE llm.provider_credentials ADD CONSTRAINT provider_credentials_scope_chk CHECK (
  (scope = 'GLOBAL' AND course_cohort_id IS NULL AND owner_user_id IS NULL)
  OR (scope = 'COURSE' AND course_cohort_id IS NOT NULL AND owner_user_id IS NULL)
  OR (scope = 'USER' AND owner_user_id IS NOT NULL AND course_cohort_id IS NULL)
  OR (scope = 'STUDENT' AND owner_user_id IS NOT NULL AND course_cohort_id IS NULL
      AND organization_id IS NOT NULL));

-- Una key por alumno y proveedor en cada organización, con su estado y el
-- consentimiento aceptado. Nunca guarda la key: solo la referencia a la credencial.
CREATE TABLE llm.student_assistant_key (
  id UUID PRIMARY KEY,
  organization_id UUID NOT NULL,
  student_id UUID NOT NULL,
  provider VARCHAR(32) NOT NULL,
  credential_id UUID NOT NULL REFERENCES llm.provider_credentials(id),
  status VARCHAR(16) NOT NULL,
  last_failure_reason VARCHAR(32),
  last_failure_at TIMESTAMPTZ,
  consent_version VARCHAR(32) NOT NULL,
  consent_accepted_at TIMESTAMPTZ NOT NULL,
  created_at TIMESTAMPTZ NOT NULL,
  rotated_at TIMESTAMPTZ,
  last_used_at TIMESTAMPTZ,
  CONSTRAINT student_assistant_key_status_chk CHECK (status IN ('ACTIVE', 'FAILING')),
  CONSTRAINT student_assistant_key_unique UNIQUE (organization_id, student_id, provider));

-- Política del curso: cuándo el asistente usa la key del alumno. En evaluación
-- siempre rige la del sistema.
CREATE TABLE llm.course_student_key_policy (
  organization_id UUID NOT NULL,
  course_cohort_id UUID NOT NULL,
  practice_mode VARCHAR(24) NOT NULL,
  assessment_mode VARCHAR(24) NOT NULL,
  updated_by UUID NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  PRIMARY KEY (organization_id, course_cohort_id),
  CONSTRAINT course_student_key_policy_practice_chk
    CHECK (practice_mode IN ('SYSTEM_ONLY', 'STUDENT_THEN_SYSTEM', 'STUDENT_ONLY')),
  CONSTRAINT course_student_key_policy_assessment_chk CHECK (assessment_mode = 'SYSTEM_ONLY'));

-- Modelo del sistema que el curso fija para cada proveedor del alumno.
CREATE TABLE llm.course_student_key_model (
  organization_id UUID NOT NULL,
  course_cohort_id UUID NOT NULL,
  provider VARCHAR(32) NOT NULL,
  model_id VARCHAR(200) NOT NULL,
  deployment_id UUID NOT NULL,
  position SMALLINT NOT NULL,
  PRIMARY KEY (organization_id, course_cohort_id, provider),
  FOREIGN KEY (organization_id, course_cohort_id)
    REFERENCES llm.course_student_key_policy (organization_id, course_cohort_id) ON DELETE CASCADE);

-- Credencial elegida para cada turno del asistente: un turno que se reintenta
-- conserva la misma credencial y el mismo modelo.
CREATE TABLE llm.assistant_turn_credential (
  organization_id UUID NOT NULL,
  turn_id VARCHAR(128) NOT NULL,
  student_id UUID NOT NULL,
  course_cohort_id UUID,
  credential_scope VARCHAR(16) NOT NULL,
  credential_id UUID,
  provider VARCHAR(32),
  model_id VARCHAR(200),
  deployment_id UUID,
  created_at TIMESTAMPTZ NOT NULL,
  PRIMARY KEY (organization_id, student_id, turn_id));

-- El nombre de una credencial es único por organización y alcance (V218). Las keys de
-- los alumnos se llaman igual para todos ("Asistente · OpenAI"), como las personales
-- de los docentes, que ya quedan fuera: sin esto el segundo alumno no podría guardar la suya.
DROP INDEX llm.provider_credentials_name_per_organization_uq;
CREATE UNIQUE INDEX provider_credentials_name_per_organization_uq
  ON llm.provider_credentials (organization_id, course_cohort_id, lower(display_name)) NULLS NOT DISTINCT
  WHERE state = 'ACTIVE' AND scope NOT IN ('USER', 'STUDENT');
