-- V91__course_ai_budget_and_student_allocation.sql
-- Bolsa de dinero de IA por curso-cohorte y reparto del profesor entre sus alumnos (HU J, Fase 1).
-- Ambas tablas son append-only: la fila mas reciente es la vigente y el historial se conserva.
-- created_at lo fija la base (no el reloj de la aplicacion). Agrega ademas un indice para leer
-- el consumo por alumno y curso desde llm.ai_call_log.

CREATE TABLE llm.course_ai_budget (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  course_cohort_id UUID NOT NULL,
  version INTEGER NOT NULL CHECK (version >= 1),
  total_usd NUMERIC(12,4) NOT NULL CHECK (total_usd >= 0),
  reason VARCHAR(500),
  created_by UUID NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CONSTRAINT uq_course_ai_budget_version UNIQUE (course_cohort_id, version)
);

CREATE TABLE llm.student_ai_allocation (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  course_cohort_id UUID NOT NULL,
  student_id UUID NOT NULL,
  allocated_usd NUMERIC(12,4) NOT NULL CHECK (allocated_usd >= 0),
  source VARCHAR(32) NOT NULL CHECK (source IN ('ADMIN_POOL', 'PROFESSOR_ASSIGNMENT')),
  reason VARCHAR(500),
  idempotency_key UUID NOT NULL,
  created_by UUID NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Append-only también en la base, como las demás tablas de historial: el trigger rechaza UPDATE y
-- DELETE con la misma función de V1, así el historial del dinero no se puede reescribir.
CREATE TRIGGER course_ai_budget_append_only
  BEFORE UPDATE OR DELETE ON llm.course_ai_budget
  FOR EACH ROW EXECUTE FUNCTION prevent_mutation();

CREATE TRIGGER student_ai_allocation_append_only
  BEFORE UPDATE OR DELETE ON llm.student_ai_allocation
  FOR EACH ROW EXECUTE FUNCTION prevent_mutation();

CREATE INDEX student_ai_allocation_latest_idx
  ON llm.student_ai_allocation (course_cohort_id, student_id, created_at DESC);

CREATE INDEX ai_call_log_course_user_idx
  ON llm.ai_call_log (course_cohort_id, user_id)
  WHERE user_id IS NOT NULL;
