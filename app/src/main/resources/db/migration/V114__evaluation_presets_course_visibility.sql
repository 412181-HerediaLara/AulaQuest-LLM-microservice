-- Adds course-scoped visibility while preserving existing PUBLIC/PRIVATE rows.
ALTER TABLE llm.evaluation_presets
  ADD COLUMN course_id UUID;

-- Existing rows are PUBLIC/PRIVATE and keep course_id NULL; new COURSE rows require it.
ALTER TABLE llm.evaluation_presets
  ADD CONSTRAINT chk_evaluation_presets_course_visibility
  CHECK ((visibility = 'COURSE' AND course_id IS NOT NULL)
      OR (visibility IN ('PUBLIC', 'PRIVATE') AND course_id IS NULL));

ALTER TABLE llm.evaluation_presets
  DROP CONSTRAINT evaluation_presets_visibility_check;

ALTER TABLE llm.evaluation_presets
  ADD CONSTRAINT evaluation_presets_visibility_check
  CHECK (visibility IN ('PUBLIC', 'PRIVATE', 'COURSE'));

CREATE INDEX idx_evaluation_presets_course_created
  ON llm.evaluation_presets (course_id, created_at DESC)
  WHERE visibility = 'COURSE';
