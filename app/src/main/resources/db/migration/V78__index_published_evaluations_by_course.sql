-- V78__index_published_evaluations_by_course.sql
-- US #4998: Índice para el listado docente de evaluaciones por curso
CREATE INDEX IF NOT EXISTS idx_published_evaluations_course_date
  ON llm.published_evaluations (course_cohort_id, created_at DESC);
