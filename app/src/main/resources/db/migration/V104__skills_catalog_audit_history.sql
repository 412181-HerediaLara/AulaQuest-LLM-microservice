-- V84: complete the C1 audit schema omitted by V46, after the reserved F4-F10
-- migration slots. This migration is incremental and non-destructive.
-- V81 calls availability_status "availability"; keep that name because the
-- F4/F6 branches already compile against it. V81 calls the audit PK audit_id
-- (the design calls it clone_audit_id); keep audit_id for the same reason.

ALTER TABLE llm.evaluator_skill_version_favorites
  ADD COLUMN IF NOT EXISTS favorite_id UUID DEFAULT gen_random_uuid(),
  ADD COLUMN IF NOT EXISTS last_availability_changed_at TIMESTAMPTZ;

UPDATE llm.evaluator_skill_version_favorites
SET favorite_id = gen_random_uuid()
WHERE favorite_id IS NULL;
ALTER TABLE llm.evaluator_skill_version_favorites
  ALTER COLUMN favorite_id SET NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS evaluator_skill_version_favorites_id_uq
  ON llm.evaluator_skill_version_favorites (favorite_id);

DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint
      WHERE conname = 'evaluator_skill_favorite_visibility_ck') THEN
    ALTER TABLE llm.evaluator_skill_version_favorites
      ADD CONSTRAINT evaluator_skill_favorite_visibility_ck
      CHECK (visibility_at_favorite IN ('PUBLIC', 'PRIVATE'));
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_constraint
      WHERE conname = 'evaluator_skill_favorite_availability_ck') THEN
    ALTER TABLE llm.evaluator_skill_version_favorites
      ADD CONSTRAINT evaluator_skill_favorite_availability_ck
      CHECK (availability IN ('AVAILABLE', 'UNAVAILABLE_PRIVATE_EXTERNAL'));
  END IF;
END $$;

CREATE TABLE IF NOT EXISTS llm.evaluator_skill_favorite_visibility_history (
  favorite_visibility_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  favorite_id UUID NOT NULL
    REFERENCES llm.evaluator_skill_version_favorites(favorite_id) ON DELETE RESTRICT,
  previous_status VARCHAR(32),
  new_status VARCHAR(32) NOT NULL
    CHECK (new_status IN ('AVAILABLE', 'UNAVAILABLE_PRIVATE_EXTERNAL')),
  changed_by_user_id UUID,
  reason_code VARCHAR(64) NOT NULL,
  request_id VARCHAR(128),
  traceparent VARCHAR(255),
  changed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS evaluator_skill_favorite_visibility_history_idx
  ON llm.evaluator_skill_favorite_visibility_history (favorite_id, changed_at DESC);

ALTER TABLE llm.evaluator_skill_clone_audits
  ADD COLUMN IF NOT EXISTS status VARCHAR(24) NOT NULL DEFAULT 'REVIEW_REQUIRED',
  ADD COLUMN IF NOT EXISTS marked_by_user_id UUID,
  ADD COLUMN IF NOT EXISTS marked_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  ADD COLUMN IF NOT EXISTS reviewed_by_user_id UUID,
  ADD COLUMN IF NOT EXISTS reviewed_at TIMESTAMPTZ,
  ADD COLUMN IF NOT EXISTS review_reason_code VARCHAR(64);

UPDATE llm.evaluator_skill_clone_audits
SET status = CASE WHEN flagged THEN 'REVIEW_REQUIRED' ELSE 'DISMISSED' END
WHERE status = 'REVIEW_REQUIRED';

DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint
      WHERE conname = 'evaluator_skill_clone_audits_status_ck') THEN
    ALTER TABLE llm.evaluator_skill_clone_audits
      ADD CONSTRAINT evaluator_skill_clone_audits_status_ck
      CHECK (status IN ('REVIEW_REQUIRED', 'REVIEWED', 'DISMISSED'));
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_constraint
      WHERE conname = 'evaluator_skill_clone_audits_distinct_versions_ck') THEN
    ALTER TABLE llm.evaluator_skill_clone_audits
      ADD CONSTRAINT evaluator_skill_clone_audits_distinct_versions_ck
      CHECK (origin_skill_version_id <> clone_skill_version_id);
  END IF;
END $$;
