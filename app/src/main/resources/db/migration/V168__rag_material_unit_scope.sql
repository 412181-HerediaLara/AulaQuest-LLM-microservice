-- Alcance del tutor por unidad (HU 11990): Cursos informa la sección del material,
-- su unidad de primer nivel y el orden de esa unidad. Son atributos del material
-- (vínculo), no del archivo canónico. Nullable y sin backfill: el material ya
-- indexado queda siempre visible hasta que Cursos lo republique.
ALTER TABLE llm.rag_material_documents
  ADD COLUMN IF NOT EXISTS course_section_id UUID,
  ADD COLUMN IF NOT EXISTS unit_section_id UUID,
  ADD COLUMN IF NOT EXISTS unit_order INTEGER
    CONSTRAINT rag_material_documents_unit_order_check CHECK (unit_order >= 0);

ALTER TABLE llm.rag_ingestion_jobs
  ADD COLUMN IF NOT EXISTS course_section_id UUID,
  ADD COLUMN IF NOT EXISTS unit_section_id UUID,
  ADD COLUMN IF NOT EXISTS unit_order INTEGER
    CONSTRAINT rag_ingestion_jobs_unit_order_check CHECK (unit_order >= 0);

-- Orden de la unidad del desafío: vínculo activo de la cohorte por sección
-- propia o por sección de unidad (RagDocumentRepository.findUnitOrder).
CREATE INDEX IF NOT EXISTS rag_material_documents_cohort_section_idx
  ON llm.rag_material_documents (course_cohort_id, course_section_id) WHERE active;
CREATE INDEX IF NOT EXISTS rag_material_documents_cohort_unit_section_idx
  ON llm.rag_material_documents (course_cohort_id, unit_section_id) WHERE active;
