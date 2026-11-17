-- Cuaderno del alumno (SDD 19, F10): resúmenes que se guardan como fuente. Un resumen es una
-- respuesta del agente con reply_kind = 'summary': el alumno lo puede ir mejorando en el chat y
-- guardar la versión que le sirve como nota propia. La nota recuerda de qué mensaje salió, así
-- guardar dos veces el mismo resumen devuelve la misma nota y la pantalla la marca como generada.

ALTER TABLE llm.agent_chat_messages DROP CONSTRAINT agent_chat_messages_reply_kind_check;
ALTER TABLE llm.agent_chat_messages ADD CONSTRAINT agent_chat_messages_reply_kind_check
  CHECK (reply_kind IN ('material', 'course_topic', 'small_talk', 'off_topic', 'summary'));

-- Hereda la organización, el curso y el alumno de su fuente. Borrar el mensaje (o su
-- conversación) deja la nota y solo olvida de dónde salió.
ALTER TABLE llm.notebook_sources
  ADD COLUMN generated_from_message_id UUID
    REFERENCES llm.agent_chat_messages (id) ON DELETE SET NULL;

-- Un mensaje se guarda como una sola nota.
CREATE UNIQUE INDEX notebook_sources_generated_from_message_uq
  ON llm.notebook_sources (generated_from_message_id)
  WHERE generated_from_message_id IS NOT NULL;
