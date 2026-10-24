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
  'Owning organization of each course cohort; existing courses were assigned to the legacy TUP tenant.';

-- Backfill: every course already known to the service belongs to the legacy TUP tenant.
DO $$
DECLARE
  rec RECORD;
  uuid_pattern CONSTANT TEXT :=
    '^[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}$';
BEGIN
  FOR rec IN
    SELECT c.table_name, c.column_name
    FROM information_schema.columns c
    JOIN information_schema.tables t
      ON t.table_schema = c.table_schema AND t.table_name = c.table_name
    WHERE c.table_schema = 'llm'
      AND t.table_type = 'BASE TABLE'
      AND c.column_name IN ('course_cohort_id', 'course_id')
  LOOP
    EXECUTE format(
      'INSERT INTO llm.course_organizations (course_id, organization_id)
         SELECT DISTINCT %1$I::text::uuid, %2$L::uuid FROM llm.%3$I
         WHERE %1$I IS NOT NULL AND %1$I::text ~ %4$L
       ON CONFLICT (course_id) DO NOTHING',
      rec.column_name, '00000000-0000-4000-8000-000000000001', rec.table_name, uuid_pattern);
  END LOOP;
END
$$;
