-- Provider HTTP 413 / context-length rejections become their own terminal class
-- (REQUEST_TOO_LARGE) instead of the generic PROVIDER_ERROR, and every deployment
-- can carry an explicit request size limit for the pre-call guard.
--
-- Additive only: existing rows keep their values (no backfill), the new column is
-- nullable and NULL means "no limit configured for this deployment". No defaults invented.
--
-- Rollback (manual, only if no row uses the new value yet):
--   ALTER TABLE llm.model_deployments DROP COLUMN max_request_tokens;
--   ALTER TABLE llm.inference_operations DROP CONSTRAINT inference_operations_failure_reason_check;
--   ALTER TABLE llm.inference_operations ADD CONSTRAINT inference_operations_failure_reason_check
--     CHECK (failure_reason IN ('SCHEMA_INVALID','OUTPUT_TRUNCATED','MODEL_UNAVAILABLE','PROVIDER_ERROR',
--       'INTERNAL_ERROR'));
ALTER TABLE llm.inference_operations
  DROP CONSTRAINT inference_operations_failure_reason_check;
ALTER TABLE llm.inference_operations
  ADD CONSTRAINT inference_operations_failure_reason_check
  CHECK (failure_reason IN ('SCHEMA_INVALID','OUTPUT_TRUNCATED','MODEL_UNAVAILABLE','PROVIDER_ERROR',
    'INTERNAL_ERROR','REQUEST_TOO_LARGE'));

ALTER TABLE llm.model_deployments
  ADD COLUMN max_request_tokens INTEGER CHECK (max_request_tokens > 0);

COMMENT ON COLUMN llm.model_deployments.max_request_tokens IS
  'Largest single request this deployment accepts, in tokens: estimated input tokens plus the requested '
  'max output tokens. Set by an operator from the provider account limit (e.g. Groq on_demand TPM for the '
  'model). NULL = no limit configured for this deployment; the provider''s own limit is the only one.';
