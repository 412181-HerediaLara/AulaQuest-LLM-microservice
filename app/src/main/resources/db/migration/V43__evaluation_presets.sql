-- Plantillas de evaluación (evaluation presets)
-- Permiten publicar y clonar presets de evaluación (rúbrica + golden set) entre cursos

CREATE TABLE IF NOT EXISTS llm.evaluation_presets (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  curso_cohorte_id UUID NOT NULL,
  name VARCHAR(200) NOT NULL,
  description TEXT,
  visibility VARCHAR(16) NOT NULL CHECK (visibility IN ('PRIVATE', 'COURSE', 'INSTITUTIONAL')) DEFAULT 'PRIVATE',
  rubric_version_id UUID NOT NULL REFERENCES llm.rubric_version_v2(id) ON DELETE RESTRICT,
  golden_set_version_id UUID NOT NULL REFERENCES llm.golden_set_versions(id) ON DELETE RESTRICT,
  created_by_user_id UUID NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_evaluation_presets_curso_cohorte
  ON llm.evaluation_presets(curso_cohorte_id);

CREATE INDEX IF NOT EXISTS idx_evaluation_presets_visibility
  ON llm.evaluation_presets(visibility);

CREATE INDEX IF NOT EXISTS idx_evaluation_presets_rubric_version
  ON llm.evaluation_presets(rubric_version_id);

CREATE INDEX IF NOT EXISTS idx_evaluation_presets_golden_set_version
  ON llm.evaluation_presets(golden_set_version_id);

-- Trigger para actualizar updated_at automáticamente
CREATE OR REPLACE FUNCTION update_updated_at_column() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  NEW.updated_at = now();
  RETURN NEW;
END;
$$;

CREATE TRIGGER evaluation_presets_updated_at BEFORE UPDATE ON llm.evaluation_presets
  FOR EACH ROW EXECUTE FUNCTION update_updated_at_column();