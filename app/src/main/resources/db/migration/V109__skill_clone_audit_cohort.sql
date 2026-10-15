-- V59 (Carril A, Fase 5, H5): cohorte del clon en la auditoría de clones.
-- Habilita la propagación cross-cohorte por clon: cada fila de auditoría registra
-- la cohorte (curso/cohorte) en la que vive el clon, para marcarlo y notificar al
-- autor en SU ámbito, y no en la cohorte del incidente. Incremental sobre V58; no
-- modifica migraciones aplicadas. Aditiva y no destructiva: las filas previas y el
-- flujo de auditoría manual de clon (saveCloneAudit) siguen válidos con NULL.
--
-- `course_id` en llm.evaluator_skill_catalog_courses ES el curso/cohorte (V81:2),
-- por eso la columna es UUID sin FK a otro tema (aislamiento de persistencia).

ALTER TABLE llm.evaluator_skill_clone_audits
  ADD COLUMN IF NOT EXISTS course_cohort_id UUID;

-- Resolución de auditorías por cohorte (consulta operativa y del review).
CREATE INDEX IF NOT EXISTS evaluator_skill_clone_audits_cohort_idx
  ON llm.evaluator_skill_clone_audits
     (course_cohort_id, clone_skill_version_id, flagged_at DESC)
  WHERE course_cohort_id IS NOT NULL;
