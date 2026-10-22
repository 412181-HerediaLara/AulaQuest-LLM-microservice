-- Trabajos del asistente del evaluador del tutor: prompt detallado (PROMPT_DRAFT) y
-- golden set asistido (GOLDEN_SET_PROPOSAL). El API Gateway corta a los 3 s, así que se
-- piden con 202 y se consultan por id; un worker los toma con FOR UPDATE SKIP LOCKED.
-- La entrada (prompt del docente y rúbricas) se borra al terminar y la fila completa se
-- purga a los 7 días de cerrada. Tabla nueva: no toca ninguna tabla anterior.
CREATE TABLE llm.evaluator_authoring_jobs (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  course_cohort_id UUID NOT NULL,
  requested_by UUID,
  kind VARCHAR(24) NOT NULL
    CHECK (kind IN ('PROMPT_DRAFT', 'GOLDEN_SET_PROPOSAL')),
  status VARCHAR(12) NOT NULL DEFAULT 'QUEUED'
    CHECK (status IN ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED')),
  input JSONB,
  result JSONB,
  idempotency_key UUID NOT NULL,
  request_hash VARCHAR(64) NOT NULL,
  attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts >= 0),
  lease_until TIMESTAMPTZ,
  failure_code VARCHAR(40),
  request_id VARCHAR(200),
  traceparent VARCHAR(80),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  finished_at TIMESTAMPTZ,
  CONSTRAINT evaluator_authoring_jobs_idempotency_uk
    UNIQUE (course_cohort_id, kind, idempotency_key),
  CHECK ((status IN ('COMPLETED', 'FAILED')) = (finished_at IS NOT NULL)),
  CHECK (status <> 'FAILED' OR failure_code IS NOT NULL),
  CHECK (status <> 'COMPLETED' OR result IS NOT NULL)
);
CREATE INDEX evaluator_authoring_jobs_claim_idx
  ON llm.evaluator_authoring_jobs (status, lease_until);
CREATE INDEX evaluator_authoring_jobs_purge_idx
  ON llm.evaluator_authoring_jobs (finished_at)
  WHERE finished_at IS NOT NULL;
