-- La credencial de un turno se identifica por organización, alumno, intento y turno, y fija
-- el secreto con el que empezó. Las columnas key_role, next_turn_source y skipped_keys las
-- escribe la cadena de keys por turno.
ALTER TABLE llm.assistant_turn_credential
  ADD COLUMN attempt_id UUID,
  ADD COLUMN secret_version INTEGER,
  ADD COLUMN key_role VARCHAR(8),
  ADD COLUMN next_turn_source VARCHAR(16),
  ADD COLUMN skipped_keys JSONB;

ALTER TABLE llm.assistant_turn_credential
  ADD CONSTRAINT assistant_turn_credential_key_role_ck
    CHECK (key_role IS NULL OR key_role IN ('PRIMARY', 'BACKUP')),
  ADD CONSTRAINT assistant_turn_credential_next_turn_source_ck
    CHECK (next_turn_source IS NULL
      OR next_turn_source IN ('STUDENT_PRIMARY', 'STUDENT_BACKUP', 'SYSTEM', 'NONE'));

ALTER TABLE llm.assistant_turn_credential DROP CONSTRAINT assistant_turn_credential_pkey;

CREATE UNIQUE INDEX assistant_turn_credential_turn_uq
  ON llm.assistant_turn_credential (organization_id, student_id, attempt_id, turn_id) NULLS NOT DISTINCT;
