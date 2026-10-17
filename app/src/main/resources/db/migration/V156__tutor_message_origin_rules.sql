-- Tutor sin IA (US #9097): las preguntas elegidas por reglas se guardan con origen 'rules'.
-- Amplía chk_messages_origen (V53) sin cambiar los valores que ya admitía.

ALTER TABLE llm.messages DROP CONSTRAINT IF EXISTS chk_messages_origen;
ALTER TABLE llm.messages ADD CONSTRAINT chk_messages_origen
  CHECK (origen IS NULL OR origen IN ('model', 'guardrail_input', 'guardrail_output', 'unavailable', 'rules'));
