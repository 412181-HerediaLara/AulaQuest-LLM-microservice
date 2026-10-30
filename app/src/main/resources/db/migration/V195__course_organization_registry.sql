-- Ownership registry: which organization owns each course cohort seen by this service.
-- The owner is written only after confirming it with Courses (or read from this table after
-- that confirmation); naming a course in a request or event never makes an organization its owner.
-- Every later request asserting another organization is answered with the uniform 404.
CREATE TABLE IF NOT EXISTS llm.course_organizations (
  course_id UUID PRIMARY KEY,
  organization_id UUID NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS course_organizations_organization_idx
  ON llm.course_organizations (organization_id);

COMMENT ON TABLE llm.course_organizations IS
  'Owning organization of each course cohort.';
