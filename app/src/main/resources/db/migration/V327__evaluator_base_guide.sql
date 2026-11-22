-- Evaluador sostenible (B1): guía base del evaluador, versionada por organización.
-- La versión de plataforma (semilla) vive en resources/platform-skills; cada organización guarda sus versiones
-- (texto, número, autor, fecha, motivo y hash). Una versión nunca se modifica: volver a una anterior crea una nueva.
-- Cada calibración congela la versión con la que se certificó (la que ven A, B y el árbitro al certificar y al evaluar).
-- Sigue la convención de organización del servicio (V221/V298): organization_id obligatorio.
-- Número definitivo V311 (reparto del plan de ejecución del evaluador sostenible).

CREATE TABLE llm.evaluator_base_guide_versions (
  id              UUID        PRIMARY KEY,
  organization_id UUID        NOT NULL,
  version         INTEGER     NOT NULL CHECK (version >= 1),
  -- PLATFORM: copia de la semilla al congelar sin versiones propias; ORGANIZATION: editada; REVERT: vuelta a una anterior.
  source          TEXT        NOT NULL CHECK (source IN ('PLATFORM', 'ORGANIZATION', 'REVERT')),
  body            TEXT        NOT NULL CHECK (length(btrim(body)) BETWEEN 1 AND 20000),
  content_hash    TEXT        NOT NULL CHECK (content_hash ~ '^[0-9a-f]{64}$'),
  reason          TEXT        NOT NULL CHECK (length(btrim(reason)) BETWEEN 1 AND 500),
  created_by      UUID,
  reverted_from   INTEGER,
  floor_changed   BOOLEAN     NOT NULL DEFAULT FALSE,
  created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (organization_id, version),
  CHECK ((source = 'REVERT') = (reverted_from IS NOT NULL)),
  CHECK (source = 'PLATFORM' OR created_by IS NOT NULL)
);

COMMENT ON TABLE llm.evaluator_base_guide_versions IS
  'Versiones inmutables de la guía base del evaluador, por organización.';

CREATE TRIGGER evaluator_base_guide_versions_immutable BEFORE UPDATE OR DELETE ON llm.evaluator_base_guide_versions
  FOR EACH ROW EXECUTE FUNCTION llm.prevent_mutation();

-- Versión que congeló cada calibración: es la que evalúa mientras esa calibración gobierne.
CREATE TABLE llm.calibration_base_guides (
  calibration_run_id UUID    PRIMARY KEY REFERENCES llm.calibration_runs(id),
  organization_id    UUID    NOT NULL,
  guide_version_id   UUID    NOT NULL REFERENCES llm.evaluator_base_guide_versions(id),
  version            INTEGER NOT NULL,
  content_hash       TEXT    NOT NULL CHECK (content_hash ~ '^[0-9a-f]{64}$'),
  created_at         TIMESTAMPTZ NOT NULL DEFAULT now()
);

COMMENT ON TABLE llm.calibration_base_guides IS
  'Versión de la guía base con la que se certificó cada calibración.';
