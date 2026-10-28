-- Every table keyed by a course cohort can carry the owning organization. The trigger copies it
-- from llm.course_organizations when the course has a registered owner; when it does not, the row
-- keeps organization_id NULL. There is no default, no backfill and no fallback to any tenant:
-- a row written without organization context is stored as an unscoped legacy row, not as TUP.
-- Volumes are recreated empty before deploying, so the supported path writes the owner first.
CREATE OR REPLACE FUNCTION llm.fill_organization_id() RETURNS trigger AS $$
DECLARE
  course_text TEXT;
  owner UUID;
BEGIN
  IF NEW.organization_id IS NULL THEN
    course_text := to_jsonb(NEW) ->> TG_ARGV[0];
    IF course_text IS NOT NULL
       AND course_text ~ '^[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}$' THEN
      SELECT o.organization_id INTO owner
      FROM llm.course_organizations o WHERE o.course_id = course_text::uuid;
      NEW.organization_id := owner;
    END IF;
  END IF;
  RETURN NEW;
END
$$ LANGUAGE plpgsql;

DO $$
DECLARE
  rec RECORD;
BEGIN
  FOR rec IN
    SELECT c.table_name, c.column_name
    FROM information_schema.columns c
    JOIN information_schema.tables t
      ON t.table_schema = c.table_schema AND t.table_name = c.table_name
    WHERE c.table_schema = 'llm'
      AND t.table_type = 'BASE TABLE'
      AND c.column_name IN ('course_cohort_id', 'course_id')
      AND c.table_name <> 'course_organizations'
      AND NOT EXISTS (
        SELECT 1 FROM information_schema.columns o
        WHERE o.table_schema = 'llm' AND o.table_name = c.table_name
          AND o.column_name = 'organization_id')
  LOOP
    EXECUTE format('ALTER TABLE llm.%I ADD COLUMN organization_id UUID', rec.table_name);
    EXECUTE format(
      'CREATE INDEX IF NOT EXISTS %I ON llm.%I (organization_id, %I)',
      left('idx_' || rec.table_name || '_org_course', 63), rec.table_name, rec.column_name);
    EXECUTE format(
      'CREATE TRIGGER fill_organization_id BEFORE INSERT ON llm.%I
         FOR EACH ROW EXECUTE FUNCTION llm.fill_organization_id(%L)',
      rec.table_name, rec.column_name);
    EXECUTE format(
      'COMMENT ON COLUMN llm.%I.organization_id IS %L',
      rec.table_name,
      'Owning organization, derived from the course owner; NULL when the course has no registered owner.');
  END LOOP;
END
$$;
