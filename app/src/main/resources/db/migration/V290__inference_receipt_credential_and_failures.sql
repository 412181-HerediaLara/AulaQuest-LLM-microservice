-- Practical grading resilience (plan "AI evaluator never gets stuck", task A3 and A6).
-- 1. Two failure reasons that close an operation instead of leaving it dispatched or waiting without a deadline:
--    AI_UNAVAILABLE (no key can grade now) and BUDGET_EXHAUSTED (the practical grader budget ran out at execution).
-- 2. The receipt says which credential graded: credential_scope (PERSONAL = the teacher key, ORGANIZATION = the
--    organization key) and, when the organization graded because the teacher key could not, fallback_reason.
-- Additive: existing rows keep their values and both new columns stay NULL (no credential information).
--
-- Manual rollback (only if no row uses the new values):
--   ALTER TABLE llm.inference_operations DROP COLUMN fallback_reason;
--   ALTER TABLE llm.inference_operations DROP COLUMN credential_scope;
--   (and restore the failure_reason CHECK to the V262 list)
ALTER TABLE llm.inference_operations
  DROP CONSTRAINT inference_operations_failure_reason_check;
ALTER TABLE llm.inference_operations
  ADD CONSTRAINT inference_operations_failure_reason_check
  CHECK (failure_reason IN ('SCHEMA_INVALID','OUTPUT_TRUNCATED','MODEL_UNAVAILABLE','PROVIDER_ERROR',
    'INTERNAL_ERROR','REQUEST_TOO_LARGE','AI_UNAVAILABLE_MANUAL','AI_UNAVAILABLE','BUDGET_EXHAUSTED'));

ALTER TABLE llm.inference_operations
  ADD COLUMN credential_scope VARCHAR(16) CHECK (credential_scope IN ('PERSONAL','ORGANIZATION'));
ALTER TABLE llm.inference_operations
  ADD COLUMN fallback_reason VARCHAR(32) CHECK (fallback_reason IN ('TEACHER_KEY_REJECTED',
    'TEACHER_KEY_UNAVAILABLE','TEACHER_KEY_SUSPENDED','TEACHER_KEY_NOT_ALLOWED','NO_TEACHER_KEY'));
ALTER TABLE llm.inference_operations
  ADD CONSTRAINT inference_operations_fallback_scope_check
  CHECK (fallback_reason IS NULL OR credential_scope = 'ORGANIZATION');

COMMENT ON COLUMN llm.inference_operations.credential_scope IS
  'Which credential graded: PERSONAL (the teacher key) or ORGANIZATION (the organization key). NULL before V290 or when nothing was generated.';
COMMENT ON COLUMN llm.inference_operations.fallback_reason IS
  'Why the organization key graded instead of the teacher key. Only with credential_scope ORGANIZATION.';
