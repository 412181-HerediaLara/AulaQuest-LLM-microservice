-- Bolsa propia del evaluador de prácticos, separada de la del evaluador del tutor: el consumo
-- se atribuye al dominio practical_grader y las reservas de cada operación viven en su propia
-- tabla (reserva al aceptar, liberación sin cobro, liquidación con el costo real). El tope por
-- curso es configuración, no un dato de esta tabla.
ALTER TABLE llm.ai_call_log DROP CONSTRAINT ai_call_log_domain_check;
ALTER TABLE llm.ai_call_log ADD CONSTRAINT ai_call_log_domain_check
  CHECK (domain IN ('tutor','agent','personalized_challenge','evaluator','rag',
    'moderation','generator','open_answer_grader','platform','unattributed','practical_grader'));

CREATE TABLE llm.inference_budget_reservations (
  caller_service VARCHAR(100) NOT NULL,
  course_cohort_id UUID NOT NULL,
  inference_id UUID NOT NULL,
  state VARCHAR(10) NOT NULL DEFAULT 'RESERVED' CHECK (state IN ('RESERVED','SETTLED','RELEASED')),
  reserved_usd NUMERIC(16,8) NOT NULL CHECK (reserved_usd >= 0),
  settled_usd NUMERIC(16,8) CHECK (settled_usd >= 0),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (caller_service, course_cohort_id, inference_id),
  CHECK ((state = 'SETTLED') = (settled_usd IS NOT NULL))
);
CREATE INDEX inference_budget_reservations_course_idx
  ON llm.inference_budget_reservations (course_cohort_id) WHERE state <> 'RELEASED';
