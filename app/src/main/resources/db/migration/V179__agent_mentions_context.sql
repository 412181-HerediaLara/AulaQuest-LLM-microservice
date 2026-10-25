-- @agente en el canal del curso y en los foros, respondiendo por eventos (aprobado 2026-10-22).
-- La mención puede llegar por HTTP desde chat (como hasta ahora) o por evento desde chat
-- (CHAT_AGENT_MENTIONED en chat.events) o comunidad (COMMUNITY_AGENT_MENTIONED en
-- community.events). message_id sigue siendo la clave de idempotencia: por HTTP es el id del
-- mensaje del chat; por evento es el request_id, porque una edición que agrega @agente al mismo
-- mensaje es una mención nueva. El mensaje que mencionó queda en trigger_message_id.
-- Las filas existentes llegaron todas por HTTP desde chat.
ALTER TABLE llm.agent_mentions
  ADD COLUMN source VARCHAR(16) NOT NULL DEFAULT 'chat_http',
  ADD COLUMN context_type VARCHAR(32),
  ADD COLUMN context_id VARCHAR(128),
  ADD COLUMN trigger_message_id VARCHAR(128);

ALTER TABLE llm.agent_mentions ADD CONSTRAINT agent_mentions_source_check
  CHECK (source IN ('chat_http', 'chat_event', 'community_event'));
ALTER TABLE llm.agent_mentions ADD CONSTRAINT agent_mentions_context_type_check
  CHECK (context_type IS NULL
    OR context_type IN ('COURSE_CHANNEL', 'FORUM_POST', 'FORUM_ANSWER', 'FORUM_COMMENT'));

-- 'failed': por evento no hay a quién devolverle un 503; la mención se cierra como fallida
-- y se avisa con AGENT_MENTION_RESOLVED status FAILED.
ALTER TABLE llm.agent_mentions DROP CONSTRAINT agent_mentions_outcome_check;
ALTER TABLE llm.agent_mentions ADD CONSTRAINT agent_mentions_outcome_check
  CHECK (outcome IN ('processing', 'answered', 'abstained', 'moderation_blocked', 'moderation_held',
    'quota_exceeded', 'guardrail_blocked', 'dropped_role', 'course_disabled', 'loop_suspected',
    'economic_rejected', 'failed'));
