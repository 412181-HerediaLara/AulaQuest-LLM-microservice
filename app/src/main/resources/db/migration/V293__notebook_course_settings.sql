-- Cuaderno del alumno: lo que fija el docente por curso (aprobado por Lucas el
-- 2026-11-18): topes de archivos propios y límite de interacciones por período.
-- Solo una tabla nueva: no cambia ninguna existente. Un NULL deja el default
-- de llm.agent.notebook.* / llm.agent.chat.* del servicio.

CREATE TABLE llm.notebook_course_settings (
  course_cohort_id   UUID        PRIMARY KEY,
  organization_id    UUID        NOT NULL,
  max_file_bytes     BIGINT      CHECK (max_file_bytes > 0),
  max_files          INT         CHECK (max_files > 0),
  interaction_limit  INT         CHECK (interaction_limit > 0),
  interaction_period VARCHAR(8)  CHECK (interaction_period IN ('DAILY', 'WEEKLY', 'MONTHLY')),
  updated_by         UUID        NOT NULL,
  updated_at         TIMESTAMPTZ NOT NULL DEFAULT now()
);
