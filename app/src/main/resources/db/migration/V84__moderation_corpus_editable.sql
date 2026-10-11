-- V84__moderation_corpus_editable.sql
-- MOD-H09 (EP-08): corpus de moderación editable por el ADMIN. Diseño aprobado en
-- docs/02-arquitectura-y-plataforma/11-moderacion-corpus-editable.md.
--   moderation_corpus_cases  estado vigente de los casos (calibration set y golden set).
--   moderation_corpus_audit  historia append-only: quién, cuándo, por qué, antes y después.
-- La versión 1 del corpus es la semilla (SEED); cada cambio del ADMIN sube corpus_version en 1.
-- El servicio calcula la versión nueva bajo pg_advisory_xact_lock para que dos ediciones
-- concurrentes no reciban el mismo número. Las categorías las valida el dominio (son 12 fijas);
-- no hay CHECK por categoría para no atar una migración a cada categoría nueva.
-- Corpus sintético: el texto vive aquí pero nunca en logs, eventos ni mensajes de error.

CREATE TABLE llm.moderation_corpus_cases (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  case_ref VARCHAR(20) NOT NULL,
  dataset VARCHAR(12) NOT NULL CHECK (dataset IN ('CALIBRATION', 'GOLDEN')),
  candidate TEXT NOT NULL CHECK (char_length(candidate) BETWEEN 1 AND 4096),
  candidate_normalized TEXT NOT NULL,
  context JSONB NOT NULL DEFAULT '[]'::jsonb
    CHECK (jsonb_typeof(context) = 'array' AND jsonb_array_length(context) <= 3),
  category VARCHAR(40) NOT NULL,
  expected_severity VARCHAR(5) NOT NULL CHECK (expected_severity IN ('BAJA', 'MEDIA', 'ALTA')),
  expected_block BOOLEAN NOT NULL,
  doubtful BOOLEAN NOT NULL DEFAULT FALSE,
  notes TEXT,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CONSTRAINT moderation_corpus_block_matches_severity
    CHECK (expected_block = (expected_severity <> 'BAJA')),
  CONSTRAINT uq_moderation_corpus_case_ref UNIQUE (dataset, case_ref)
);

CREATE INDEX idx_moderation_corpus_cases_category
  ON llm.moderation_corpus_cases (dataset, category);

CREATE TABLE llm.moderation_corpus_audit (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  corpus_version INT NOT NULL CHECK (corpus_version >= 1),
  action VARCHAR(10) NOT NULL CHECK (action IN ('SEED', 'CREATE', 'UPDATE', 'DELETE')),
  case_id UUID NOT NULL,
  case_ref VARCHAR(20) NOT NULL,
  dataset VARCHAR(12) NOT NULL CHECK (dataset IN ('CALIBRATION', 'GOLDEN')),
  actor UUID,
  reason TEXT NOT NULL CHECK (length(btrim(reason)) > 0),
  before_data JSONB,
  after_data JSONB,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CONSTRAINT moderation_corpus_audit_actor_required
    CHECK (action = 'SEED' OR actor IS NOT NULL)
);

CREATE INDEX idx_moderation_corpus_audit_version
  ON llm.moderation_corpus_audit (corpus_version DESC, created_at DESC);

CREATE TRIGGER moderation_corpus_audit_append_only
  BEFORE UPDATE OR DELETE ON llm.moderation_corpus_audit
  FOR EACH ROW EXECUTE FUNCTION prevent_mutation();
