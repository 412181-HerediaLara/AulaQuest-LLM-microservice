-- Motivo de ruteo de cada llamada de IA (BYOK unificado, AC-14). Nulo en las filas
-- anteriores y en las llamadas fuera del asistente y del tutor; sin backfill.
ALTER TABLE llm.ai_call_log ADD COLUMN routing_reason VARCHAR(24);
ALTER TABLE llm.ai_call_log ADD CONSTRAINT ai_call_log_routing_reason_check
  CHECK (routing_reason IS NULL OR routing_reason IN ('ORG', 'PERSONAL', 'STUDENT', 'STUDENT_BACKUP', 'STUDENT_FALLBACK'));
