-- Key del alumno endurecida (BYOK unificado): principal y respaldo, suspensión tras fallas
-- seguidas, versión del secreto y conteo por hora de pruebas y altas.
--
-- Hoy hay como mucho una key por alumno y proveedor y solo un proveedor en uso; el relleno de
-- priority numera por created_at para no chocar con el índice único.

ALTER TABLE llm.student_assistant_key
  ADD COLUMN priority SMALLINT NOT NULL DEFAULT 1,
  ADD COLUMN consecutive_failures INTEGER NOT NULL DEFAULT 0,
  ADD COLUMN secret_version INTEGER NOT NULL DEFAULT 1,
  ADD COLUMN suspended_at TIMESTAMPTZ;

UPDATE llm.student_assistant_key k
   SET priority = ranked.position
  FROM (SELECT id,
               row_number() OVER (PARTITION BY organization_id, student_id ORDER BY created_at, id) AS position
          FROM llm.student_assistant_key) ranked
 WHERE ranked.id = k.id;

ALTER TABLE llm.student_assistant_key
  ADD CONSTRAINT student_assistant_key_failures_chk CHECK (consecutive_failures >= 0);

ALTER TABLE llm.student_assistant_key DROP CONSTRAINT student_assistant_key_status_chk;
ALTER TABLE llm.student_assistant_key ADD CONSTRAINT student_assistant_key_status_chk
  CHECK (status IN ('ACTIVE', 'FAILING', 'SUSPENDED'));

CREATE UNIQUE INDEX student_assistant_key_priority_uq
  ON llm.student_assistant_key (organization_id, student_id, priority);

-- Pruebas de conexión y altas por alumno en cada hora (ventana fija).
CREATE TABLE llm.student_key_action_count (
  organization_id UUID NOT NULL,
  student_id UUID NOT NULL,
  action VARCHAR(16) NOT NULL,
  window_start TIMESTAMPTZ NOT NULL,
  count INTEGER NOT NULL,
  PRIMARY KEY (organization_id, student_id, action, window_start),
  CONSTRAINT student_key_action_count_action_chk CHECK (action IN ('CONNECTION_TEST', 'SAVE')),
  CONSTRAINT student_key_action_count_count_chk CHECK (count >= 0));
