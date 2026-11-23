-- Cuaderno del alumno: con qué key quiere que le responda, la del curso o la
-- propia (aprobado por Lucas el 2026-11-22). Solo una tabla nueva: no cambia
-- ninguna existente. Sin fila rige STUDENT, que es lo que hacía hasta ahora el
-- cuaderno cuando el alumno tenía una key del proveedor del curso.

CREATE TABLE llm.notebook_key_preference (
  organization_id  UUID        NOT NULL,
  course_cohort_id UUID        NOT NULL,
  student_id       UUID        NOT NULL,
  key_source       VARCHAR(8)  NOT NULL CHECK (key_source IN ('COURSE', 'STUDENT')),
  updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (organization_id, course_cohort_id, student_id)
);
