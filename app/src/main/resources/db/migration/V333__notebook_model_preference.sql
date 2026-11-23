-- Cuaderno del alumno: modelo que eligió entre los que el curso fijó para el
-- proveedor de su key. Solo una tabla nueva: no cambia ninguna existente. Sin
-- fila rige el modelo por defecto (el del curso, o el primero fijado).
CREATE TABLE llm.notebook_model_preference (
  organization_id  UUID        NOT NULL,
  course_cohort_id UUID        NOT NULL,
  student_id       UUID        NOT NULL,
  deployment_id    UUID        NOT NULL REFERENCES llm.model_deployments (id) ON DELETE CASCADE,
  updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (organization_id, course_cohort_id, student_id)
);
