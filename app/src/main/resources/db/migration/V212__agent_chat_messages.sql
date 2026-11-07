-- Chat 1 a 1 del agente del curso con cada alumno (reemplaza al @agente del canal grupal): un
-- historial por alumno y curso, separado de las conversaciones del tutor (conversations/messages) y
-- de las menciones (agent_mentions). Cada turno guarda la pregunta del alumno y la respuesta del
-- agente; request_key es la Idempotency-Key del turno y se repite en ambas filas, así un reintento
-- devuelve la misma respuesta sin volver a llamar al modelo.
CREATE TABLE IF NOT EXISTS llm.agent_chat_messages (
  id               UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
  course_cohort_id UUID         NOT NULL,
  learner_id       UUID         NOT NULL,
  role             VARCHAR(16)  NOT NULL CHECK (role IN ('student', 'agent')),
  content          TEXT         NOT NULL,
  reply_kind       VARCHAR(32)  CHECK (reply_kind IN ('material', 'course_topic', 'small_talk',
                     'off_topic')),
  citations        JSONB        NOT NULL DEFAULT '[]'::jsonb,
  request_key      UUID         NOT NULL,
  request_id       VARCHAR(128),
  traceparent      VARCHAR(55),
  created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
  CONSTRAINT agent_chat_messages_kind_only_for_agent
    CHECK ((role = 'agent') = (reply_kind IS NOT NULL)),
  CONSTRAINT agent_chat_messages_turn_unique
    UNIQUE (course_cohort_id, learner_id, request_key, role)
);

CREATE INDEX IF NOT EXISTS agent_chat_messages_history_idx
  ON llm.agent_chat_messages (course_cohort_id, learner_id, created_at DESC);
