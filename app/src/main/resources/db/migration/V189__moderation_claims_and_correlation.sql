-- Additive upgrade: historical pending work remains claimable without invented context.
ALTER TABLE llm.moderation_remoderation_queue
  ADD COLUMN claim_token UUID,
  ADD COLUMN claim_generation BIGINT NOT NULL DEFAULT 0,
  ADD COLUMN lease_until TIMESTAMPTZ,
  ADD COLUMN request_id VARCHAR(200),
  ADD COLUMN traceparent VARCHAR(55),
  ADD COLUMN diagnostic_code VARCHAR(64);

-- Existing immutable exams remain readable; a new preview binds the live classifier.
ALTER TABLE llm.moderation_exam_results ADD COLUMN classifier_fingerprint VARCHAR(64);
ALTER TABLE llm.moderation_decisions ADD COLUMN sender_id VARCHAR(255);
