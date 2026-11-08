-- Un golden set dado de baja (deleted_at, V11) ya no ocupa su nombre en el curso, como
-- hizo V115 con las rúbricas. Sin esto, dar de baja una rúbrica con sus casos y crear otra
-- con el mismo nombre chocaba contra un nombre que ya no se ve. No borra ni modifica datos.
DROP INDEX IF EXISTS llm.golden_set_families_course_name_unique;
CREATE UNIQUE INDEX IF NOT EXISTS golden_set_families_course_name_active_unique
  ON llm.golden_set_families (course_id, name)
  WHERE scope = 'COURSE' AND deleted_at IS NULL;
