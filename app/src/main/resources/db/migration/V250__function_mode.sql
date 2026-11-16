CREATE TABLE llm.function_mode (
  organization_id UUID NOT NULL,
  function VARCHAR(32) NOT NULL CHECK (function IN ('tutor', 'code_agent', 'moderator')),
  mode VARCHAR(24) NOT NULL CHECK (mode IN ('ORGANIZATION', 'TEACHER_KEY_ONLY', 'OFF')),
  updated_by UUID NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL,
  PRIMARY KEY (organization_id, function)
);
