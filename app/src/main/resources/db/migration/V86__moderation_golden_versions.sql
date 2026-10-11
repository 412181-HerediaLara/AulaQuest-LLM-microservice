-- V86__moderation_golden_versions.sql
-- MOD-H12 (EP-08): golden set versionado e inmutable, y resultados de examen por (politica, golden).
-- Diseno en docs/02-arquitectura-y-plataforma/12-moderacion-golden-coherente.md.
--   moderation_golden_versions       una fila por version del golden: hash de sus etiquetas, padre, motivo,
--                                    autor y diff contra la version anterior. La v1 es la semilla.
--   moderation_golden_version_cases  foto completa del golden en cada version (los textos no cambian).
--   moderation_exam_results          resultado de un examen, atado a (policy_hash, golden_version).
-- Las tres son append-only (prevent_mutation, igual que moderation_corpus_audit): una version guardada,
-- su foto y un examen no se modifican ni se borran. La severidad se guarda como BAJA/MEDIA/ALTA, igual
-- que moderation_corpus_cases y moderation_decisions; en el cable viaja como LOW/MEDIUM/HIGH.
-- El texto vive aqui pero nunca en logs, eventos ni mensajes de error.

CREATE TABLE llm.moderation_golden_versions (
  version INT PRIMARY KEY CHECK (version >= 1),
  labels_hash CHAR(64) NOT NULL,
  parent_version INT REFERENCES llm.moderation_golden_versions (version),
  reason TEXT NOT NULL CHECK (length(btrim(reason)) > 0),
  actor UUID,
  case_count INT NOT NULL CHECK (case_count >= 0),
  diff JSONB NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(diff) = 'array'),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CONSTRAINT moderation_golden_versions_actor_required
    CHECK (version = 1 OR actor IS NOT NULL)
);

CREATE TABLE llm.moderation_golden_version_cases (
  golden_version INT NOT NULL REFERENCES llm.moderation_golden_versions (version),
  case_ref VARCHAR(20) NOT NULL,
  candidate TEXT NOT NULL CHECK (char_length(candidate) BETWEEN 1 AND 4096),
  context JSONB NOT NULL DEFAULT '[]'::jsonb
    CHECK (jsonb_typeof(context) = 'array' AND jsonb_array_length(context) <= 3),
  category VARCHAR(40) NOT NULL,
  expected_severity VARCHAR(5) NOT NULL CHECK (expected_severity IN ('BAJA', 'MEDIA', 'ALTA')),
  expected_block BOOLEAN NOT NULL,
  doubtful BOOLEAN NOT NULL DEFAULT FALSE,
  notes TEXT,
  second_annotation VARCHAR(5) CHECK (second_annotation IN ('BAJA', 'MEDIA', 'ALTA')),
  PRIMARY KEY (golden_version, case_ref),
  CONSTRAINT moderation_golden_block_matches_severity
    CHECK (expected_block = (expected_severity <> 'BAJA'))
);

CREATE TABLE llm.moderation_exam_results (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  policy_hash CHAR(64) NOT NULL,
  golden_version INT NOT NULL REFERENCES llm.moderation_golden_versions (version),
  provider VARCHAR(40) NOT NULL,
  cases INT NOT NULL CHECK (cases >= 0),
  blocking INT NOT NULL CHECK (blocking >= 0),
  blocked INT NOT NULL CHECK (blocked >= 0),
  severity_hits INT NOT NULL CHECK (severity_hits >= 0),
  false_positives JSONB NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(false_positives) = 'array'),
  missed_blocks JSONB NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(missed_blocks) = 'array'),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_moderation_exam_results_pair
  ON llm.moderation_exam_results (policy_hash, golden_version, created_at);

CREATE TRIGGER moderation_golden_versions_append_only
  BEFORE UPDATE OR DELETE ON llm.moderation_golden_versions
  FOR EACH ROW EXECUTE FUNCTION prevent_mutation();

CREATE TRIGGER moderation_golden_version_cases_append_only
  BEFORE UPDATE OR DELETE ON llm.moderation_golden_version_cases
  FOR EACH ROW EXECUTE FUNCTION prevent_mutation();

CREATE TRIGGER moderation_exam_results_append_only
  BEFORE UPDATE OR DELETE ON llm.moderation_exam_results
  FOR EACH ROW EXECUTE FUNCTION prevent_mutation();
