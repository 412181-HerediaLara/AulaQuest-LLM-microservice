-- Interruptor de las keys de alumnos de la organización. Sin fila: apagado.
-- disabled_reason = CODE_AGENT_OFF cuando se apagó porque el Agente de código pasó a OFF.
CREATE TABLE llm.student_key_settings (
  organization_id UUID PRIMARY KEY,
  enabled BOOLEAN NOT NULL,
  disabled_reason VARCHAR(24),
  updated_by UUID,
  updated_at TIMESTAMPTZ NOT NULL,
  CONSTRAINT student_key_settings_reason_chk
    CHECK (disabled_reason IS NULL OR disabled_reason = 'CODE_AGENT_OFF'),
  CONSTRAINT student_key_settings_reason_when_off_chk
    CHECK (NOT enabled OR disabled_reason IS NULL));

-- Proveedor habilitado para keys de alumnos en la organización. Sin fila: habilitado.
CREATE TABLE llm.student_key_provider_setting (
  organization_id UUID NOT NULL,
  provider VARCHAR(32) NOT NULL,
  enabled BOOLEAN NOT NULL,
  updated_by UUID NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  PRIMARY KEY (organization_id, provider),
  CONSTRAINT student_key_provider_setting_id_chk CHECK (provider ~ '^[a-z0-9-]{1,32}$'));

-- El tutor socrático deja de usar keys de alumnos: responde con la organización o el docente.
DELETE FROM llm.course_student_key_model WHERE function = 'tutor';
ALTER TABLE llm.course_student_key_model DROP CONSTRAINT course_student_key_model_function_chk;
ALTER TABLE llm.course_student_key_model
  ADD CONSTRAINT course_student_key_model_function_chk CHECK (function = 'code_agent');

DELETE FROM llm.byok_enabled_model WHERE NOT code_agent_enabled;
UPDATE llm.byok_enabled_model SET tutor_enabled = false WHERE tutor_enabled;
ALTER TABLE llm.byok_enabled_model
  ADD CONSTRAINT byok_enabled_model_no_tutor_chk CHECK (NOT tutor_enabled);
