-- Modelos del sistema que el ADMIN habilita para la key propia del alumno, por función.
CREATE TABLE llm.byok_enabled_model (
  organization_id UUID NOT NULL,
  deployment_id UUID NOT NULL REFERENCES llm.model_deployments (id) ON DELETE CASCADE,
  tutor_enabled BOOLEAN NOT NULL DEFAULT false,
  code_agent_enabled BOOLEAN NOT NULL DEFAULT false,
  updated_by UUID NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  PRIMARY KEY (organization_id, deployment_id),
  CONSTRAINT byok_enabled_model_any_chk CHECK (tutor_enabled OR code_agent_enabled));

-- El modelo que el curso fija pasa a ser por proveedor y por función. Las filas previas
-- (solo Ask y Agent usaban BYOK) quedan como code_agent.
ALTER TABLE llm.course_student_key_model
  ADD COLUMN function VARCHAR(16) NOT NULL DEFAULT 'code_agent'
    CONSTRAINT course_student_key_model_function_chk CHECK (function IN ('tutor', 'code_agent'));

ALTER TABLE llm.course_student_key_model DROP CONSTRAINT course_student_key_model_pkey;
ALTER TABLE llm.course_student_key_model
  ADD PRIMARY KEY (organization_id, course_cohort_id, provider, function);
