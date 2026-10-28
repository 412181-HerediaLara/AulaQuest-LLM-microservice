-- Ownership registry: which organization owns each course cohort seen by this service.
-- The request gate binds a course to the first organization that touches it; every later
-- request asserting another organization is answered with the uniform 404.
CREATE TABLE IF NOT EXISTS llm.course_organizations (
  course_id UUID PRIMARY KEY,
  organization_id UUID NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS course_organizations_organization_idx
  ON llm.course_organizations (organization_id);

COMMENT ON TABLE llm.course_organizations IS
  'Owning organization of each course cohort.';
