-- G03 (LLM-EP05-H03 / Tareas #4417, #4418): Metadatos de auditoría y origen en mensajes del tutor.
-- Guarda el origen de la respuesta (modelo, guardarraíl o unavailable), el modelo y versión de prompt,
-- latencia, motivo de incidente, intento y traza para reconstruir la conversación y evidencia académica.

ALTER TABLE llm.messages ADD COLUMN IF NOT EXISTS attempt_id UUID;
ALTER TABLE llm.messages ADD COLUMN IF NOT EXISTS trace_id VARCHAR(100);
ALTER TABLE llm.messages ADD COLUMN IF NOT EXISTS origen VARCHAR(30);
ALTER TABLE llm.messages ADD COLUMN IF NOT EXISTS modelo VARCHAR(100);
ALTER TABLE llm.messages ADD COLUMN IF NOT EXISTS prompt_version VARCHAR(50);
ALTER TABLE llm.messages ADD COLUMN IF NOT EXISTS latencia_ms BIGINT;
ALTER TABLE llm.messages ADD COLUMN IF NOT EXISTS motivo_incidente VARCHAR(100);

CREATE INDEX IF NOT EXISTS idx_messages_attempt
  ON llm.messages (attempt_id);

DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_messages_origen') THEN
    ALTER TABLE llm.messages ADD CONSTRAINT chk_messages_origen
      CHECK (origen IS NULL OR origen IN ('model', 'guardrail_input', 'guardrail_output', 'unavailable'));
  END IF;
END $$;
