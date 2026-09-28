-- Biblioteca comunitaria de plantillas de evaluación (G03, H09).
-- Aditiva: guarda una foto (snapshot) de la rúbrica y del Golden Set publicados. No toca las
-- plantillas institucionales (rubric_families con scope = 'PLATFORM') ni ninguna consulta existente.

CREATE TABLE IF NOT EXISTS llm.evaluation_presets (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  title VARCHAR(180) NOT NULL CHECK (btrim(title) <> ''),
  description TEXT NOT NULL CHECK (btrim(description) <> ''),
  author_user_id UUID NOT NULL,
  author_name VARCHAR(120) NOT NULL CHECK (btrim(author_name) <> ''),
  visibility VARCHAR(16) NOT NULL CHECK (visibility IN ('PUBLIC', 'PRIVATE')),
  rubric_snapshot JSONB NOT NULL CHECK (jsonb_typeof(rubric_snapshot) = 'object'),
  suggested_user_prompt TEXT NOT NULL DEFAULT '',
  golden_set_snapshot JSONB CHECK (golden_set_snapshot IS NULL OR jsonb_typeof(golden_set_snapshot) = 'object'),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_evaluation_presets_author
  ON llm.evaluation_presets (author_user_id);
CREATE INDEX IF NOT EXISTS idx_evaluation_presets_visibility_created
  ON llm.evaluation_presets (visibility, created_at DESC);
