-- Interacciones del alumno con el cuaderno por curso, período y carril
-- (aprobado por Lucas el 2026-11-18). Reemplaza la cuota en memoria de
-- QuotaRegistry para el cuaderno y su chat: sobrevive reinicios, sirve con
-- varias réplicas y es por curso. El carril COURSE es el límite que fija el
-- docente; STUDENT_KEY es el techo antiabuso de quien responde con su propia
-- key, que no cobra créditos pero sigue gastando embedding y moderación de la
-- plataforma. El consumo es atómico (INSERT ... ON CONFLICT ... WHERE used <
-- límite). El tipo de período es parte de la clave: si el docente lo cambia,
-- el período nuevo se cuenta desde cero. Solo una tabla nueva.

CREATE TABLE llm.agent_chat_interaction_usage (
  course_cohort_id UUID        NOT NULL,
  learner_id       UUID        NOT NULL,
  period           VARCHAR(8)  NOT NULL CHECK (period IN ('DAILY', 'WEEKLY', 'MONTHLY')),
  period_start     DATE        NOT NULL,
  lane             VARCHAR(12) NOT NULL DEFAULT 'COURSE' CHECK (lane IN ('COURSE', 'STUDENT_KEY')),
  organization_id  UUID        NOT NULL,
  used             INT         NOT NULL DEFAULT 0 CHECK (used >= 0),
  updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (course_cohort_id, learner_id, period, period_start, lane)
);
