-- The candidate references the published evaluation instead of copying its
-- transcript. Missing or purged transcripts make a candidate unusable.
CREATE UNIQUE INDEX evaluation_doubts_evaluation_scope_uq
  ON llm.evaluation_doubts (attempt_id, organization_id, course_cohort_id, evaluation_id);

CREATE TABLE llm.resolved_verification_candidates (
  attempt_id UUID PRIMARY KEY,
  organization_id UUID NOT NULL,
  course_cohort_id UUID NOT NULL,
  evaluation_id UUID NOT NULL REFERENCES llm.published_evaluations(id),
  reference_scores JSONB NOT NULL CHECK (jsonb_typeof(reference_scores) = 'object'),
  state TEXT NOT NULL CHECK (state IN ('CANDIDATE', 'INVALID')),
  resolved_at TIMESTAMPTZ NOT NULL,
  resolved_by UUID NOT NULL,
  FOREIGN KEY (attempt_id, organization_id, course_cohort_id, evaluation_id)
    REFERENCES llm.evaluation_doubts(attempt_id, organization_id, course_cohort_id, evaluation_id)
);

CREATE INDEX resolved_verification_candidates_recent_idx
  ON llm.resolved_verification_candidates(organization_id, course_cohort_id, resolved_at DESC, attempt_id);

COMMENT ON TABLE llm.resolved_verification_candidates IS
  'Course-scoped references to resolved cases; transcript retention and purge follow the source evaluation. A missing transcript invalidates the candidate.';
