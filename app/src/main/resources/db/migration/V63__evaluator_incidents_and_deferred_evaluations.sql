-- V63__evaluator_incidents_and_deferred_evaluations.sql
-- US #369: un intento que no se pudo evaluar queda registrado para reintentarlo, y una caída del
-- evaluador se registra como un único incidente, sin importar cuántos intentos afecte.

CREATE TABLE IF NOT EXISTS llm.evaluator_incidents (
  id UUID PRIMARY KEY,
  status VARCHAR(32) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'RESOLVED')),
  reason_code VARCHAR(64) NOT NULL,
  deployment_id UUID,
  opened_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  resolved_at TIMESTAMPTZ,
  CHECK ((status = 'OPEN' AND resolved_at IS NULL)
      OR (status = 'RESOLVED' AND resolved_at IS NOT NULL))
);

-- A lo sumo un incidente abierto a la vez: una caída genera un solo aviso, aunque dos
-- diferimientos concurrentes intenten abrirlo.
CREATE UNIQUE INDEX IF NOT EXISTS uq_evaluator_incidents_open
  ON llm.evaluator_incidents ((status)) WHERE status = 'OPEN';

CREATE TABLE IF NOT EXISTS llm.deferred_evaluations (
  attempt_id UUID PRIMARY KEY,
  course_cohort_id UUID NOT NULL,
  learner_id UUID NOT NULL,
  -- Se guarda solo mientras haga falta para reintentar: al terminar la fila se pone en NULL.
  transcript JSONB,
  retry_count INT NOT NULL DEFAULT 0 CHECK (retry_count >= 0),
  max_retries INT NOT NULL DEFAULT 5 CHECK (max_retries > 0),
  state VARCHAR(32) NOT NULL DEFAULT 'DEFERRED'
    CHECK (state IN ('DEFERRED', 'RUNNING', 'COMPLETED', 'RETRY_EXHAUSTED')),
  last_reason VARCHAR(64) NOT NULL,
  last_attempt_at TIMESTAMPTZ,
  next_retry_at TIMESTAMPTZ,
  incident_id UUID REFERENCES llm.evaluator_incidents(id) ON DELETE SET NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CHECK (state NOT IN ('COMPLETED', 'RETRY_EXHAUSTED') OR transcript IS NULL),
  CHECK (state IN ('COMPLETED', 'RETRY_EXHAUSTED') OR transcript IS NOT NULL)
);

CREATE INDEX IF NOT EXISTS idx_deferred_evaluations_due
  ON llm.deferred_evaluations (state, next_retry_at);

CREATE INDEX IF NOT EXISTS idx_deferred_evaluations_cohort
  ON llm.deferred_evaluations (course_cohort_id);

CREATE INDEX IF NOT EXISTS idx_deferred_evaluations_incident
  ON llm.deferred_evaluations (incident_id) WHERE incident_id IS NOT NULL;
