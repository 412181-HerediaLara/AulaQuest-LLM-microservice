-- Alcance del tutor por unidad (HU 11990): además de la sección del material
-- (V180), Cursos informa su unidad de primer nivel y el orden de esa unidad.
-- Son atributos del material, no del archivo canónico, así que van junto a la
-- sección en llm.rag_material_sections. Nullable y sin backfill: el material
-- sin orden de unidad queda siempre visible hasta que Cursos lo republique.
ALTER TABLE llm.rag_material_sections
  ADD COLUMN IF NOT EXISTS unit_section_id UUID,
  ADD COLUMN IF NOT EXISTS unit_order INTEGER
    CONSTRAINT rag_material_sections_unit_order_check CHECK (unit_order >= 0);

-- Orden de la unidad del desafío: material de la cohorte por sección propia o
-- por sección de unidad (MaterialSectionRepository.findUnitOrder).
CREATE INDEX IF NOT EXISTS rag_material_sections_cohort_section_idx
  ON llm.rag_material_sections (course_cohort_id, course_section_id);
CREATE INDEX IF NOT EXISTS rag_material_sections_cohort_unit_section_idx
  ON llm.rag_material_sections (course_cohort_id, unit_section_id);
