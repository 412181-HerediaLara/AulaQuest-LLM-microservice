-- Cuaderno del alumno: tope diario antiabuso de interacciones con la key propia
-- (aprobado por Lucas el 2026-11-22). Hasta ahora lo fijaba solo el servicio
-- (llm.agent.notebook.student-key-daily-ceiling, 300). El ADMIN lo fija para la
-- organización y el docente, con su key, para el curso, nunca por encima del de
-- la organización. El DEFAULT 300 deja igual a una organización que ya guardó su
-- configuración; en el curso NULL toma lo de la organización.

ALTER TABLE llm.notebook_platform_settings
  ADD COLUMN student_key_daily_limit INT NOT NULL DEFAULT 300 CHECK (student_key_daily_limit > 0);

ALTER TABLE llm.notebook_course_settings
  ADD COLUMN student_key_daily_limit INT CHECK (student_key_daily_limit > 0);
