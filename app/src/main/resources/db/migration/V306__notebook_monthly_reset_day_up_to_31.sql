-- Cuaderno del alumno: el reinicio mensual puede caer del 1 al 31 (aprobado por
-- Lucas el 2026-11-21). En un mes más corto rige su último día (el 31 cae el 30
-- de abril y el 28 o 29 de febrero). El 0 sigue siendo el último día. Solo
-- amplía los CHECK de V303 y V304: ninguna fila cambia.

ALTER TABLE llm.notebook_platform_settings
  DROP CONSTRAINT notebook_platform_reset_day_chk,
  ADD CONSTRAINT notebook_platform_reset_day_chk CHECK (
       (interaction_period = 'DAILY' AND reset_day IS NULL)
    OR (interaction_period = 'WEEKLY' AND reset_day BETWEEN 1 AND 7)
    OR (interaction_period = 'MONTHLY' AND reset_day BETWEEN 0 AND 31));

ALTER TABLE llm.notebook_course_settings
  DROP CONSTRAINT notebook_course_settings_reset_day_chk,
  ADD CONSTRAINT notebook_course_settings_reset_day_chk CHECK (
    reset_day IS NULL
    OR (interaction_period = 'WEEKLY'  AND reset_day BETWEEN 1 AND 7)
    OR (interaction_period = 'MONTHLY' AND reset_day BETWEEN 0 AND 31));
