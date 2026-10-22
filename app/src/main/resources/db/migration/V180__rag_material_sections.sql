-- Sección de Cursos de cada material (aprobado 2026-10-22). El @agente responde en lugares
-- públicos (canal del curso y foros), así que solo cita material de secciones abiertas para
-- todo el curso. COURSE_MATERIAL_PUBLISHED trae course_section_id; el listener lo guarda acá al
-- recibir el evento, sin pasar por la cola de ingesta. course_section_id NULL = material de la
-- cohorte, sin sección (abierto para todos). Un material sin fila tiene la sección desconocida
-- (se indexó antes de este cambio) y el agente no lo cita hasta completarla.
CREATE TABLE IF NOT EXISTS llm.rag_material_sections (
  course_cohort_id  UUID         NOT NULL,
  content_id        VARCHAR(255) NOT NULL,
  course_section_id UUID,
  updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
  PRIMARY KEY (course_cohort_id, content_id)
);
