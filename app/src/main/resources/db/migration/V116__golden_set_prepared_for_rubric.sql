-- El wizard de packs de rúbrica deriva un Golden Set (clona una versión
-- publicada a un nuevo borrador) para completar las claves de dimensión que
-- le falten. Esa relación "este borrador es para esta rúbrica, con estas
-- claves" se persiste acá en vez de viajar por query params del frontend:
-- así sobrevive a un refresh, a un link compartido o a volver más tarde.
-- prepared_dimension_keys es una foto congelada al momento de derivar (el
-- pack origen puede seguir en DRAFT y cambiar sus dimensiones después).
ALTER TABLE llm.golden_set_versions
  ADD COLUMN IF NOT EXISTS prepared_for_rubric_version_id UUID REFERENCES llm.rubric_version_v2(id),
  ADD COLUMN IF NOT EXISTS prepared_dimension_keys TEXT[],
  ADD COLUMN IF NOT EXISTS prepared_at TIMESTAMPTZ;
