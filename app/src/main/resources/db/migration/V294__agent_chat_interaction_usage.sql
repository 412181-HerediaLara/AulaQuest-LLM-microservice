-- Interacciones del alumno con el cuaderno por curso y período (aprobado por
-- Lucas el 2026-11-18). Reemplaza la cuota en memoria de QuotaRegistry para el
-- cuaderno y su chat: sobrevive reinicios, sirve con varias réplicas y es por
-- curso. El consumo es atómico (INSERT ... ON CONFLICT ... WHERE used < límite).
-- Solo una tabla nueva: no cambia ninguna existente.

CREATE TABLE llm.agent_chat_interaction_usage (
  course_cohort_id UUID        NOT NULL,
  learner_id       UUID        NOT NULL,
  period_start     DATE        NOT NULL,
  organization_id  UUID        NOT NULL,
  used             INT         NOT NULL DEFAULT 0 CHECK (used >= 0),
  updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (course_cohort_id, learner_id, period_start)
);
