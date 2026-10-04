-- LLM-S18-H01 #4049: registro de cada mención al @agente y su resultado, separado de las
-- conversaciones del tutor (conversations/messages). Retención propia: AgentMentionRetentionWorker
-- borra las filas con más de llm.agent.mentions.retention-days (30 por defecto).
-- El texto de una respuesta bloqueada o retenida por moderación NO se guarda acá: queda solo en el
-- incidente de moderación.
CREATE TABLE IF NOT EXISTS llm.agent_mentions (
  id               UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
  message_id       VARCHAR(128) NOT NULL UNIQUE,
  course_cohort_id UUID         NOT NULL,
  thread_id        VARCHAR(128) NOT NULL,
  sender_role      VARCHAR(32),
  actor_user_id    UUID,
  outcome          VARCHAR(32)  NOT NULL CHECK (outcome IN ('answered', 'abstained',
                     'moderation_blocked', 'moderation_held', 'quota_exceeded',
                     'guardrail_blocked', 'dropped_role', 'course_disabled', 'loop_suspected')),
  mention_text     TEXT         NOT NULL,
  reply_text       TEXT,
  citations        JSONB        NOT NULL DEFAULT '[]'::jsonb,
  request_id       VARCHAR(128),
  traceparent      VARCHAR(55),
  created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
  CONSTRAINT agent_mentions_reply_only_when_answered
    CHECK (reply_text IS NULL OR outcome = 'answered')
);

CREATE INDEX IF NOT EXISTS agent_mentions_created_idx ON llm.agent_mentions (created_at);
CREATE INDEX IF NOT EXISTS agent_mentions_course_idx
  ON llm.agent_mentions (course_cohort_id, created_at);
