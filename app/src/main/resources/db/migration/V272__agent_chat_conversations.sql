-- Cuaderno del alumno (SDD 18, F5): varias conversaciones por alumno y curso.
-- El modelo lee solo los últimos mensajes de la conversación, así que separar por tema evita que
-- una conversación contamine a otra. La conversación por defecto es implícita: los mensajes con
-- conversation_id NULL (todos los existentes y los de la burbuja) pertenecen a ella.

CREATE TABLE llm.agent_chat_conversations (
  id               UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
  organization_id  UUID         NOT NULL,
  course_cohort_id UUID         NOT NULL,
  learner_id       UUID         NOT NULL,
  title            VARCHAR(120) NOT NULL,
  created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
  updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE INDEX agent_chat_conversations_owner_idx
  ON llm.agent_chat_conversations (course_cohort_id, learner_id, updated_at DESC);

-- Borrar una conversación se lleva sus mensajes.
ALTER TABLE llm.agent_chat_messages
  ADD COLUMN conversation_id UUID REFERENCES llm.agent_chat_conversations (id) ON DELETE CASCADE;

CREATE INDEX agent_chat_messages_conversation_idx
  ON llm.agent_chat_messages (conversation_id, created_at DESC) WHERE conversation_id IS NOT NULL;
