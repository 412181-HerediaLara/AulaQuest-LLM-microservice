-- Modos por función (ADR-032): la política de disponibilidad también registra cuándo una llamada salió por la
-- key de la organización porque la del docente no pudo servir (ORG_FALLBACK). La columna routing_reason la creó
-- V251; acá solo se amplía su check, sin tocar filas existentes.
ALTER TABLE llm.ai_call_log DROP CONSTRAINT ai_call_log_routing_reason_check;
ALTER TABLE llm.ai_call_log ADD CONSTRAINT ai_call_log_routing_reason_check
  CHECK (routing_reason IS NULL
      OR routing_reason IN ('ORG', 'PERSONAL', 'STUDENT', 'STUDENT_BACKUP', 'STUDENT_FALLBACK', 'ORG_FALLBACK'));
