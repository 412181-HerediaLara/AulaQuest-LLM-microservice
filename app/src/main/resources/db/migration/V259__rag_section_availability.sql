-- Disponibilidad RAG por ventana de sección (SDD 18, decisión D5). Una fila por sección de Cursos
-- con su ventana de publicación; NULL en un extremo = sin límite de ese lado. Antes de
-- `available_from` la sección está cerrada, igual que desde `available_until` (D2). Las filas se
-- actualizan por COURSE_SECTION_AVAILABILITY_CHANGED y por COURSE_MATERIAL_PUBLISHED cuando trae la
-- ventana. La columna organization_id se completa desde el dueño del curso (fill_organization_id,
-- V196) y se exige en filas nuevas (require_organization_id, V223); esas migraciones ya corrieron,
-- así que los triggers se crean acá explícitamente.
CREATE TABLE llm.rag_section_availability (
  course_cohort_id UUID        NOT NULL,
  section_id       UUID        NOT NULL,
  available_from   TIMESTAMPTZ,
  available_until  TIMESTAMPTZ,
  organization_id  UUID,
  updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
  PRIMARY KEY (course_cohort_id, section_id)
);

CREATE INDEX IF NOT EXISTS idx_rag_section_availability_org_course
  ON llm.rag_section_availability (organization_id, course_cohort_id);

CREATE TRIGGER fill_organization_id
  BEFORE INSERT ON llm.rag_section_availability
  FOR EACH ROW EXECUTE FUNCTION llm.fill_organization_id('course_cohort_id');

CREATE TRIGGER zz_require_organization_id
  BEFORE INSERT OR UPDATE OF organization_id ON llm.rag_section_availability
  FOR EACH ROW EXECUTE FUNCTION llm.require_organization_id();

COMMENT ON TABLE llm.rag_section_availability IS
  'Publication window of each course section; a section is closed before available_from and from available_until.';
COMMENT ON COLUMN llm.rag_section_availability.organization_id IS
  'Owning organization, derived from the course owner; NULL when the course has no registered owner.';
