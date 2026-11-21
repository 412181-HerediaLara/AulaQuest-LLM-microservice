-- Cuaderno del alumno, sección "Cuaderno" del docente (aprobado por Lucas el
-- 2026-11-20): además de los topes de V293, el curso guarda el día y la hora
-- del reinicio de las preguntas, si el cuaderno está disponible, si el alumno
-- puede usar su propia key y el precio por pregunta. Solo rigen cuando el
-- curso responde con la key del docente; con la de la institución rige lo que
-- fija el ADMIN (V302). Solo columnas nuevas y nullables: un NULL toma lo de
-- la institución, así que las filas existentes no cambian. El reinicio usa las
-- mismas columnas que V302 (reset_day, reset_hour, reset_minute).
-- reset_day: WEEKLY 1..7 (1 = lunes, ISO); MONTHLY 1..28 o 0 = último día.

ALTER TABLE llm.notebook_course_settings
  ADD COLUMN notebook_enabled    BOOLEAN,
  ADD COLUMN student_key_enabled BOOLEAN,
  ADD COLUMN reset_day           SMALLINT,
  ADD COLUMN reset_hour          SMALLINT CHECK (reset_hour BETWEEN 0 AND 23),
  ADD COLUMN reset_minute        SMALLINT CHECK (reset_minute BETWEEN 0 AND 59),
  ADD COLUMN price_credits       BIGINT   CHECK (price_credits >= 0),
  ADD CONSTRAINT notebook_course_settings_reset_day_chk CHECK (
    reset_day IS NULL
    OR (interaction_period = 'WEEKLY'  AND reset_day BETWEEN 1 AND 7)
    OR (interaction_period = 'MONTHLY' AND reset_day BETWEEN 0 AND 28));
