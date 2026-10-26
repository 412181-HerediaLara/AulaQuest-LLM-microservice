-- Aprobado en el plan G03: identidad completa y fencing funcional del agente.
-- Las filas históricas quedan sin fingerprint; no se inventa identidad retrospectiva.
ALTER TABLE llm.agent_mentions
  ADD COLUMN request_fingerprint VARCHAR(64),
  ADD COLUMN processing_token UUID,
  ADD COLUMN economic_error_code VARCHAR(40);

ALTER TABLE llm.agent_mentions ADD CONSTRAINT agent_mentions_fingerprint_format
  CHECK (request_fingerprint IS NULL OR request_fingerprint ~ '^[a-f0-9]{64}$');
ALTER TABLE llm.agent_mentions DROP CONSTRAINT agent_mentions_outcome_check;
ALTER TABLE llm.agent_mentions ADD CONSTRAINT agent_mentions_outcome_check
  CHECK (outcome IN ('processing', 'answered', 'abstained', 'moderation_blocked', 'moderation_held',
    'quota_exceeded', 'guardrail_blocked', 'dropped_role', 'course_disabled', 'loop_suspected',
    'economic_rejected'));
ALTER TABLE llm.agent_mentions ADD CONSTRAINT agent_mentions_economic_error_check
  CHECK ((economic_error_code IS NULL AND outcome <> 'economic_rejected')
    OR (outcome = 'economic_rejected' AND economic_error_code IS NOT NULL
      AND economic_error_code IN ('AI_BALANCE_EXHAUSTED', 'AI_PRICING_UNAVAILABLE',
        'OPERATION_UNAVAILABLE', 'DEPENDENCY_UNAVAILABLE')));
