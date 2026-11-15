-- Ventana de disponibilidad de cada sección de Cursos (SDD 18, aprobado 2026-11-15). Llega por
-- courses.events: COURSE_SECTION_AVAILABILITY_CHANGED y los campos available_from/available_until
-- de COURSE_MATERIAL_PUBLISHED. Una fila por sección con ventana; sin fila = sin restricción.
-- available_from es inclusivo y available_until exclusivo; un extremo NULL no limita. changed_at
-- viene del evento y descarta los que llegan fuera de orden. Las lecturas del RAG comparan la
-- ventana contra now() en cada consulta, sin job ni caché.
CREATE TABLE llm.rag_section_availability (
  course_cohort_id  UUID        NOT NULL,
  course_section_id UUID        NOT NULL,
  available_from    TIMESTAMPTZ,
  available_until   TIMESTAMPTZ,
  changed_at        TIMESTAMPTZ NOT NULL,
  organization_id   UUID,
  PRIMARY KEY (course_cohort_id, course_section_id)
);

CREATE INDEX idx_rag_section_availability_org_course
  ON llm.rag_section_availability (organization_id, course_cohort_id);

-- Mismo criterio que el resto de las tablas rag_* (V196, V223): la organización se completa desde
-- el dueño del curso y toda fila nueva tiene que traerla.
CREATE TRIGGER fill_organization_id
  BEFORE INSERT ON llm.rag_section_availability
  FOR EACH ROW EXECUTE FUNCTION llm.fill_organization_id('course_cohort_id');

CREATE TRIGGER zz_require_organization_id
  BEFORE INSERT OR UPDATE OF organization_id ON llm.rag_section_availability
  FOR EACH ROW EXECUTE FUNCTION llm.require_organization_id();
