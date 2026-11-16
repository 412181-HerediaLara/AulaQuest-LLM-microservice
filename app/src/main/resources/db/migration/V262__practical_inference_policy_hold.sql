-- M5 (parte de inference_operations), fase 4a del plan de modos por función (ADR-032): una operación de
-- inferencia de prácticos que la política de la organización retiene (sin key del docente, función en OFF)
-- espera en WAITING hasta ai_hold_until y, vencido el plazo, falla con AI_UNAVAILABLE_MANUAL.
--
-- ORDEN DE DESPLIEGUE: este PR no se mergea ni se despliega hasta que tpi-practical-challenge PR #579 (P1,
-- fase 4d) esté desplegado. Con la versión vieja de tpi-practical-challenge, un recibo en WAITING de más de
-- 30 minutos termina en revisión por INFERENCE_TIMEOUT: es seguro, pero pierde la retención.
--
-- Aditiva: las filas existentes conservan sus valores y ai_hold_until queda NULL (sin retención de política).
-- La parte de deferred_evaluations de M5 llega con la tarea del evaluador retenido.
--
-- Rollback manual (solo si ninguna fila usa los valores nuevos):
--   ALTER TABLE llm.inference_operations DROP CONSTRAINT inference_operations_ai_hold_status_check;
--   DROP INDEX llm.inference_operations_ai_hold_idx;
--   ALTER TABLE llm.inference_operations DROP COLUMN ai_hold_until;
--   (y volver los dos CHECK de waiting_reason y failure_reason a la lista de V176/V213)
ALTER TABLE llm.inference_operations
  DROP CONSTRAINT inference_operations_waiting_reason_check;
ALTER TABLE llm.inference_operations
  ADD CONSTRAINT inference_operations_waiting_reason_check
  CHECK (waiting_reason IN ('BUDGET_EXHAUSTED','COURSE_MODE_UNAVAILABLE','MODEL_UNAVAILABLE',
    'TEACHER_KEY_UNAVAILABLE','FUNCTION_OFF','FUNCTION_REQUIRES_TEACHER_KEY'));

ALTER TABLE llm.inference_operations
  DROP CONSTRAINT inference_operations_failure_reason_check;
ALTER TABLE llm.inference_operations
  ADD CONSTRAINT inference_operations_failure_reason_check
  CHECK (failure_reason IN ('SCHEMA_INVALID','OUTPUT_TRUNCATED','MODEL_UNAVAILABLE','PROVIDER_ERROR',
    'INTERNAL_ERROR','REQUEST_TOO_LARGE','AI_UNAVAILABLE_MANUAL'));

ALTER TABLE llm.inference_operations
  ADD COLUMN ai_hold_until TIMESTAMPTZ;
ALTER TABLE llm.inference_operations
  ADD CONSTRAINT inference_operations_ai_hold_status_check
  CHECK (ai_hold_until IS NULL OR status = 'WAITING');

CREATE INDEX inference_operations_ai_hold_idx
  ON llm.inference_operations (ai_hold_until)
  WHERE status = 'WAITING' AND ai_hold_until IS NOT NULL;

COMMENT ON COLUMN llm.inference_operations.ai_hold_until IS
  'Hasta cuándo espera una operación que la política retiene (ai_hold_hours de la organización). Solo en WAITING; al vencer pasa a FAILED con AI_UNAVAILABLE_MANUAL.';
