-- EP-11·H01: pedidos de generación de una evaluación y su estado. Tabla nueva: no toca ninguna
-- tabla anterior. El trabajo diferido la lee con FOR UPDATE SKIP LOCKED (índice status/next_attempt_at).
-- Las indicaciones libres del docente se guardan como dato y nunca se devuelven en el estado.
-- La clave de idempotencia es única por docente y curso-cohorte; request_hash detecta la misma clave
-- usada con otro pedido. El cupo diario por docente (tarea ref 4612) se cuenta sobre esta tabla.

CREATE TABLE generation_requests (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  course_cohort_id UUID NOT NULL,
  requested_by UUID NOT NULL,
  kind VARCHAR(12) NOT NULL CHECK (kind IN ('THEORY', 'PRACTICAL')),
  status VARCHAR(12) NOT NULL DEFAULT 'PENDING'
    CHECK (status IN ('PENDING', 'GENERATING', 'READY', 'FAILED')),
  total_questions INTEGER NOT NULL CHECK (total_questions > 0),
  type_percent JSONB NOT NULL,
  difficulty_percent JSONB NOT NULL,
  documents JSONB NOT NULL,
  focus_topic TEXT,
  instructions TEXT,
  seed BIGINT NOT NULL,
  idempotency_key UUID NOT NULL,
  request_hash VARCHAR(64) NOT NULL,
  attempts INTEGER NOT NULL DEFAULT 0 CHECK (attempts >= 0),
  next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  failure_code VARCHAR(40),
  failure_detail TEXT,
  request_id VARCHAR(200),
  traceparent VARCHAR(80),
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  started_at TIMESTAMPTZ,
  finished_at TIMESTAMPTZ,
  CONSTRAINT generation_requests_idempotency_uk
    UNIQUE (course_cohort_id, requested_by, idempotency_key),
  CHECK ((status IN ('READY', 'FAILED')) = (finished_at IS NOT NULL)),
  CHECK (status <> 'FAILED' OR failure_code IS NOT NULL)
);
CREATE INDEX generation_requests_claim_idx ON generation_requests (status, next_attempt_at);
CREATE INDEX generation_requests_owner_idx
  ON generation_requests (course_cohort_id, requested_by, created_at DESC);
