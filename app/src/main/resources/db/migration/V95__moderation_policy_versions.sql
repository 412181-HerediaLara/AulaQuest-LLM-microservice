-- V95__moderation_policy_versions.sql
-- MOD-H10a (EP-08): versiones de la politica de moderacion y su registro de activaciones. Diseno
-- aprobado por Disca el 2026-10-11.
--   moderation_policy_versions     una fila por version de politica, inmutable. Guarda lo que decide en
--                                  produccion (umbrales por proveedor y severidad por categoria del
--                                  proveedor), el mapa categoria del corpus -> severidad (de ahi sale
--                                  policy_hash, el mismo que ata los examenes de moderation_exam_results)
--                                  y el mapa categoria del corpus -> categoria del proveedor que une
--                                  ambos. Queda pareada con una version del golden.
--   moderation_policy_activations  registro append-only de activaciones y vueltas atras. La politica
--                                  activa es la ultima fila por seq; sin filas rige el application.yml.
-- Volver atras no borra: inserta otra fila (ROLLBACK) que apunta a una version anterior.
-- El servicio asigna el numero de version y valida la version vigente (409) bajo
-- pg_advisory_xact_lock, igual que el corpus (V84): dos admins a la vez no se pisan.
-- La severidad se guarda como BAJA/MEDIA/ALTA, igual que el resto de la moderacion; en el cable viaja
-- como LOW/MEDIUM/HIGH. Sin texto de mensajes: ni aqui ni en logs ni en eventos.

CREATE TABLE llm.moderation_policy_versions (
  version INT PRIMARY KEY CHECK (version >= 1),
  policy_hash CHAR(64) NOT NULL,
  corpus_policy JSONB NOT NULL CHECK (jsonb_typeof(corpus_policy) = 'object'),
  provider_thresholds JSONB NOT NULL CHECK (jsonb_typeof(provider_thresholds) = 'object'),
  provider_categories JSONB NOT NULL CHECK (jsonb_typeof(provider_categories) = 'object'),
  category_map JSONB NOT NULL CHECK (jsonb_typeof(category_map) = 'object'),
  golden_version INT NOT NULL REFERENCES llm.moderation_golden_versions (version),
  parent_version INT REFERENCES llm.moderation_policy_versions (version),
  reason TEXT NOT NULL CHECK (length(btrim(reason)) > 0),
  actor UUID NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_moderation_policy_versions_hash
  ON llm.moderation_policy_versions (policy_hash);

CREATE TABLE llm.moderation_policy_activations (
  seq BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  policy_version INT NOT NULL REFERENCES llm.moderation_policy_versions (version),
  previous_version INT REFERENCES llm.moderation_policy_versions (version),
  action VARCHAR(10) NOT NULL CHECK (action IN ('ACTIVATE', 'ROLLBACK')),
  actor UUID NOT NULL,
  reason TEXT NOT NULL CHECK (length(btrim(reason)) > 0),
  exception_reason TEXT CHECK (exception_reason IS NULL OR length(btrim(exception_reason)) > 0),
  idempotency_key VARCHAR(128) UNIQUE CHECK (length(btrim(idempotency_key)) > 0),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CONSTRAINT moderation_policy_activations_rollback_has_previous
    CHECK (action = 'ACTIVATE' OR previous_version IS NOT NULL),
  CONSTRAINT moderation_policy_activations_changes_version
    CHECK (previous_version IS NULL OR previous_version <> policy_version)
);

CREATE TRIGGER moderation_policy_versions_append_only
  BEFORE UPDATE OR DELETE ON llm.moderation_policy_versions
  FOR EACH ROW EXECUTE FUNCTION prevent_mutation();

CREATE TRIGGER moderation_policy_activations_append_only
  BEFORE UPDATE OR DELETE ON llm.moderation_policy_activations
  FOR EACH ROW EXECUTE FUNCTION prevent_mutation();
