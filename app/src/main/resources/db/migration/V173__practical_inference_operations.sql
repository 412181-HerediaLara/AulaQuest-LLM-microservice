-- Operaciones de inferencia pedidas por otros servicios (hoy Desafíos Prácticos, purpose
-- PRACTICAL_GRADER). Se persiste antes de despachar al proveedor. El pedido (request_payload)
-- se guarda solo mientras la operación está viva y se borra al terminar; la salida se purga
-- pasada output_expires_at y la marca de idempotencia se conserva 1 año (idempotency_expires_at).
-- Tabla nueva: no toca ninguna tabla anterior.
CREATE TABLE llm.inference_operations (
  caller_service VARCHAR(100) NOT NULL,
  course_cohort_id UUID NOT NULL,
  inference_id UUID NOT NULL,
  request_sha256 CHAR(64) NOT NULL,
  contract_version SMALLINT NOT NULL DEFAULT 1 CHECK (contract_version = 1),
  purpose VARCHAR(32) NOT NULL CHECK (purpose IN ('PRACTICAL_GRADER')),
  external_reference VARCHAR(255),
  status VARCHAR(16) NOT NULL CHECK (status IN
    ('ACCEPTED','WAITING','DISPATCHED','COMPLETED','FAILED','CANCELLED','OUTCOME_UNKNOWN')),
  waiting_reason VARCHAR(32) CHECK (waiting_reason IN
    ('BUDGET_EXHAUSTED','COURSE_MODE_UNAVAILABLE','MODEL_UNAVAILABLE')),
  failure_reason VARCHAR(32) CHECK (failure_reason IN
    ('SCHEMA_INVALID','OUTPUT_TRUNCATED','MODEL_UNAVAILABLE','PROVIDER_ERROR','INTERNAL_ERROR')),
  failure_detail VARCHAR(500),
  request_payload JSONB,
  estimated_usd NUMERIC(16,8) NOT NULL CHECK (estimated_usd >= 0),
  output_raw_text TEXT,
  output_schema_valid BOOLEAN,
  output_schema_errors JSONB,
  output_purged_at TIMESTAMPTZ,
  finish_reason VARCHAR(16) CHECK (finish_reason IN ('STOP','LENGTH','CONTENT_FILTER','ERROR')),
  cost_state VARCHAR(12) NOT NULL DEFAULT 'NOT_CHARGED'
    CHECK (cost_state IN ('NOT_CHARGED','CHARGED','UNCERTAIN')),
  cost_usd NUMERIC(16,8) CHECK (cost_usd >= 0),
  cost_measurement VARCHAR(20) CHECK (cost_measurement IN ('PROVIDER_REPORTED','ESTIMATED')),
  usage_input_tokens INTEGER CHECK (usage_input_tokens >= 0),
  usage_output_tokens INTEGER CHECK (usage_output_tokens >= 0),
  usage_measurement VARCHAR(20) CHECK (usage_measurement IN ('PROVIDER_REPORTED','ESTIMATED')),
  model_provider VARCHAR(60),
  model_id VARCHAR(120),
  model_configuration_version VARCHAR(60),
  request_id VARCHAR(200),
  traceparent VARCHAR(80),
  lease_until TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  dispatched_at TIMESTAMPTZ,
  completed_at TIMESTAMPTZ,
  output_expires_at TIMESTAMPTZ,
  idempotency_expires_at TIMESTAMPTZ NOT NULL,
  PRIMARY KEY (caller_service, course_cohort_id, inference_id),
  CHECK (cost_state = 'NOT_CHARGED' OR (cost_usd IS NOT NULL AND cost_measurement IS NOT NULL)),
  CHECK (status NOT IN ('COMPLETED','FAILED','CANCELLED') OR request_payload IS NULL),
  CHECK ((status IN ('COMPLETED','FAILED','CANCELLED')) = (completed_at IS NOT NULL))
);
CREATE INDEX inference_operations_claim_idx
  ON llm.inference_operations (status, lease_until)
  WHERE status IN ('ACCEPTED','WAITING','OUTCOME_UNKNOWN');
CREATE INDEX inference_operations_purge_idx
  ON llm.inference_operations (output_expires_at)
  WHERE output_purged_at IS NULL AND output_raw_text IS NOT NULL;
