-- #6686 (revisión del PR #82): idempotencia de las menciones al @agente sin retener conexiones.
-- La mención reserva su message_id insertando la fila con outcome 'processing' en una sentencia
-- corta, procesa sin locks y al terminar la actualiza con el resultado final. Un pedido simultáneo
-- con el mismo message_id ve la reserva, espera el resultado y lo repite. Una reserva vieja (instancia
-- caída) se puede retomar pasado llm.agent.mentions.claim-ttl-seconds.
-- Solo se amplía el CHECK de outcome: no cambia ninguna columna ni se tocan las filas existentes.
ALTER TABLE llm.agent_mentions DROP CONSTRAINT IF EXISTS agent_mentions_outcome_check;
ALTER TABLE llm.agent_mentions ADD CONSTRAINT agent_mentions_outcome_check
  CHECK (outcome IN ('processing', 'answered', 'abstained', 'moderation_blocked', 'moderation_held',
    'quota_exceeded', 'guardrail_blocked', 'dropped_role', 'course_disabled', 'loop_suspected'));
